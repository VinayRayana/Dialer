package com.biscphone.commons.views

import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.widget.TextView
import android.widget.Toast
import androidx.biometric.auth.AuthPromptHost
import androidx.core.widget.TextViewCompat
import com.biscphone.commons.R
import com.biscphone.commons.databinding.TabPinBinding
import com.biscphone.commons.extensions.*
import com.biscphone.commons.helpers.MINIMUM_PIN_LENGTH
import com.biscphone.commons.helpers.PROTECTION_PIN
import com.biscphone.commons.interfaces.BaseSecurityTab
import com.biscphone.commons.interfaces.HashListener
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class PinTab(context: Context, attrs: AttributeSet) : BaseSecurityTab(context, attrs) {
    private var pin = ""

    private lateinit var binding: TabPinBinding

    override val protectionType = PROTECTION_PIN
    override val defaultTextRes = R.string.enter_pin
    override val wrongTextRes = R.string.wrong_pin
    override val titleTextView: TextView
        get() = binding.pinLockTitle

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = TabPinBinding.bind(this)

        val textColor = context.getProperTextColor()
        context.updateTextColors(binding.pinLockHolder)

        binding.pin0.setOnClickListener { addNumber("0") }
        binding.pin1.setOnClickListener { addNumber("1") }
        binding.pin2.setOnClickListener { addNumber("2") }
        binding.pin3.setOnClickListener { addNumber("3") }
        binding.pin4.setOnClickListener { addNumber("4") }
        binding.pin5.setOnClickListener { addNumber("5") }
        binding.pin6.setOnClickListener { addNumber("6") }
        binding.pin7.setOnClickListener { addNumber("7") }
        binding.pin8.setOnClickListener { addNumber("8") }
        binding.pin9.setOnClickListener { addNumber("9") }
        binding.pinC.setOnClickListener { clear() }
        binding.pinOk.setOnClickListener { confirmPIN() }
        binding.pinOk.applyColorFilter(textColor)

        TextViewCompat.setCompoundDrawableTintList(binding.pinLockTitle, ColorStateList.valueOf(textColor))
        maybeShowCountdown()
    }

    override fun initTab(
        requiredHash: String,
        listener: HashListener,
        scrollView: MyScrollView?,
        biometricPromptHost: AuthPromptHost,
        showBiometricAuthentication: Boolean
    ) {
        this.requiredHash = requiredHash
        computedHash = requiredHash
        hashListener = listener
    }

    private fun addNumber(number: String) {
        if (!isLockedOut()) {
            if (pin.length < 10) {
                pin += number
                updatePinCode()
            }
        }

        performHapticFeedback()
    }

    private fun clear() {
        if (pin.isNotEmpty()) {
            pin = pin.substring(0, pin.length - 1)
            updatePinCode()
        }
        performHapticFeedback()
    }

    private fun confirmPIN() {
        if (!isLockedOut()) {
            when {
                pin.isEmpty() -> {
                    context.toast(id = R.string.please_enter_pin, length = Toast.LENGTH_LONG)
                }

                computedHash.isEmpty() && pin.length < MINIMUM_PIN_LENGTH -> {
                    resetPin()
                    context.toast(id = R.string.pin_must_be_4_digits_long, length = Toast.LENGTH_LONG)
                }

                computedHash.isEmpty() -> {
                    computedHash = hashPinSalted(pin)
                    resetPin()
                    binding.pinLockTitle.setText(R.string.repeat_pin)
                }

                verifyPin(pin, computedHash) -> {
                    onCorrectPassword()
                }

                else -> {
                    resetPin()
                    onIncorrectPassword()
                    if (requiredHash.isEmpty()) {
                        computedHash = ""
                    }
                }
            }
        }

        performHapticFeedback()
    }

    private fun resetPin() {
        pin = ""
        binding.pinLockCurrentPin.text = ""
    }

    private fun updatePinCode() {
        binding.pinLockCurrentPin.text = "*".repeat(pin.length)
    }

    private fun hashPinSalted(rawPin: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val derived = derivePbkdf2(rawPin, salt, PBKDF2_ITERATIONS)
        return "$PBKDF2_PREFIX${salt.toHex()}$${derived.toHex()}"
    }

    private fun verifyPin(rawPin: String, storedHash: String): Boolean {
        return if (storedHash.startsWith(PBKDF2_PREFIX)) {
            val parts = storedHash.removePrefix(PBKDF2_PREFIX).split('$')
            if (parts.size != 2) return false
            val salt = parts[0].hexToBytesOrNull() ?: return false
            val expected = parts[1].hexToBytesOrNull() ?: return false
            val actual = derivePbkdf2(rawPin, salt, PBKDF2_ITERATIONS)
            MessageDigest.isEqual(actual, expected)
        } else {
            // Backward compatibility for legacy unsalted SHA-1 hashes
            val legacyActual = getLegacySha1Hash(rawPin).toByteArray(Charsets.UTF_8)
            val legacyExpected = storedHash.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8)
            MessageDigest.isEqual(legacyActual, legacyExpected)
        }
    }

    private fun derivePbkdf2(rawPin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(rawPin.toCharArray(), salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun getLegacySha1Hash(rawPin: String): String {
        val messageDigest = MessageDigest.getInstance("SHA-1")
        messageDigest.update(rawPin.toByteArray(Charsets.UTF_8))
        val digest = messageDigest.digest()
        val bigInteger = BigInteger(1, digest)
        return String.format(Locale.ROOT, "%0${digest.size * 2}x", bigInteger).lowercase(Locale.ROOT)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(Locale.ROOT, it) }

    private fun String.hexToBytesOrNull(): ByteArray? {
        if (length % 2 != 0) return null
        return try {
            ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        } catch (_: NumberFormatException) {
            null
        }
    }

    companion object {
        private const val PBKDF2_PREFIX = "pbkdf2_sha256$"
        private const val PBKDF2_ITERATIONS = 120_000
    }
}
