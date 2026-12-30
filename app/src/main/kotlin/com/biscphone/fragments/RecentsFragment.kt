package com.biscphone.fragments

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.util.AttributeSet
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.ItemTouchHelper
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.getProperTextColor
import com.biscphone.commons.extensions.beGone
import com.biscphone.commons.extensions.beGoneIf
import com.biscphone.commons.extensions.beVisible
import com.biscphone.commons.extensions.getMyContactsCursor
import com.biscphone.commons.extensions.hasPermission
import com.biscphone.commons.extensions.isVisible
import com.biscphone.commons.extensions.launchSendSMSIntent
import com.biscphone.commons.extensions.underlineText
import com.biscphone.commons.helpers.ContactsHelper
import com.biscphone.commons.helpers.MyContactsContentProvider
import com.biscphone.commons.helpers.PERMISSION_READ_CALL_LOG
import com.biscphone.commons.helpers.SMT_PRIVATE
import com.biscphone.commons.helpers.ensureBackgroundThread
import com.biscphone.commons.models.contacts.Contact
import com.biscphone.R
import com.biscphone.activities.MainActivity
import com.biscphone.activities.SimpleActivity
import com.biscphone.adapters.RecentCallsAdapter
import com.biscphone.databinding.FragmentRecentsBinding
import com.biscphone.extensions.config
import com.biscphone.extensions.runAfterAnimations
import com.biscphone.extensions.startAddContactIntent
import com.biscphone.extensions.startCallWithConfirmationCheck
import com.biscphone.extensions.startContactDetailsIntent
import com.biscphone.extensions.startUnsavedContactDetailsIntent
import com.biscphone.helpers.FastContactsLoader
import com.biscphone.helpers.RecentsHelper
import com.biscphone.helpers.SwipeActionCallback
import com.biscphone.interfaces.RefreshItemsListener
import com.biscphone.models.CallLogItem
import com.biscphone.models.RecentCall
import java.util.concurrent.atomic.AtomicLong

class RecentsFragment(
    context: Context, attributeSet: AttributeSet,
) : MyViewPagerFragment<MyViewPagerFragment.RecentsInnerBinding>(context, attributeSet), RefreshItemsListener {

    private lateinit var binding: FragmentRecentsBinding
    private var allRecentCalls = listOf<CallLogItem>()
    private var recentsAdapter: RecentCallsAdapter? = null

    private var searchQuery: String? = null
    private val searchGeneration = AtomicLong(0L)
    private var recentsHelper = RecentsHelper(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isObserverRegistered = false
    private val debouncedSearchRunnable = Runnable {
        updateSearchResult()
    }
    private val debouncedRefreshRunnable = Runnable {
        refreshCallLog(loadAll = false)
    }
    private val callLogObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            mainHandler.removeCallbacks(debouncedRefreshRunnable)
            mainHandler.postDelayed(debouncedRefreshRunnable, 120L)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        registerCallLogObserver()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        unregisterCallLogObserver()
        mainHandler.removeCallbacks(debouncedRefreshRunnable)
        mainHandler.removeCallbacks(debouncedSearchRunnable)
    }

    private fun registerCallLogObserver() {
        if (!isObserverRegistered && context.hasPermission(PERMISSION_READ_CALL_LOG)) {
            try {
                context.contentResolver.registerContentObserver(
                    CallLog.Calls.CONTENT_URI,
                    true,
                    callLogObserver
                )
                isObserverRegistered = true
            } catch (_: Exception) {
            }
        }
    }

    private fun unregisterCallLogObserver() {
        if (isObserverRegistered) {
            try {
                context.contentResolver.unregisterContentObserver(callLogObserver)
            } catch (_: Exception) {
            }
            isObserverRegistered = false
        }
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentRecentsBinding.bind(this)
        innerBinding = RecentsInnerBinding(binding)
    }

    override fun setupFragment() {
        val placeholderResId = if (context.hasPermission(PERMISSION_READ_CALL_LOG)) {
            R.string.no_previous_calls
        } else {
            R.string.could_not_access_the_call_history
        }

        binding.recentsPlaceholder.text = context.getString(placeholderResId)
        binding.recentsPlaceholder2.apply {
            underlineText()
            setOnClickListener {
                requestCallLogPermission()
            }
        }
    }

    override fun setupColors(textColor: Int, primaryColor: Int, properPrimaryColor: Int) {
        binding.recentsPlaceholder.setTextColor(textColor)
        binding.recentsPlaceholder2.setTextColor(properPrimaryColor)

        recentsAdapter?.apply {
            updateTextColor(textColor)
            initDrawables()
        }
    }

    override fun refreshItems(invalidate: Boolean, callback: (() -> Unit)?) {
        SwipeActionCallback.resetPendingSwipeState()
        for (i in 0 until binding.recentsList.childCount) {
            val child = binding.recentsList.getChildAt(i) ?: continue
            child.animate().cancel()
            child.alpha = 1f
            child.translationX = 0f
        }
        if (invalidate) {
            allRecentCalls = emptyList()
        }

        refreshCallLog(loadAll = false) {
            binding.recentsList.runAfterAnimations {
                refreshCallLog(loadAll = true)
            }
        }
    }

    override fun onSearchClosed() {
        searchQuery = null
        searchGeneration.incrementAndGet()
        mainHandler.removeCallbacks(debouncedSearchRunnable)
        com.biscphone.helpers.BiscuitEasterEgg.applySearchPlaceholder(
            context = context,
            textView = binding.recentsPlaceholder,
            query = null,
            defaultText = context.getString(
                if (context.hasPermission(PERMISSION_READ_CALL_LOG)) R.string.no_previous_calls
                else R.string.could_not_access_the_call_history
            ),
            defaultColor = context.getProperTextColor()
        )
        showOrHidePlaceholder(allRecentCalls.isEmpty())
        recentsAdapter?.updateItems(allRecentCalls)
    }

    override fun onSearchQueryChanged(text: String) {
        searchQuery = text
        mainHandler.removeCallbacks(debouncedSearchRunnable)
        if (text.isBlank()) {
            updateSearchResult()
        } else {
            mainHandler.postDelayed(debouncedSearchRunnable, 55L)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun updateSearchResult() {
        val rawQuery = searchQuery ?: return
        val fixedText = rawQuery.trim().replace("\\s+".toRegex(), " ")
        val generation = searchGeneration.incrementAndGet()
        val snapshot = allRecentCalls

        if (fixedText.isEmpty()) {
            com.biscphone.helpers.BiscuitEasterEgg.applySearchPlaceholder(
                context = context,
                textView = binding.recentsPlaceholder,
                query = null,
                defaultText = context.getString(
                    if (context.hasPermission(PERMISSION_READ_CALL_LOG)) R.string.no_previous_calls
                    else R.string.could_not_access_the_call_history
                ),
                defaultColor = context.getProperTextColor()
            )
            showOrHidePlaceholder(snapshot.isEmpty())
            recentsAdapter?.updateItems(snapshot, "")
            return
        }

        ensureBackgroundThread {
            if (generation != searchGeneration.get()) return@ensureBackgroundThread
            val recentCalls = snapshot
                .filterIsInstance<RecentCall>()
                .filter {
                    it.name.contains(fixedText, true) || it.doesContainPhoneNumber(fixedText)
                }
                .sortedWith(
                    compareByDescending<RecentCall> { it.dayCode }
                        .thenByDescending { it.name.startsWith(fixedText, true) }
                        .thenByDescending { it.startTS }
                )

            prepareCallLog(recentCalls) { grouped ->
                if (generation != searchGeneration.get()) return@prepareCallLog
                activity?.runOnUiThread {
                    if (generation != searchGeneration.get()) return@runOnUiThread
                    if (recentCalls.isEmpty()) {
                        com.biscphone.helpers.BiscuitEasterEgg.applySearchPlaceholder(
                            context = context,
                            textView = binding.recentsPlaceholder,
                            query = fixedText,
                            defaultText = context.getString(R.string.no_previous_calls),
                            defaultColor = context.getProperTextColor()
                        )
                    }
                    showOrHidePlaceholder(recentCalls.isEmpty())
                    recentsAdapter?.updateItems(grouped, fixedText)
                }
            }
        }
    }

    private fun requestCallLogPermission() {
        activity?.handlePermission(PERMISSION_READ_CALL_LOG) {
            if (it) {
                binding.recentsPlaceholder.text = context.getString(R.string.no_previous_calls)
                binding.recentsPlaceholder2.beGone()
                registerCallLogObserver()
                refreshCallLog()
            }
        }
    }

    private fun showOrHidePlaceholder(show: Boolean) {
        if (show && !binding.progressIndicator.isVisible()) {
            binding.recentsPlaceholder.beVisible()
        } else {
            binding.recentsPlaceholder.beGone()
        }
    }

    private fun gotRecents(recents: List<CallLogItem>) {
        binding.progressIndicator.hide()
        if (recents.isEmpty()) {
            binding.apply {
                showOrHidePlaceholder(true)
                recentsPlaceholder2.beGoneIf(context.hasPermission(PERMISSION_READ_CALL_LOG))
                recentsList.beGone()
            }
        } else {
            binding.apply {
                showOrHidePlaceholder(false)
                recentsPlaceholder2.beGone()
                recentsList.beVisible()
            }

            if (binding.recentsList.adapter == null) {
                val adapter = RecentCallsAdapter(
                    activity = activity as SimpleActivity,
                    recyclerView = binding.recentsList,
                    refreshItemsListener = this,
                    showOverflowMenu = true,
                    itemDelete = { deleted ->
                        allRecentCalls = allRecentCalls.filter { it !in deleted }
                    },
                    itemClick = {
                        val recentCall = it as RecentCall
                        openRecentCallDetails(recentCall)
                    },
                    profileIconClick = {
                        val recentCall = it as RecentCall
                        openRecentCallDetails(recentCall)
                    },
                    onSwipeCall = { recentCall ->
                        activity?.startCallWithConfirmationCheck(recentCall.phoneNumber, recentCall.name)
                    },
                    onSwipeMessage = { recentCall ->
                        activity?.launchSendSMSIntent(recentCall.phoneNumber)
                    }
                )

                recentsAdapter = adapter
                binding.recentsList.apply {
                    setItemViewCacheSize(24)
                    overScrollMode = android.view.View.OVER_SCROLL_ALWAYS
                    itemAnimator = DefaultItemAnimator().apply {
                        addDuration = 180L
                        removeDuration = 160L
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
                    this.adapter = adapter
                }
                adapter.updateItems(recents)

                ItemTouchHelper(
                    SwipeActionCallback(
                        context = context,
                        onSwipeRight = { position ->
                            val call = adapter.currentList.getOrNull(position) as? RecentCall ?: return@SwipeActionCallback
                            adapter.onSwipeCall?.invoke(call)
                        },
                        onSwipeLeft = { position ->
                            val call = adapter.currentList.getOrNull(position) as? RecentCall ?: return@SwipeActionCallback
                            adapter.onSwipeMessage?.invoke(call)
                        },
                        isItemSwipeable = { position -> adapter.isItemSwipeable(position) }
                    )
                ).attachToRecyclerView(binding.recentsList)
            } else {
                recentsAdapter?.updateItems(recents)
            }
        }
    }

    private fun refreshCallLog(loadAll: Boolean = false, callback: (() -> Unit)? = null) {
        getRecentCalls(loadAll) {
            allRecentCalls = it
            activity?.runOnUiThread {
                if (searchQuery.isNullOrEmpty()) {
                    gotRecents(it)
                } else {
                    updateSearchResult()
                }
            }

            callback?.invoke()
        }
    }

    private fun getRecentCalls(loadAll: Boolean, callback: (List<CallLogItem>) -> Unit) {
        val queryCount = if (loadAll) Int.MAX_VALUE else RecentsHelper.QUERY_LIMIT
        val existingRecentCalls = allRecentCalls.filterIsInstance<RecentCall>()

        with(recentsHelper) {
            if (context.config.groupSubsequentCalls) {
                getGroupedRecentCalls(existingRecentCalls, queryCount) {
                    prepareCallLog(it, callback)
                }
            } else {
                getRecentCalls(existingRecentCalls, queryCount) {
                    prepareCallLog(it, callback)
                }
            }
        }
    }

    private fun prepareCallLog(calls: List<RecentCall>, callback: (List<CallLogItem>) -> Unit) {
        if (calls.isEmpty()) {
            callback(emptyList())
            return
        }

        // RecentsHelper already resolved contact names, photos, and private-contact filtering via ContactLookupCache
        callback(groupCallsByDate(calls))
    }

    private fun getPrivateContacts(): ArrayList<Contact> {
        val privateCursor = context.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true)
        return MyContactsContentProvider.getContacts(context, privateCursor)
    }

    private fun maybeFilterPrivateCalls(calls: List<RecentCall>, privateContacts: List<Contact>): List<RecentCall> {
        val ignoredSources = context.baseConfig.ignoredContactSources
        return if (SMT_PRIVATE in ignoredSources) {
            val privateNumbers = privateContacts.flatMap { it.phoneNumbers }.map { it.value }
            calls.filterNot { it.phoneNumber in privateNumbers }
        } else {
            calls
        }
    }

    private fun updateNamesIfEmpty(calls: List<RecentCall>, contacts: List<Contact>, privateContacts: List<Contact>): List<RecentCall> {
        if (calls.isEmpty()) return mutableListOf()

        val contactsWithNumbers = contacts.filter { it.phoneNumbers.isNotEmpty() }
        return calls.map { call ->
            if (call.phoneNumber == call.name) {
                val privateContact = privateContacts.firstOrNull { it.doesContainPhoneNumber(call.phoneNumber) }
                val contact = contactsWithNumbers.firstOrNull { it.phoneNumbers.first().normalizedNumber == call.phoneNumber }

                when {
                    privateContact != null -> withUpdatedName(call = call, name = privateContact.getNameToDisplay())
                    contact != null -> withUpdatedName(call = call, name = contact.getNameToDisplay())
                    else -> call
                }
            } else {
                call
            }
        }
    }

    private fun withUpdatedName(call: RecentCall, name: String): RecentCall {
        return call.copy(
            name = name,
            groupedCalls = call.groupedCalls
                ?.map { it.copy(name = name) }
                ?.toMutableList()
                ?.ifEmpty { null }
        )
    }

    private fun groupCallsByDate(recentCalls: List<RecentCall>): MutableList<CallLogItem> {
        val callLog = mutableListOf<CallLogItem>()
        for ((dayCode, callsForDay) in recentCalls.groupBy { it.dayCode }) {
            val firstCall = callsForDay.firstOrNull() ?: continue
            callLog += CallLogItem.Date(timestamp = firstCall.startTS, dayCode = dayCode)
            callLog.addAll(callsForDay)
        }

        return callLog
    }

    private fun openRecentCallDetails(recentCall: RecentCall) {
        val contact = findContactByCall(recentCall)
        if (contact != null) {
            activity?.startContactDetailsIntent(contact)
        } else if (recentCall.phoneNumber.isNotBlank()) {
            activity?.startUnsavedContactDetailsIntent(recentCall.phoneNumber, recentCall.name)
        }
    }

    private fun findContactByCall(recentCall: RecentCall): Contact? {
        val cached = (activity as? MainActivity)?.cachedContacts
        val contacts = if (!cached.isNullOrEmpty()) {
            cached
        } else {
            FastContactsLoader.getCachedIfFresh(context).orEmpty()
        }
        return contacts.find { it.name == recentCall.name && it.doesHavePhoneNumber(recentCall.phoneNumber) }
            ?: contacts.find { it.doesHavePhoneNumber(recentCall.phoneNumber) }
    }
}
