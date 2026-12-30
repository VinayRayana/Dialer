package com.biscphone.helpers

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import com.biscphone.commons.extensions.getIntValue
import com.biscphone.commons.extensions.getMyContactsCursor
import com.biscphone.commons.extensions.getPhoneNumberTypeText
import com.biscphone.commons.extensions.getStringValueOrNull
import com.biscphone.commons.extensions.hasPermission
import com.biscphone.commons.extensions.normalizePhoneNumber
import com.biscphone.commons.helpers.MyContactsContentProvider
import com.biscphone.commons.helpers.PERMISSION_READ_CONTACTS
import com.biscphone.commons.models.contacts.Contact
import java.util.concurrent.ConcurrentHashMap

data class IndexedPhoneContact(
    val contactId: Int,
    val name: String,
    val photoUri: String,
    val number: String,
    val normalizedNumber: String,
    val numberLabel: String,
    val hasMultipleNumbers: Boolean
)

class PhoneContactIndex(
    private val byExact: Map<String, IndexedPhoneContact>,
    private val byNormalized: Map<String, IndexedPhoneContact>,
    private val bySuffix: Map<String, IndexedPhoneContact>,
    val privateNumbers: Set<String>
) {
    fun find(rawNumber: String?): IndexedPhoneContact? {
        if (rawNumber.isNullOrBlank()) return null
        byExact[rawNumber]?.let { return it }
        val normalized = rawNumber.normalizePhoneNumber()
        if (normalized.isNotEmpty()) {
            byNormalized[normalized]?.let { return it }
            if (normalized.length >= SUFFIX_LENGTH) {
                bySuffix[normalized.takeLast(SUFFIX_LENGTH)]?.let { return it }
            }
        }
        return null
    }

    companion object {
        const val SUFFIX_LENGTH = 9
    }
}

object ContactLookupCache {
    private const val INDEX_TTL_MS = 10 * 60_000L

    private val quickCache = ConcurrentHashMap<String, IndexedPhoneContact>()
    @Volatile
    private var cachedIndex: PhoneContactIndex? = null
    @Volatile
    private var cachedIndexTimestamp: Long = 0L

    fun invalidate() {
        cachedIndex = null
        cachedIndexTimestamp = 0L
        quickCache.clear()
        FastContactsLoader.invalidate()
    }

    fun invalidateOnlyLookup() {
        cachedIndex = null
        cachedIndexTimestamp = 0L
        quickCache.clear()
    }

    fun seedFromContacts(context: Context, contacts: List<Contact>) {
        if (contacts.isEmpty()) return
        val byExact = HashMap<String, IndexedPhoneContact>(contacts.size * 2)
        val byNormalized = HashMap<String, IndexedPhoneContact>(contacts.size * 2)
        val bySuffix = HashMap<String, IndexedPhoneContact>(contacts.size * 2)
        val privateNumbers = HashSet<String>()

        for (contact in contacts) {
            val displayName = contact.getNameToDisplay()
            val hasMultiple = contact.phoneNumbers.size > 1
            val isPrivate = contact.source == com.biscphone.commons.helpers.SMT_PRIVATE
            for (phone in contact.phoneNumbers) {
                if (isPrivate) {
                    privateNumbers.add(phone.value)
                }
                val label = if (hasMultiple) {
                    context.getPhoneNumberTypeText(phone.type, phone.label)
                } else {
                    ""
                }
                val entry = IndexedPhoneContact(
                    contactId = contact.contactId,
                    name = displayName,
                    photoUri = contact.photoUri,
                    number = phone.value,
                    normalizedNumber = phone.normalizedNumber,
                    numberLabel = label,
                    hasMultipleNumbers = hasMultiple
                )
                byExact.putIfAbsent(entry.number, entry)
                val norm = entry.normalizedNumber.normalizePhoneNumber()
                if (norm.isNotEmpty()) {
                    byNormalized.putIfAbsent(norm, entry)
                    if (norm.length >= PhoneContactIndex.SUFFIX_LENGTH) {
                        bySuffix.putIfAbsent(norm.takeLast(PhoneContactIndex.SUFFIX_LENGTH), entry)
                    }
                }
                putQuickCache(entry)
            }
        }

        // Build full PhoneContactIndex directly from FastContactsLoader so RecentsHelper needs 0 extra contact queries
        cachedIndex = PhoneContactIndex(byExact, byNormalized, bySuffix, privateNumbers)
        cachedIndexTimestamp = System.currentTimeMillis()
    }

    fun getCached(rawNumber: String?): IndexedPhoneContact? {
        if (rawNumber.isNullOrBlank()) return null
        quickCache[rawNumber]?.let { return it }
        val normalized = rawNumber.normalizePhoneNumber()
        if (normalized.isNotEmpty()) {
            quickCache[normalized]?.let { return it }
            if (normalized.length >= PhoneContactIndex.SUFFIX_LENGTH) {
                quickCache[normalized.takeLast(PhoneContactIndex.SUFFIX_LENGTH)]?.let { return it }
            }
        }
        return cachedIndex?.find(rawNumber)
    }

    /**
     * Ultra-fast single-number lookup using Android's indexed PhoneLookup table (~3-10ms).
     * Falls back to private contacts only if PhoneLookup returns no match.
     */
    fun lookupSingleFast(context: Context, rawNumber: String): IndexedPhoneContact? {
        if (rawNumber.isBlank()) return null

        if (context.hasPermission(PERMISSION_READ_CONTACTS)) {
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(rawNumber)
            )
            val projection = arrayOf(
                ContactsContract.PhoneLookup.CONTACT_ID,
                ContactsContract.PhoneLookup.DISPLAY_NAME,
                ContactsContract.PhoneLookup.PHOTO_URI,
                ContactsContract.PhoneLookup.NUMBER,
                ContactsContract.PhoneLookup.TYPE,
                ContactsContract.PhoneLookup.LABEL
            )

            try {
                context.contentResolver.query(lookupUri, projection, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val contactId = cursor.getIntValue(ContactsContract.PhoneLookup.CONTACT_ID)
                        val name = cursor.getStringValueOrNull(ContactsContract.PhoneLookup.DISPLAY_NAME).orEmpty()
                        val photoUri = cursor.getStringValueOrNull(ContactsContract.PhoneLookup.PHOTO_URI).orEmpty()
                        val matchedNumber = cursor.getStringValueOrNull(ContactsContract.PhoneLookup.NUMBER) ?: rawNumber
                        val type = cursor.getIntValue(ContactsContract.PhoneLookup.TYPE)
                        val labelStr = cursor.getStringValueOrNull(ContactsContract.PhoneLookup.LABEL).orEmpty()
                        val numberLabel = context.getPhoneNumberTypeText(type, labelStr)

                        val entry = IndexedPhoneContact(
                            contactId = contactId,
                            name = name,
                            photoUri = photoUri,
                            number = matchedNumber,
                            normalizedNumber = matchedNumber.normalizePhoneNumber(),
                            numberLabel = numberLabel,
                            hasMultipleNumbers = false
                        )
                        putQuickCache(entry)
                        putQuickCacheForKey(rawNumber, entry)
                        return entry
                    }
                }
            } catch (_: Exception) {
            }
        }

        // Fallback to cached index / private contacts
        cachedIndex?.find(rawNumber)?.let { return it }

        try {
            val privateCursor = context.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true)
            val privateContacts = MyContactsContentProvider.getContacts(context, privateCursor)
            val matched = privateContacts.firstOrNull { it.doesHavePhoneNumber(rawNumber) }
            if (matched != null) {
                val phone = matched.phoneNumbers.firstOrNull { it.value == rawNumber } ?: matched.phoneNumbers.firstOrNull()
                val label = if (matched.phoneNumbers.size > 1 && phone != null) {
                    context.getPhoneNumberTypeText(phone.type, phone.label)
                } else {
                    ""
                }
                val entry = IndexedPhoneContact(
                    contactId = matched.contactId,
                    name = matched.getNameToDisplay(),
                    photoUri = matched.photoUri,
                    number = phone?.value ?: rawNumber,
                    normalizedNumber = phone?.normalizedNumber ?: rawNumber.normalizePhoneNumber(),
                    numberLabel = label,
                    hasMultipleNumbers = matched.phoneNumbers.size > 1
                )
                putQuickCache(entry)
                putQuickCacheForKey(rawNumber, entry)
                return entry
            }
        } catch (_: Exception) {
        }

        return null
    }

    /**
     * Builds a lightweight O(1) phone-to-contact index using a single 7-column query on
     * CommonDataKinds.Phone.CONTENT_URI instead of loading full Contact records across 10+ tables.
     */
    fun getPhoneContactIndex(context: Context, forceRefresh: Boolean = false): PhoneContactIndex {
        val now = System.currentTimeMillis()
        val existing = cachedIndex
        if (!forceRefresh && existing != null && (now - cachedIndexTimestamp) < INDEX_TTL_MS) {
            return existing
        }

        val rawEntries = ArrayList<IndexedPhoneContact>(256)
        val contactPhoneCounts = HashMap<Int, Int>(256)

        if (context.hasPermission(PERMISSION_READ_CONTACTS)) {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.PHOTO_URI,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE,
                ContactsContract.CommonDataKinds.Phone.LABEL
            )

            try {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    projection,
                    null,
                    null,
                    null
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                    val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                    val photoIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.PHOTO_URI)
                    val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    val normIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER)
                    val typeIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                    val labelIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LABEL)

                    while (cursor.moveToNext()) {
                        val number = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else ""
                        if (number.isBlank()) continue
                        val contactId = if (idIdx >= 0) cursor.getInt(idIdx) else 0
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                        val photoUri = if (photoIdx >= 0) cursor.getString(photoIdx).orEmpty() else ""
                        val normalized = (if (normIdx >= 0) cursor.getString(normIdx) else null)
                            ?.takeIf { it.isNotBlank() }
                            ?: number.normalizePhoneNumber()
                        val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else 0
                        val labelStr = if (labelIdx >= 0) cursor.getString(labelIdx).orEmpty() else ""
                        val numberLabel = context.getPhoneNumberTypeText(type, labelStr)

                        contactPhoneCounts[contactId] = (contactPhoneCounts[contactId] ?: 0) + 1
                        rawEntries.add(
                            IndexedPhoneContact(
                                contactId = contactId,
                                name = name,
                                photoUri = photoUri,
                                number = number,
                                normalizedNumber = normalized,
                                numberLabel = numberLabel,
                                hasMultipleNumbers = false
                            )
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }

        val privateNumbers = HashSet<String>()
        try {
            val privateCursor = context.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true)
            val privateContacts = MyContactsContentProvider.getContacts(context, privateCursor)
            for (contact in privateContacts) {
                val displayName = contact.getNameToDisplay()
                val hasMultiple = contact.phoneNumbers.size > 1
                for (phone in contact.phoneNumbers) {
                    privateNumbers.add(phone.value)
                    val label = if (hasMultiple) context.getPhoneNumberTypeText(phone.type, phone.label) else ""
                    rawEntries.add(
                        IndexedPhoneContact(
                            contactId = contact.contactId,
                            name = displayName,
                            photoUri = contact.photoUri,
                            number = phone.value,
                            normalizedNumber = phone.normalizedNumber,
                            numberLabel = label,
                            hasMultipleNumbers = hasMultiple
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }

        val byExact = HashMap<String, IndexedPhoneContact>(rawEntries.size * 2)
        val byNormalized = HashMap<String, IndexedPhoneContact>(rawEntries.size * 2)
        val bySuffix = HashMap<String, IndexedPhoneContact>(rawEntries.size * 2)

        for (raw in rawEntries) {
            val hasMulti = raw.hasMultipleNumbers || (contactPhoneCounts[raw.contactId] ?: 0) > 1
            val entry = if (hasMulti != raw.hasMultipleNumbers) raw.copy(hasMultipleNumbers = hasMulti) else raw

            byExact.putIfAbsent(entry.number, entry)
            val norm = entry.normalizedNumber.normalizePhoneNumber()
            if (norm.isNotEmpty()) {
                byNormalized.putIfAbsent(norm, entry)
                if (norm.length >= PhoneContactIndex.SUFFIX_LENGTH) {
                    bySuffix.putIfAbsent(norm.takeLast(PhoneContactIndex.SUFFIX_LENGTH), entry)
                }
            }
            putQuickCache(entry)
        }

        val built = PhoneContactIndex(byExact, byNormalized, bySuffix, privateNumbers)
        cachedIndex = built
        cachedIndexTimestamp = System.currentTimeMillis()
        return built
    }

    private fun putQuickCache(entry: IndexedPhoneContact) {
        if (entry.number.isNotBlank()) {
            quickCache[entry.number] = entry
        }
        val norm = entry.normalizedNumber.normalizePhoneNumber()
        if (norm.isNotEmpty()) {
            quickCache[norm] = entry
            if (norm.length >= PhoneContactIndex.SUFFIX_LENGTH) {
                quickCache[norm.takeLast(PhoneContactIndex.SUFFIX_LENGTH)] = entry
            }
        }
    }

    private fun putQuickCacheForKey(rawKey: String, entry: IndexedPhoneContact) {
        quickCache[rawKey] = entry
        val norm = rawKey.normalizePhoneNumber()
        if (norm.isNotEmpty()) {
            quickCache[norm] = entry
            if (norm.length >= PhoneContactIndex.SUFFIX_LENGTH) {
                quickCache[norm.takeLast(PhoneContactIndex.SUFFIX_LENGTH)] = entry
            }
        }
    }
}
