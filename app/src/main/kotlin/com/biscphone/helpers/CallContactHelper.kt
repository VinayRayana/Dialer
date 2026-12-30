package com.biscphone.helpers

import android.content.Context
import android.net.Uri
import android.os.Build
import android.telecom.Call
import com.biscphone.commons.extensions.formatPhoneNumber
import com.biscphone.commons.helpers.ensureBackgroundThread
import com.biscphone.R
import com.biscphone.extensions.config
import com.biscphone.extensions.isConference
import com.biscphone.models.CallContact

fun getCallContact(context: Context, call: Call?, callback: (CallContact) -> Unit) {
    if (call.isConference()) {
        callback(CallContact(context.getString(R.string.conference), "", "", ""))
        return
    }

    val handle = try {
        call?.details?.handle?.toString()
    } catch (_: NullPointerException) {
        null
    }

    if (handle == null) {
        callback(CallContact("", "", "", ""))
        return
    }

    val uri = Uri.decode(handle)
    if (!uri.startsWith("tel:")) {
        callback(CallContact("", "", "", ""))
        return
    }

    val number = uri.substringAfter("tel:")
    val formattedNumber = if (context.config.formatPhoneNumbers) {
        number.formatPhoneNumber()
    } else {
        number
    }

    // Tier 0 (0ms): Immediate in-memory cache hit for instant caller display
    val cached = ContactLookupCache.getCached(number)
    if (cached != null) {
        callback(
            CallContact(
                name = cached.name.ifEmpty { formattedNumber },
                photoUri = cached.photoUri,
                number = formattedNumber,
                numberLabel = if (cached.hasMultipleNumbers) cached.numberLabel else ""
            )
        )
        return
    }

    // Emit Telecom's own contactDisplayName immediately if available while PhoneLookup fetches avatar/label
    val telecomName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        call?.details?.contactDisplayName?.takeIf { it.isNotBlank() }
    } else {
        null
    } ?: call?.details?.callerDisplayName?.takeIf { it.isNotBlank() }

    if (!telecomName.isNullOrBlank()) {
        callback(CallContact(name = telecomName, photoUri = "", number = formattedNumber, numberLabel = ""))
    }

    // Tier 1 (<10ms): Indexed SQLite PhoneLookup query on background thread
    ensureBackgroundThread {
        val lookedUp = ContactLookupCache.lookupSingleFast(context, number)
        val result = if (lookedUp != null) {
            CallContact(
                name = lookedUp.name.ifEmpty { formattedNumber },
                photoUri = lookedUp.photoUri,
                number = formattedNumber,
                numberLabel = lookedUp.numberLabel
            )
        } else {
            CallContact(
                name = telecomName ?: formattedNumber,
                photoUri = "",
                number = formattedNumber,
                numberLabel = ""
            )
        }
        callback(result)
    }
}
