package com.biscphone.activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog.Calls
import android.provider.ContactsContract.CommonDataKinds
import android.view.LayoutInflater
import android.view.animation.OvershootInterpolator
import com.biscphone.R
import com.biscphone.commons.dialogs.ConfirmationDialog
import com.biscphone.commons.extensions.applyColorFilter
import com.biscphone.commons.extensions.beGone
import com.biscphone.commons.extensions.beVisible
import com.biscphone.commons.extensions.beVisibleIf
import com.biscphone.commons.extensions.blockContact
import com.biscphone.commons.extensions.copyToClipboard
import com.biscphone.commons.extensions.formatDateOrTime
import com.biscphone.commons.extensions.formatPhoneNumber
import com.biscphone.commons.extensions.getFormattedDuration
import com.biscphone.commons.extensions.getPhoneNumberTypeText
import com.biscphone.commons.extensions.getContrastColor
import com.biscphone.commons.extensions.getProperBackgroundColor
import com.biscphone.commons.extensions.getProperPrimaryColor
import com.biscphone.commons.extensions.getProperTextColor
import com.biscphone.commons.extensions.isContactBlocked
import com.biscphone.commons.extensions.launchSendSMSIntent
import com.biscphone.commons.extensions.normalizePhoneNumber
import com.biscphone.commons.extensions.toast
import com.biscphone.commons.extensions.unblockContact
import com.biscphone.commons.extensions.updateTextColors
import com.biscphone.commons.extensions.viewBinding
import com.biscphone.commons.helpers.ContactsHelper
import com.biscphone.commons.helpers.NavigationIcon
import com.biscphone.commons.helpers.PERMISSION_WRITE_CONTACTS
import com.biscphone.commons.helpers.SMT_PRIVATE
import com.biscphone.commons.helpers.SimpleContactsHelper
import com.biscphone.commons.helpers.ensureBackgroundThread
import com.biscphone.commons.models.PhoneNumber
import com.biscphone.commons.models.contacts.Contact
import com.biscphone.databinding.ActivityContactDetailsBinding
import com.biscphone.databinding.ItemContactDetailInfoBinding
import com.biscphone.databinding.ItemContactDetailPhoneBinding
import com.biscphone.databinding.ItemContactDetailRecentBinding
import com.biscphone.extensions.config
import com.biscphone.extensions.startAddContactIntent
import com.biscphone.extensions.startCallWithConfirmationCheck
import com.biscphone.helpers.ContactLookupCache
import com.biscphone.helpers.FastContactsLoader
import com.biscphone.helpers.RecentsHelper
import com.biscphone.models.RecentCall

class ContactDetailsActivity : SimpleActivity() {
    companion object {
        const val EXTRA_CONTACT_RAW_ID = "extra_contact_raw_id"
        const val EXTRA_CONTACT_IS_PRIVATE = "extra_contact_is_private"
        const val EXTRA_PREVIEW_NAME = "extra_preview_name"
        const val EXTRA_PREVIEW_PHOTO = "extra_preview_photo"
        const val EXTRA_UNSAVED_PHONE_NUMBER = "extra_unsaved_phone_number"
    }

    private val binding by viewBinding(ActivityContactDetailsBinding::inflate)
    private var contactRawId = -1
    private var isPrivateContact = false
    private var unsavedPhoneNumber = ""
    private var currentContact: Contact? = null
    private var isBlocked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        contactRawId = intent.getIntExtra(EXTRA_CONTACT_RAW_ID, -1)
        isPrivateContact = intent.getBooleanExtra(EXTRA_CONTACT_IS_PRIVATE, false)
        unsavedPhoneNumber = intent.getStringExtra(EXTRA_UNSAVED_PHONE_NUMBER).orEmpty()

        if (contactRawId == -1 && unsavedPhoneNumber.isBlank()) {
            finish()
            return
        }

        setupEdgeToEdge(padBottomSystem = listOf(binding.contactDetailsScroll))
        setupMaterialScrollListener(binding.contactDetailsScroll, binding.contactDetailsAppbar)
        setupToolbarMenu()
        setupQuickActionClicks()

        // Instant preview so screen never flickers blank while full contact loads
        val previewName = intent.getStringExtra(EXTRA_PREVIEW_NAME).orEmpty()
        val previewPhoto = intent.getStringExtra(EXTRA_PREVIEW_PHOTO).orEmpty()
        if (previewName.isNotEmpty()) {
            binding.contactHeroName.text = previewName
            loadHeroAvatar(previewPhoto, previewName)
        }
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.contactDetailsAppbar, NavigationIcon.Arrow, topBarColor = getProperBackgroundColor())
        updateTextColors(binding.contactDetailsHolder)
        styleQuickActionIcons()
        loadFullContact()
    }

    private fun styleQuickActionIcons() {
        val textColor = getProperTextColor()
        val primaryColor = getProperPrimaryColor()
        binding.actionCallIcon.background = com.biscphone.helpers.BiscuitEasterEgg.createAccentGradientDrawable(
            primaryColor = primaryColor,
            isOval = true
        )
        binding.actionCallIcon.applyColorFilter(primaryColor.getContrastColor())
        binding.actionMessageIcon.applyColorFilter(textColor)
        binding.actionCopyIcon.applyColorFilter(textColor)
        binding.actionEditIcon.applyColorFilter(textColor)
    }

    private fun setupToolbarMenu() {
        binding.contactDetailsToolbar.setOnMenuItemClickListener { item ->
            val contact = currentContact ?: return@setOnMenuItemClickListener false
            when (item.itemId) {
                R.id.contact_favorite -> {
                    toggleFavorite(contact)
                    true
                }

                R.id.contact_edit -> {
                    openEditContact(contact)
                    true
                }

                R.id.contact_share -> {
                    shareContact(contact)
                    true
                }

                R.id.contact_block -> {
                    toggleBlockContact(contact)
                    true
                }

                R.id.contact_delete -> {
                    confirmDeleteContact(contact)
                    true
                }

                else -> false
            }
        }
    }

    private fun setupQuickActionClicks() {
        binding.actionCallHolder.setOnClickListener {
            animateTap(binding.actionCallIcon)
            val contact = currentContact ?: return@setOnClickListener
            val number = contact.getPrimaryNumber() ?: return@setOnClickListener
            startCallWithConfirmationCheck(number, contact.getNameToDisplay())
        }

        binding.actionMessageHolder.setOnClickListener {
            animateTap(binding.actionMessageIcon)
            val number = currentContact?.getPrimaryNumber() ?: return@setOnClickListener
            launchSendSMSIntent(number)
        }

        binding.actionCopyHolder.setOnClickListener {
            animateTap(binding.actionCopyIcon)
            val number = currentContact?.getPrimaryNumber() ?: return@setOnClickListener
            copyToClipboard(number)
        }

        binding.actionEditHolder.setOnClickListener {
            animateTap(binding.actionEditIcon)
            val contact = currentContact ?: return@setOnClickListener
            openEditContact(contact)
        }
    }

    private fun animateTap(view: android.view.View) {
        view.animate().cancel()
        view.animate()
            .scaleX(0.88f)
            .scaleY(0.88f)
            .setDuration(65L)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(140L)
                    .setInterpolator(OvershootInterpolator(1.8f))
                    .start()
            }
            .start()
    }

    private fun loadFullContact() {
        if (contactRawId == -1 && unsavedPhoneNumber.isNotBlank()) {
            // Check if the user just saved this number as a contact and returned
            FastContactsLoader.getContacts(this) { contacts ->
                val matched = contacts.firstOrNull { it.doesHavePhoneNumber(unsavedPhoneNumber) }
                if (matched != null) {
                    contactRawId = matched.rawId
                    isPrivateContact = matched.source == SMT_PRIVATE
                    loadSavedContactById()
                } else {
                    val formatted = if (config.formatPhoneNumbers) unsavedPhoneNumber.formatPhoneNumber() else unsavedPhoneNumber
                    val previewName = intent.getStringExtra(EXTRA_PREVIEW_NAME).orEmpty().ifBlank { formatted }
                    val synthetic = Contact(
                        id = -1,
                        firstName = previewName,
                        phoneNumbers = arrayListOf(
                            PhoneNumber(
                                value = unsavedPhoneNumber,
                                type = CommonDataKinds.Phone.TYPE_MOBILE,
                                label = "",
                                normalizedNumber = unsavedPhoneNumber.normalizePhoneNumber(),
                                isPrimary = true
                            )
                        ),
                        contactId = -1
                    )
                    currentContact = synthetic
                    bindContact(synthetic)
                    loadRecentActivity(synthetic)
                }
            }
            return
        }
        loadSavedContactById()
    }

    private fun loadSavedContactById() {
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
                currentContact = loaded
                bindContact(loaded)
                loadRecentActivity(loaded)
            }
        }
    }

    private fun bindContact(contact: Contact) {
        val displayName = contact.getNameToDisplay().ifEmpty { getString(R.string.unknown) }
        binding.contactHeroName.text = displayName
        loadHeroAvatar(contact.photoUri, displayName)

        // Subtitle: Organization / Job Position / Nickname
        val orgParts = listOf(contact.organization.jobPosition, contact.organization.company)
            .filter { it.isNotBlank() }
        val subtitle = when {
            orgParts.isNotEmpty() -> orgParts.joinToString(" • ")
            contact.nickname.isNotBlank() -> contact.nickname
            else -> ""
        }
        binding.contactHeroSubtitle.beVisibleIf(subtitle.isNotEmpty())
        binding.contactHeroSubtitle.text = subtitle

        // Favorite star icon & saved-only menu actions in toolbar
        val isUnsaved = contact.rawId == -1
        binding.contactDetailsToolbar.menu.apply {
            findItem(R.id.contact_favorite)?.isVisible = !isUnsaved
            findItem(R.id.contact_delete)?.isVisible = !isUnsaved
            findItem(R.id.contact_edit)?.title = getString(
                if (isUnsaved) com.biscphone.commons.R.string.create_new_contact
                else com.biscphone.commons.R.string.edit
            )
        }
        if (!isUnsaved) {
            updateFavoriteIcon(contact.starred == 1)
        }

        // Block state in menu
        isContactBlocked(contact) { blocked ->
            isBlocked = blocked
            runOnUiThread {
                binding.contactDetailsToolbar.menu.findItem(R.id.contact_block)?.title =
                    getString(if (blocked) R.string.unblock_contact else R.string.block_contact)
            }
        }

        // Quick action availability
        val hasPhone = contact.phoneNumbers.isNotEmpty()
        binding.actionCallHolder.alpha = if (hasPhone) 1f else 0.4f
        binding.actionMessageHolder.alpha = if (hasPhone) 1f else 0.4f
        binding.actionCopyHolder.alpha = if (hasPhone) 1f else 0.4f

        // Phone Numbers list
        bindPhoneNumbers(contact)

        // Extra details (emails, company, addresses, websites, notes)
        bindExtraDetails(contact)

        // Source footer
        if (contact.rawId == -1) {
            binding.contactSourceFooter.beGone()
        } else {
            val sourceText = when {
                contact.source == SMT_PRIVATE -> getString(R.string.device_storage)
                contact.source.isNotBlank() -> contact.source
                else -> getString(R.string.device_storage)
            }
            binding.contactSourceFooter.beVisible()
            binding.contactSourceFooter.text = sourceText
        }

        updateTextColors(binding.contactDetailsHolder)
        styleQuickActionIcons()
    }

    private fun loadHeroAvatar(photoUri: String, name: String) {
        if (!isDestroyed && !isFinishing) {
            binding.contactHeroAvatar.setPadding(0, 0, 0, 0)
            binding.contactHeroAvatar.background = null
            SimpleContactsHelper(this).loadContactImage(photoUri, binding.contactHeroAvatar, name)
        }
    }

    private fun bindPhoneNumbers(contact: Contact) {
        val container = binding.phonesContainer
        container.removeAllViews()

        if (contact.phoneNumbers.isEmpty()) {
            binding.phonesSection.beGone()
            return
        }

        binding.phonesSection.beVisible()
        val inflater = LayoutInflater.from(this)
        val textColor = getProperTextColor()
        val formatNumbers = config.formatPhoneNumbers

        contact.phoneNumbers.forEach { phone ->
            val row = ItemContactDetailPhoneBinding.inflate(inflater, container, false)
            val displayNumber = if (formatNumbers) phone.value.formatPhoneNumber() else phone.value
            val typeLabel = getPhoneNumberTypeText(phone.type, phone.label)
            val customSim = config.getCustomSIM(phone.value)
            val fullLabel = buildString {
                append(typeLabel)
                if (phone.isPrimary) append(" • Primary")
                if (customSim != null) append(" • Custom SIM")
            }

            row.phoneRowNumber.text = displayNumber
            row.phoneRowType.text = fullLabel
            row.phoneRowIcon.applyColorFilter(textColor)
            row.phoneRowSms.applyColorFilter(textColor)

            row.root.setOnClickListener {
                startCallWithConfirmationCheck(phone.value, contact.getNameToDisplay())
            }
            row.root.setOnLongClickListener {
                copyToClipboard(phone.value)
                true
            }
            row.phoneRowSms.setOnClickListener {
                launchSendSMSIntent(phone.value)
            }

            container.addView(row.root)
        }
    }

    private fun bindExtraDetails(contact: Contact) {
        val container = binding.detailsContainer
        container.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val textColor = getProperTextColor()
        var addedCount = 0

        fun addInfoRow(iconRes: Int, value: String, label: String, onClick: (() -> Unit)? = null) {
            val row = ItemContactDetailInfoBinding.inflate(inflater, container, false)
            row.infoRowIcon.setImageResource(iconRes)
            row.infoRowIcon.applyColorFilter(textColor)
            row.infoRowValue.text = value
            row.infoRowLabel.text = label
            row.root.setOnClickListener {
                onClick?.invoke() ?: copyToClipboard(value)
            }
            row.root.setOnLongClickListener {
                copyToClipboard(value)
                true
            }
            container.addView(row.root)
            addedCount++
        }

        contact.emails.forEach { email ->
            if (email.value.isNotBlank()) {
                addInfoRow(R.drawable.ic_mail_vector, email.value, getString(com.biscphone.commons.R.string.email)) {
                    try {
                        startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", email.value.trim(), null)))
                    } catch (_: Exception) {
                        copyToClipboard(email.value)
                    }
                }
            }
        }

        if (contact.organization.company.isNotBlank() || contact.organization.jobPosition.isNotBlank()) {
            val orgValue = listOf(contact.organization.company, contact.organization.jobPosition)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
            addInfoRow(R.drawable.ic_building_vector, orgValue, getString(R.string.company))
        }

        contact.addresses.forEach { address ->
            if (address.value.isNotBlank()) {
                addInfoRow(R.drawable.ic_info_vector, address.value, address.label.ifBlank { "Address" }) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(address.value)}")))
                    } catch (_: Exception) {
                        copyToClipboard(address.value)
                    }
                }
            }
        }

        contact.websites.forEach { site ->
            if (site.isNotBlank()) {
                addInfoRow(R.drawable.ic_info_vector, site, "Website") {
                    try {
                        val trimmed = site.trim()
                        val url = if (
                            trimmed.startsWith("http://", ignoreCase = true) ||
                            trimmed.startsWith("https://", ignoreCase = true)
                        ) {
                            trimmed
                        } else {
                            "https://$trimmed"
                        }
                        val parsed = Uri.parse(url)
                        val scheme = parsed.scheme?.lowercase()
                        if ((scheme == "http" || scheme == "https") && !parsed.host.isNullOrBlank()) {
                            startActivity(Intent(Intent.ACTION_VIEW, parsed))
                        } else {
                            copyToClipboard(site)
                        }
                    } catch (_: Exception) {
                        copyToClipboard(site)
                    }
                }
            }
        }

        if (contact.notes.isNotBlank()) {
            addInfoRow(R.drawable.ic_notes_vector, contact.notes, getString(com.biscphone.commons.R.string.notes))
        }

        binding.detailsSection.beVisibleIf(addedCount > 0)
    }

    private fun loadRecentActivity(contact: Contact) {
        if (contact.phoneNumbers.isEmpty()) {
            binding.recentsSection.beGone()
            return
        }

        RecentsHelper(this).getRecentCalls(queryLimit = 100) { allCalls ->
            val matching = allCalls.filter { call ->
                contact.doesHavePhoneNumber(call.phoneNumber)
            }.take(5)

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                bindRecentCalls(matching)
            }
        }
    }

    private fun bindRecentCalls(calls: List<RecentCall>) {
        val container = binding.recentsContainer
        container.removeAllViews()
        if (calls.isEmpty()) {
            binding.recentsSection.beGone()
            return
        }

        binding.recentsSection.beVisible()
        val inflater = LayoutInflater.from(this)
        val outgoingColor = getProperPrimaryColor()
        val incomingColor = getColor(R.color.color_incoming_call)
        val missedColor = getColor(R.color.color_missed_call)

        calls.forEach { call ->
            val row = ItemContactDetailRecentBinding.inflate(inflater, container, false)
            when (call.type) {
                Calls.OUTGOING_TYPE -> {
                    row.recentRowTypeIcon.setImageResource(R.drawable.ic_call_made_vector)
                    row.recentRowTypeIcon.applyColorFilter(outgoingColor)
                }

                Calls.INCOMING_TYPE -> {
                    row.recentRowTypeIcon.setImageResource(R.drawable.ic_call_received_vector)
                    row.recentRowTypeIcon.applyColorFilter(incomingColor)
                }

                else -> {
                    row.recentRowTypeIcon.setImageResource(R.drawable.ic_call_missed_vector)
                    row.recentRowTypeIcon.applyColorFilter(missedColor)
                }
            }

            row.recentRowDate.text = call.startTS.formatDateOrTime(this, hideTimeOnOtherDays = false, showCurrentYear = false)
            row.recentRowDuration.text = if (call.duration > 0) {
                call.duration.getFormattedDuration()
            } else if (call.type == Calls.MISSED_TYPE || call.type == Calls.REJECTED_TYPE) {
                "Missed"
            } else {
                ""
            }
            container.addView(row.root)
        }
        updateTextColors(container)
    }

    private fun updateFavoriteIcon(isFavorite: Boolean) {
        val item = binding.contactDetailsToolbar.menu.findItem(R.id.contact_favorite) ?: return
        item.setIcon(if (isFavorite) R.drawable.ic_star_vector else R.drawable.ic_star_outline_vector)
        item.icon?.mutate()?.setTint(if (isFavorite) getProperPrimaryColor() else getProperTextColor())
    }

    private fun toggleFavorite(contact: Contact) {
        handlePermission(PERMISSION_WRITE_CONTACTS) { granted ->
            if (!granted) return@handlePermission
            val newStarred = if (contact.starred == 1) 0 else 1
            contact.starred = newStarred
            updateFavoriteIcon(newStarred == 1)

            ensureBackgroundThread {
                val helper = ContactsHelper(this)
                if (newStarred == 1) {
                    helper.addFavorites(arrayListOf(contact))
                } else {
                    helper.removeFavorites(arrayListOf(contact))
                }
                ContactLookupCache.invalidate()
            }
        }
    }

    private fun openEditContact(contact: Contact) {
        if (contact.rawId == -1 && unsavedPhoneNumber.isNotBlank()) {
            startAddContactIntent(unsavedPhoneNumber)
            return
        }
        Intent(this, EditContactActivity::class.java).apply {
            putExtra(EditContactActivity.EXTRA_CONTACT_RAW_ID, contact.rawId)
            putExtra(EditContactActivity.EXTRA_CONTACT_IS_PRIVATE, contact.source == SMT_PRIVATE)
            startActivity(this)
        }
    }

    private fun shareContact(contact: Contact) {
        val text = buildString {
            append(contact.getNameToDisplay())
            contact.phoneNumbers.forEach {
                append("\n").append(it.value)
            }
            contact.emails.forEach {
                append("\n").append(it.value)
            }
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(shareIntent, getString(com.biscphone.commons.R.string.share)))
    }

    private fun toggleBlockContact(contact: Contact) {
        if (isBlocked) {
            val ok = unblockContact(contact)
            toast(if (ok) R.string.unblock_contact_success else R.string.unblock_contact_fail)
            if (ok) {
                isBlocked = false
                binding.contactDetailsToolbar.menu.findItem(R.id.contact_block)?.title = getString(R.string.block_contact)
            }
        } else {
            val question = String.format(getString(R.string.block_confirmation), contact.getNameToDisplay())
            ConfirmationDialog(this, question) {
                val ok = blockContact(contact)
                toast(if (ok) R.string.block_contact_success else R.string.block_contact_fail)
                if (ok) {
                    isBlocked = true
                    binding.contactDetailsToolbar.menu.findItem(R.id.contact_block)?.title = getString(R.string.unblock_contact)
                }
            }
        }
    }

    private fun confirmDeleteContact(contact: Contact) {
        val question = String.format(getString(R.string.deletion_confirmation), "\"${contact.getNameToDisplay()}\"")
        ConfirmationDialog(this, question) {
            handlePermission(PERMISSION_WRITE_CONTACTS) { granted ->
                if (!granted) return@handlePermission
                ContactsHelper(this).deleteContact(contact, deleteClones = false) { success ->
                    ContactLookupCache.invalidate()
                    runOnUiThread {
                        if (success) {
                            finish()
                        } else {
                            toast(R.string.unknown_error_occurred)
                        }
                    }
                }
            }
        }
    }
}
