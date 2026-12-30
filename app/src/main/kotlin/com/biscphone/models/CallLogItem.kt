package com.biscphone.models

sealed class CallLogItem {
    data class Date(
        val timestamp: Long,
        val dayCode: String,
    ) : CallLogItem()

    fun getItemId(): Int {
        return when (this) {
            is Date -> -(dayCode.replace("-", "").toIntOrNull() ?: ((dayCode.hashCode() and 0x7FFFFFFF).coerceAtLeast(2)))
            is RecentCall -> id
        }
    }
}
