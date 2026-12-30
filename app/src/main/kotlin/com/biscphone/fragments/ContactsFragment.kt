package com.biscphone.fragments

import android.content.Context
import android.util.AttributeSet
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.ItemTouchHelper
import com.biscphone.R
import com.biscphone.activities.MainActivity
import com.biscphone.activities.SimpleActivity
import com.biscphone.adapters.ContactsAdapter
import com.biscphone.adapters.FavoritesHeaderAdapter
import com.biscphone.commons.extensions.areSystemAnimationsEnabled
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.getProperTextColor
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
import com.biscphone.databinding.FragmentContactsBinding
import com.biscphone.databinding.FragmentLettersLayoutBinding
import com.biscphone.extensions.handleGenericContactClick
import com.biscphone.extensions.launchCreateNewContactIntent
import com.biscphone.extensions.setupWithContacts
import com.biscphone.extensions.startCallWithConfirmationCheck
import com.biscphone.extensions.startContactDetailsIntent
import com.biscphone.helpers.FastContactsLoader
import com.biscphone.helpers.SwipeActionCallback
import com.biscphone.interfaces.RefreshItemsListener

class ContactsFragment(context: Context, attributeSet: AttributeSet) :
    MyViewPagerFragment<MyViewPagerFragment.LettersInnerBinding>(context, attributeSet),
    RefreshItemsListener {
    private lateinit var binding: FragmentLettersLayoutBinding
    private var allContacts = ArrayList<Contact>()
    private var favoriteContacts = ArrayList<Contact>()
    private var favoritesHeaderAdapter: FavoritesHeaderAdapter? = null
    private var contactsAdapter: ContactsAdapter? = null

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
            contactsAdapter?.updateTextColor(textColor)
            favoritesHeaderAdapter?.updateTextColor(textColor)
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
        if (invalidate) {
            FastContactsLoader.invalidate()
        } else {
            val cached = FastContactsLoader.getCachedIfFresh(context)
            if (cached != null) {
                applyLoadedContacts(cached, callback)
                return
            }
        }

        FastContactsLoader.getContacts(context, forceRefresh = invalidate) { contacts ->
            applyLoadedContacts(contacts, callback)
        }
    }

    private fun applyLoadedContacts(contacts: ArrayList<Contact>, callback: (() -> Unit)?) {
        val hasPerm = context.hasPermission(PERMISSION_READ_CONTACTS)
        binding.fragmentPlaceholder.text = context.getString(
            if (hasPerm) R.string.no_contacts_found else R.string.could_not_access_contacts
        )
        binding.fragmentPlaceholder2.text = context.getString(
            if (hasPerm) R.string.create_new_contact else R.string.request_access
        )
        allContacts = contacts
        favoriteContacts = ArrayList(allContacts.filter { it.starred == 1 })
        (activity as? MainActivity)?.updateCachedContacts(allContacts)
        gotContacts(allContacts)
        callback?.invoke()
    }

    private fun gotContacts(contacts: ArrayList<Contact>) {
        if (contacts.isEmpty()) {
            binding.apply {
                fragmentPlaceholder.beVisible()
                fragmentPlaceholder2.beVisible()
                fragmentList.beGone()
            }
            setupLetterFastScroller(contacts, hasFavoritesHeader = false)
        } else {
            binding.apply {
                fragmentPlaceholder.beGone()
                fragmentPlaceholder2.beGone()
                fragmentList.beVisible()
            }

            if (contactsAdapter == null) {
                val hostActivity = activity as SimpleActivity
                val headerAdapter = FavoritesHeaderAdapter(
                    activity = hostActivity,
                    onFavoriteClick = { contact ->
                        activity?.handleGenericContactClick(contact)
                    },
                    onFavoriteLongClick = { contact ->
                        activity?.startContactDetailsIntent(contact)
                    }
                )
                headerAdapter.updateFavorites(favoriteContacts, isVisible = true)

                val adapter = ContactsAdapter(
                    activity = hostActivity,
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

                favoritesHeaderAdapter = headerAdapter
                contactsAdapter = adapter
                binding.fragmentList.apply {
                    setItemViewCacheSize(24)
                    overScrollMode = android.view.View.OVER_SCROLL_ALWAYS
                    itemAnimator = androidx.recyclerview.widget.DefaultItemAnimator().apply {
                        addDuration = 180L
                        removeDuration = 150L
                        moveDuration = 180L
                        supportsChangeAnimations = false
                    }
                    addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                        override fun onScrollStateChanged(recyclerView: androidx.recyclerview.widget.RecyclerView, newState: Int) {
                            (activity as? MainActivity)?.onListScrollStateChanged(
                                newState != androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE
                            )
                        }
                    })
                    this.adapter = ConcatAdapter(headerAdapter, adapter)
                }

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
                        isItemSwipeable = { position -> adapter.isItemSwipeable(position) },
                        isViewHolderSwipeable = { vh -> vh.bindingAdapter === adapter }
                    )
                ).attachToRecyclerView(binding.fragmentList)
            } else {
                favoritesHeaderAdapter?.updateFavorites(favoriteContacts, isVisible = true)
                contactsAdapter?.updateItems(contacts)
            }

            setupLetterFastScroller(contacts, hasFavoritesHeader = favoritesHeaderAdapter?.isShowing == true)
        }
    }

    private fun setupLetterFastScroller(contacts: ArrayList<Contact>, hasFavoritesHeader: Boolean) {
        binding.letterFastscroller.setupWithContacts(binding.fragmentList, contacts, hasFavoritesHeader)
    }

    override fun onSearchClosed() {
        com.biscphone.helpers.BiscuitEasterEgg.applySearchPlaceholder(
            context = context,
            textView = binding.fragmentPlaceholder,
            query = null,
            defaultText = context.getString(R.string.no_contacts_found),
            defaultColor = context.getProperTextColor()
        )
        binding.fragmentPlaceholder.beVisibleIf(allContacts.isEmpty())
        favoritesHeaderAdapter?.updateFavorites(favoriteContacts, isVisible = true)
        contactsAdapter?.updateItems(allContacts)
        setupLetterFastScroller(allContacts, hasFavoritesHeader = favoritesHeaderAdapter?.isShowing == true)
    }

    override fun onSearchQueryChanged(text: String) {
        val fixedText = text.trim().replace("\\s+".toRegex(), " ")
        if (fixedText.isEmpty()) {
            onSearchClosed()
            return
        }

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

        if (filtered.isEmpty()) {
            com.biscphone.helpers.BiscuitEasterEgg.applySearchPlaceholder(
                context = context,
                textView = binding.fragmentPlaceholder,
                query = fixedText,
                defaultText = context.getString(R.string.no_contacts_found),
                defaultColor = context.getProperTextColor()
            )
        }
        binding.fragmentPlaceholder.beVisibleIf(filtered.isEmpty())
        favoritesHeaderAdapter?.updateFavorites(favoriteContacts, isVisible = false)
        contactsAdapter?.updateItems(filtered, fixedText)
        setupLetterFastScroller(filtered, hasFavoritesHeader = false)
    }

    private fun requestReadContactsPermission() {
        activity?.handlePermission(PERMISSION_READ_CONTACTS) {
            if (it) {
                com.biscphone.helpers.ContactLookupCache.invalidate()
                FastContactsLoader.ensureObserverRegistered(context.applicationContext)
                binding.fragmentPlaceholder.text = context.getString(R.string.no_contacts_found)
                binding.fragmentPlaceholder2.text = context.getString(R.string.create_new_contact)
                FastContactsLoader.getContacts(context, forceRefresh = true) { contacts ->
                    applyLoadedContacts(contacts, null)
                }
                (activity as? MainActivity)?.refreshFragments()
            }
        }
    }
}
