package com.biscphone.helpers

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import android.util.SparseArray
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.getMyContactsCursor
import com.biscphone.commons.extensions.hasPermission
import com.biscphone.commons.extensions.normalizePhoneNumber
import com.biscphone.commons.helpers.MyContactsContentProvider
import com.biscphone.commons.helpers.PERMISSION_READ_CONTACTS
import com.biscphone.commons.helpers.SMT_PRIVATE
import com.biscphone.commons.models.PhoneNumber
import com.biscphone.commons.models.contacts.Contact
import java.util.Locale
import java.util.concurrent.Executors

/**
 * High-speed contacts loader for dialer lists & search.
 *
 * Replaces 15+ sequential ContentProvider queries in ContactsHelper.getContacts() with a single
 * joined SQLite query on CommonDataKinds.Phone.CONTENT_URI (~15-40ms), plus in-memory caching,
 * cold-start preloading, request coalescing, and automatic invalidation via ContentObserver.
 */
object FastContactsLoader {
    private data class CacheKey(
        val hasContactsPermission: Boolean,
        val sorting: Int,
        val startWithSurname: Boolean,
        val mergeDuplicates: Boolean,
        val ignoredSources: Set<String>
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "BiscPhone-FastContacts").apply {
            priority = Thread.NORM_PRIORITY + 1
        }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val lock = Any()
    private var cachedContacts: ArrayList<Contact>? = null
    private var cachedKey: CacheKey? = null
    private var isDirty: Boolean = true
    private var isLoading: Boolean = false
    private val pendingCallbacks = ArrayList<(ArrayList<Contact>) -> Unit>()
    @Volatile
    private var observerRegistered: Boolean = false

    private val contactsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            invalidate()
            ContactLookupCache.invalidateOnlyLookup()
        }
    }

    private fun buildKey(context: Context): CacheKey {
        val cfg = context.baseConfig
        return CacheKey(
            hasContactsPermission = context.hasPermission(PERMISSION_READ_CONTACTS),
            sorting = cfg.sorting,
            startWithSurname = cfg.startNameWithSurname,
            mergeDuplicates = cfg.mergeDuplicateContacts,
            ignoredSources = HashSet(cfg.ignoredContactSources)
        )
    }

    fun ensureObserverRegistered(context: Context) {
        if (observerRegistered || !context.hasPermission(PERMISSION_READ_CONTACTS)) return
        synchronized(lock) {
            if (observerRegistered) return
            try {
                context.applicationContext.contentResolver.registerContentObserver(
                    ContactsContract.Contacts.CONTENT_URI,
                    true,
                    contactsObserver
                )
                observerRegistered = true
            } catch (_: Exception) {
            }
        }
    }

    fun invalidate() {
        synchronized(lock) {
            isDirty = true
        }
    }

    /**
     * Returns the cached contacts list immediately (0ms) if fresh and matching current sort/filter config.
     */
    fun getCachedIfFresh(context: Context): ArrayList<Contact>? {
        val key = buildKey(context)
        if (!key.hasContactsPermission) return null
        synchronized(lock) {
            val cached = cachedContacts
            if (!isDirty && cached != null && cachedKey == key) {
                return ArrayList(cached)
            }
            return null
        }
    }

    /**
     * Starts loading contacts on a high-priority background thread as early as Application.onCreate()
     * so contacts are already ready in memory by the time MainActivity inflates.
     */
    fun preloadAsync(context: Context) {
        val appContext = context.applicationContext
        if (!appContext.hasPermission(PERMISSION_READ_CONTACTS)) return
        ensureObserverRegistered(appContext)
        getContacts(appContext, forceRefresh = false) {}
    }

    /**
     * Loads contacts using a single SQLite query, coalescing concurrent callers so the database
     * is never scanned multiple times in parallel.
     */
    fun getContacts(
        context: Context,
        forceRefresh: Boolean = false,
        callback: (ArrayList<Contact>) -> Unit
    ) {
        val appContext = context.applicationContext
        ensureObserverRegistered(appContext)
        val requestedKey = buildKey(appContext)

        val immediateResult: ArrayList<Contact>?
        var shouldStartLoad = false

        synchronized(lock) {
            val cached = cachedContacts
            if (!forceRefresh && !isDirty && cached != null && cachedKey == requestedKey) {
                immediateResult = ArrayList(cached)
            } else {
                immediateResult = null
                pendingCallbacks.add(callback)
                if (!isLoading) {
                    isLoading = true
                    shouldStartLoad = true
                }
            }
        }

        if (immediateResult != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                callback(immediateResult)
            } else {
                mainHandler.post { callback(immediateResult) }
            }
            return
        }

        if (shouldStartLoad) {
            executor.execute {
                val activeKey = buildKey(appContext)
                val loaded = loadSync(appContext, activeKey)
                ContactLookupCache.seedFromContacts(appContext, loaded)

                val callbacksToNotify: List<(ArrayList<Contact>) -> Unit>
                synchronized(lock) {
                    if (activeKey.hasContactsPermission) {
                        cachedContacts = loaded
                        cachedKey = activeKey
                        isDirty = false
                    } else {
                        cachedContacts = null
                        cachedKey = null
                        isDirty = true
                    }
                    isLoading = false
                    callbacksToNotify = ArrayList(pendingCallbacks)
                    pendingCallbacks.clear()
                }

                mainHandler.post {
                    for (cb in callbacksToNotify) {
                        cb(ArrayList(loaded))
                    }
                }
            }
        }
    }

    private fun loadSync(context: Context, key: CacheKey): ArrayList<Contact> {
        val rawMap = SparseArray<Contact>(256)
        val seenNumbersPerRaw = SparseArray<HashSet<String>>(256)

        if (context.hasPermission(PERMISSION_READ_CONTACTS)) {
            val projection = arrayOf(
                Data.RAW_CONTACT_ID,
                CommonDataKinds.Phone.CONTACT_ID,
                CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                CommonDataKinds.Phone.DISPLAY_NAME_ALTERNATIVE,
                CommonDataKinds.Phone.PHOTO_URI,
                CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
                CommonDataKinds.Phone.STARRED,
                CommonDataKinds.Phone.NUMBER,
                CommonDataKinds.Phone.NORMALIZED_NUMBER,
                CommonDataKinds.Phone.TYPE,
                CommonDataKinds.Phone.LABEL,
                CommonDataKinds.Phone.IS_PRIMARY,
                RawContacts.ACCOUNT_NAME,
                RawContacts.ACCOUNT_TYPE
            )

            try {
                context.contentResolver.query(
                    CommonDataKinds.Phone.CONTENT_URI,
                    projection,
                    null,
                    null,
                    null
                )?.use { cursor ->
                    val rawIdIdx = cursor.getColumnIndex(Data.RAW_CONTACT_ID)
                    val contactIdIdx = cursor.getColumnIndex(CommonDataKinds.Phone.CONTACT_ID)
                    val namePrimaryIdx = cursor.getColumnIndex(CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                    val nameAltIdx = cursor.getColumnIndex(CommonDataKinds.Phone.DISPLAY_NAME_ALTERNATIVE)
                    val photoUriIdx = cursor.getColumnIndex(CommonDataKinds.Phone.PHOTO_URI)
                    val thumbUriIdx = cursor.getColumnIndex(CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI)
                    val starredIdx = cursor.getColumnIndex(CommonDataKinds.Phone.STARRED)
                    val numberIdx = cursor.getColumnIndex(CommonDataKinds.Phone.NUMBER)
                    val normIdx = cursor.getColumnIndex(CommonDataKinds.Phone.NORMALIZED_NUMBER)
                    val typeIdx = cursor.getColumnIndex(CommonDataKinds.Phone.TYPE)
                    val labelIdx = cursor.getColumnIndex(CommonDataKinds.Phone.LABEL)
                    val isPrimaryIdx = cursor.getColumnIndex(CommonDataKinds.Phone.IS_PRIMARY)
                    val accountNameIdx = cursor.getColumnIndex(RawContacts.ACCOUNT_NAME)
                    val accountTypeIdx = cursor.getColumnIndex(RawContacts.ACCOUNT_TYPE)

                    while (cursor.moveToNext()) {
                        val number = if (numberIdx >= 0) cursor.getString(numberIdx) else null
                        if (number.isNullOrBlank()) continue

                        val accountName = if (accountNameIdx >= 0) cursor.getString(accountNameIdx).orEmpty() else ""
                        val accountType = if (accountTypeIdx >= 0) cursor.getString(accountTypeIdx).orEmpty() else ""
                        if (key.ignoredSources.isNotEmpty() && key.ignoredSources.contains("$accountName:$accountType")) {
                            continue
                        }

                        val rawId = if (rawIdIdx >= 0) cursor.getInt(rawIdIdx) else continue
                        val normalized = (if (normIdx >= 0) cursor.getString(normIdx) else null)
                            ?.takeIf { it.isNotBlank() }
                            ?: number.normalizePhoneNumber()
                        val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else CommonDataKinds.Phone.TYPE_MOBILE
                        val label = if (labelIdx >= 0) cursor.getString(labelIdx).orEmpty() else ""
                        val isPrimary = if (isPrimaryIdx >= 0) cursor.getInt(isPrimaryIdx) != 0 else false

                        var existing = rawMap[rawId]
                        if (existing == null) {
                            val contactId = if (contactIdIdx >= 0) cursor.getInt(contactIdIdx) else 0
                            val displayPrimary = if (namePrimaryIdx >= 0) cursor.getString(namePrimaryIdx).orEmpty().trim() else ""
                            val displayAlt = if (nameAltIdx >= 0) cursor.getString(nameAltIdx).orEmpty().trim() else ""
                            val photoUri = if (photoUriIdx >= 0) cursor.getString(photoUriIdx).orEmpty() else ""
                            val thumbUri = if (thumbUriIdx >= 0) cursor.getString(thumbUriIdx).orEmpty() else ""
                            val starred = if (starredIdx >= 0) cursor.getInt(starredIdx) else 0

                            val (firstName, surname) = splitDisplayName(displayPrimary, displayAlt)

                            existing = Contact(
                                id = rawId,
                                firstName = firstName,
                                surname = surname,
                                photoUri = photoUri,
                                phoneNumbers = ArrayList(2),
                                source = accountName,
                                starred = starred,
                                contactId = contactId,
                                thumbnailUri = thumbUri,
                                mimetype = CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                            )
                            rawMap.put(rawId, existing)
                            seenNumbersPerRaw.put(rawId, HashSet(4))
                        }

                        val seenSet = seenNumbersPerRaw[rawId]
                        val dedupKey = normalized.ifEmpty { number }
                        if (seenSet.add(dedupKey)) {
                            existing.phoneNumbers.add(PhoneNumber(number, type, label, normalized, isPrimary))
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        val tempContacts = ArrayList<Contact>(rawMap.size() + 16)
        for (i in 0 until rawMap.size()) {
            val contact = rawMap.valueAt(i)
            if (contact.phoneNumbers.isNotEmpty()) {
                tempContacts.add(contact)
            }
        }

        // Load private contacts off the main thread if not ignored
        if (SMT_PRIVATE !in key.ignoredSources) {
            try {
                val privateCursor = context.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true)
                val privateContacts = MyContactsContentProvider.getContacts(context, privateCursor)
                if (privateContacts.isNotEmpty()) {
                    tempContacts.addAll(privateContacts)
                }
            } catch (_: Exception) {
            }
        }

        Contact.sorting = key.sorting
        Contact.startWithSurname = key.startWithSurname

        val resultContacts = if (key.mergeDuplicates) {
            val mergedByName = LinkedHashMap<String, Contact>(tempContacts.size)
            for (contact in tempContacts) {
                val nameKey = contact.getNameToDisplay().lowercase(Locale.getDefault())
                val existing = mergedByName[nameKey]
                if (existing == null) {
                    mergedByName[nameKey] = contact
                } else {
                    // Prefer starred & photo-bearing entry while merging any unique phone numbers
                    if (contact.starred == 1) existing.starred = 1
                    if (existing.photoUri.isEmpty() && contact.photoUri.isNotEmpty()) {
                        existing.photoUri = contact.photoUri
                        existing.thumbnailUri = contact.thumbnailUri
                    }
                    val existingNums = existing.phoneNumbers.mapTo(HashSet(existing.phoneNumbers.size)) {
                        it.normalizedNumber.ifEmpty { it.value }
                    }
                    for (phone in contact.phoneNumbers) {
                        val k = phone.normalizedNumber.ifEmpty { phone.value }
                        if (existingNums.add(k)) {
                            existing.phoneNumbers.add(phone)
                        }
                    }
                }
            }
            ArrayList(mergedByName.values)
        } else {
            tempContacts
        }

        resultContacts.sort()
        return resultContacts
    }

    private fun splitDisplayName(displayPrimary: String, displayAlt: String): Pair<String, String> {
        if (displayAlt.isNotEmpty()) {
            val commaIdx = displayAlt.indexOf(", ")
            if (commaIdx > 0 && commaIdx + 2 < displayAlt.length) {
                val surname = displayAlt.substring(0, commaIdx).trim()
                val first = displayAlt.substring(commaIdx + 2).trim()
                if (first.isNotEmpty() && surname.isNotEmpty()) {
                    return first to surname
                }
            }
        }
        return displayPrimary to ""
    }
}
