package com.solstice.ledger.feature.autocapture

import com.solstice.ledger.core.model.EvidenceSourceType
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.core.store.LedgerStore
import java.security.MessageDigest

data class DedupResult(
    val isDuplicateOrNoise: Boolean,
    val reason: String,
    val contentFingerprint: String,
    val exactKey: String
)

/** 先按事件键过滤重复回调，再按正文识别同一条短信的广播与通知。 */
class NotificationDeduplicator(
    private val store: LedgerStore,
    private val shortDebounceWindowMs: Long = 3_000L,
    private val smsCrossChannelWindowMs: Long = 30_000L,
    private val retentionMs: Long = 24 * 60 * 60 * 1000L
) {
    suspend fun checkAndRecord(
        input: RawNotificationInput,
        nowMillis: Long = System.currentTimeMillis()
    ): DedupResult {
        if (input.isGroupSummary) {
            return DedupResult(true, "忽略群组汇总通知", "", "")
        }
        if (input.isOngoing) {
            return DedupResult(true, "忽略常驻通知", "", "")
        }
        val normTitle = normalizeText(input.title)
        val normBody = normalizeText(input.body)
        val combined = "$normTitle|$normBody"
        if (normTitle.isBlank() && normBody.isBlank()) {
            return DedupResult(true, "通知内容为空", "", "")
        }

        val contentFingerprint = sha256("${input.packageName}|$combined")
        val exactKey = sha256("${input.packageName}|${input.notificationKey}|${input.postTime}|$contentFingerprint")

        if (store.hasDedupExactKey(exactKey)) {
            return DedupResult(true, "精确重推事件去重", contentFingerprint, exactKey)
        }
        // 相同正文但不同系统事件键可能是两次独立消费。
        val callback = sha256("callback|${input.notificationKey}|$contentFingerprint")
        if (store.hasRecentDedupFingerprint(callback, nowMillis - shortDebounceWindowMs)) {
            return DedupResult(true, "3秒防抖窗口重复通知去重", contentFingerprint, exactKey)
        }

        val broadcast = input.sourceType == EvidenceSourceType.SMS
        val isSmsChannel = broadcast || isSmsAppPackage(input.packageName)
        val smsBodyFingerprint = if (isSmsChannel && normBody.isNotBlank()) {
            sha256("sms_body|$broadcast|$normBody")
        } else null

        if (smsBodyFingerprint != null &&
            store.hasRecentDedupFingerprint(sha256("sms_body|${!broadcast}|$normBody"), nowMillis - smsCrossChannelWindowMs)
        ) {
            return DedupResult(true, "短信双通道（通知栏/广播）重复事件去重", smsBodyFingerprint, exactKey)
        }

        store.recordDedup(exactKey, callback, nowMillis)
        if (smsBodyFingerprint != null) {
            store.recordDedup(
                exactKey = sha256("sms_cross|$exactKey|$smsBodyFingerprint"),
                fingerprint = smsBodyFingerprint,
                receivedAt = nowMillis
            )
        }
        store.pruneDedupOlderThan(nowMillis - retentionMs)
        return DedupResult(false, "放行", contentFingerprint, exactKey)
    }

    companion object {
        private val SMS_PACKAGES = setOf(
            "system.sms",
            "com.android.mms",
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.huawei.message",
            "com.hihonor.mms",
            "com.miui.mms",
            "com.oppo.mms",
            "com.coloros.mms",
            "com.vivo.message",
            "com.oneplus.mms",
            "com.meizu.mms"
        )

        fun isSmsAppPackage(packageName: String): Boolean {
            val lower = packageName.trim().lowercase()
            return lower in SMS_PACKAGES || ".mms" in lower || ".messaging" in lower
        }

        private fun normalizeText(text: String): String =
            text.trim().replace(Regex("\\s+"), " ")

        fun sha256(raw: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
