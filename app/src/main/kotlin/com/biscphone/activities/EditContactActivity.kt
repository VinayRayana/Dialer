package com.biscphone.activities

import android.os.Bundle
import android.provider.ContactsContract.CommonDataKinds
import android.view.LayoutInflater
import com.biscphone.R
import com.biscphone.commons.extensions.applyColorFilter
import com.biscphone.commons.extensions.getProperBackgroundColor
import com.biscphone.commons.extensions.getProperPrimaryColor
import com.biscphone.commons.extensions.getProperTextColor
import com.biscphone.commons.extensions.hideKeyboard
import com.biscphone.commons.extensions.normalizePhoneNumber
import com.biscphone.commons.extensions.toast
import com.biscphone.commons.extensions.updateTextColors
import com.biscphone.commons.extensions.value
import com.biscphone.commons.extensions.viewBinding
import com.biscphone.commons.helpers.ContactsHelper
import com.biscphone.commons.helpers.NavigationIcon
import com.biscphone.commons.helpers.PERMISSION_WRITE_CONTACTS
import com.biscphone.commons.helpers.PHOTO_UNCHANGED
import com.biscphone.commons.helpers.ensureBackgroundThread
import com.biscphone.commons.models.PhoneNumber
import com.biscphone.commons.models.contacts.Contact
import com.biscphone.commons.models.contacts.Email
import com.biscphone.commons.models.contacts.Organization
import com.biscphone.databinding.ActivityEditContactBinding
import com.biscphone.databinding.ItemEditPhoneRowBinding
import com.biscphone.helpers.ContactLookupCache

class EditContactActivity : SimpleActivity() {
    companion object {
        const val EXTRA_CONTACT_RAW_ID = "extra_contact_raw_id"
        const val EXTRA_CONTACT_IS_PRIVATE = "extra_contact_is_private"
        const val EXTRA_PREFILL_PHONE = "extra_prefill_phone"
    }

    private val binding by viewBinding(ActivityEditContactBinding::inflate)
    private var contactRawId = -1
    private var isPrivateContact = false
    private var existingContact: Contact? = null
    private val phoneRows = ArrayList<ItemEditPhoneRowBinding>()
    private var isSaving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        contactRawId = intent.getIntExtra(EXTRA_CONTACT_RAW_ID, -1)
        isPrivateContact = intent.getBooleanExtra(EXTRA_CONTACT_IS_PRIVATE, false)
        val prefillPhone = intent.getStringExtra(EXTRA_PREFILL_PHONE).orEmpty()

        setupEdgeToEdge(padBottomImeAndSystem = listOf(binding.editContactScroll))
        setupMaterialScrollListener(binding.editContactScroll, binding.editContactAppbar)

        binding.editContactToolbar.title = getString(
            if (contactRawId != -1) com.biscphone.commons.R.string.edit_contact
            else com.biscphone.commons.R.string.create_new_contact
        )

        binding.editAddPhoneBtn.setOnClickListener {
            addPhoneRow("")
        }

        binding.editContactSaveBtn.setOnClickListener {
            if (!isSaving) {
                attemptSave()
            }
        }

        if (contactRawId != -1) {
            loadExistingContact()
        } else {
            addPhoneRow(prefillPhone)
        }
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.editContactAppbar, NavigationIcon.Arrow, topBarColor = getProperBackgroundColor())
        updateTextColors(binding.editContactHolder)
        val textColor = getProperTextColor()
        val primaryColor = getProperPrimaryColor()
        binding.editContactSaveBtn.background = com.biscphone.helpers.BiscuitEasterEgg.createSoftPillDrawable(
            primaryColor = primaryColor,
            cornerRadiusPx = 17f * resources.displayMetrics.density
        )
        binding.editContactSaveBtn.setTextColor(primaryColor)
        binding.editAddPhoneBtn.setTextColor(primaryColor)
        phoneRows.forEach { it.editPhoneRemove.applyColorFilter(textColor) }
    }

    private fun loadExistingContact() {
        ensureBackgroundThread {
            val loaded = ContactsHelper(this).getContactWithId(contactRawId, isPrivateContact)
                ?: ContactsHelper(this).getContactWithId(contactRawId, !isPrivateContact)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (loaded == null) {
                    toast(R.string.unknown_error_occurred)
                    finish()
                    return@runOnUiThread
                }
                existingContact = loaded
                binding.editFirstName.setText(loaded.firstName)
                binding.editSurname.setText(loaded.surname)
                binding.editEmail.setText(loaded.emails.firstOrNull()?.value.orEmpty())
                binding.editCompany.setText(loaded.organization.company)
                binding.editNotes.setText(loaded.notes)

                binding.editPhonesContainer.removeAllViews()
                phoneRows.clear()
                if (loaded.phoneNumbers.isEmpty()) {
                    addPhoneRow("")
                } else {
                    loaded.phoneNumbers.forEach { addPhoneRow(it.value) }
                }
                updateTextColors(binding.editContactHolder)
            }
        }
    }

    private fun addPhoneRow(initialValue: String) {
        val row = ItemEditPhoneRowBinding.inflate(LayoutInflater.from(this), binding.editPhonesContainer, false)
        row.editPhoneInput.setText(initialValue)
        row.editPhoneRemove.applyColorFilter(getProperTextColor())
        row.editPhoneRemove.setOnClickListener {
            if (phoneRows.size > 1) {
                binding.editPhonesContainer.removeView(row.root)
                phoneRows.remove(row)
            } else {
                row.editPhoneInput.setText("")
            }
        }
        phoneRows.add(row)
        binding.editPhonesContainer.addView(row.root)
        updateTextColors(row.root)
    }

    private fun attemptSave() {
        val firstName = binding.editFirstName.value.trim()
        val surname = binding.editSurname.value.trim()
        val numbers = phoneRows
            .map { it.editPhoneInput.value.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val emailStr = binding.editEmail.value.trim()
        val companyStr = binding.editCompany.value.trim()
        val notesStr = binding.editNotes.value.trim()

        if (firstName.isEmpty() && surname.isEmpty() && numbers.isEmpty()) {
            toast(R.string.contact_empty_error)
            return
        }

        hideKeyboard()
        handlePermission(PERMISSION_WRITE_CONTACTS) { granted ->
            if (!granted) return@handlePermission
            isSaving = true
            binding.editContactSaveBtn.alpha = 0.5f

            ensureBackgroundThread {
                val helper = ContactsHelper(this)
                val phoneModels = ArrayList<PhoneNumber>(
                    numbers.mapIndexed { idx, num ->
                        PhoneNumber(
                            value = num,
                            type = CommonDataKinds.Phone.TYPE_MOBILE,
                            label = "",
                            normalizedNumber = num.normalizePhoneNumber(),
                            isPrimary = idx == 0
                        )
                    }
                )

                val emailModels = ArrayList<Email>().apply {
                    if (emailStr.isNotEmpty()) {
                        add(Email(emailStr, CommonDataKinds.Email.TYPE_HOME, ""))
                    }
                }

                val success = if (existingContact != null) {
                    val updated = existingContact!!.copy(
                        firstName = firstName,
                        surname = surname,
                        phoneNumbers = phoneModels,
                        emails = emailModels,
                        organization = existingContact!!.organization.copy(company = companyStr),
                        notes = notesStr
                    )
                    helper.updateContact(updated, PHOTO_UNCHANGED)
                } else {
                    val saveableSource = helper.getDeviceContactSources().firstOrNull()?.name.orEmpty()
                    val newContact = Contact(
                        id = 0,
                        firstName = firstName,
                        surname = surname,
                        phoneNumbers = phoneModels,
                        emails = emailModels,
                        source = saveableSource,
                        contactId = 0,
                        organization = Organization(companyStr, ""),
                        notes = notesStr
                    )
                    helper.insertContact(newContact)
                }

                ContactLookupCache.invalidate()

                runOnUiThread {
                    isSaving = false
                    binding.editContactSaveBtn.alpha = 1f
                    if (success) {
                        toast(R.string.contact_saved)
                        finish()
                    } else {
                        toast(R.string.unknown_error_occurred)
                    }
                }
            }
        }
    }
}
