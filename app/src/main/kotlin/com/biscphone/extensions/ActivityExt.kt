package com.biscphone.extensions

import android.app.Activity
import android.content.Intent
import com.biscphone.activities.ContactDetailsActivity
import com.biscphone.activities.EditContactActivity
import com.biscphone.activities.SimpleActivity
import com.biscphone.commons.helpers.ON_CLICK_CALL_CONTACT
import com.biscphone.commons.helpers.ON_CLICK_VIEW_CONTACT
import com.biscphone.commons.helpers.SMT_PRIVATE
import com.biscphone.commons.models.contacts.Contact

fun SimpleActivity.handleGenericContactClick(contact: Contact) {
    when (config.onContactClick) {
        ON_CLICK_CALL_CONTACT -> startCallWithConfirmationCheck(contact)
        ON_CLICK_VIEW_CONTACT -> startContactDetailsIntent(contact)
    }
}

fun SimpleActivity.launchCreateNewContactIntent() {
    Intent(this, EditContactActivity::class.java).apply {
        startActivity(this)
    }
}

fun Activity.startContactDetailsIntent(contact: Contact) {
    Intent(this, ContactDetailsActivity::class.java).apply {
        putExtra(ContactDetailsActivity.EXTRA_CONTACT_RAW_ID, contact.rawId)
        putExtra(ContactDetailsActivity.EXTRA_CONTACT_IS_PRIVATE, contact.source == SMT_PRIVATE)
        putExtra(ContactDetailsActivity.EXTRA_PREVIEW_NAME, contact.getNameToDisplay())
        putExtra(ContactDetailsActivity.EXTRA_PREVIEW_PHOTO, contact.photoUri)
        startActivity(this)
    }
}

fun Activity.startUnsavedContactDetailsIntent(phoneNumber: String, displayName: String = "") {
    Intent(this, ContactDetailsActivity::class.java).apply {
        putExtra(ContactDetailsActivity.EXTRA_UNSAVED_PHONE_NUMBER, phoneNumber)
        putExtra(ContactDetailsActivity.EXTRA_PREVIEW_NAME, displayName.ifBlank { phoneNumber })
        startActivity(this)
    }
}
