package com.biscphone.fragments

import android.content.Context
import android.util.AttributeSet
import androidx.recyclerview.widget.ItemTouchHelper
import com.biscphone.commons.adapters.MyRecyclerViewAdapter
import com.biscphone.commons.extensions.areSystemAnimationsEnabled
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.beGone
import com.biscphone.commons.extensions.beVisible
import com.biscphone.commons.extensions.beVisibleIf
import com.biscphone.commons.extensions.getColorStateList
import com.biscphone.commons.extensions.getContrastColor
import com.biscphone.commons.extensions.getMyContactsCursor
import com.biscphone.commons.extensions.hasPermission
import com.biscphone.commons.extensions.launchSendSMSIntent
import com.biscphone.commons.extensions.normalizeString
import com.biscphone.commons.extensions.underlineText
import com.biscphone.commons.helpers.ContactsHelper
import com.biscphone.commons.helpers.MyContactsContentProvider
import com.biscphone.commons.helpers.PERMISSION_READ_CONTACTS
import com.biscphone.commons.helpers.SMT_PRIVATE
import com.biscphone.commons.helpers.getProperText
import com.biscphone.commons.models.contacts.Contact
import com.biscphone.R
import com.biscphone.activities.MainActivity
import com.biscphone.activities.SimpleActivity
import com.biscphone.adapters.ContactsAdapter
import com.biscphone.databinding.FragmentContactsBinding
import com.biscphone.databinding.FragmentLettersLayoutBinding
import com.biscphone.extensions.handleGenericContactClick
import com.biscphone.extensions.launchCreateNewContactIntent
import com.biscphone.extensions.setupWithContacts
import com.biscphone.extensions.startCallWithConfirmationCheck
import com.biscphone.extensions.startContactDetailsIntent
import com.biscphone.helpers.SwipeActionCallback
import com.biscphone.interfaces.RefreshItemsListener

class ContactsFragment(context: Context, attributeSet: AttributeSet) : MyViewPagerFragment<MyViewPagerFragment.LettersInnerBinding>(context, attributeSet),
    RefreshItemsListener {
    private lateinit var binding: FragmentLettersLayoutBinding
    private var allContacts = ArrayList<Contact>()

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentLettersLayoutBinding.bind(FragmentContactsBinding.bind(this).contactsFragment)
        innerBinding = LettersInnerBinding(binding)
    }

    override fun setupFragment() {
        val placeholderResId = if (context.hasPermission(PERMISSION_READ_CONTACTS)) {
            R.string.no_contacts_found
        } else {
            R.string.could_not_access_contacts
        }

        binding.fragmentPlaceholder.text = context.getString(placeholderResId)

        val placeholderActionResId = if (context.hasPermission(PERMISSION_READ_CONTACTS)) {
            R.string.create_new_contact
        } else {
            R.string.request_access
        }

        binding.fragmentPlaceholder2.apply {
            text = context.getString(placeholderActionResId)
            underlineText()
            setOnClickListener {
                if (context.hasPermission(PERMISSION_READ_CONTACTS)) {
                    activity?.launchCreateNewContactIntent()
                } else {
                    requestReadContactsPermission()
                }
            }
        }
    }

    override fun setupColors(textColor: Int, primaryColor: Int, properPrimaryColor: Int) {
        binding.apply {
            (fragmentList.adapter as? MyRecyclerViewAdapter)?.updateTextColor(textColor)
            fragmentPlaceholder.setTextColor(textColor)
            fragmentPlaceholder2.setTextColor(properPrimaryColor)

            letterFastscroller.textColor = textColor.getColorStateList()
            letterFastscroller.pressedTextColor = properPrimaryColor
            letterFastscrollerThumb.setupWithFastScroller(letterFastscroller)
            letterFastscrollerThumb.textColor = properPrimaryColor.getContrastColor()
            letterFastscrollerThumb.thumbColor = properPrimaryColor.getColorStateList()
        }
    }

    override fun refreshItems(invalidate: Boolean, callback: (() -> Unit)?) {
        val privateCursor = context?.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true)
        ContactsHelper(context).getContacts(showOnlyContactsWithNumbers = true) { contacts ->
            allContacts = contacts

            if (SMT_PRIVATE !in context.baseConfig.ignoredContactSources) {
                val privateContacts = MyContactsContentProvider.getContacts(context, privateCursor)
                if (privateContacts.isNotEmpty()) {
                    allContacts.addAll(privateContacts)
                    allContacts.sort()
                }
            }
            (activity as MainActivity).cacheContacts()

            activity?.runOnUiThread {
                gotContacts(contacts)
                callback?.invoke()
            }
        }
    }

    private fun gotContacts(contacts: ArrayList<Contact>) {
        setupLetterFastScroller(contacts)
        if (contacts.isEmpty()) {
            binding.apply {
                fragmentPlaceholder.beVisible()
                fragmentPlaceholder2.beVisible()
                fragmentList.beGone()
            }
        } else {
            binding.apply {
                fragmentPlaceholder.beGone()
                fragmentPlaceholder2.beGone()
                fragmentList.beVisible()
            }

            if (binding.fragmentList.adapter == null) {
                val adapter = ContactsAdapter(
                    activity = activity as SimpleActivity,
                    contacts = contacts,
                    recyclerView = binding.fragmentList,
                    refreshItemsListener = this,
                    itemClick = {
                        activity?.handleGenericContactClick(it as Contact)
                    },
                    profileIconClick = {
                        activity?.startContactDetailsIntent(it as Contact)
                    },
                    onSwipeCall = { contact ->
                        contact.getPrimaryNumber()?.let { number ->
                            activity?.startCallWithConfirmationCheck(number, contact.getNameToDisplay())
                        }
                    },
                    onSwipeMessage = { contact ->
                        contact.getPrimaryNumber()?.let { number ->
                            activity?.launchSendSMSIntent(number)
                        }
                    }
                )

                binding.fragmentList.adapter = adapter

                ItemTouchHelper(
                    SwipeActionCallback(
                        context = context,
                        onSwipeRight = { position ->
                            val contact = adapter.contacts.getOrNull(position) ?: return@SwipeActionCallback
                            adapter.onSwipeCall?.invoke(contact)
                        },
                        onSwipeLeft = { position ->
                            val contact = adapter.contacts.getOrNull(position) ?: return@SwipeActionCallback
                            adapter.onSwipeMessage?.invoke(contact)
                        },
                        isItemSwipeable = { position -> adapter.isItemSwipeable(position) }
                    )
                ).attachToRecyclerView(binding.fragmentList)

                if (context.areSystemAnimationsEnabled) {
                    binding.fragmentList.scheduleLayoutAnimation()
                }
            } else {
                (binding.fragmentList.adapter as ContactsAdapter).updateItems(contacts)
            }
        }
    }

    private fun setupLetterFastScroller(contacts: ArrayList<Contact>) {
        binding.letterFastscroller.setupWithContacts(binding.fragmentList, contacts)
    }

    override fun onSearchClosed() {
        binding.fragmentPlaceholder.beVisibleIf(allContacts.isEmpty())
        (binding.fragmentList.adapter as? ContactsAdapter)?.updateItems(allContacts)
        setupLetterFastScroller(allContacts)
    }

    override fun onSearchQueryChanged(text: String) {
        val fixedText = text.trim().replace("\\s+".toRegex(), " ")
        val shouldNormalize = fixedText.normalizeString() == fixedText
        val filtered = allContacts.filter { contact ->
            getProperText(contact.getNameToDisplay(), shouldNormalize).contains(fixedText, true) ||
                getProperText(contact.nickname, shouldNormalize).contains(fixedText, true) ||
                (fixedText.toLongOrNull() != null && contact.doesContainPhoneNumber(fixedText, true)) ||
                contact.emails.any { it.value.contains(fixedText, true) } ||
                contact.addresses.any { getProperText(it.value, shouldNormalize).contains(fixedText, true) } ||
                contact.IMs.any { it.value.contains(fixedText, true) } ||
                getProperText(contact.notes, shouldNormalize).contains(fixedText, true) ||
                getProperText(contact.organization.company, shouldNormalize).contains(fixedText, true) ||
                getProperText(contact.organization.jobPosition, shouldNormalize).contains(fixedText, true) ||
                contact.websites.any { it.contains(fixedText, true) }
        } as ArrayList

        filtered.sortBy {
            val nameToDisplay = it.getNameToDisplay()
            !getProperText(nameToDisplay, shouldNormalize).startsWith(fixedText, true) && !nameToDisplay.contains(fixedText, true)
        }

        binding.fragmentPlaceholder.beVisibleIf(filtered.isEmpty())
        (binding.fragmentList.adapter as? ContactsAdapter)?.updateItems(filtered, fixedText)
        setupLetterFastScroller(filtered)
    }

    private fun requestReadContactsPermission() {
        activity?.handlePermission(PERMISSION_READ_CONTACTS) {
            if (it) {
                binding.fragmentPlaceholder.text = context.getString(R.string.no_contacts_found)
                binding.fragmentPlaceholder2.text = context.getString(R.string.create_new_contact)
                ContactsHelper(context).getContacts(showOnlyContactsWithNumbers = true) { contacts ->
                    activity?.runOnUiThread {
                        gotContacts(contacts)
                    }
                }
            }
        }
    }
}
