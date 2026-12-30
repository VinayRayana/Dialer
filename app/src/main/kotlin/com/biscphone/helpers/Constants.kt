package com.biscphone.helpers

import com.biscphone.commons.helpers.TAB_CALL_HISTORY
import com.biscphone.commons.helpers.TAB_CONTACTS
import com.biscphone.commons.helpers.TAB_FAVORITES

// shared prefs
const val SPEED_DIAL = "speed_dial"
const val REMEMBER_SIM_PREFIX = "remember_sim_"
const val GROUP_SUBSEQUENT_CALLS = "group_subsequent_calls"
const val OPEN_DIAL_PAD_AT_LAUNCH = "open_dial_pad_at_launch"
const val DISABLE_PROXIMITY_SENSOR = "disable_proximity_sensor"
const val DISABLE_SWIPE_TO_ANSWER = "disable_swipe_to_answer"
const val SHOW_TABS = "show_tabs"
const val FAVORITES_CONTACTS_ORDER = "favorites_contacts_order"
const val FAVORITES_CUSTOM_ORDER_SELECTED = "favorites_custom_order_selected"
const val WAS_OVERLAY_SNACKBAR_CONFIRMED = "was_overlay_snackbar_confirmed"
const val DIALPAD_VIBRATION = "dialpad_vibration"
const val DIALPAD_BEEPS = "dialpad_beeps"
const val HIDE_DIALPAD_NUMBERS = "hide_dialpad_numbers"
const val ALWAYS_SHOW_FULLSCREEN = "always_show_fullscreen"
const val BISCUIT_BREAKER_UNLOCKED = "biscuit_breaker_unlocked"
const val BISCUITS_BROKEN_COUNT = "biscuits_broken_count"
const val TOASTED_BISCUIT_THEME_ACTIVE = "toasted_biscuit_theme_active"
const val PRE_BISCUIT_PRIMARY_COLOR = "pre_biscuit_primary_color"
const val HAS_SEEN_TUTORIAL = "has_seen_tutorial"
const val TOASTED_BISCUIT_COLOR = 0xFFF2C58B.toInt()

const val ALL_TABS_MASK = TAB_CONTACTS or TAB_CALL_HISTORY

val tabsList = arrayListOf(TAB_CONTACTS, TAB_CALL_HISTORY)

private const val PATH = "com.biscphone.action."
const val ACCEPT_CALL = PATH + "ACCEPT_CALL"
const val DECLINE_CALL = PATH + "DECLINE_CALL"

const val DIALPAD_TONE_LENGTH_MS = 150L // The length of DTMF tones in milliseconds
