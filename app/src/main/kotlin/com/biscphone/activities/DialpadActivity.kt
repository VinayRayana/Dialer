package com.biscphone.activities

import android.annotation.SuppressLint
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Telephony.Sms.Intents.SECRET_CODE_ACTION
import android.telephony.TelephonyManager
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.res.ResourcesCompat
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.biscphone.commons.extensions.applyColorFilter
import com.biscphone.commons.extensions.beVisibleIf
import com.biscphone.commons.extensions.getColorStateList
import com.biscphone.commons.extensions.getColoredDrawableWithColor
import com.biscphone.commons.extensions.getContrastColor
import com.biscphone.commons.extensions.getMyContactsCursor
import com.biscphone.commons.extensions.getProperBackgroundColor
import com.biscphone.commons.extensions.getProperPrimaryColor
import com.biscphone.commons.extensions.getProperTextColor
import com.biscphone.commons.extensions.isDefaultDialer
import com.biscphone.commons.extensions.normalizeString
import com.biscphone.commons.extensions.onTextChangeListener
import com.biscphone.commons.extensions.performHapticFeedback
import com.biscphone.commons.extensions.updateTextColors
import com.biscphone.commons.extensions.value
import com.biscphone.commons.extensions.viewBinding
import com.biscphone.commons.helpers.ContactsHelper
import com.biscphone.commons.helpers.KeypadHelper
import com.biscphone.commons.helpers.LOWER_ALPHA_INT
import com.biscphone.commons.helpers.MyContactsContentProvider
import com.biscphone.commons.helpers.NavigationIcon
import com.biscphone.commons.helpers.REQUEST_CODE_SET_DEFAULT_DIALER
import com.biscphone.commons.helpers.isOreoPlus
import com.biscphone.commons.models.contacts.Contact
import com.biscphone.R
import com.biscphone.adapters.ContactsAdapter
import com.biscphone.databinding.ActivityDialpadBinding
import com.biscphone.extensions.addCharacter
import com.biscphone.extensions.areMultipleSIMsAvailable
import com.biscphone.extensions.boundingBox
import com.biscphone.extensions.config
import com.biscphone.extensions.disableKeyboard
import com.biscphone.extensions.getKeyEvent
import com.biscphone.extensions.setupWithContacts
import com.biscphone.extensions.startAddContactIntent
import com.biscphone.extensions.startCallWithConfirmationCheck
import com.biscphone.extensions.startContactDetailsIntent
import com.biscphone.helpers.DIALPAD_TONE_LENGTH_MS
import com.biscphone.helpers.RecentsHelper
import com.biscphone.helpers.ToneGeneratorHelper
import com.biscphone.models.SpeedDial
import java.util.Locale
import kotlin.math.roundToInt

class DialpadActivity : SimpleActivity() {
    companion object {
        const val EXTRA_IS_ADD_CALL = "extra_is_add_call"
    }

    private val binding by viewBinding(ActivityDialpadBinding::inflate)
    private var isAddCallMode = false
    private var isApplyingExternalIntent = false

    private var allContacts = ArrayList<Contact>()
    private var t9NameIndex = HashMap<Int, String>()
    private var dialpadAdapter: ContactsAdapter? = null
    private var speedDialValues = ArrayList<SpeedDial>()
    private var toneGeneratorHelper: ToneGeneratorHelper? = null
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val longPressHandler = Handler(Looper.getMainLooper())
    private val pressedKeys = mutableSetOf<Char>()

    private var hasRussianLocale = false
    private val russianCharsMap by lazy {
        hashMapOf(
            'а' to 2, 'б' to 2, 'в' to 2, 'г' to 2,
            'д' to 3, 'е' to 3, 'ё' to 3, 'ж' to 3, 'з' to 3,
            'и' to 4, 'й' to 4, 'к' to 4, 'л' to 4,
            'м' to 5, 'н' to 5, 'о' to 5, 'п' to 5,
            'р' to 6, 'с' to 6, 'т' to 6, 'у' to 6,
            'ф' to 7, 'х' to 7, 'ц' to 7, 'ч' to 7,
            'ш' to 8, 'щ' to 8, 'ъ' to 8, 'ы' to 8,
            'ь' to 9, 'э' to 9, 'ю' to 9, 'я' to 9
        )
    }

    @Suppress("LongMethod")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        isAddCallMode = intent.getBooleanExtra(EXTRA_IS_ADD_CALL, false)
        hasRussianLocale = Locale.getDefault().language == "ru"

        binding.apply {
            setupEdgeToEdge(
                padBottomImeAndSystem = listOf(dialpadList, dialpadHolder)
            )
            setupMaterialScrollListener(binding.dialpadList, binding.dialpadAppbar)
        }

        binding.dialpadWrapper.apply {
            if (config.hideDialpadNumbers) {
                dialpad1Holder.isVisible = false
                dialpad2Holder.isVisible = false
                dialpad3Holder.isVisible = false
                dialpad4Holder.isVisible = false
                dialpad5Holder.isVisible = false
                dialpad6Holder.isVisible = false
                dialpad7Holder.isVisible = false
                dialpad8Holder.isVisible = false
                dialpad9Holder.isVisible = false
                dialpadPlusHolder.isVisible = true
                dialpad0Holder.visibility = View.INVISIBLE
            }
        }

        setupOptionsMenu()
        speedDialValues = config.getSpeedDialValues()
        toneGeneratorHelper = ToneGeneratorHelper(this, DIALPAD_TONE_LENGTH_MS)

        binding.dialpadWrapper.apply {
            if (hasRussianLocale) {
                dialpad2Letters.append("\nАБВГ")
                dialpad3Letters.append("\nДЕЁЖЗ")
                dialpad4Letters.append("\nИЙКЛ")
                dialpad5Letters.append("\nМНОП")
                dialpad6Letters.append("\nРСТУ")
                dialpad7Letters.append("\nФХЦЧ")
                dialpad8Letters.append("\nШЩЪЫ")
                dialpad9Letters.append("\nЬЭЮЯ")

                val fontSize = resources.getDimension(R.dimen.small_text_size)
                arrayOf(
                    dialpad2Letters,
                    dialpad3Letters,
                    dialpad4Letters,
                    dialpad5Letters,
                    dialpad6Letters,
                    dialpad7Letters,
                    dialpad8Letters,
                    dialpad9Letters
                ).forEach {
                    it.setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize)
                }
            }

            setupCharClick(dialpad1Holder, '1')
            setupCharClick(dialpad2Holder, '2')
            setupCharClick(dialpad3Holder, '3')
            setupCharClick(dialpad4Holder, '4')
            setupCharClick(dialpad5Holder, '5')
            setupCharClick(dialpad6Holder, '6')
            setupCharClick(dialpad7Holder, '7')
            setupCharClick(dialpad8Holder, '8')
            setupCharClick(dialpad9Holder, '9')
            setupCharClick(dialpad0Holder, '0')
            setupCharClick(dialpadPlusHolder, '+', longClickable = false)
            setupCharClick(dialpadAsteriskHolder, '*', longClickable = false)
            setupCharClick(dialpadHashtagHolder, '#', longClickable = false)
        }

        binding.apply {
            dialpadClearChar.setOnClickListener { clearChar(it) }
            dialpadClearChar.setOnLongClickListener { clearInput(); true }
            dialpadCallButton.setOnClickListener { initCall(dialpadInput.value) }
            dialpadCallButton.setOnLongClickListener { initCallWithSimSelector() }
            dialpadInput.onTextChangeListener { dialpadValueChanged(it) }
            dialpadInput.requestFocus()
            dialpadInput.disableKeyboard()
        }

        com.biscphone.helpers.FastContactsLoader.getContacts(this) { allContacts ->
            gotContacts(allContacts)
        }

        val properPrimaryColor = getProperPrimaryColor()
        binding.apply {
            val callIcon = resources.getColoredDrawableWithColor(
                drawableId = R.drawable.ic_phone_vector,
                color = getColor(R.color.text_on_pastel)
            )
            dialpadCallButton.setImageDrawable(callIcon)
            dialpadCallButton.setBackgroundResource(R.drawable.bg_call_button_green)

            letterFastscroller.textColor = getProperTextColor().getColorStateList()
            letterFastscroller.pressedTextColor = properPrimaryColor
            letterFastscrollerThumb.setupWithFastScroller(letterFastscroller)
            letterFastscrollerThumb.textColor = properPrimaryColor.getContrastColor()
            letterFastscrollerThumb.thumbColor = properPrimaryColor.getColorStateList()

            // Smooth sheet rise entrance animation
            dialpadSheet.translationY = 48f
            dialpadSheet.alpha = 0f
            dialpadSheet.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(220L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
                .start()
        }
    }

    override fun onResume() {
        super.onResume()
        updateTextColors(binding.dialpadHolder)
        val primaryColor = getProperPrimaryColor()
        val textColor = getProperTextColor()
        val isToasted = config.isToastedBiscuitThemeActive

        binding.apply {
            dialpadClearChar.applyColorFilter(textColor)
            setupTopAppBar(dialpadAppbar, NavigationIcon.Arrow, topBarColor = getProperBackgroundColor())

            val callIcon = resources.getColoredDrawableWithColor(
                drawableId = R.drawable.ic_phone_vector,
                color = primaryColor.getContrastColor()
            )
            dialpadCallButton.setImageDrawable(callIcon)
            dialpadCallButton.background = com.biscphone.helpers.BiscuitEasterEgg.createAccentGradientDrawable(
                primaryColor = primaryColor,
                isOval = true
            )

            dialpadSheet.setBackgroundResource(
                if (isToasted) R.drawable.bg_dialpad_sheet_toasted else R.drawable.bg_dialpad_sheet_glass
            )

            val keyBgRes = if (isToasted) R.drawable.bg_dialpad_key_toasted else R.drawable.bg_dialpad_circle_key
            dialpadWrapper.apply {
                arrayOf(
                    dialpad0Holder, dialpad1Holder, dialpad2Holder, dialpad3Holder,
                    dialpad4Holder, dialpad5Holder, dialpad6Holder, dialpad7Holder,
                    dialpad8Holder, dialpad9Holder, dialpadAsteriskHolder, dialpadHashtagHolder,
                    dialpadPlusHolder
                ).forEach { it.setBackgroundResource(keyBgRes) }
            }

            letterFastscroller.textColor = textColor.getColorStateList()
            letterFastscroller.pressedTextColor = primaryColor
            letterFastscrollerThumb.textColor = primaryColor.getContrastColor()
            letterFastscrollerThumb.thumbColor = primaryColor.getColorStateList()
        }
    }

    private fun setupOptionsMenu() {
        binding.dialpadToolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.add_number_to_contact -> addNumberToContact()
                else -> return@setOnMenuItemClickListener false
            }
            return@setOnMenuItemClickListener true
        }
    }

    private fun checkDialIntent(): Boolean {
        val data = intent.data
        return if (
            (intent.action == Intent.ACTION_DIAL || intent.action == Intent.ACTION_VIEW)
            && data != null && data.scheme.equals("tel", ignoreCase = true)
        ) {
            val rawPart = data.schemeSpecificPart.orEmpty()
            val number = Uri.decode(rawPart)
                .filter { !it.isISOControl() }
                .take(64)
            isApplyingExternalIntent = true
            try {
                binding.dialpadInput.setText(number)
                binding.dialpadInput.setSelection(number.length)
            } finally {
                isApplyingExternalIntent = false
            }
            true
        } else {
            false
        }
    }

    private fun addNumberToContact() {
        startAddContactIntent(binding.dialpadInput.value)
    }

    private fun dialpadPressed(char: Char, view: View?) {
        binding.dialpadInput.addCharacter(char)
        maybePerformDialpadHapticFeedback(view)
    }

    private fun clearChar(view: View) {
        binding.dialpadInput.dispatchKeyEvent(binding.dialpadInput.getKeyEvent(KeyEvent.KEYCODE_DEL))
        maybePerformDialpadHapticFeedback(view)
    }

    private fun clearInput() {
        binding.dialpadInput.setText("")
    }

    private fun clearInputWithDelay() {
        lifecycleScope.launch {
            delay(1000)
            clearInput()
        }
    }

    private fun gotContacts(newContacts: ArrayList<Contact>) {
        allContacts = newContacts
        val index = HashMap<Int, String>(newContacts.size * 2)
        for (contact in newContacts) {
            var convertedName = KeypadHelper.convertKeypadLettersToDigits(
                contact.name.normalizeString()
            ).filterNot { it.isWhitespace() }
            if (hasRussianLocale) {
                val sb = StringBuilder(convertedName.length)
                for (ch in convertedName.lowercase(Locale.getDefault())) {
                    sb.append(russianCharsMap[ch]?.toString() ?: ch)
                }
                convertedName = sb.toString()
            }
            index[contact.rawId] = convertedName
        }
        t9NameIndex = index

        runOnUiThread {
            if (!checkDialIntent() && binding.dialpadInput.value.isEmpty()) {
                dialpadValueChanged("")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        toneGeneratorHelper?.release()
        longPressHandler.removeCallbacksAndMessages(null)
    }

    private fun dialpadValueChanged(text: String) {
        val len = text.length
        if (!isApplyingExternalIntent && len > 8 && text.startsWith("*#*#") && text.endsWith("#*#*")) {
            val secretCode = text.substring(4, text.length - 4)
            if (secretCode.isNotEmpty() && secretCode.all { it.isDigit() || it == '*' || it == '#' }) {
                if (isDefaultDialer()) {
                    getSystemService(TelephonyManager::class.java)?.sendDialerSpecialCode(secretCode)
                } else {
                    launchSetDefaultDialerIntent()
                }
            }
            return
        }

        dialpadAdapter?.finishActMode()

        val filtered = if (text.isEmpty()) {
            allContacts
        } else {
            val matches = ArrayList<Contact>(32)
            for (contact in allContacts) {
                val t9 = t9NameIndex[contact.rawId].orEmpty()
                if (contact.doesContainPhoneNumber(text) || t9.contains(text, true)) {
                    matches.add(contact)
                }
            }
            matches.sortWith(compareBy { !it.doesContainPhoneNumber(text) })
            matches
        }

        binding.letterFastscroller.setupWithContacts(binding.dialpadList, filtered)

        val existingAdapter = dialpadAdapter
        if (existingAdapter == null) {
            val adapter = ContactsAdapter(
                activity = this,
                contacts = filtered,
                recyclerView = binding.dialpadList,
                highlightText = text,
                itemClick = {
                    startCallWithConfirmationCheck(it as Contact)
                    clearInputWithDelay()
                },
                profileIconClick = {
                    startContactDetailsIntent(it as Contact)
                }
            )
            dialpadAdapter = adapter
            binding.dialpadList.adapter = adapter
        } else {
            existingAdapter.updateItems(filtered, text)
        }

        binding.dialpadPlaceholder.beVisibleIf(filtered.isEmpty())
        binding.dialpadList.beVisibleIf(filtered.isNotEmpty())
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        if (requestCode == REQUEST_CODE_SET_DEFAULT_DIALER && isDefaultDialer()) {
            dialpadValueChanged(binding.dialpadInput.value)
        }
    }

    private fun initCall(number: String = binding.dialpadInput.value, name: String? = null) {
        if (number.isNotEmpty()) {
            startCallWithConfirmationCheck(number, name ?: number)
            clearInputWithDelay()
        } else {
            RecentsHelper(this).getRecentCalls(queryLimit = 1) {
                val mostRecentNumber = it.firstOrNull()?.phoneNumber
                if (!mostRecentNumber.isNullOrEmpty()) {
                    runOnUiThread {
                        binding.dialpadInput.setText(mostRecentNumber)
                    }
                }
            }
        }
    }

    private fun initCallWithSimSelector(): Boolean {
        val number = binding.dialpadInput.value
        return if (areMultipleSIMsAvailable() && number.isNotEmpty()) {
            startCallWithConfirmationCheck(
                recipient = number,
                name = number,
                forceSimSelector = true
            )
            true
        } else {
            false
        }
    }

    private fun speedDial(id: Int): Boolean {
        if (binding.dialpadInput.value.length == 1) {
            val speedDial = speedDialValues.firstOrNull { it.id == id }
            if (speedDial?.isValid() == true) {
                initCall(speedDial.number, speedDial.getName(this))
                return true
            }
        }
        return false
    }

    private fun startDialpadTone(char: Char) {
        if (config.dialpadBeeps) {
            pressedKeys.add(char)
            toneGeneratorHelper?.startTone(char)
        }
    }

    private fun stopDialpadTone(char: Char) {
        if (config.dialpadBeeps) {
            if (!pressedKeys.remove(char)) return
            if (pressedKeys.isEmpty()) {
                toneGeneratorHelper?.stopTone()
            } else {
                startDialpadTone(pressedKeys.last())
            }
        }
    }

    private fun maybePerformDialpadHapticFeedback(view: View?) {
        if (config.dialpadVibration) {
            view?.performHapticFeedback()
        }
    }

    private fun performLongClick(view: View, char: Char) {
        if (char == '0') {
            clearChar(view)
            dialpadPressed('+', view)
        } else {
            val result = speedDial(char.digitToInt())
            if (result) {
                stopDialpadTone(char)
                clearChar(view)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupCharClick(view: View, char: Char, longClickable: Boolean = true) {
        view.isClickable = true
        view.isLongClickable = true
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().cancel()
                    view.animate().scaleX(0.93f).scaleY(0.93f).setDuration(65L).start()
                    dialpadPressed(char, view)
                    startDialpadTone(char)
                    if (longClickable) {
                        longPressHandler.removeCallbacksAndMessages(null)
                        longPressHandler.postDelayed({
                            performLongClick(view, char)
                        }, longPressTimeout)
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().cancel()
                    view.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(130L)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.5f))
                        .start()
                    stopDialpadTone(char)
                    if (longClickable) {
                        longPressHandler.removeCallbacksAndMessages(null)
                    }
                }

                MotionEvent.ACTION_MOVE -> {
                    val viewContainsTouchEvent = if (event.rawX.isNaN() || event.rawY.isNaN()) {
                        false
                    } else {
                        view.boundingBox.contains(event.rawX.roundToInt(), event.rawY.roundToInt())
                    }

                    if (!viewContainsTouchEvent) {
                        stopDialpadTone(char)
                        if (longClickable) {
                            longPressHandler.removeCallbacksAndMessages(null)
                        }
                    }
                }
            }
            false
        }
    }
}
