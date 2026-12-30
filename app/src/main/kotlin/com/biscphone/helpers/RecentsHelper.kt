package com.biscphone.helpers

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.provider.CallLog.Calls
import android.provider.CallLog.Calls.PRESENTATION_UNAVAILABLE
import android.provider.CallLog.Calls.PRESENTATION_UNKNOWN
import android.telephony.PhoneNumberUtils
import com.biscphone.R
import com.biscphone.activities.SimpleActivity
import com.biscphone.commons.extensions.baseConfig
import com.biscphone.commons.extensions.getBlockedNumbers
import com.biscphone.commons.extensions.hasPermission
import com.biscphone.commons.extensions.isNumberBlocked
import com.biscphone.commons.helpers.PERMISSION_READ_CALL_LOG
import com.biscphone.commons.helpers.PERMISSION_WRITE_CALL_LOG
import com.biscphone.commons.helpers.SMT_PRIVATE
import com.biscphone.commons.helpers.ensureBackgroundThread
import com.biscphone.commons.helpers.getQuestionMarks
import com.biscphone.commons.helpers.isNougatPlus
import com.biscphone.commons.models.BlockedNumber
import com.biscphone.extensions.getAvailableSIMCardLabels
import com.biscphone.models.RecentCall
import com.biscphone.models.SIMAccount
import java.util.concurrent.Executors

class RecentsHelper(private val context: Context) {
    companion object {
        const val QUERY_LIMIT = 80
        private val recentsExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "BiscPhone-Recents").apply {
                priority = Thread.NORM_PRIORITY + 1
            }
        }
    }

    private val contentUri = Calls.CONTENT_URI

    /**
     * Fetches call history efficiently on a dedicated single-thread executor:
     * - When [refreshTopOnly] is true and [previousRecents] is non-empty, only queries the newest
     *   [queryLimit] rows (~8-15ms) and stitches them onto the already-loaded older tail, avoiding
     *   re-scanning thousands of historical rows after every call.
     * - When [queryLimit] == Int.MAX_VALUE and [previousRecents] is non-empty, only fetches rows
     *   older than the oldest already-loaded row (one-time backfill).
     */
    fun getRecentCalls(
        previousRecents: List<RecentCall> = emptyList(),
        queryLimit: Int = QUERY_LIMIT,
        refreshTopOnly: Boolean = false,
        callback: (List<RecentCall>) -> Unit,
    ) {
        if (!context.hasPermission(PERMISSION_READ_CALL_LOG)) {
            callback(emptyList())
            return
        }

        recentsExecutor.execute {
            val contactIndex = ContactLookupCache.getPhoneContactIndex(context)
            val simMap = buildSimAccountMap()
            val blockedNumbers = context.getBlockedNumbers()
            val unknownLabel = context.getString(R.string.unknown)

            val flatPrevious = if (previousRecents.isNotEmpty()) {
                val list = ArrayList<RecentCall>(previousRecents.size * 2)
                for (item in previousRecents) {
                    val grouped = item.groupedCalls
                    if (grouped != null) {
                        for (g in grouped) {
                            list.add(if (g.groupedCalls != null) g.copy(groupedCalls = null) else g)
                        }
                    } else {
                        list.add(item)
                    }
                }
                list
            } else {
                emptyList()
            }

            val combined: List<RecentCall> = when {
                flatPrevious.isEmpty() -> {
                    getRecents(
                        contactIndex = contactIndex,
                        simMap = simMap,
                        blockedNumbers = blockedNumbers,
                        unknownLabel = unknownLabel,
                        limit = queryLimit
                    )
                }

                refreshTopOnly -> {
                    // Query only the newest window (~80 rows, ~10ms) and keep older loaded rows untouched
                    val freshTop = getRecents(
                        contactIndex = contactIndex,
                        simMap = simMap,
                        blockedNumbers = blockedNumbers,
                        unknownLabel = unknownLabel,
                        limit = queryLimit
                    )
                    val cutoffTS = freshTop.lastOrNull()?.startTS
                    val olderTail = if (cutoffTS != null && freshTop.size >= (queryLimit / 2)) {
                        flatPrevious.filter { it.startTS < cutoffTS }
                    } else {
                        emptyList()
                    }
                    if (olderTail.isEmpty()) freshTop else freshTop + olderTail
                }

                else -> {
                    // One-time full backfill: grab anything newer than first and anything older than last
                    val newestTS = flatPrevious.first().startTS
                    val oldestTS = flatPrevious.last().startTS
                    val newer = getRecents(
                        contactIndex = contactIndex,
                        simMap = simMap,
                        blockedNumbers = blockedNumbers,
                        unknownLabel = unknownLabel,
                        limit = QUERY_LIMIT,
                        selection = "${Calls.DATE} > ?",
                        selectionParams = arrayOf(newestTS.toString())
                    )
                    val older = getRecents(
                        contactIndex = contactIndex,
                        simMap = simMap,
                        blockedNumbers = blockedNumbers,
                        unknownLabel = unknownLabel,
                        limit = queryLimit,
                        selection = "${Calls.DATE} < ?",
                        selectionParams = arrayOf(oldestTS.toString())
                    )
                    if (newer.isEmpty() && older.isEmpty()) flatPrevious else newer + flatPrevious + older
                }
            }

            val ignoredSources = context.baseConfig.ignoredContactSources
            val filtered = if (SMT_PRIVATE in ignoredSources && contactIndex.privateNumbers.isNotEmpty()) {
                combined.filterNot { it.phoneNumber in contactIndex.privateNumbers }
            } else {
                combined
            }

            val deduped = ArrayList<RecentCall>(filtered.size)
            val seenIds = HashSet<Int>(filtered.size * 2)
            for (call in filtered) {
                if (seenIds.add(call.id)) {
                    deduped.add(call)
                }
            }
            deduped.sortByDescending { it.startTS }
            callback(deduped)
        }
    }

    fun getGroupedRecentCalls(
        previousRecents: List<RecentCall> = emptyList(),
        queryLimit: Int = QUERY_LIMIT,
        refreshTopOnly: Boolean = false,
        callback: (List<RecentCall>) -> Unit,
    ) {
        if (!context.hasPermission(PERMISSION_READ_CALL_LOG)) {
            callback(emptyList())
            return
        }

        // Ultra-fast incremental path: only fetch newest ~40 rows and re-group the boundary,
        // leaving thousands of already-grouped older calls untouched (~6-10ms total!)
        if (refreshTopOnly && previousRecents.isNotEmpty()) {
            recentsExecutor.execute {
                val contactIndex = ContactLookupCache.getPhoneContactIndex(context)
                val simMap = buildSimAccountMap()
                val blockedNumbers = context.getBlockedNumbers()
                val unknownLabel = context.getString(R.string.unknown)
                val windowLimit = queryLimit.coerceAtMost(60)

                val freshTop = getRecents(
                    contactIndex = contactIndex,
                    simMap = simMap,
                    blockedNumbers = blockedNumbers,
                    unknownLabel = unknownLabel,
                    limit = windowLimit
                )

                val ignoredSources = context.baseConfig.ignoredContactSources
                val filteredTop = if (SMT_PRIVATE in ignoredSources && contactIndex.privateNumbers.isNotEmpty()) {
                    freshTop.filterNot { it.phoneNumber in contactIndex.privateNumbers }
                } else {
                    freshTop
                }

                val cutoffTS = filteredTop.lastOrNull()?.startTS
                if (cutoffTS == null || filteredTop.size < (windowLimit / 2)) {
                    callback(groupSubsequentCalls(filteredTop))
                    return@execute
                }

                // Keep older already-grouped items whose newest call is strictly older than cutoffTS
                // Unpack only the single boundary item if it straddles cutoffTS
                val tailStartIdx = previousRecents.indexOfFirst { it.startTS < cutoffTS }
                if (tailStartIdx == -1) {
                    callback(groupSubsequentCalls(filteredTop))
                    return@execute
                }

                val boundaryDayCode = filteredTop.last().dayCode
                val boundaryCalls = ArrayList<RecentCall>(filteredTop.size + 8)
                boundaryCalls.addAll(filteredTop)
                val seenIds = HashSet<Int>(filteredTop.size * 2)
                for (c in filteredTop) seenIds.add(c.id)

                var preservedTailStart = tailStartIdx
                while (preservedTailStart < previousRecents.size && previousRecents[preservedTailStart].dayCode == boundaryDayCode) {
                    val item = previousRecents[preservedTailStart]
                    val sub = item.groupedCalls
                    if (sub != null) {
                        for (g in sub) {
                            if (seenIds.add(g.id)) {
                                boundaryCalls.add(if (g.groupedCalls != null) g.copy(groupedCalls = null) else g)
                            }
                        }
                    } else if (seenIds.add(item.id)) {
                        boundaryCalls.add(item)
                    }
                    preservedTailStart++
                }

                boundaryCalls.sortByDescending { it.startTS }
                val regroupedHead = groupSubsequentCalls(boundaryCalls)
                val merged = ArrayList<RecentCall>(regroupedHead.size + (previousRecents.size - preservedTailStart))
                merged.addAll(regroupedHead)
                for (i in preservedTailStart until previousRecents.size) {
                    merged.add(previousRecents[i])
                }
                callback(merged)
            }
            return
        }

        getRecentCalls(previousRecents, queryLimit, refreshTopOnly) { recentCalls ->
            callback(groupSubsequentCalls(calls = recentCalls))
        }
    }

    private fun buildSimAccountMap(): HashMap<String, SIMAccount> {
        val map = HashMap<String, SIMAccount>(4)
        try {
            context.getAvailableSIMCardLabels().forEach {
                map[it.handle.id] = it
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun shouldGroupCalls(callA: RecentCall, callB: RecentCall): Boolean {
        if (callA.simID != callB.simID || callA.dayCode != callB.dayCode) return false
        val namesAreBothRealAndDifferent =
            callA.name != callB.name &&
                callA.name != callA.phoneNumber &&
                callB.name != callB.phoneNumber
        if (namesAreBothRealAndDifferent) return false

        // Fast-path exact string equality before expensive PhoneNumberUtils.compare
        if (callA.phoneNumber == callB.phoneNumber) return true

        @Suppress("DEPRECATION")
        return PhoneNumberUtils.compare(callA.phoneNumber, callB.phoneNumber)
    }

    private fun groupSubsequentCalls(calls: List<RecentCall>): List<RecentCall> {
        if (calls.isEmpty()) return emptyList()
        val result = ArrayList<RecentCall>(calls.size)

        var currentCall = calls[0]
        for (i in 1 until calls.size) {
            val nextCall = calls[i]
            if (shouldGroupCalls(currentCall, nextCall)) {
                if (currentCall.groupedCalls.isNullOrEmpty()) {
                    currentCall = currentCall.copy(groupedCalls = mutableListOf(currentCall))
                }
                currentCall.groupedCalls?.add(nextCall)
            } else {
                result.add(currentCall)
                currentCall = nextCall
            }
        }

        result.add(currentCall)
        return result
    }

    @SuppressLint("NewApi")
    private fun getRecents(
        contactIndex: PhoneContactIndex,
        simMap: HashMap<String, SIMAccount>,
        blockedNumbers: ArrayList<BlockedNumber>,
        unknownLabel: String,
        limit: Int,
        selection: String? = null,
        selectionParams: Array<String>? = null,
    ): List<RecentCall> {
        val initialCap = limit.coerceAtMost(256)
        val recentCalls = ArrayList<RecentCall>(initialCap)
        var previousStartTS = 0L

        val projection = arrayOf(
            Calls._ID,
            Calls.NUMBER,
            Calls.CACHED_NAME,
            Calls.CACHED_PHOTO_URI,
            Calls.DATE,
            Calls.DURATION,
            Calls.TYPE,
            Calls.PHONE_ACCOUNT_ID,
            Calls.NUMBER_PRESENTATION
        )

        val cursor = try {
            if (isNougatPlus()) {
                val limitedUri = contentUri.buildUpon()
                    .appendQueryParameter(Calls.LIMIT_PARAM_KEY, limit.toString())
                    .build()
                context.contentResolver.query(limitedUri, projection, selection, selectionParams, "${Calls.DATE} DESC")
            } else {
                context.contentResolver.query(contentUri, projection, selection, selectionParams, "${Calls.DATE} DESC LIMIT $limit")
            }
        } catch (_: Exception) {
            null
        }

        cursor?.use { c ->
            if (!c.moveToFirst()) return@use

            // Cache column indices once outside the cursor loop
            val idIdx = c.getColumnIndex(Calls._ID)
            val numberIdx = c.getColumnIndex(Calls.NUMBER)
            val nameIdx = c.getColumnIndex(Calls.CACHED_NAME)
            val photoIdx = c.getColumnIndex(Calls.CACHED_PHOTO_URI)
            val dateIdx = c.getColumnIndex(Calls.DATE)
            val durationIdx = c.getColumnIndex(Calls.DURATION)
            val typeIdx = c.getColumnIndex(Calls.TYPE)
            val accountIdIdx = c.getColumnIndex(Calls.PHONE_ACCOUNT_ID)
            val presIdx = c.getColumnIndex(Calls.NUMBER_PRESENTATION)

            do {
                val startTS = if (dateIdx >= 0) c.getLong(dateIdx) else 0L
                if (previousStartTS == startTS) continue
                previousStartTS = startTS

                val id = if (idIdx >= 0) c.getInt(idIdx) else 0
                val number = if (numberIdx >= 0 && !c.isNull(numberIdx)) c.getString(numberIdx) else null
                val presentation = if (presIdx >= 0 && !c.isNull(presIdx)) c.getInt(presIdx) else Calls.PRESENTATION_ALLOWED
                val presentationBlocked = presentation == PRESENTATION_UNKNOWN ||
                    presentation == PRESENTATION_UNAVAILABLE ||
                    presentation == Calls.PRESENTATION_RESTRICTED
                val isUnknownNumber = presentationBlocked || number.isNullOrBlank() || number == "-1"

                val indexedContact = if (!isUnknownNumber) contactIndex.find(number) else null

                var name = if (nameIdx >= 0 && !c.isNull(nameIdx)) c.getString(nameIdx) else null
                if (name.isNullOrEmpty() || name == "-1") {
                    name = indexedContact?.name?.takeIf { it.isNotBlank() } ?: number.orEmpty()
                } else if (name == number && indexedContact != null && indexedContact.name.isNotBlank()) {
                    name = indexedContact.name
                }
                if (name.isEmpty() || name == "-1") {
                    name = unknownLabel
                }

                var photoUri = if (photoIdx >= 0 && !c.isNull(photoIdx)) c.getString(photoIdx).orEmpty() else ""
                if (photoUri.isEmpty() && indexedContact != null) {
                    photoUri = indexedContact.photoUri
                }

                val duration = if (durationIdx >= 0) c.getInt(durationIdx) else 0
                val type = if (typeIdx >= 0) c.getInt(typeIdx) else 0
                val accountId = if (accountIdIdx >= 0 && !c.isNull(accountIdIdx)) c.getString(accountIdIdx) else null
                val simAccount = if (accountId != null) simMap[accountId] else null

                val specificNumber: String
                val specificType: String
                if (indexedContact != null && indexedContact.hasMultipleNumbers) {
                    specificNumber = indexedContact.number
                    specificType = indexedContact.numberLabel
                } else {
                    specificNumber = ""
                    specificType = ""
                }

                recentCalls.add(
                    RecentCall(
                        id = id,
                        phoneNumber = number.orEmpty(),
                        name = name,
                        photoUri = photoUri,
                        startTS = startTS,
                        duration = duration,
                        type = type,
                        simID = simAccount?.id ?: -1,
                        simColor = simAccount?.color ?: -1,
                        specificNumber = specificNumber,
                        specificType = specificType,
                        isUnknownNumber = isUnknownNumber
                    )
                )
            } while (c.moveToNext() && recentCalls.size < limit)
        }

        if (blockedNumbers.isEmpty()) {
            return recentCalls
        }

        return recentCalls.filter { !context.isNumberBlocked(it.phoneNumber, blockedNumbers) }
    }

    fun removeRecentCalls(ids: List<Int>, callback: () -> Unit) {
        ensureBackgroundThread {
            ids.chunked(30).forEach { chunk ->
                val selection = "${Calls._ID} IN (${getQuestionMarks(chunk.size)})"
                val selectionArgs = chunk.map { it.toString() }.toTypedArray()
                context.contentResolver.delete(contentUri, selection, selectionArgs)
            }
            callback()
        }
    }

    @SuppressLint("MissingPermission")
    fun removeAllRecentCalls(activity: SimpleActivity, callback: () -> Unit) {
        activity.handlePermission(PERMISSION_WRITE_CALL_LOG) {
            if (it) {
                ensureBackgroundThread {
                    context.contentResolver.delete(contentUri, null, null)
                    callback()
                }
            }
        }
    }

    fun restoreRecentCalls(activity: SimpleActivity, objects: List<RecentCall>, callback: () -> Unit) {
        activity.handlePermission(PERMISSION_WRITE_CALL_LOG) { granted ->
            if (granted) {
                ensureBackgroundThread {
                    val values = objects
                        .sortedBy { it.startTS }
                        .map {
                            ContentValues().apply {
                                put(Calls.NUMBER, it.phoneNumber)
                                put(Calls.TYPE, it.type)
                                put(Calls.DATE, it.startTS)
                                put(Calls.DURATION, it.duration)
                                put(Calls.CACHED_NAME, it.name)
                            }
                        }.toTypedArray()

                    context.contentResolver.bulkInsert(contentUri, values)
                    callback()
                }
            }
        }
    }
}
