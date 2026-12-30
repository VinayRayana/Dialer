package com.biscphone.fragments

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.util.AttributeSet
import android.widget.TextView
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.ItemTouchHelper
import com.google.android.material.tabs.TabLayout
import com.biscphone.commons.extensions.adjustAlpha
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.getProperPrimaryColor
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
    private var missedRecentCalls = listOf<CallLogItem>()
    private var hasLoadedFullHistory = false
    private var recentsAdapter: RecentCallsAdapter? = null

    private var searchQuery: String? = null
    private var showMissedOnly: Boolean = false
    private var filterTabsInitialized: Boolean = false
    private val searchGeneration = AtomicLong(0L)
    private val refreshGeneration = AtomicLong(0L)
    private var recentsHelper = RecentsHelper(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isObserverRegistered = false
    private val debouncedSearchRunnable = Runnable {
        updateSearchResult()
    }
    private val debouncedRefreshRunnable = Runnable {
        refreshCallLog(loadAll = false, refreshTopOnly = allRecentCalls.isNotEmpty())
    }
    private val callLogObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            mainHandler.removeCallbacks(debouncedRefreshRunnable)
            mainHandler.postDelayed(debouncedRefreshRunnable, 60L)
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
        val hasPerm = context.hasPermission(PERMISSION_READ_CALL_LOG)
        val placeholderResId = if (hasPerm) {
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
        setupFilterToggle()
        binding.recentsFilterTabs.beGoneIf(!hasPerm)
    }

    private fun setupFilterToggle() {
        if (filterTabsInitialized) return
        filterTabsInitialized = true

        val labels = listOf(
            context.getString(R.string.filter_all_calls),
            context.getString(R.string.filter_missed_calls)
        )
        binding.recentsFilterTabs.removeAllTabs()
        labels.forEach { label ->
            val tab = binding.recentsFilterTabs.newTab().setCustomView(R.layout.item_mini_filter_tab)
            tab.customView?.findViewById<TextView>(R.id.mini_filter_tab_label)?.text = label
            binding.recentsFilterTabs.addTab(tab)
        }

        binding.recentsFilterTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                val wantMissed = (tab?.position ?: 0) == 1
                styleFilterTabs(animate = true)
                if (showMissedOnly != wantMissed) {
                    showMissedOnly = wantMissed
                    applyCurrentFilter()
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab?) {}

            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        styleFilterTabs(animate = false)
    }

    private fun styleFilterTabs(animate: Boolean) {
        val primary = context.getProperPrimaryColor()
        val textColor = context.getProperTextColor()
        binding.recentsFilterTabs.setSelectedTabIndicatorColor(primary.adjustAlpha(0.18f))
        val selectedPos = binding.recentsFilterTabs.selectedTabPosition.coerceAtLeast(0)

        for (i in 0 until binding.recentsFilterTabs.tabCount) {
            val label = binding.recentsFilterTabs.getTabAt(i)?.customView
                ?.findViewById<TextView>(R.id.mini_filter_tab_label) ?: continue
            val isActive = i == selectedPos
            label.setTextColor(if (isActive) primary else textColor)
            val targetAlpha = if (isActive) 1f else 0.56f
            if (animate) {
                label.animate().cancel()
                label.animate().alpha(targetAlpha).setDuration(160L).start()
            } else {
                label.alpha = targetAlpha
            }
        }
    }

    private fun getEmptyPlaceholderText(): String {
        return when {
            !context.hasPermission(PERMISSION_READ_CALL_LOG) -> context.getString(R.string.could_not_access_the_call_history)
            showMissedOnly -> context.getString(R.string.no_missed_calls)
            else -> context.getString(R.string.no_previous_calls)
        }
    }

    private fun filterItemsForDisplay(sourceItems: List<CallLogItem>): List<CallLogItem> {
        if (!showMissedOnly) return sourceItems
        // Fast O(1) path when filtering the pre-built main call log
        if (sourceItems === allRecentCalls) return missedRecentCalls
        val missedCalls = filterCallsByMode(sourceItems)
        return if (missedCalls.isEmpty()) emptyList() else groupCallsByDate(missedCalls)
    }

    private fun buildMissedItems(sourceItems: List<CallLogItem>): List<CallLogItem> {
        val calls = sourceItems.filterIsInstance<RecentCall>()
        val missedCalls = calls.mapNotNull { call ->
            val grouped = call.groupedCalls
            if (grouped != null) {
                val missedInGroup = grouped.filter { it.type == CallLog.Calls.MISSED_TYPE }
                when {
                    missedInGroup.isEmpty() -> null
                    missedInGroup.size == 1 -> missedInGroup.first().copy(groupedCalls = null)
                    else -> missedInGroup.first().copy(groupedCalls = missedInGroup.toMutableList())
                }
            } else if (call.type == CallLog.Calls.MISSED_TYPE) {
                call
            } else {
                null
            }
        }
        return if (missedCalls.isEmpty()) emptyList() else groupCallsByDate(missedCalls)
    }

    private fun filterCallsByMode(sourceItems: List<CallLogItem>): List<RecentCall> {
        if (showMissedOnly && sourceItems === allRecentCalls) {
            return missedRecentCalls.filterIsInstance<RecentCall>()
        }
        val calls = sourceItems.filterIsInstance<RecentCall>()
        if (!showMissedOnly) return calls
        return calls.mapNotNull { call ->
            val grouped = call.groupedCalls
            if (grouped != null) {
                val missedInGroup = grouped.filter { it.type == CallLog.Calls.MISSED_TYPE }
                when {
                    missedInGroup.isEmpty() -> null
                    missedInGroup.size == 1 -> missedInGroup.first().copy(groupedCalls = null)
                    else -> missedInGroup.first().copy(groupedCalls = missedInGroup.toMutableList())
                }
            } else if (call.type == CallLog.Calls.MISSED_TYPE) {
                call
            } else {
                null
            }
        }
    }

    private fun applyCurrentFilter() {
        if (!searchQuery.isNullOrBlank()) {
            updateSearchResult()
        } else {
            val filtered = if (showMissedOnly) missedRecentCalls else allRecentCalls
            com.biscphone.helpers.BiscuitEasterEgg.applySearchPlaceholder(
                context = context,
                textView = binding.recentsPlaceholder,
                query = null,
                defaultText = getEmptyPlaceholderText(),
                defaultColor = context.getProperTextColor()
            )
            gotRecents(filtered, resetScrollToTop = true)
        }
    }

    override fun setupColors(textColor: Int, primaryColor: Int, properPrimaryColor: Int) {
        binding.recentsPlaceholder.setTextColor(textColor)
        binding.recentsPlaceholder2.setTextColor(properPrimaryColor)
        styleFilterTabs(animate = false)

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
        mainHandler.removeCallbacks(debouncedRefreshRunnable)

        if (invalidate) {
            allRecentCalls = emptyList()
            missedRecentCalls = emptyList()
            hasLoadedFullHistory = false
        }

        val isTopDelta = !invalidate && allRecentCalls.isNotEmpty()
        refreshCallLog(loadAll = false, refreshTopOnly = isTopDelta) {
            if (!hasLoadedFullHistory) {
                binding.recentsList.runAfterAnimations {
                    if (!hasLoadedFullHistory) {
                        refreshCallLog(loadAll = true, refreshTopOnly = false) {
                            hasLoadedFullHistory = true
                            callback?.invoke()
                        }
                    } else {
                        callback?.invoke()
                    }
                }
            } else {
                callback?.invoke()
            }
        }
    }

    override fun onSearchClosed() {
        searchQuery = null
        searchGeneration.incrementAndGet()
        mainHandler.removeCallbacks(debouncedSearchRunnable)
        val filtered = filterItemsForDisplay(allRecentCalls)
        com.biscphone.helpers.BiscuitEasterEgg.applySearchPlaceholder(
            context = context,
            textView = binding.recentsPlaceholder,
            query = null,
            defaultText = getEmptyPlaceholderText(),
            defaultColor = context.getProperTextColor()
        )
        showOrHidePlaceholder(filtered.isEmpty())
        binding.recentsList.beGoneIf(filtered.isEmpty())
        recentsAdapter?.updateItems(filtered)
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
            val filtered = filterItemsForDisplay(snapshot)
            com.biscphone.helpers.BiscuitEasterEgg.applySearchPlaceholder(
                context = context,
                textView = binding.recentsPlaceholder,
                query = null,
                defaultText = getEmptyPlaceholderText(),
                defaultColor = context.getProperTextColor()
            )
            showOrHidePlaceholder(filtered.isEmpty())
            binding.recentsList.beGoneIf(filtered.isEmpty())
            recentsAdapter?.updateItems(filtered, "")
            return
        }

        ensureBackgroundThread {
            if (generation != searchGeneration.get()) return@ensureBackgroundThread
            val recentCalls = filterCallsByMode(snapshot)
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
                            defaultText = getEmptyPlaceholderText(),
                            defaultColor = context.getProperTextColor()
                        )
                    }
                    showOrHidePlaceholder(recentCalls.isEmpty())
                    binding.recentsList.beGoneIf(recentCalls.isEmpty())
                    recentsAdapter?.updateItems(grouped, fixedText)
                }
            }
        }
    }

    private fun requestCallLogPermission() {
        activity?.handlePermission(PERMISSION_READ_CALL_LOG) {
            if (it) {
                binding.recentsFilterTabs.beVisible()
                binding.recentsPlaceholder.text = getEmptyPlaceholderText()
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

    private fun gotRecents(recents: List<CallLogItem>, resetScrollToTop: Boolean = false) {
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
                        missedRecentCalls = buildMissedItems(allRecentCalls)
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
                recentsAdapter?.updateItems(recents, resetScrollToTop = resetScrollToTop)
            }
        }
    }

    private fun refreshCallLog(
        loadAll: Boolean = false,
        refreshTopOnly: Boolean = false,
        callback: (() -> Unit)? = null
    ) {
        val gen = refreshGeneration.incrementAndGet()
        getRecentCalls(loadAll, refreshTopOnly) { allItems ->
            if (gen != refreshGeneration.get()) return@getRecentCalls
            // Pre-build missed calls list on the background thread so All <-> Missed toggle is < 1ms
            val missedItems = buildMissedItems(allItems)
            if (gen != refreshGeneration.get()) return@getRecentCalls

            activity?.runOnUiThread {
                if (gen != refreshGeneration.get()) return@runOnUiThread
                allRecentCalls = allItems
                missedRecentCalls = missedItems
                binding.recentsFilterTabs.beGoneIf(!context.hasPermission(PERMISSION_READ_CALL_LOG))
                if (searchQuery.isNullOrEmpty()) {
                    val displayed = if (showMissedOnly) missedItems else allItems
                    binding.recentsPlaceholder.text = getEmptyPlaceholderText()
                    gotRecents(displayed)
                } else {
                    updateSearchResult()
                }
                callback?.invoke()
            }
        }
    }

    private fun getRecentCalls(
        loadAll: Boolean,
        refreshTopOnly: Boolean,
        callback: (List<CallLogItem>) -> Unit
    ) {
        val queryCount = if (loadAll) Int.MAX_VALUE else RecentsHelper.QUERY_LIMIT
        val existingRecentCalls = allRecentCalls.filterIsInstance<RecentCall>()

        with(recentsHelper) {
            if (context.config.groupSubsequentCalls) {
                getGroupedRecentCalls(existingRecentCalls, queryCount, refreshTopOnly) {
                    prepareCallLog(it, callback)
                }
            } else {
                getRecentCalls(existingRecentCalls, queryCount, refreshTopOnly) {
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
