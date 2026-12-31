package com.biscphone.activities

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import com.biscphone.commons.activities.ManageBlockedNumbersActivity
import com.biscphone.commons.dialogs.ChangeDateTimeFormatDialog
import com.biscphone.commons.dialogs.RadioGroupDialog
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.beVisibleIf
import com.biscphone.commons.extensions.getAlertDialogBuilder
import com.biscphone.commons.extensions.getColorStateList
import com.biscphone.commons.extensions.getFilenameFromUri
import com.biscphone.commons.extensions.getFontSizeText
import com.biscphone.commons.extensions.getProperBackgroundColor
import com.biscphone.commons.extensions.getProperPrimaryColor
import com.biscphone.commons.extensions.getProperTextColor
import com.biscphone.commons.extensions.isFontFile
import com.biscphone.commons.extensions.setupDialogStuff
import com.biscphone.commons.extensions.showErrorToast
import com.biscphone.commons.extensions.toast
import com.biscphone.commons.extensions.updateTextColors
import com.biscphone.commons.extensions.viewBinding
import com.biscphone.commons.helpers.FONT_SIZE_EXTRA_LARGE
import com.biscphone.commons.helpers.FONT_SIZE_LARGE
import com.biscphone.commons.helpers.FONT_SIZE_MEDIUM
import com.biscphone.commons.helpers.FONT_SIZE_SMALL
import com.biscphone.commons.helpers.FONT_TYPE_BISCPHONE
import com.biscphone.commons.helpers.FONT_TYPE_CUSTOM
import com.biscphone.commons.helpers.FONT_TYPE_MONOSPACE
import com.biscphone.commons.helpers.FONT_TYPE_SYSTEM_DEFAULT
import com.biscphone.commons.helpers.FontHelper
import com.biscphone.commons.helpers.NavigationIcon
import java.io.File
import com.biscphone.commons.helpers.ON_CLICK_CALL_CONTACT
import com.biscphone.commons.helpers.ON_CLICK_VIEW_CONTACT
import com.biscphone.commons.helpers.TAB_CALL_HISTORY
import com.biscphone.commons.helpers.TAB_CONTACTS
import com.biscphone.commons.helpers.TAB_FAVORITES
import com.biscphone.commons.helpers.TAB_LAST_USED
import com.biscphone.commons.helpers.isNougatPlus
import com.biscphone.commons.helpers.isQPlus
import com.biscphone.commons.helpers.isTiramisuPlus
import com.biscphone.commons.models.RadioItem
import com.biscphone.R
import com.biscphone.databinding.ActivitySettingsBinding
import com.biscphone.dialogs.ExportCallHistoryDialog
import com.biscphone.dialogs.ManageVisibleTabsDialog
import com.biscphone.extensions.canLaunchAccountsConfiguration
import com.biscphone.extensions.config
import com.biscphone.extensions.launchAccountsConfiguration
import com.biscphone.helpers.RecentsHelper
import com.biscphone.models.Events
import com.biscphone.models.RecentCall
import org.greenrobot.eventbus.EventBus
import java.util.Locale
import kotlin.system.exitProcess

class SettingsActivity : SimpleActivity() {
    companion object {
        private const val CALL_HISTORY_FILE_TYPE = "application/json"
        private val IMPORT_CALL_HISTORY_FILE_TYPES = buildList {
            add("application/json")
            if (!isQPlus()) {
                // Fallback MIME type for older Android versions
                add("application/octet-stream")
            }
        }
    }

    private val binding by viewBinding(ActivitySettingsBinding::inflate)
    private val getContent =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                toast(R.string.importing)
                importCallHistory(uri)
            }
        }

    private val saveDocument = registerForActivityResult(ActivityResultContracts.CreateDocument(CALL_HISTORY_FILE_TYPE)) { uri ->
        if (uri != null) {
            toast(R.string.exporting)
            RecentsHelper(this).getRecentCalls(queryLimit = Int.MAX_VALUE) { recents ->
                exportCallHistory(recents, uri)
            }
        }
    }

    private val fontFilePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { handleFontFileSelected(it) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupOptionsMenu()
        refreshMenuItems()

        binding.apply {
            setupEdgeToEdge(padBottomSystem = listOf(settingsNestedScrollview))
            setupMaterialScrollListener(binding.settingsNestedScrollview, binding.settingsAppbar)
        }
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.settingsAppbar, NavigationIcon.Arrow, topBarColor = getProperBackgroundColor())

        setupCustomizeColors()
        setupUseEnglish()
        setupLanguage()
        setupPermissions()
        setupManageBlockedNumbers()
        setupManageSpeedDial()
        setupChangeDateTimeFormat()
        setupFontSize()
        setupFont()
        setupManageShownTabs()
        setupDefaultTab()
        setupOnContactClick()
        setupDialPadOpen()
        setupGroupSubsequentCalls()
        setupStartNameWithSurname()
        setupFormatPhoneNumbers()
        setupDialpadVibrations()
        setupDialpadNumbers()
        setupDialpadBeeps()
        setupShowCallConfirmation()
        setupDisableProximitySensor()
        setupDisableSwipeToAnswer()
        setupAlwaysShowFullscreen()
        setupCallsExport()
        setupCallsImport()
        setupClearCallHistory()
        updateTextColors(binding.settingsHolder)
        binding.settingsClearCallHistory.setTextColor(getColor(R.color.pastel_coral))

        binding.apply {
            arrayOf(
                settingsColorCustomizationSectionLabel,
                settingsGeneralSettingsLabel,
                settingsStartupLabel,
                settingsCallsLabel,
                settingsDialpadSectionLabel,
                settingsMigrationSectionLabel
            ).forEach {
                it.setTextColor(getProperPrimaryColor())
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        updateMenuItemColors(menu)
        return super.onCreateOptionsMenu(menu)
    }

    private fun setupOptionsMenu() {
        binding.settingsToolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.calling_accounts -> launchAccountsConfiguration()
                else -> return@setOnMenuItemClickListener false
            }
            return@setOnMenuItemClickListener true
        }
    }

    private fun refreshMenuItems() {
        binding.settingsToolbar.menu.apply {
            findItem(R.id.calling_accounts).isVisible = canLaunchAccountsConfiguration()
        }
    }

    private fun setupCustomizeColors() {
        binding.settingsColorCustomizationHolder.setOnClickListener {
            startCustomizationActivity()
        }
    }

    private fun setupUseEnglish() {
        binding.apply {
            settingsUseEnglishHolder.beVisibleIf((config.wasUseEnglishToggled || Locale.getDefault().language != "en") && !isTiramisuPlus())
            settingsUseEnglish.isChecked = config.useEnglish
            settingsUseEnglishHolder.setOnClickListener {
                settingsUseEnglish.toggle()
                config.useEnglish = settingsUseEnglish.isChecked
                exitProcess(0)
            }
        }
    }

    private fun setupLanguage() {
        binding.apply {
            settingsLanguage.text = Locale.getDefault().displayLanguage
            settingsLanguageHolder.beVisibleIf(isTiramisuPlus())
            settingsLanguageHolder.setOnClickListener {
                launchChangeAppLanguageIntent()
            }
        }
    }

    private fun setupPermissions() {
        binding.apply {
            val allGranted = PermissionsActivity.hasAllRequiredPermissions(this@SettingsActivity)
            settingsPermissionsStatus.text = getString(
                if (allGranted) R.string.settings_permissions_all_granted
                else R.string.settings_permissions_action_needed
            )
            settingsPermissionsHolder.setOnClickListener {
                Intent(this@SettingsActivity, PermissionsActivity::class.java).apply {
                    putExtra(PermissionsActivity.EXTRA_FROM_SETTINGS, true)
                    startActivity(this)
                }
            }
        }
    }

    private fun setupManageBlockedNumbers() {
        binding.apply {
            settingsManageBlockedNumbersLabel.text = getString(R.string.manage_blocked_numbers)
            settingsManageBlockedNumbersHolder.beVisibleIf(isNougatPlus())
            settingsManageBlockedNumbersHolder.setOnClickListener {
                Intent(this@SettingsActivity, ManageBlockedNumbersActivity::class.java).apply {
                    startActivity(this)
                }
            }
        }
    }

    private fun setupManageSpeedDial() {
        binding.settingsManageSpeedDialHolder.setOnClickListener {
            Intent(this, ManageSpeedDialActivity::class.java).apply {
                startActivity(this)
            }
        }
    }

    private fun setupChangeDateTimeFormat() {
        binding.settingsChangeDateTimeFormatHolder.setOnClickListener {
            ChangeDateTimeFormatDialog(this) {}
        }
    }

    private fun setupFontSize() {
        binding.settingsFontSize.text = getFontSizeText()
        binding.settingsFontSizeHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(FONT_SIZE_SMALL, getString(R.string.small)),
                RadioItem(FONT_SIZE_MEDIUM, getString(R.string.medium)),
                RadioItem(FONT_SIZE_LARGE, getString(R.string.large)),
                RadioItem(FONT_SIZE_EXTRA_LARGE, getString(R.string.extra_large))
            )

            RadioGroupDialog(this@SettingsActivity, items, config.fontSize) {
                config.fontSize = it as Int
                binding.settingsFontSize.text = getFontSizeText()
            }
        }
    }

    private fun setupFont() {
        binding.settingsFont.text = FontHelper.getFontDisplayName(this)
        binding.settingsFontHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(FONT_TYPE_BISCPHONE, getString(com.biscphone.commons.R.string.font_space_grotesk)),
                RadioItem(FONT_TYPE_SYSTEM_DEFAULT, getString(com.biscphone.commons.R.string.system_default)),
                RadioItem(FONT_TYPE_MONOSPACE, getString(com.biscphone.commons.R.string.font_monospace)),
                RadioItem(FONT_TYPE_CUSTOM, getString(com.biscphone.commons.R.string.select_font_file))
            )

            RadioGroupDialog(this@SettingsActivity, items, baseConfig.fontType) { selected ->
                val selectedType = selected as Int
                if (selectedType == FONT_TYPE_CUSTOM) {
                    openFontFilePicker()
                } else {
                    baseConfig.fontType = selectedType
                    baseConfig.fontName = ""
                    FontHelper.clearCache()
                    recreate()
                }
            }
        }
    }

    private fun openFontFilePicker() {
        try {
            fontFilePicker.launch(
                arrayOf(
                    "font/ttf",
                    "font/otf",
                    "application/x-font-ttf",
                    "application/x-font-otf",
                    "*/*"
                )
            )
        } catch (_: ActivityNotFoundException) {
            toast(com.biscphone.commons.R.string.system_service_disabled)
        }
    }

    private fun handleFontFileSelected(uri: Uri) {
        try {
            val rawName = getFilenameFromUri(uri)
            val fileName = FontHelper.sanitizeFontFileName(rawName)
            if (fileName == null || !fileName.isFontFile()) {
                toast(com.biscphone.commons.R.string.invalid_font_file)
                return
            }

            val fontData = contentResolver.openInputStream(uri)?.use {
                FontHelper.readBoundedBytes(it)
            }
            if (fontData == null || fontData.isEmpty()) {
                toast(com.biscphone.commons.R.string.invalid_font_file)
                return
            }

            val ext = if (fileName.lowercase().endsWith(".otf")) ".otf" else ".ttf"
            val tempFile = File.createTempFile("font_verify_", ext, cacheDir)
            try {
                tempFile.writeBytes(fontData)
                Typeface.createFromFile(tempFile)
            } catch (_: Exception) {
                toast(com.biscphone.commons.R.string.invalid_font_file)
                return
            } finally {
                tempFile.delete()
            }

            if (FontHelper.saveFontData(this, fontData, fileName)) {
                baseConfig.fontType = FONT_TYPE_CUSTOM
                baseConfig.fontName = fileName
                FontHelper.clearCache()
                recreate()
            } else {
                toast(com.biscphone.commons.R.string.invalid_font_file)
            }
        } catch (_: Exception) {
            toast(com.biscphone.commons.R.string.invalid_font_file)
        }
    }

    private fun setupManageShownTabs() {
        binding.settingsManageTabsHolder.setOnClickListener {
            ManageVisibleTabsDialog(this)
        }
    }

    private fun setupDefaultTab() {
        binding.settingsDefaultTab.text = getDefaultTabText()
        binding.settingsDefaultTabHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(TAB_CONTACTS, getString(R.string.contacts_tab)),
                RadioItem(TAB_CALL_HISTORY, getString(R.string.call_history_tab)),
                RadioItem(TAB_LAST_USED, getString(R.string.last_used_tab))
            )

            RadioGroupDialog(this@SettingsActivity, items, config.defaultTab) {
                config.defaultTab = it as Int
                binding.settingsDefaultTab.text = getDefaultTabText()
            }
        }
    }

    private fun getDefaultTabText() = getString(
        when (baseConfig.defaultTab) {
            TAB_CONTACTS -> R.string.contacts_tab
            TAB_CALL_HISTORY -> R.string.call_history_tab
            else -> R.string.last_used_tab
        }
    )

    private fun setupOnContactClick() {
        binding.settingsOnContactClick.text = getOnContactClickText()
        binding.settingsOnContactClickHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(ON_CLICK_CALL_CONTACT, getString(com.biscphone.commons.R.string.call_contact)),
                RadioItem(ON_CLICK_VIEW_CONTACT, getString(com.biscphone.commons.R.string.view_contact))
            )

            RadioGroupDialog(this@SettingsActivity, items, config.onContactClick) {
                config.onContactClick = it as Int
                binding.settingsOnContactClick.text = getOnContactClickText()
            }
        }
    }

    private fun getOnContactClickText() = getString(
        when (config.onContactClick) {
            ON_CLICK_CALL_CONTACT -> com.biscphone.commons.R.string.call_contact
            else -> com.biscphone.commons.R.string.view_contact
        }
    )

    private fun setupDialPadOpen() {
        binding.apply {
            settingsOpenDialpadAtLaunch.isChecked = config.openDialPadAtLaunch
            settingsOpenDialpadAtLaunchHolder.setOnClickListener {
                settingsOpenDialpadAtLaunch.toggle()
                config.openDialPadAtLaunch = settingsOpenDialpadAtLaunch.isChecked
            }
        }
    }

    private fun setupGroupSubsequentCalls() {
        binding.apply {
            settingsGroupSubsequentCalls.isChecked = config.groupSubsequentCalls
            settingsGroupSubsequentCallsHolder.setOnClickListener {
                settingsGroupSubsequentCalls.toggle()
                config.groupSubsequentCalls = settingsGroupSubsequentCalls.isChecked
            }
        }
    }

    private fun setupStartNameWithSurname() {
        binding.apply {
            settingsStartNameWithSurname.isChecked = config.startNameWithSurname
            settingsStartNameWithSurnameHolder.setOnClickListener {
                settingsStartNameWithSurname.toggle()
                config.startNameWithSurname = settingsStartNameWithSurname.isChecked
            }
        }
    }

    private fun setupFormatPhoneNumbers() {
        binding.settingsFormatPhoneNumbers.isChecked = config.formatPhoneNumbers
        binding.settingsFormatPhoneNumbersHolder.setOnClickListener {
            binding.settingsFormatPhoneNumbers.toggle()
            config.formatPhoneNumbers = binding.settingsFormatPhoneNumbers.isChecked
        }
    }

    private fun setupDialpadVibrations() {
        binding.apply {
            settingsDialpadVibration.isChecked = config.dialpadVibration
            settingsDialpadVibrationHolder.setOnClickListener {
                settingsDialpadVibration.toggle()
                config.dialpadVibration = settingsDialpadVibration.isChecked
            }
        }
    }

    private fun setupDialpadNumbers() {
        binding.apply {
            settingsHideDialpadNumbers.isChecked = config.hideDialpadNumbers
            settingsHideDialpadNumbersHolder.setOnClickListener {
                settingsHideDialpadNumbers.toggle()
                config.hideDialpadNumbers = settingsHideDialpadNumbers.isChecked
            }
        }
    }

    private fun setupDialpadBeeps() {
        binding.apply {
            settingsDialpadBeeps.isChecked = config.dialpadBeeps
            settingsDialpadBeepsHolder.setOnClickListener {
                settingsDialpadBeeps.toggle()
                config.dialpadBeeps = settingsDialpadBeeps.isChecked
            }
        }
    }

    private fun setupShowCallConfirmation() {
        binding.apply {
            settingsShowCallConfirmation.isChecked = config.showCallConfirmation
            settingsShowCallConfirmationHolder.setOnClickListener {
                settingsShowCallConfirmation.toggle()
                config.showCallConfirmation = settingsShowCallConfirmation.isChecked
            }
        }
    }

    private fun setupDisableProximitySensor() {
        binding.apply {
            settingsDisableProximitySensor.isChecked = config.disableProximitySensor
            settingsDisableProximitySensorHolder.setOnClickListener {
                settingsDisableProximitySensor.toggle()
                config.disableProximitySensor = settingsDisableProximitySensor.isChecked
            }
        }
    }

    private fun setupDisableSwipeToAnswer() {
        binding.apply {
            settingsDisableSwipeToAnswer.isChecked = config.disableSwipeToAnswer
            settingsDisableSwipeToAnswerHolder.setOnClickListener {
                settingsDisableSwipeToAnswer.toggle()
                config.disableSwipeToAnswer = settingsDisableSwipeToAnswer.isChecked
            }
        }
    }

    private fun setupAlwaysShowFullscreen() {
        binding.apply {
            settingsAlwaysShowFullscreen.isChecked = config.alwaysShowFullscreen
            settingsAlwaysShowFullscreenHolder.setOnClickListener {
                settingsAlwaysShowFullscreen.toggle()
                config.alwaysShowFullscreen = settingsAlwaysShowFullscreen.isChecked
            }
        }
    }

    private fun setupCallsExport() {
        binding.settingsExportCallsHolder.setOnClickListener {
            ExportCallHistoryDialog(this) { filename ->
                saveDocument.launch("$filename.json")
            }
        }
    }

    private fun setupCallsImport() {
        binding.settingsImportCallsHolder.setOnClickListener {
            getContent.launch(IMPORT_CALL_HISTORY_FILE_TYPES.toTypedArray())
        }
    }

    private fun setupClearCallHistory() {
        binding.settingsClearCallHistoryHolder.setOnClickListener {
            showClearCallHistoryVerificationDialog()
        }
    }

    private fun showClearCallHistoryVerificationDialog() {
        val density = resources.displayMetrics.density
        val padH = (24 * density).toInt()
        val padTop = (14 * density).toInt()
        val padBottom = (4 * density).toInt()
        val textColor = getProperTextColor()
        val coralColor = getColor(R.color.pastel_coral)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padTop, padH, padBottom)
        }

        val messageView = com.biscphone.commons.views.MyTextView(this).apply {
            text = "${getString(R.string.clear_history_confirmation)}\n\n${getString(R.string.cannot_be_undone)}"
            setTextColor(textColor)
            textSize = 14f
        }
        container.addView(messageView)

        val checkBox = com.biscphone.commons.views.MyAppCompatCheckbox(this).apply {
            text = getString(R.string.clear_call_history_checkbox_confirm)
            setTextColor(textColor)
            buttonTintList = coralColor.getColorStateList()
            textSize = 13.5f
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = (14 * density).toInt()
            layoutParams = lp
        }
        container.addView(checkBox)

        getAlertDialogBuilder()
            .setPositiveButton(R.string.clear_call_history_action, null)
            .setNegativeButton(com.biscphone.commons.R.string.cancel, null)
            .apply {
                setupDialogStuff(container, this, R.string.clear_call_history) { alertDialog ->
                    val positiveBtn = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE)
                    positiveBtn.isEnabled = false
                    positiveBtn.alpha = 0.38f
                    positiveBtn.setTextColor(coralColor)

                    checkBox.setOnCheckedChangeListener { _, isChecked ->
                        positiveBtn.isEnabled = isChecked
                        positiveBtn.alpha = if (isChecked) 1f else 0.38f
                    }

                    positiveBtn.setOnClickListener {
                        if (!checkBox.isChecked) return@setOnClickListener
                        alertDialog.dismiss()
                        RecentsHelper(this@SettingsActivity).removeAllRecentCalls(this@SettingsActivity) {
                            EventBus.getDefault().post(Events.RefreshCallLog)
                            runOnUiThread {
                                toast(R.string.call_history_cleared)
                            }
                        }
                    }
                }
            }
    }

    private fun importCallHistory(uri: Uri) {
        com.biscphone.commons.helpers.ensureBackgroundThread {
            try {
                val maxImportBytes = 20 * 1024 * 1024 // 20 MB cap
                val rawBytes = contentResolver.openInputStream(uri)?.use { inputStream ->
                    FontHelper.readBoundedBytes(inputStream, maxImportBytes)
                }
                if (rawBytes == null) {
                    toast(R.string.invalid_file_format)
                    return@ensureBackgroundThread
                }

                val jsonString = rawBytes.toString(Charsets.UTF_8)
                val parser = Json { ignoreUnknownKeys = true }
                val objects = parser.decodeFromString<List<RecentCall>>(jsonString)
                    .take(50_000)
                    .map { call ->
                        call.copy(
                            phoneNumber = call.phoneNumber.take(64),
                            name = call.name.take(256),
                            duration = call.duration.coerceAtLeast(0),
                            startTS = call.startTS.coerceAtLeast(0L)
                        )
                    }

                if (objects.isEmpty()) {
                    toast(R.string.no_entries_for_importing)
                    return@ensureBackgroundThread
                }

                runOnUiThread {
                    RecentsHelper(this).restoreRecentCalls(this, objects) {
                        toast(R.string.importing_successful)
                    }
                }
            } catch (_: SerializationException) {
                toast(R.string.invalid_file_format)
            } catch (_: IllegalArgumentException) {
                toast(R.string.invalid_file_format)
            } catch (e: Exception) {
                showErrorToast(e)
            }
        }
    }

    private fun exportCallHistory(recents: List<RecentCall>, uri: Uri) {
        if (recents.isEmpty()) {
            toast(R.string.no_entries_for_exporting)
        } else {
            try {
                val outputStream = contentResolver.openOutputStream(uri)!!

                val jsonString = Json.encodeToString(recents)
                outputStream.use {
                    it.write(jsonString.toByteArray())
                }
                toast(R.string.exporting_successful)
            } catch (e: Exception) {
                showErrorToast(e)
            }
        }
    }
}
