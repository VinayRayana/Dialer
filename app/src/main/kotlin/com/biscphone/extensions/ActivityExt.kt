package com.biscphone.extensions

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import com.biscphone.activities.SimpleActivity
import com.biscphone.commons.extensions.launchActivityIntent
import com.biscphone.commons.extensions.launchViewContactIntent
import com.biscphone.commons.helpers.ON_CLICK_CALL_CONTACT
import com.biscphone.commons.helpers.ON_CLICK_VIEW_CONTACT
import com.biscphone.commons.helpers.SimpleContactsHelper
import com.biscphone.commons.helpers.ensureBackgroundThread
import com.biscphone.commons.models.contacts.Contact

fun SimpleActivity.handleGenericContactClick(contact: Contact) {
    when (config.onContactClick) {
        ON_CLICK_CALL_CONTACT -> startCallWithConfirmationCheck(contact)
        ON_CLICK_VIEW_CONTACT -> startContactDetailsIntent(contact)
    }
}

fun SimpleActivity.launchCreateNewContactIntent() {
    Intent().apply {
        action = Intent.ACTION_INSERT
        data = ContactsContract.Contacts.CONTENT_URI
        launchActivityIntent(this)
    }
}

fun Activity.startContactDetailsIntent(contact: Contact) {
    ensureBackgroundThread {
        val lookupKey =
            SimpleContactsHelper(this).getContactLookupKey(contact.rawId.toString())
        val publicUri =
            Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, lookupKey)
        runOnUiThread {
            launchViewContactIntent(publicUri)
        }
    }
}
