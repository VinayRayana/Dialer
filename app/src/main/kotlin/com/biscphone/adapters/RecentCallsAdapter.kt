package com.biscphone.adapters

import android.annotation.SuppressLint
import android.graphics.drawable.Drawable
import android.provider.CallLog.Calls
import android.text.SpannableString
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.PopupMenu
import androidx.recyclerview.widget.SimpleItemAnimator
import com.bumptech.glide.Glide
import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.Phonenumber
import com.google.i18n.phonenumbers.geocoding.PhoneNumberOfflineGeocoder
import com.biscphone.commons.adapters.MyRecyclerViewAdapter
import com.biscphone.commons.dialogs.ConfirmationDialog
import com.biscphone.commons.extensions.addBlockedNumber
import com.biscphone.commons.extensions.adjustAlpha
import com.biscphone.commons.extensions.adjustForContrast
import com.biscphone.commons.extensions.applyColorFilter
import com.biscphone.commons.extensions.beVisibleIf
import com.biscphone.commons.extensions.copyToClipboard
import com.biscphone.commons.extensions.formatDateOrTime
import com.biscphone.commons.extensions.formatPhoneNumber
import com.biscphone.commons.extensions.formatSecondsToShortTimeString
import com.biscphone.commons.extensions.formatTime
import com.biscphone.commons.extensions.getColoredDrawableWithColor
import com.biscphone.commons.extensions.getProperPrimaryColor
import com.biscphone.commons.extensions.getContrastColor
import com.biscphone.commons.extensions.getPopupMenuTheme
import com.biscphone.commons.extensions.getProperTextColor
import com.biscphone.commons.extensions.getTextSize
import com.biscphone.commons.extensions.highlightTextPart
import com.biscphone.commons.extensions.launchSendSMSIntent
import com.biscphone.commons.extensions.setupViewBackground
import com.biscphone.commons.helpers.PERMISSION_WRITE_CALL_LOG
import com.biscphone.commons.helpers.SimpleContactsHelper
import com.biscphone.commons.helpers.ensureBackgroundThread
import com.biscphone.commons.helpers.isNougatPlus
import com.biscphone.commons.models.contacts.Contact
import com.biscphone.commons.views.MyRecyclerView
import com.biscphone.R
import com.biscphone.activities.MainActivity
import com.biscphone.activities.SimpleActivity
import com.biscphone.databinding.ItemRecentCallBinding
import com.biscphone.databinding.ItemRecentsDateBinding
import com.biscphone.dialogs.ShowGroupedCallsDialog
import com.biscphone.extensions.areMultipleSIMsAvailable
import com.biscphone.extensions.callContactWithSimWithConfirmationCheck
import com.biscphone.extensions.config
import com.biscphone.extensions.getDayCode
import com.biscphone.extensions.startAddContactIntent
import com.biscphone.extensions.startCallWithConfirmationCheck
import com.biscphone.extensions.startContactDetailsIntent
import com.biscphone.helpers.RecentsHelper
import com.biscphone.interfaces.RefreshItemsListener
import com.biscphone.models.CallLogItem
import com.biscphone.models.RecentCall
import org.joda.time.DateTime
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class RecentCallsAdapter(
    activity: SimpleActivity,
    recyclerView: MyRecyclerView,
    private val refreshItemsListener: RefreshItemsListener?,
    private val showOverflowMenu: Boolean,
    private val itemDelete: (List<RecentCall>) -> Unit = {},
    itemClick: (Any) -> Unit,
    val profileIconClick: ((Any) -> Unit)? = null,
    val onSwipeCall: ((RecentCall) -> Unit)? = null,
    val onSwipeMessage: ((RecentCall) -> Unit)? = null,
) : MyRecyclerViewAdapter(activity, recyclerView, itemClick) {

    var currentList: List<CallLogItem> = emptyList()
        private set

    private lateinit var outgoingCallIcon: Drawable
    private lateinit var incomingCallIcon: Drawable
    private lateinit var incomingMissedCallIcon: Drawable
    private lateinit var sim1PillDrawable: Drawable
    private var sim1TextColor: Int = activity.getProperPrimaryColor()
    private var sim2TextColor: Int = resources.getColor(R.color.sim_2_pill_text, activity.theme)
    private var simNeutralTextColor: Int = resources.getColor(R.color.sim_neutral_pill_text, activity.theme)
    private val simpleContactsHelper = SimpleContactsHelper(activity)
    var fontSize: Float = activity.getTextSize()
    private val areMultipleSIMsAvailable = activity.areMultipleSIMsAvailable()
    private var missedCallColor = resources.getColor(R.color.color_missed_call)
    private var secondaryTextColor = textColor.adjustAlpha(0.6f)
    private var textToHighlight = ""
    private var durationPadding = resources.getDimension(R.dimen.normal_margin).toInt()
    private val cachedSimColors = HashMap<Pair<Int,Int>, Int>()
    private val cachedDisplayDates = HashMap<String, String>()
    private val cachedFormattedNumbers = HashMap<String, String>()
    private val cachedDurations = HashMap<Int, String>()
    private var todayDayCode: String = DateTime.now().millis.getDayCode()
    private var yesterdayDayCode: String = DateTime.now().minusDays(1).millis.getDayCode()
    private val defaultLocale: Locale = Locale.getDefault()
    private val defaultCountryCode: String = defaultLocale.country
    private val defaultDisplayCountry: String = defaultLocale.displayCountry
    private var formatPhoneNumbersPref: Boolean = activity.config.formatPhoneNumbers
    private var use24HourFormatPref: Boolean = baseConfig.use24HourFormat

    init {
        initDrawables()
        setupDragListener(true)
        (recyclerView.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
    }

    fun isItemSwipeable(position: Int): Boolean {
        if (actModeCallback.isSelectable) return false
        return currentList.getOrNull(position) is RecentCall
    }

    override fun getActionMenuId() = R.menu.cab_recent_calls

    override fun prepareActionMode(menu: Menu) {
        val hasMultipleSIMs = activity.areMultipleSIMsAvailable()
        val selectedItems = getSelectedItems()
        val isOneItemSelected = selectedItems.size == 1
        val selectedNumber = "tel:${getSelectedPhoneNumber()}"

        menu.apply {
            findItem(R.id.cab_call_sim_1).isVisible = hasMultipleSIMs && isOneItemSelected
            findItem(R.id.cab_call_sim_2).isVisible = hasMultipleSIMs && isOneItemSelected
            findItem(R.id.cab_remove_default_sim).isVisible = isOneItemSelected && (activity.config.getCustomSIM(selectedNumber) ?: "") != ""

            findItem(R.id.cab_block_number).title = activity.getString(R.string.block_number)
            findItem(R.id.cab_block_number).isVisible = isNougatPlus()
            findItem(R.id.cab_add_number).isVisible = isOneItemSelected
            findItem(R.id.cab_copy_number).isVisible = isOneItemSelected
            findItem(R.id.cab_show_call_details).isVisible = isOneItemSelected
            findItem(R.id.cab_view_details).isVisible = isOneItemSelected && findContactByCall(selectedItems.first()) != null
        }
    }

    override fun actionItemPressed(id: Int) {
        if (selectedKeys.isEmpty()) {
            return
        }

        when (id) {
            R.id.cab_call_sim_1 -> callContact(true)
            R.id.cab_call_sim_2 -> callContact(false)
            R.id.cab_remove_default_sim -> removeDefaultSIM()
            R.id.cab_block_number -> tryBlocking()
            R.id.cab_add_number -> addNumberToContact()
            R.id.cab_send_sms -> sendSMS()
            R.id.cab_show_call_details -> showCallDetails()
            R.id.cab_copy_number -> copyNumber()
            R.id.cab_remove -> askConfirmRemove()
            R.id.cab_select_all -> selectAll()
            R.id.cab_view_details -> launchContactDetailsIntent(findContactByCall(getSelectedItems().first()))
        }
    }

    override fun getItemCount() = currentList.size

    override fun getSelectableItemCount() = currentList.filterIsInstance<RecentCall>().size

    override fun getIsItemSelectable(position: Int) = currentList.getOrNull(position) is RecentCall

    override fun getItemSelectionKey(position: Int) = currentList.getOrNull(position)?.getItemId()

    override fun getItemKeyPosition(key: Int) = currentList.indexOfFirst { it.getItemId() == key }

    override fun onActionModeCreated() {}

    override fun onActionModeDestroyed() {}

    override fun getItemViewType(position: Int): Int {
        return when (currentList[position]) {
            is CallLogItem.Date -> VIEW_TYPE_DATE
            is RecentCall -> VIEW_TYPE_CALL
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val viewHolder = when (viewType) {
            VIEW_TYPE_DATE -> RecentCallDateViewHolder(
                ItemRecentsDateBinding.inflate(layoutInflater, parent, false)
            )

            VIEW_TYPE_CALL -> RecentCallViewHolder(
                ItemRecentCallBinding.inflate(layoutInflater, parent, false)
            )

            else -> throw IllegalArgumentException("Unknown view type: $viewType")
        }

        return viewHolder
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.itemView.animate().cancel()
        holder.itemView.alpha = 1f
        holder.itemView.translationX = 0f
        holder.itemView.translationY = 0f

        val callRecord = currentList[position]
        when (holder) {
            is RecentCallDateViewHolder -> holder.bind(callRecord as CallLogItem.Date)
            is RecentCallViewHolder -> holder.bind(callRecord as RecentCall)
        }

        bindViewHolder(holder)
    }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        holder.itemView.animate().cancel()
        holder.itemView.alpha = 1f
        holder.itemView.translationX = 0f
        holder.itemView.translationY = 0f
        if (!activity.isDestroyed && !activity.isFinishing) {
            if (holder is RecentCallViewHolder) {
                val img = holder.binding.itemRecentsImage
                if (img.getTag(com.biscphone.commons.R.id.item_contact_image) == Boolean::class.java) {
                    Glide.with(activity).clear(img)
                    img.setTag(com.biscphone.commons.R.id.item_contact_image, null)
                }
            }
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submitList(list: List<CallLogItem>?, resetScrollToTop: Boolean = false) {
        val next = list ?: emptyList()
        currentList = next
        notifyDataSetChanged()

        if (resetScrollToTop && next.isNotEmpty()) {
            recyclerView.scrollToPosition(0)
        }
        resetVisibleItemTransforms()
    }

    private fun resetVisibleItemTransforms() {
        for (i in 0 until recyclerView.childCount) {
            val child = recyclerView.getChildAt(i) ?: continue
            child.animate().cancel()
            child.alpha = 1f
            child.translationX = 0f
        }
    }

    fun initDrawables() {
        val theme = activity.theme
        missedCallColor = resources.getColor(R.color.color_missed_call, theme)
        secondaryTextColor = textColor.adjustAlpha(0.6f)

        val outgoingCallColor = activity.getProperPrimaryColor()
        sim1TextColor = outgoingCallColor
        sim1PillDrawable = com.biscphone.helpers.BiscuitEasterEgg.createSoftPillDrawable(
            primaryColor = outgoingCallColor,
            cornerRadiusPx = 10f * resources.displayMetrics.density
        )
        sim2TextColor = resources.getColor(R.color.sim_2_pill_text, theme)
        simNeutralTextColor = resources.getColor(R.color.sim_neutral_pill_text, theme)

        val incomingCallColor = resources.getColor(R.color.color_incoming_call, theme)
        outgoingCallIcon = resources.getColoredDrawableWithColor(R.drawable.ic_call_made_vector, outgoingCallColor)
        incomingCallIcon = resources.getColoredDrawableWithColor(R.drawable.ic_call_received_vector, incomingCallColor)
        incomingMissedCallIcon = resources.getColoredDrawableWithColor(R.drawable.ic_call_missed_vector, missedCallColor)
    }

    private fun callContact(useSimOne: Boolean) {
        val phoneNumber = getSelectedPhoneNumber() ?: return
        val name = getSelectedName() ?: return

        activity.callContactWithSimWithConfirmationCheck(phoneNumber, name, useSimOne)
    }

    private fun callContact() {
        val phoneNumber = getSelectedPhoneNumber() ?: return
        val name = getSelectedName() ?: return

        (activity as SimpleActivity).startCallWithConfirmationCheck(phoneNumber, name)
    }

    private fun removeDefaultSIM() {
        val phoneNumber = getSelectedPhoneNumber() ?: return
        activity.config.removeCustomSIM(phoneNumber)
        finishActMode()
    }

    private fun tryBlocking() {
        askConfirmBlock()
    }

    private fun askConfirmBlock() {
        val numbers = TextUtils.join(", ", getSelectedItems().distinctBy { it.phoneNumber }.map { it.phoneNumber })
        val baseString = R.string.block_confirmation
        val question = String.format(resources.getString(baseString), numbers)

        ConfirmationDialog(activity, question) {
            blockNumbers()
        }
    }

    private fun blockNumbers() {
        if (selectedKeys.isEmpty()) {
            return
        }

        val callsToBlock = getSelectedItems()
        ensureBackgroundThread {
            callsToBlock.map { it.phoneNumber }.forEach { number ->
                activity.addBlockedNumber(number)
            }

            val recentCalls = currentList.toMutableList().also { it.removeAll(callsToBlock) }
            activity.runOnUiThread {
                submitList(recentCalls)
                finishActMode()
            }
        }
    }

    private fun addNumberToContact() {
        val phoneNumber = getSelectedPhoneNumber() ?: return
        activity.startAddContactIntent(phoneNumber)
    }

    private fun sendSMS() {
        val numbers = getSelectedItems().map { it.phoneNumber }
        val recipient = TextUtils.join(";", numbers)
        activity.launchSendSMSIntent(recipient)
    }

    private fun showCallDetails() {
        val recentCall = getSelectedItems().firstOrNull() ?: return
        val recentCalls = recentCall.groupedCalls ?: listOf(recentCall)
        ShowGroupedCallsDialog(activity, recentCalls)
    }

    private fun copyNumber() {
        val recentCall = getSelectedItems().firstOrNull() ?: return
        activity.copyToClipboard(recentCall.phoneNumber)
        finishActMode()
    }

    private fun askConfirmRemove() {
        ConfirmationDialog(activity, activity.getString(R.string.remove_confirmation)) {
            activity.handlePermission(PERMISSION_WRITE_CALL_LOG) {
                removeRecents()
            }
        }
    }

    private fun removeRecents() {
        if (selectedKeys.isEmpty()) {
            return
        }

        val callsToRemove = getSelectedItems()
        val idsToRemove = ArrayList<Int>()
        callsToRemove.forEach {
            idsToRemove.add(it.id)
            it.groupedCalls?.mapTo(idsToRemove) { call -> call.id }
        }

        RecentsHelper(activity).removeRecentCalls(idsToRemove) {
            itemDelete(callsToRemove)
            val recentCalls = currentList.toMutableList().also { it.removeAll(callsToRemove) }
            activity.runOnUiThread {
                refreshItemsListener?.refreshItems()
                submitList(recentCalls)
                finishActMode()
            }
        }
    }

    private fun findContactByCall(recentCall: RecentCall): Contact? {
        val contacts = (activity as MainActivity).cachedContacts
        return contacts.find { it.name == recentCall.name && it.doesHavePhoneNumber(recentCall.phoneNumber) }
            ?: contacts.find { it.doesHavePhoneNumber(recentCall.phoneNumber) }
    }

    private fun launchContactDetailsIntent(contact: Contact?) {
        if (contact != null) {
            activity.startContactDetailsIntent(contact)
        }
    }

    fun updateItems(newItems: List<CallLogItem>, highlightText: String = "", resetScrollToTop: Boolean = false) {
        val now = DateTime.now()
        todayDayCode = now.millis.getDayCode()
        yesterdayDayCode = now.minusDays(1).millis.getDayCode()
        formatPhoneNumbersPref = activity.config.formatPhoneNumbers
        use24HourFormatPref = baseConfig.use24HourFormat

        val highlightChanged = textToHighlight != highlightText
        textToHighlight = highlightText
        submitList(newItems, resetScrollToTop = resetScrollToTop)
        if (highlightChanged) {
            finishActMode()
        }
    }

    private fun formatTimeFast(timestampMs: Long): String {
        val tzOffset = TimeZone.getDefault().getOffset(timestampMs)
        val localMillis = timestampMs + tzOffset
        val dayMillis = Math.floorMod(localMillis, 86_400_000L)
        val totalMinutes = (dayMillis / 60_000L).toInt()
        val hour24 = totalMinutes / 60
        val minute = totalMinutes % 60
        return if (use24HourFormatPref) {
            "%02d:%02d".format(Locale.ENGLISH, hour24, minute)
        } else {
            val hour12 = when {
                hour24 == 0 -> 12
                hour24 > 12 -> hour24 - 12
                else -> hour24
            }
            val suffix = if (hour24 < 12) "AM" else "PM"
            "%d:%02d %s".format(Locale.ENGLISH, hour12, minute, suffix)
        }
    }

    private fun getSelectedItems() = currentList.filterIsInstance<RecentCall>()
        .filter { selectedKeys.contains(it.getItemId()) }

    private fun getSelectedPhoneNumber() = getSelectedItems().firstOrNull()?.phoneNumber

    private fun getSelectedName() = getSelectedItems().firstOrNull()?.name

    private fun showPopupMenu(view: View, call: RecentCall) {
        finishActMode()
        val theme = activity.getPopupMenuTheme()
        val contextTheme = ContextThemeWrapper(activity, theme)
        val contact = findContactByCall(call)
        val selectedNumber = "tel:${call.phoneNumber}"

        PopupMenu(contextTheme, view, Gravity.END).apply {
            inflate(R.menu.menu_recent_item_options)
            menu.apply {
                val areMultipleSIMsAvailable = activity.areMultipleSIMsAvailable()
                findItem(R.id.cab_call).isVisible = !areMultipleSIMsAvailable && !call.isUnknownNumber
                findItem(R.id.cab_call_sim_1).isVisible = areMultipleSIMsAvailable && !call.isUnknownNumber
                findItem(R.id.cab_call_sim_2).isVisible = areMultipleSIMsAvailable && !call.isUnknownNumber
                findItem(R.id.cab_send_sms).isVisible = !call.isUnknownNumber
                findItem(R.id.cab_view_details).isVisible = contact != null && !call.isUnknownNumber
                findItem(R.id.cab_add_number).isVisible = !call.isUnknownNumber
                findItem(R.id.cab_copy_number).isVisible = !call.isUnknownNumber
                findItem(R.id.cab_show_call_details).isVisible = !call.isUnknownNumber
                findItem(R.id.cab_block_number).title = activity.getString(R.string.block_number)
                findItem(R.id.cab_block_number).isVisible = isNougatPlus() && !call.isUnknownNumber
                findItem(R.id.cab_remove_default_sim).isVisible = (activity.config.getCustomSIM(selectedNumber) ?: "") != "" && !call.isUnknownNumber
            }

            setOnMenuItemClickListener { item ->
                val callId = call.id
                when (item.itemId) {
                    R.id.cab_call -> {
                        executeItemMenuOperation(callId) {
                            callContact()
                        }
                    }

                    R.id.cab_call_sim_1 -> {
                        executeItemMenuOperation(callId) {
                            callContact(true)
                        }
                    }

                    R.id.cab_call_sim_2 -> {
                        executeItemMenuOperation(callId) {
                            callContact(false)
                        }
                    }

                    R.id.cab_send_sms -> {
                        executeItemMenuOperation(callId) {
                            sendSMS()
                        }
                    }

                    R.id.cab_view_details -> {
                        executeItemMenuOperation(callId) {
                            launchContactDetailsIntent(contact)
                        }
                    }

                    R.id.cab_add_number -> {
                        executeItemMenuOperation(callId) {
                            addNumberToContact()
                        }
                    }

                    R.id.cab_show_call_details -> {
                        executeItemMenuOperation(callId) {
                            showCallDetails()
                        }
                    }

                    R.id.cab_block_number -> {
                        selectedKeys.add(callId)
                        tryBlocking()
                    }

                    R.id.cab_remove -> {
                        selectedKeys.add(callId)
                        askConfirmRemove()
                    }

                    R.id.cab_copy_number -> {
                        executeItemMenuOperation(callId) {
                            copyNumber()
                        }
                    }

                    R.id.cab_remove_default_sim -> {
                        executeItemMenuOperation(callId) {
                            removeDefaultSIM()
                        }
                    }
                }
                true
            }
            show()
        }
    }

    private fun executeItemMenuOperation(callId: Int, callback: () -> Unit) {
        selectedKeys.add(callId)
        callback()
        selectedKeys.remove(callId)
    }

    private inner class RecentCallViewHolder(val binding: ItemRecentCallBinding) : ViewHolder(binding.root) {
        fun bind(call: RecentCall) = bindView(
            any = call,
            allowSingleClick = refreshItemsListener != null && !call.isUnknownNumber,
            allowLongClick = refreshItemsListener != null && !call.isUnknownNumber
        ) { _, _ ->
            binding.apply {
                root.animate().cancel()
                root.alpha = 1f
                root.translationX = 0f

                val currentFontSize = fontSize
                itemRecentsHolder.isSelected = selectedKeys.contains(call.id)
                // O(1) lookup from ContactLookupCache instead of O(N) full-contact scan on UI thread
                val cachedEntry = if (!call.isUnknownNumber) com.biscphone.helpers.ContactLookupCache.getCached(call.phoneNumber) else null
                val name = cachedEntry?.name?.takeIf { it.isNotBlank() } ?: call.name
                val formatPhoneNumbers = formatPhoneNumbersPref
                var nameToShow = if (name == call.phoneNumber && formatPhoneNumbers) {
                    val formatted = cachedFormattedNumbers.getOrPut(name) { name.formatPhoneNumber() }
                    SpannableString(formatted)
                } else {
                    SpannableString(name)
                }
                val shouldShowDuration = call.type != Calls.MISSED_TYPE && call.type != Calls.REJECTED_TYPE && call.duration > 0

                if (refreshItemsListener == null) {
                    // show specific number at "Show call details" dialog too
                    val typePart = call.specificType
                        .takeIf { it.isNotBlank() }?.let { " - $it" }.orEmpty()

                    val numPart = call.specificNumber
                        .takeIf { it.isNotBlank() }
                        ?.let { if (formatPhoneNumbers) it.formatPhoneNumber() else it }
                        ?.let { ", $it" }
                        .orEmpty()

                    nameToShow = SpannableString("$name$typePart$numPart")
                } else if (call.specificType.isNotBlank()) {
                    nameToShow = SpannableString("$name - ${call.specificType}")
                }

                if (call.groupedCalls != null) {
                    nameToShow = SpannableString("$nameToShow (${call.groupedCalls.size})")
                }

                if (textToHighlight.isNotEmpty() && nameToShow.contains(textToHighlight, true)) {
                    nameToShow = SpannableString(nameToShow.toString().highlightTextPart(textToHighlight, properPrimaryColor))
                }

                itemRecentsName.apply {
                    text = nameToShow
                    setTextColor(textColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, currentFontSize)
                    isSelected = true
                }

                itemRecentsDateTime.apply {
                    text = if (refreshItemsListener == null) {
                        call.startTS.formatDateOrTime(context, hideTimeOnOtherDays = false, showCurrentYear = false, hideTodaysDate = false)
                    } else {
                        formatTimeFast(call.startTS)
                    }

                    setTextColor(if (call.type == Calls.MISSED_TYPE) missedCallColor else secondaryTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, currentFontSize * 0.8f)
                }

                itemRecentsDateTimeDurationSeparator.apply {
                    text = "•"
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, currentFontSize * 0.8f)
                    setTextColor(textColor)
                    beVisibleIf(shouldShowDuration)
                }

                itemRecentsDuration.apply {
                    if (shouldShowDuration) {
                        text = cachedDurations.getOrPut(call.duration) {
                            context.formatSecondsToShortTimeString(call.duration)
                        }
                        setTextColor(textColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_PX, currentFontSize * 0.8f)
                        if (!showOverflowMenu) {
                            itemRecentsDuration.setPadding(0, 0, durationPadding, 0)
                        }
                    }
                    beVisibleIf(shouldShowDuration)
                }

                itemRecentsLocation.apply {
                    val hasContact = cachedEntry != null
                    val rawNumber = call.phoneNumber
                    val cachedLocation = if (call.isUnknownNumber || rawNumber.isBlank()) {
                        ""
                    } else {
                        val existing = globalLocationCache[rawNumber]
                        if (existing != null) {
                            existing
                        } else if (rawNumber.startsWith("+")) {
                            // Resolve international caller location off the UI thread so scrolling stays 120fps
                            scheduleLocationLookup(rawNumber, defaultLocale, defaultCountryCode, this, hasContact, defaultDisplayCountry)
                            ""
                        } else {
                            ""
                        }
                    }

                    val showLocation = cachedLocation.isNotEmpty() && (cachedLocation != defaultDisplayCountry || !hasContact)
                    text = cachedLocation
                    setTextColor(textColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, currentFontSize * 0.8f)
                    beVisibleIf(showLocation)
                }

                itemRecentsSimId.beVisibleIf(areMultipleSIMsAvailable && call.simID != -1)
                if (areMultipleSIMsAvailable && call.simID != -1) {
                    itemRecentsSimId.text = "SIM ${call.simID}"
                    when (call.simID) {
                        1 -> {
                            itemRecentsSimId.background = sim1PillDrawable
                            itemRecentsSimId.setTextColor(sim1TextColor)
                        }
                        2 -> {
                            itemRecentsSimId.setBackgroundResource(R.drawable.bg_pill_badge_sim2)
                            itemRecentsSimId.setTextColor(sim2TextColor)
                        }
                        else -> {
                            itemRecentsSimId.setBackgroundResource(R.drawable.bg_pill_badge_neutral)
                            itemRecentsSimId.setTextColor(simNeutralTextColor)
                        }
                    }
                }

                simpleContactsHelper.loadContactImage(call.photoUri, itemRecentsImage, call.name)

                itemRecentsImage.apply {
                    if (profileIconClick != null) {
                        setBackgroundResource(R.drawable.selector_clickable_circle)

                        setOnClickListener {
                            if (!actModeCallback.isSelectable) {
                                profileIconClick.invoke(call)
                            } else {
                                viewClicked(call)
                            }
                        }
                        setOnLongClickListener {
                            viewLongClicked()
                            true
                        }
                    }
                }

                val drawable = when (call.type) {
                    Calls.OUTGOING_TYPE -> outgoingCallIcon
                    Calls.MISSED_TYPE -> incomingMissedCallIcon
                    else -> incomingCallIcon
                }

                itemRecentsType.setImageDrawable(drawable)

                overflowMenuIcon.beVisibleIf(showOverflowMenu)
                if (showOverflowMenu) {
                    overflowMenuIcon.applyColorFilter(textColor)
                    overflowMenuIcon.setOnClickListener {
                        showPopupMenu(overflowMenuAnchor, call)
                    }
                }
            }
        }
    }

    private fun getAdjustedSimColor(simColor: Int): Int {
        return cachedSimColors.getOrPut(simColor to backgroundColor) {
            simColor.adjustForContrast(backgroundColor)
        }
    }

    private inner class RecentCallDateViewHolder(val binding: ItemRecentsDateBinding) : ViewHolder(binding.root) {
        fun bind(date: CallLogItem.Date) {
            binding.dateTextView.apply {
                setTextColor(secondaryTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize * 0.76f)

                text = when (date.dayCode) {
                    todayDayCode -> activity.getString(R.string.today)
                    yesterdayDayCode -> activity.getString(R.string.yesterday)
                    else -> cachedDisplayDates.getOrPut(date.dayCode) {
                        date.timestamp.formatDateOrTime(
                            context = activity,
                            hideTimeOnOtherDays = true,
                            showCurrentYear = false
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val VIEW_TYPE_DATE = 0
        private const val VIEW_TYPE_CALL = 1

        private val globalLocationCache = ConcurrentHashMap<String, String>(256)
        private val pendingLookups = ConcurrentHashMap.newKeySet<String>()
        private val geocodeExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "BiscPhone-Geocode").apply { priority = Thread.MIN_PRIORITY }
        }

        private fun scheduleLocationLookup(
            rawNumber: String,
            locale: Locale,
            countryCode: String,
            targetView: android.widget.TextView,
            hasContact: Boolean,
            displayCountry: String
        ) {
            targetView.tag = rawNumber
            if (!pendingLookups.add(rawNumber)) return
            geocodeExecutor.execute {
                val resolved = try {
                    val util = PhoneNumberUtil.getInstance()
                    val parsed = util.parse(rawNumber, countryCode)
                    if (parsed != null && parsed.countryCodeSource != Phonenumber.PhoneNumber.CountryCodeSource.FROM_DEFAULT_COUNTRY) {
                        PhoneNumberOfflineGeocoder.getInstance()
                            .getDescriptionForNumber(parsed, locale, countryCode)
                            .orEmpty()
                    } else {
                        ""
                    }
                } catch (_: Exception) {
                    ""
                }
                globalLocationCache[rawNumber] = resolved
                pendingLookups.remove(rawNumber)
                if (resolved.isNotEmpty() && (resolved != displayCountry || !hasContact)) {
                    targetView.post {
                        if (targetView.tag == rawNumber) {
                            targetView.text = resolved
                            targetView.beVisibleIf(true)
                        }
                    }
                }
            }
        }
    }
}