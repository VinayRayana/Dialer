package com.biscphone.activities

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.os.Handler
import android.provider.Settings
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.viewpager.widget.ViewPager
import com.google.android.material.snackbar.Snackbar
import me.grantland.widget.AutofitHelper
import com.biscphone.commons.dialogs.ChangeViewTypeDialog
import com.biscphone.commons.dialogs.ConfirmationDialog
import com.biscphone.commons.dialogs.PermissionRequiredDialog
import com.biscphone.commons.dialogs.RadioGroupDialog
import com.biscphone.commons.extensions.*
import com.biscphone.commons.helpers.*
import com.biscphone.commons.models.FAQItem
import com.biscphone.commons.models.RadioItem
import com.biscphone.commons.models.contacts.Contact
import com.biscphone.BuildConfig
import com.biscphone.R
import com.biscphone.adapters.ViewPagerAdapter
import com.biscphone.databinding.ActivityMainBinding
import com.biscphone.dialogs.ChangeSortingDialog
import com.biscphone.dialogs.FilterContactSourcesDialog
import com.biscphone.extensions.clearMissedCalls
import com.biscphone.extensions.config
import com.biscphone.extensions.handleFullScreenNotificationsPermission
import com.biscphone.extensions.launchCreateNewContactIntent
import com.biscphone.fragments.ContactsFragment
import com.biscphone.fragments.FavoritesFragment
import com.biscphone.fragments.MyViewPagerFragment
import com.biscphone.fragments.RecentsFragment
import com.biscphone.helpers.FastContactsLoader
import com.biscphone.helpers.OPEN_DIAL_PAD_AT_LAUNCH
import com.biscphone.helpers.RecentsHelper
import com.biscphone.helpers.SwipeActionCallback
import com.biscphone.helpers.tabsList
import com.biscphone.models.Events
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode

class MainActivity : SimpleActivity() {
    override var isSearchBarEnabled = true
    
    private val binding by viewBinding(ActivityMainBinding::inflate)

    private var launchedDialer = false
    private var fragmentsInitialized = false
    private var hasLaunchedTutorialThisSession = false
    private var storedShowTabs = 0
    private var storedFontSize = 0
    private var storedStartNameWithSurname = false
    private var lastAppliedColorsKey: String = ""
    var cachedContacts = ArrayList<Contact>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        appLaunched(BuildConfig.APPLICATION_ID)
        setupOptionsMenu()
        refreshMenuItems()
        setupEdgeToEdge(padBottomImeAndSystem = listOf(binding.mainHolder))

        EventBus.getDefault().register(this)
        launchedDialer = savedInstanceState?.getBoolean(OPEN_DIAL_PAD_AT_LAUNCH) ?: false

        if (isDefaultDialer()) {
            checkContactPermissions()

            if (!config.wasOverlaySnackbarConfirmed && !Settings.canDrawOverlays(this)) {
                val snackbar = Snackbar.make(
                    binding.mainHolder,
                    R.string.allow_displaying_over_other_apps,
                    Snackbar.LENGTH_INDEFINITE
                ).setAction(R.string.ok) {
                    config.wasOverlaySnackbarConfirmed = true
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                }

                snackbar.setBackgroundTint(getProperBackgroundColor().darkenColor())
                snackbar.setTextColor(getProperTextColor())
                snackbar.setActionTextColor(getProperTextColor())
                snackbar.show()
            }

            handleFullScreenNotificationsPermission { granted ->
                if (!granted) {
                    toast(com.biscphone.commons.R.string.notifications_disabled)
                }
            }
        } else {
            launchSetDefaultDialerIntent()
        }

        if (isQPlus() && (config.blockUnknownNumbers || config.blockHiddenNumbers)) {
            setDefaultCallerIdApp()
        }

        setupTabs()
        Contact.sorting = config.sorting
        FastContactsLoader.preloadAsync(applicationContext)
    }

    override fun onResume() {
        super.onResume()
        if (storedShowTabs != config.showTabs) {
            config.lastUsedViewPagerPage = 0
            System.exit(0)
            return
        }

        val textColor = getProperTextColor()
        val primaryColor = getProperPrimaryColor()
        val bgColor = getProperBackgroundColor()
        val colorsKey = "$textColor|$primaryColor|$bgColor"
        if (colorsKey != lastAppliedColorsKey) {
            lastAppliedColorsKey = colorsKey
            updateMenuColors()
            val dialpadIcon = resources.getColoredDrawableWithColor(R.drawable.ic_dialpad_vector, primaryColor.getContrastColor())
            binding.mainDialpadButton.setImageDrawable(dialpadIcon)
            binding.mainDialpadButton.background = com.biscphone.helpers.BiscuitEasterEgg.createAccentGradientDrawable(
                primaryColor = primaryColor,
                cornerRadiusPx = 20f * resources.displayMetrics.density,
                isOval = false
            )

            updateTextColors(binding.mainHolder)
            setupTabColors()

            getAllFragments().forEach {
                it?.setupColors(textColor, primaryColor, primaryColor)
            }
        }
        SwipeActionCallback.resetPendingSwipeState()

        val configStartNameWithSurname = config.startNameWithSurname
        if (storedStartNameWithSurname != configStartNameWithSurname) {
            getContactsFragment()?.startNameWithSurnameChanged(configStartNameWithSurname)
            storedStartNameWithSurname = config.startNameWithSurname
        }

        if (!binding.mainMenu.isSearchOpen) {
            refreshItems(false)
        }

        val configFontSize = config.fontSize
        if (storedFontSize != configFontSize) {
            storedFontSize = configFontSize
            getAllFragments().forEach {
                it?.fontSizeChanged()
            }
        }

        checkShortcuts()
    }

    override fun onPause() {
        super.onPause()
        storedShowTabs = config.showTabs
        storedStartNameWithSurname = config.startNameWithSurname
        config.lastUsedViewPagerPage = binding.viewPager.currentItem
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        // we don't really care about the result, the app can work without being the default Dialer too
        if (requestCode == REQUEST_CODE_SET_DEFAULT_DIALER) {
            checkContactPermissions()
        } else if (requestCode == REQUEST_CODE_SET_DEFAULT_CALLER_ID && resultCode != Activity.RESULT_OK) {
            toast(R.string.must_make_default_caller_id_app, length = Toast.LENGTH_LONG)
            baseConfig.blockUnknownNumbers = false
            baseConfig.blockHiddenNumbers = false
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(OPEN_DIAL_PAD_AT_LAUNCH, launchedDialer)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshItems()
    }

    override fun onBackPressedCompat(): Boolean {
        return if (binding.mainMenu.isSearchOpen) {
            binding.mainMenu.closeSearch()
            true
        } else {
            false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        EventBus.getDefault().unregister(this)
    }

    private fun refreshMenuItems() {
        val currentFragment = getCurrentFragment()
        binding.mainMenu.requireToolbar().menu.apply {
            findItem(R.id.clear_call_history).isVisible = currentFragment == getRecentsFragment()
            findItem(R.id.sort).isVisible = currentFragment != getRecentsFragment()
            findItem(R.id.filter).isVisible = currentFragment != getRecentsFragment()
            findItem(R.id.create_new_contact).isVisible = currentFragment == getContactsFragment()
            findItem(R.id.change_view_type).isVisible = false
            findItem(R.id.column_count).isVisible = false
        }
    }

    private fun setupOptionsMenu() {
        binding.mainMenu.apply {
            requireToolbar().inflateMenu(R.menu.menu)
            toggleHideOnScroll(false)
            setupMenu()

            onSearchClosedListener = {
                getAllFragments().forEach {
                    it?.onSearchQueryChanged("")
                }
            }

            onSearchTextChangedListener = { text ->
                getCurrentFragment()?.onSearchQueryChanged(text)
            }

            requireToolbar().setOnMenuItemClickListener { menuItem ->
                when (menuItem.itemId) {
                    R.id.clear_call_history -> clearCallHistory()
                    R.id.create_new_contact -> launchCreateNewContactIntent()
                    R.id.sort -> showSortingDialog(showCustomSorting = false)
                    R.id.filter -> showFilterDialog()
                    R.id.settings -> launchSettings()
                    R.id.about -> launchAbout()
                    else -> return@setOnMenuItemClickListener false
                }
                return@setOnMenuItemClickListener true
            }
        }
    }

    private fun updateMenuColors() {
        binding.mainMenu.updateColors()
    }

    private fun checkContactPermissions() {
        handlePermission(PERMISSION_READ_CONTACTS) { granted ->
            initFragments()
            if (granted) {
                com.biscphone.helpers.ContactLookupCache.invalidate()
                FastContactsLoader.ensureObserverRegistered(applicationContext)
                getContactsFragment()?.setupFragment()
                getContactsFragment()?.refreshItems(invalidate = true)
                getRecentsFragment()?.refreshItems(invalidate = true)
            }
            maybeShowTutorialOnFirstLaunch()
        }
    }

    private fun maybeShowTutorialOnFirstLaunch() {
        if (!config.hasSeenTutorial && !hasLaunchedTutorialThisSession && !isFinishing && !isDestroyed) {
            hasLaunchedTutorialThisSession = true
            config.hasSeenTutorial = true
            Intent(this, TutorialActivity::class.java).apply {
                putExtra(TutorialActivity.EXTRA_IS_FIRST_LAUNCH, true)
                startActivity(this)
            }
        }
    }

    private fun clearCallHistory() {
        val confirmationText = "${getString(R.string.clear_history_confirmation)}\n\n${getString(R.string.cannot_be_undone)}"
        ConfirmationDialog(this, confirmationText) {
            RecentsHelper(this).removeAllRecentCalls(this) {
                runOnUiThread {
                    getRecentsFragment()?.refreshItems(invalidate = true)
                }
            }
        }
    }

    @SuppressLint("NewApi")
    private fun checkShortcuts() {
        val appIconColor = config.appIconColor
        if (isNougatMR1Plus() && config.lastHandledShortcutColor != appIconColor) {
            val launchDialpad = getLaunchDialpadShortcut(appIconColor)

            try {
                shortcutManager.dynamicShortcuts = listOf(launchDialpad)
                config.lastHandledShortcutColor = appIconColor
            } catch (ignored: Exception) {
            }
        }
    }

    @SuppressLint("NewApi")
    private fun getLaunchDialpadShortcut(appIconColor: Int): ShortcutInfo {
        val newEvent = getString(R.string.dialpad)
        val drawable = resources.getDrawable(R.drawable.shortcut_dialpad)
        (drawable as LayerDrawable).findDrawableByLayerId(R.id.shortcut_dialpad_background).applyColorFilter(appIconColor)
        val bmp = drawable.convertToBitmap()

        val intent = Intent(this, DialpadActivity::class.java)
        intent.action = Intent.ACTION_VIEW
        return ShortcutInfo.Builder(this, "launch_dialpad")
            .setShortLabel(newEvent)
            .setLongLabel(newEvent)
            .setIcon(Icon.createWithBitmap(bmp))
            .setIntent(intent)
            .build()
    }

    private fun styleTabItem(view: android.view.View?, isActive: Boolean, drawableId: Int, animate: Boolean = false) {
        updateBottomTabItemColors(view, isActive, drawableId)
        val holder = view?.findViewById<android.view.View>(R.id.tab_item_holder)
        holder?.background = null
        if (animate && holder != null) {
            holder.animate().cancel()
            holder.animate()
                .alpha(if (isActive) 1f else 0.56f)
                .setDuration(180L)
                .start()
            if (isActive) {
                val icon = view.findViewById<android.view.View>(R.id.tab_item_icon)
                icon?.animate()?.cancel()
                icon?.scaleX = 0.82f
                icon?.scaleY = 0.82f
                icon?.animate()
                    ?.scaleX(1f)
                    ?.scaleY(1f)
                    ?.setDuration(240L)
                    ?.setInterpolator(android.view.animation.OvershootInterpolator(2.2f))
                    ?.start()
            }
        } else {
            holder?.alpha = if (isActive) 1f else 0.56f
        }
    }

    private fun setupTabColors() {
        val activeView = binding.mainTabsHolder.getTabAt(binding.viewPager.currentItem)?.customView
        styleTabItem(activeView, true, getSelectedTabDrawableIds()[binding.viewPager.currentItem])

        getInactiveTabIndexes(binding.viewPager.currentItem).forEach { index ->
            val inactiveView = binding.mainTabsHolder.getTabAt(index)?.customView
            styleTabItem(inactiveView, false, getDeselectedTabDrawableIds()[index])
        }

        binding.mainTabsHolder.setBackgroundResource(R.drawable.bg_bottom_nav_bar)
        binding.mainTabsHolder.setSelectedTabIndicatorColor(getProperPrimaryColor().adjustAlpha(0.18f))
    }

    fun onListScrollStateChanged(isScrolling: Boolean) {
        val dock = binding.bottomDockRow
        dock.animate().cancel()
        if (isScrolling) {
            dock.animate()
                .scaleX(0.965f)
                .scaleY(0.965f)
                .alpha(0.86f)
                .setDuration(160L)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .start()
        } else {
            dock.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(220L)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.2f))
                .start()
        }
    }

    private fun getInactiveTabIndexes(activeIndex: Int) = (0 until binding.mainTabsHolder.tabCount).filter { it != activeIndex }

    private fun getSelectedTabDrawableIds(): List<Int> {
        val showTabs = config.showTabs
        val icons = mutableListOf<Int>()

        if (showTabs and TAB_CONTACTS != 0) {
            icons.add(R.drawable.ic_person_vector)
        }

        if (showTabs and TAB_CALL_HISTORY != 0) {
            icons.add(R.drawable.ic_clock_filled_vector)
        }

        return icons
    }

    private fun getDeselectedTabDrawableIds(): ArrayList<Int> {
        val showTabs = config.showTabs
        val icons = ArrayList<Int>()

        if (showTabs and TAB_CONTACTS != 0) {
            icons.add(R.drawable.ic_person_outline_vector)
        }

        if (showTabs and TAB_CALL_HISTORY != 0) {
            icons.add(R.drawable.ic_clock_vector)
        }

        return icons
    }

    private fun initFragments() {
        if (fragmentsInitialized) {
            return
        }
        fragmentsInitialized = true
        binding.viewPager.offscreenPageLimit = 2
        binding.viewPager.addOnPageChangeListener(object : ViewPager.OnPageChangeListener {
            override fun onPageScrollStateChanged(state: Int) {}

            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {}

            override fun onPageSelected(position: Int) {
                binding.mainTabsHolder.getTabAt(position)?.select()
                getAllFragments().forEach {
                    it?.finishActMode()
                }
                refreshMenuItems()
            }
        })

        // selecting the proper tab sometimes glitches, add an extra selector to make sure we have it right
        binding.mainTabsHolder.onGlobalLayout {
            Handler().postDelayed({
                var wantedTab = getDefaultTab()

                // open the Recents tab if we got here by clicking a missed call notification
                if (intent.action == Intent.ACTION_VIEW && config.showTabs and TAB_CALL_HISTORY > 0) {
                    wantedTab = binding.mainTabsHolder.tabCount - 1
                }

                binding.mainTabsHolder.getTabAt(wantedTab)?.select()
                refreshMenuItems()
            }, 100L)
        }

        binding.mainDialpadButton.setOnClickListener { fab ->
            fab.animate().cancel()
            fab.animate()
                .scaleX(0.90f)
                .scaleY(0.90f)
                .setDuration(70L)
                .withEndAction {
                    fab.animate().scaleX(1f).scaleY(1f).setDuration(130L).start()
                    launchDialpad()
                }
                .start()
        }

        binding.viewPager.onGlobalLayout {
            refreshMenuItems()
        }

        if (config.openDialPadAtLaunch && !launchedDialer) {
            launchDialpad()
            launchedDialer = true
        }
    }

    private fun setupTabs() {
        binding.viewPager.adapter = null
        binding.mainTabsHolder.removeAllTabs()
        tabsList.forEachIndexed { index, value ->
            if (config.showTabs and value != 0) {
                binding.mainTabsHolder.newTab().setCustomView(R.layout.bottom_tablayout_item).apply {
                    customView?.findViewById<ImageView>(R.id.tab_item_icon)?.setImageDrawable(getTabIcon(index))
                    customView?.findViewById<TextView>(R.id.tab_item_label)?.text = getTabLabel(index)
                    AutofitHelper.create(customView?.findViewById(R.id.tab_item_label))
                    binding.mainTabsHolder.addTab(this)
                }
            }
        }

        binding.mainTabsHolder.onTabSelectionChanged(
            tabUnselectedAction = {
                styleTabItem(it.customView, false, getDeselectedTabDrawableIds()[it.position], animate = true)
            },
            tabSelectedAction = {
                val targetPosition = it.position
                val wasAlreadySelected = binding.viewPager.currentItem == targetPosition
                binding.viewPager.setCurrentItem(targetPosition, true)
                styleTabItem(it.customView, true, getSelectedTabDrawableIds()[targetPosition], animate = true)

                if (!wasAlreadySelected && binding.mainMenu.isSearchOpen) {
                    val query = binding.mainMenu.getCurrentQuery()
                    if (query.isNotEmpty()) {
                        getAllFragments().getOrNull(targetPosition)?.onSearchQueryChanged(query)
                    }
                }

                val lastPosition = binding.mainTabsHolder.tabCount - 1
                if (targetPosition == lastPosition && config.showTabs and TAB_CALL_HISTORY > 0) {
                    ensureBackgroundThread {
                        clearMissedCalls()
                    }
                }
            }
        )

        binding.mainTabsHolder.beGoneIf(binding.mainTabsHolder.tabCount == 1)
        storedShowTabs = config.showTabs
        storedStartNameWithSurname = config.startNameWithSurname
    }

    private fun getTabIcon(position: Int): Drawable {
        val drawableId = when (position) {
            0 -> R.drawable.ic_person_vector
            else -> R.drawable.ic_clock_vector
        }

        return resources.getColoredDrawableWithColor(drawableId, getProperTextColor())
    }

    private fun getTabLabel(position: Int): String {
        val stringId = when (position) {
            0 -> R.string.contacts_tab
            else -> R.string.call_history_tab
        }

        return resources.getString(stringId)
    }

    private fun refreshItems(openLastTab: Boolean = false) {
        if (isDestroyed || isFinishing) {
            return
        }

        binding.apply {
            if (viewPager.adapter == null) {
                viewPager.adapter = ViewPagerAdapter(this@MainActivity)
                viewPager.currentItem = if (openLastTab) config.lastUsedViewPagerPage else getDefaultTab()
                viewPager.onGlobalLayout {
                    refreshFragments()
                }
            } else {
                refreshFragments()
            }
        }
    }

    private fun launchDialpad() {
        Intent(applicationContext, DialpadActivity::class.java).apply {
            startActivity(this)
        }
    }

    fun refreshFragments() {
        val contactsFragment = getContactsFragment()
        if (contactsFragment != null) {
            contactsFragment.refreshItems()
        } else {
            cacheContacts()
        }
        getRecentsFragment()?.refreshItems()
    }

    fun updateCachedContacts(contacts: List<Contact>) {
        cachedContacts.clear()
        cachedContacts.addAll(contacts)
    }

    private fun getAllFragments(): ArrayList<MyViewPagerFragment<*>?> {
        val showTabs = config.showTabs
        val fragments = arrayListOf<MyViewPagerFragment<*>?>()

        if (showTabs and TAB_CONTACTS > 0) {
            fragments.add(getContactsFragment())
        }

        if (showTabs and TAB_CALL_HISTORY > 0) {
            fragments.add(getRecentsFragment())
        }

        return fragments
    }

    private fun getCurrentFragment(): MyViewPagerFragment<*>? = getAllFragments().getOrNull(binding.viewPager.currentItem)

    private fun getContactsFragment(): ContactsFragment? = findViewById(R.id.contacts_fragment)

    private fun getRecentsFragment(): RecentsFragment? = findViewById(R.id.recents_fragment)

    private fun getDefaultTab(): Int {
        val showTabsMask = config.showTabs
        return when (config.defaultTab) {
            TAB_LAST_USED -> if (config.lastUsedViewPagerPage < binding.mainTabsHolder.tabCount) config.lastUsedViewPagerPage else 0
            TAB_CONTACTS -> 0
            else -> {
                if (showTabsMask and TAB_CALL_HISTORY > 0) {
                    if (showTabsMask and TAB_CONTACTS > 0) 1 else 0
                } else {
                    0
                }
            }
        }
    }

    private fun launchSettings() {
        hideKeyboard()
        startActivity(Intent(applicationContext, SettingsActivity::class.java))
    }

    private fun launchAbout() {
        hideKeyboard()
        startActivity(Intent(applicationContext, AboutActivity::class.java))
    }

    private fun showSortingDialog(showCustomSorting: Boolean) {
        ChangeSortingDialog(this, showCustomSorting) {
            getContactsFragment()?.refreshItems(invalidate = true) {
                if (binding.mainMenu.isSearchOpen) {
                    getCurrentFragment()?.onSearchQueryChanged(binding.mainMenu.getCurrentQuery())
                }
            }
        }
    }

    private fun showFilterDialog() {
        FilterContactSourcesDialog(this) {
            getContactsFragment()?.refreshItems(invalidate = true) {
                if (binding.mainMenu.isSearchOpen) {
                    getCurrentFragment()?.onSearchQueryChanged(binding.mainMenu.getCurrentQuery())
                }
            }

            getRecentsFragment()?.refreshItems(invalidate = true) {
                if (binding.mainMenu.isSearchOpen) {
                    getCurrentFragment()?.onSearchQueryChanged(binding.mainMenu.getCurrentQuery())
                }
            }
        }
    }

    fun cacheContacts() {
        FastContactsLoader.getContacts(this) { contacts ->
            try {
                updateCachedContacts(contacts)
            } catch (ignored: Exception) {
            }
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun refreshCallLog(event: Events.RefreshCallLog) {
        SwipeActionCallback.resetPendingSwipeState()
        getRecentsFragment()?.refreshItems()
    }
}
