package com.biscphone.commons.helpers

import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import androidx.core.content.res.ResourcesCompat
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.PhoneLookup
import android.text.TextUtils
import android.util.LruCache
import android.util.SparseArray
import android.widget.ImageView
import android.widget.TextView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DecodeFormat
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.bumptech.glide.request.RequestOptions
import com.biscphone.commons.R
import com.biscphone.commons.extensions.applyColorFilter
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.getContrastColor
import com.biscphone.commons.extensions.getIntValue
import com.biscphone.commons.extensions.getNameLetter
import com.biscphone.commons.extensions.getStringValue
import com.biscphone.commons.extensions.hasPermission
import com.biscphone.commons.extensions.normalizePhoneNumber
import com.biscphone.commons.extensions.queryCursor
import com.biscphone.commons.models.PhoneNumber
import java.util.Locale
import com.biscphone.commons.models.SimpleContact

class SimpleContactsHelper(val context: Context) {
    fun getAvailableContacts(favoritesOnly: Boolean, callback: (ArrayList<SimpleContact>) -> Unit) {
        ensureBackgroundThread {
            val names = getContactNames(favoritesOnly)
            var allContacts = getContactPhoneNumbers(favoritesOnly)
            allContacts.forEach {
                val contactId = it.rawId
                val contact = names.firstOrNull { it.rawId == contactId }
                val name = contact?.name
                if (name != null) {
                    it.name = name
                }

                val photoUri = contact?.photoUri
                if (photoUri != null) {
                    it.photoUri = photoUri
                }
            }

            allContacts = allContacts.filter { it.name.isNotEmpty() }.distinctBy {
                val startIndex = Math.max(0, it.phoneNumbers.first().normalizedNumber.length - 9)
                it.phoneNumbers.first().normalizedNumber.substring(startIndex)
            }.distinctBy { it.rawId }.toMutableList() as ArrayList<SimpleContact>

            // if there are duplicate contacts with the same name, while the first one has phone numbers 1234 and 4567, second one has only 4567,
            // use just the first contact
            val contactsToRemove = ArrayList<SimpleContact>()
            allContacts.groupBy { it.name }.forEach {
                val contacts = it.value.toMutableList() as ArrayList<SimpleContact>
                if (contacts.size > 1) {
                    contacts.sortByDescending { it.phoneNumbers.size }
                    if (contacts.any { it.phoneNumbers.size == 1 } && contacts.any { it.phoneNumbers.size > 1 }) {
                        val multipleNumbersContact = contacts.first()
                        contacts.subList(1, contacts.size).forEach { contact ->
                            if (contact.phoneNumbers.all { multipleNumbersContact.doesContainPhoneNumber(it.normalizedNumber) }) {
                                val contactToRemove = allContacts.firstOrNull { it.rawId == contact.rawId }
                                if (contactToRemove != null) {
                                    contactsToRemove.add(contactToRemove)
                                }
                            }
                        }
                    }
                }
            }

            contactsToRemove.forEach {
                allContacts.remove(it)
            }

            val birthdays = getContactEvents(true)
            var size = birthdays.size()
            for (i in 0 until size) {
                val key = birthdays.keyAt(i)
                allContacts.firstOrNull { it.rawId == key }?.birthdays = birthdays.valueAt(i)
            }

            val anniversaries = getContactEvents(false)
            size = anniversaries.size()
            for (i in 0 until size) {
                val key = anniversaries.keyAt(i)
                allContacts.firstOrNull { it.rawId == key }?.anniversaries = anniversaries.valueAt(i)
            }

            allContacts.sort()
            callback(allContacts)
        }
    }

    private fun getContactNames(favoritesOnly: Boolean): List<SimpleContact> {
        val contacts = ArrayList<SimpleContact>()
        val startNameWithSurname = context.baseConfig.startNameWithSurname
        val uri = Data.CONTENT_URI
        val projection = arrayOf(
            Data.RAW_CONTACT_ID,
            Data.CONTACT_ID,
            StructuredName.PREFIX,
            StructuredName.GIVEN_NAME,
            StructuredName.MIDDLE_NAME,
            StructuredName.FAMILY_NAME,
            StructuredName.SUFFIX,
            StructuredName.PHOTO_THUMBNAIL_URI,
            Organization.COMPANY,
            Organization.TITLE,
            Data.MIMETYPE
        )

        var selection = "(${Data.MIMETYPE} = ? OR ${Data.MIMETYPE} = ?)"

        if (favoritesOnly) {
            selection += " AND ${Data.STARRED} = 1"
        }

        val selectionArgs = arrayOf(
            StructuredName.CONTENT_ITEM_TYPE,
            Organization.CONTENT_ITEM_TYPE
        )

        context.queryCursor(uri, projection, selection, selectionArgs) { cursor ->
            val rawId = cursor.getIntValue(Data.RAW_CONTACT_ID)
            val contactId = cursor.getIntValue(Data.CONTACT_ID)
            val mimetype = cursor.getStringValue(Data.MIMETYPE)
            val photoUri = cursor.getStringValue(StructuredName.PHOTO_THUMBNAIL_URI) ?: ""
            val isPerson = mimetype == StructuredName.CONTENT_ITEM_TYPE
            if (isPerson) {
                val prefix = cursor.getStringValue(StructuredName.PREFIX) ?: ""
                val firstName = cursor.getStringValue(StructuredName.GIVEN_NAME) ?: ""
                val middleName = cursor.getStringValue(StructuredName.MIDDLE_NAME) ?: ""
                val familyName = cursor.getStringValue(StructuredName.FAMILY_NAME) ?: ""
                val suffix = cursor.getStringValue(StructuredName.SUFFIX) ?: ""
                if (firstName.isNotEmpty() || middleName.isNotEmpty() || familyName.isNotEmpty()) {
                    val names = if (startNameWithSurname) {
                        arrayOf(prefix, familyName, middleName, firstName, suffix).filter { it.isNotEmpty() }
                    } else {
                        arrayOf(prefix, firstName, middleName, familyName, suffix).filter { it.isNotEmpty() }
                    }

                    val fullName = TextUtils.join(" ", names)
                    val contact = SimpleContact(rawId, contactId, fullName, photoUri, ArrayList(), ArrayList(), ArrayList())
                    contacts.add(contact)
                }
            }

            val isOrganization = mimetype == Organization.CONTENT_ITEM_TYPE
            if (isOrganization) {
                val company = cursor.getStringValue(Organization.COMPANY) ?: ""
                val jobTitle = cursor.getStringValue(Organization.TITLE) ?: ""
                if (company.isNotEmpty() || jobTitle.isNotEmpty()) {
                    val fullName = "$company $jobTitle".trim()
                    val contact = SimpleContact(rawId, contactId, fullName, photoUri, ArrayList(), ArrayList(), ArrayList())
                    contacts.add(contact)
                }
            }
        }
        return contacts
    }

    private fun getContactPhoneNumbers(favoritesOnly: Boolean): ArrayList<SimpleContact> {
        val contacts = ArrayList<SimpleContact>()
        val uri = Phone.CONTENT_URI
        val projection = arrayOf(
            Data.RAW_CONTACT_ID,
            Data.CONTACT_ID,
            Phone.NORMALIZED_NUMBER,
            Phone.NUMBER,
            Phone.TYPE,
            Phone.LABEL,
            Phone.IS_PRIMARY
        )

        val selection = if (favoritesOnly) "${Data.STARRED} = 1" else null

        context.queryCursor(uri, projection, selection) { cursor ->
            val normalizedNumber = cursor.getStringValue(Phone.NORMALIZED_NUMBER)
                ?: cursor.getStringValue(Phone.NUMBER)?.normalizePhoneNumber() ?: return@queryCursor

            val rawId = cursor.getIntValue(Data.RAW_CONTACT_ID)
            val contactId = cursor.getIntValue(Data.CONTACT_ID)
            val type = cursor.getIntValue(Phone.TYPE)
            val label = cursor.getStringValue(Phone.LABEL) ?: ""
            val isPrimary = cursor.getIntValue(Phone.IS_PRIMARY) != 0

            if (contacts.firstOrNull { it.rawId == rawId } == null) {
                val contact = SimpleContact(rawId, contactId, "", "", ArrayList(), ArrayList(), ArrayList())
                contacts.add(contact)
            }

            val phoneNumber = PhoneNumber(normalizedNumber, type, label, normalizedNumber, isPrimary)
            contacts.firstOrNull { it.rawId == rawId }?.phoneNumbers?.add(phoneNumber)
        }
        return contacts
    }

    private fun getContactEvents(getBirthdays: Boolean): SparseArray<ArrayList<String>> {
        val eventDates = SparseArray<ArrayList<String>>()
        val uri = Data.CONTENT_URI
        val projection = arrayOf(
            Data.RAW_CONTACT_ID,
            Event.START_DATE
        )

        val selection = "${Event.MIMETYPE} = ? AND ${Event.TYPE} = ?"
        val requiredType = if (getBirthdays) Event.TYPE_BIRTHDAY.toString() else Event.TYPE_ANNIVERSARY.toString()
        val selectionArgs = arrayOf(Event.CONTENT_ITEM_TYPE, requiredType)

        context.queryCursor(uri, projection, selection, selectionArgs) { cursor ->
            val id = cursor.getIntValue(Data.RAW_CONTACT_ID)
            val startDate = cursor.getStringValue(Event.START_DATE) ?: return@queryCursor

            if (eventDates[id] == null) {
                eventDates.put(id, ArrayList())
            }

            eventDates[id]!!.add(startDate)
        }

        return eventDates
    }

    fun getNameFromPhoneNumber(number: String): String {
        if (!context.hasPermission(PERMISSION_READ_CONTACTS)) {
            return number
        }

        val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        val projection = arrayOf(
            PhoneLookup.DISPLAY_NAME
        )

        try {
            val cursor = context.contentResolver.query(uri, projection, null, null, null)
            cursor.use {
                if (cursor?.moveToFirst() == true) {
                    return cursor.getStringValue(PhoneLookup.DISPLAY_NAME)
                }
            }
        } catch (ignored: Exception) {
        }

        return number
    }

    fun getPhotoUriFromPhoneNumber(number: String): String {
        if (!context.hasPermission(PERMISSION_READ_CONTACTS)) {
            return ""
        }

        val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        val projection = arrayOf(
            PhoneLookup.PHOTO_URI
        )

        try {
            val cursor = context.contentResolver.query(uri, projection, null, null, null)
            cursor.use {
                if (cursor?.moveToFirst() == true) {
                    return cursor.getStringValue(PhoneLookup.PHOTO_URI) ?: ""
                }
            }
        } catch (ignored: Exception) {
        }

        return ""
    }

    companion object {
        private val letterIconCache = LruCache<String, BitmapDrawable>(192)
        private val glideAvatarOptions = RequestOptions()
            .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
            .centerCrop()
            .circleCrop()

        // Curated muted pastel hues tailored for pitch-black AMOLED matte liquid glass
        private val mattePastelPalette = intArrayOf(
            0xFF67D5A4.toInt(), // Pastel Mint
            0xFF7CC4FA.toInt(), // Pastel Sky
            0xFFC4B0F5.toInt(), // Pastel Lavender
            0xFFFF8A96.toInt(), // Pastel Coral
            0xFFF2C58B.toInt(), // Toasted Biscuit
            0xFFF5A3C7.toInt(), // Pastel Rose
            0xFF7AE0D9.toInt(), // Pastel Aqua
            0xFF9CB2FA.toInt()  // Pastel Periwinkle
        )

        private val unknownCallerNames = setOf(
            "unknown",
            "unknown caller",
            "private number",
            "no caller id",
            "anonymous",
            "-1"
        )

        @Volatile
        private var cachedSemiBoldTypeface: Typeface? = null

        fun clearAvatarCache() {
            letterIconCache.evictAll()
        }
    }

    fun loadContactImage(path: String, imageView: ImageView, placeholderName: String, placeholderImage: Drawable? = null) {
        val placeholder = placeholderImage ?: getCachedContactLetterDrawable(placeholderName)

        if (path.isEmpty()) {
            if (imageView.getTag(R.id.item_contact_image) == Boolean::class.java) {
                try {
                    Glide.with(imageView).clear(imageView)
                } catch (_: Exception) {
                }
                imageView.setTag(R.id.item_contact_image, null)
            }
            imageView.setImageDrawable(placeholder)
            return
        }

        imageView.setTag(R.id.item_contact_image, Boolean::class.java)
        Glide.with(imageView)
            .load(path)
            .placeholder(placeholder)
            .error(placeholder)
            .apply(glideAvatarOptions)
            .into(imageView)
    }

    fun getCachedContactLetterDrawable(name: String): BitmapDrawable {
        val monogram = extractMonogram(name)
        val size = getAvatarRenderSize()
        val fontKey = "${context.baseConfig.fontType}|${context.baseConfig.fontName}"
        val colorIdx = if (monogram != null) getDeterministicColorIndex(name) else -1
        val cacheKey = "${monogram ?: "__person__"}|$colorIdx|$size|$fontKey"
        letterIconCache.get(cacheKey)?.let { return it }

        val bitmap = if (monogram != null) {
            renderMatteGlassMonogramBitmap(monogram, mattePastelPalette[colorIdx], size)
        } else {
            renderNeutralPersonGlyphBitmap(size)
        }
        val drawable = BitmapDrawable(context.resources, bitmap)
        letterIconCache.put(cacheKey, drawable)
        return drawable
    }

    fun getContactLetterIcon(name: String): Bitmap {
        val monogram = extractMonogram(name)
        val size = getAvatarRenderSize()
        return if (monogram != null) {
            renderMatteGlassMonogramBitmap(monogram, mattePastelPalette[getDeterministicColorIndex(name)], size)
        } else {
            renderNeutralPersonGlyphBitmap(size)
        }
    }

    private fun getAvatarRenderSize(): Int {
        val minPx = (56f * context.resources.displayMetrics.density).toInt()
        return maxOf(context.resources.getDimensionPixelSize(R.dimen.normal_icon_size), minPx)
    }

    private fun getDeterministicColorIndex(name: String): Int {
        val hash = name.trim().lowercase(Locale.getDefault()).hashCode()
        val positive = if (hash == Int.MIN_VALUE) 0 else Math.abs(hash)
        return positive % mattePastelPalette.size
    }

    private fun extractMonogram(rawName: String): String? {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.lowercase(Locale.getDefault()) in unknownCallerNames) return null

        val wordInitials = ArrayList<Char>(3)
        val parts = trimmed.split(Regex("\\s+"))
        for (part in parts) {
            val firstLetter = part.firstOrNull { Character.isLetter(it) }
            if (firstLetter != null) {
                wordInitials.add(firstLetter.uppercaseChar())
            }
        }

        return when {
            wordInitials.isEmpty() -> null // Phone number or symbols only -> neutral person glyph
            wordInitials.size == 1 -> wordInitials[0].toString()
            else -> "${wordInitials.first()}${wordInitials.last()}"
        }
    }

    private fun resolveMonogramTypeface(): Typeface {
        val cfg = context.baseConfig
        if (cfg.fontType == FONT_TYPE_BISCPHONE) {
            cachedSemiBoldTypeface?.let { return it }
            val loaded = try {
                ResourcesCompat.getFont(context, R.font.space_grotesk_semibold)
            } catch (_: Exception) {
                null
            } ?: FontHelper.getTypeface(context)
            cachedSemiBoldTypeface = loaded
            return loaded
        }
        return Typeface.create(FontHelper.getTypeface(context), Typeface.BOLD)
    }

    private fun renderMatteGlassMonogramBitmap(monogram: String, pastelColor: Int, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size * 0.5f
        val cy = size * 0.5f
        val strokeWidth = (size * 0.028f).coerceAtLeast(2f)
        val radius = (size * 0.5f) - strokeWidth * 0.5f

        val r = Color.red(pastelColor)
        val g = Color.green(pastelColor)
        val b = Color.blue(pastelColor)

        // 1. Deep matte obsidian base disc
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0F1218.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radius, basePaint)

        // 2. Soft diagonal matte pastel glass wash (~22% -> ~11%)
        val washPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                0f, 0f, size.toFloat(), size.toFloat(),
                Color.argb(56, r, g, b),
                Color.argb(26, r, g, b),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, washPaint)

        // 3. Crisp subtle luminous pastel glass rim
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            shader = LinearGradient(
                0f, 0f, 0f, size.toFloat(),
                Color.argb(98, r, g, b),
                Color.argb(36, r, g, b),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, rimPaint)

        // 4. Smart 1- or 2-letter Space Grotesk monogram
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pastelColor
            textAlign = Paint.Align.CENTER
            typeface = resolveMonogramTypeface()
            textSize = size * if (monogram.length > 1) 0.37f else 0.44f
            letterSpacing = if (monogram.length > 1) 0.04f else 0f
            style = Paint.Style.FILL
        }
        val yPos = cy - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText(monogram, cx, yPos, textPaint)
        return bitmap
    }

    private fun renderNeutralPersonGlyphBitmap(size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size * 0.5f
        val cy = size * 0.5f
        val strokeWidth = (size * 0.028f).coerceAtLeast(2f)
        val radius = (size * 0.5f) - strokeWidth * 0.5f

        // 1. Matte dark frosted neutral circle
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF131720.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radius, basePaint)

        // 2. Subtle frosted top-to-bottom sheen
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                0f, 0f, 0f, size.toFloat(),
                0x1AFFFFFF,
                0x06FFFFFF,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, sheenPaint)

        // 3. Minimal person silhouette clipped cleanly to circle interior
        val clipPath = Path().apply {
            addCircle(cx, cy, radius - strokeWidth, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clipPath)

        val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFAAB4C6.toInt()
            style = Paint.Style.FILL
        }
        // Head
        canvas.drawCircle(cx, size * 0.38f, size * 0.145f, glyphPaint)
        // Smooth rounded shoulders
        val shouldersRect = RectF(
            size * 0.21f,
            size * 0.58f,
            size * 0.79f,
            size * 1.04f
        )
        canvas.drawOval(shouldersRect, glyphPaint)
        canvas.restore()

        // 4. Crisp subtle neutral glass rim
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            shader = LinearGradient(
                0f, 0f, 0f, size.toFloat(),
                0x36FFFFFF,
                0x12FFFFFF,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, rimPaint)
        return bitmap
    }

    fun getColoredGroupIcon(title: String): Drawable {
        val icon = context.resources.getDrawable(R.drawable.ic_group_circle_bg)
        val bgColor = letterBackgroundColors[Math.abs(title.hashCode()) % letterBackgroundColors.size].toInt()
        (icon as LayerDrawable).findDrawableByLayerId(R.id.attendee_circular_background).applyColorFilter(bgColor)
        return icon
    }

    fun getContactLookupKey(contactId: String): String {
        val uri = Data.CONTENT_URI
        val projection = arrayOf(Data.CONTACT_ID, Data.LOOKUP_KEY)
        val selection = "${Data.MIMETYPE} = ? AND ${Data.RAW_CONTACT_ID} = ?"
        val selectionArgs = arrayOf(StructuredName.CONTENT_ITEM_TYPE, contactId)

        val cursor = context.contentResolver.query(uri, projection, selection, selectionArgs, null)
        cursor?.use {
            if (cursor.moveToFirst()) {
                val id = cursor.getIntValue(Data.CONTACT_ID)
                val lookupKey = cursor.getStringValue(Data.LOOKUP_KEY)
                return "$lookupKey/$id"
            }
        }

        return ""
    }

    fun deleteContactRawIDs(ids: ArrayList<Int>, callback: () -> Unit) {
        ensureBackgroundThread {
            val uri = Data.CONTENT_URI
            ids.chunked(30).forEach { chunk ->
                val selection = "${Data.RAW_CONTACT_ID} IN (${getQuestionMarks(chunk.size)})"
                val selectionArgs = chunk.map { it.toString() }.toTypedArray()
                context.contentResolver.delete(uri, selection, selectionArgs)
            }
            callback()
        }
    }

    fun getShortcutImage(path: String, placeholderName: String, callback: (image: Bitmap) -> Unit) {
        ensureBackgroundThread {
            val placeholder = BitmapDrawable(context.resources, getContactLetterIcon(placeholderName))
            try {
                val options = RequestOptions()
                    .format(DecodeFormat.PREFER_ARGB_8888)
                    .diskCacheStrategy(DiskCacheStrategy.NONE)
                    .error(placeholder)
                    .centerCrop()

                val size = context.resources.getDimension(R.dimen.shortcut_size).toInt()
                val bitmap = Glide.with(context).asBitmap()
                    .load(path)
                    .placeholder(placeholder)
                    .apply(options)
                    .apply(RequestOptions.circleCropTransform())
                    .into(size, size)
                    .get()

                callback(bitmap)
            } catch (ignored: Exception) {
                callback(placeholder.bitmap)
            }
        }
    }

    fun exists(number: String, privateCursor: Cursor?, callback: (Boolean) -> Unit) {
        SimpleContactsHelper(context).getAvailableContacts(false) { contacts ->
            val contact = contacts.firstOrNull { it.doesHavePhoneNumber(number) }
            if (contact != null) {
                callback.invoke(true)
            } else {
                val privateContacts = MyContactsContentProvider.getSimpleContacts(context, privateCursor)
                val privateContact = privateContacts.firstOrNull { it.doesHavePhoneNumber(number) }
                callback.invoke(privateContact != null)
            }
        }
    }

    /**
     * Synchronous version of [exists] that checks if a number exists in contacts.
     */
    fun existsSync(number: String, privateCursor: Cursor? = null): ContactLookupResult {
        if (number.isEmpty()) return ContactLookupResult.NotFound

        var contactLookupResult: ContactLookupResult = ContactLookupResult.Undetermined
        if (context.hasPermission(PERMISSION_READ_CONTACTS)) {
            try {
                when (existsInSystemContacts(number)) {
                    true -> return ContactLookupResult.Found
                    false -> contactLookupResult = ContactLookupResult.NotFound
                    null -> {} // no-op
                }
            } catch (_: Exception) {
            }
        }

        val canAccessPrivateContacts = privateCursor != null
        if (canAccessPrivateContacts) {
            val privateContacts = MyContactsContentProvider.getSimpleContacts(context, privateCursor)
            val exists = privateContacts.any { it.doesHavePhoneNumber(number) } // revisit silent failures in lookup
            if (exists) return ContactLookupResult.Found
        }

        return contactLookupResult
    }

    private fun existsInSystemContacts(number: String): Boolean? {
        val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return context.contentResolver
            .query(uri, arrayOf(PhoneLookup._ID), null, null, null)
            ?.use { cursor -> cursor.moveToFirst() }
    }
}

sealed class ContactLookupResult {
    data object Found : ContactLookupResult()
    data object NotFound : ContactLookupResult()
    data object Undetermined : ContactLookupResult()
}
