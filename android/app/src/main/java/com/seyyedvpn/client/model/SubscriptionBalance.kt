package com.seyyedvpn.client.model

/** A snapshot, so changes to the mutable account can be detected without reformatting every tick. */
internal data class SubscriptionBalance(val name: String, val remaining: Long, val total: Long, val expireUnix: Long) {
    val fraction: Float? get() = if (total > 0) remaining.toFloat() / total else null

    fun validity(now: Long, fa: Boolean): String {
        if (expireUnix <= 0) return if (fa) "بدون انقضا" else "No expiry"
        val seconds = expireUnix - now
        if (seconds <= 0) return if (fa) "منقضی شده" else "Expired"
        val (unit, label) = when {
            seconds >= 86400 -> 86400 to (if (fa) "روز" else "day")
            seconds >= 3600 -> 3600 to (if (fa) "ساعت" else "hour")
            else -> 60 to (if (fa) "دقیقه" else "minute")
        }
        val count = seconds / unit
        if (count == 0L) return if (fa) "کمتر از یک دقیقه" else "< 1 minute left"
        return if (fa) "$count $label اعتبار" else "$count $label${if (count == 1L) "" else "s"} left"
    }

    companion object {
        fun account(quota: AccountQuota): SubscriptionBalance {
            val total = quota.totalBytes.coerceAtLeast(0)
            return SubscriptionBalance(quota.appUsername.ifBlank { quota.pgUsername },
                total - quota.usedBytes.coerceIn(0, total), total, quota.expireUnix)
        }

        fun external(sub: SubscriptionItem): SubscriptionBalance? {
            // Missing subscription-userinfo cannot be interpreted as unlimited.
            if (sub.totalBytes <= 0) return null
            val afterUpload = sub.totalBytes - sub.uploadBytes.coerceIn(0, sub.totalBytes)
            return SubscriptionBalance(sub.name, afterUpload - sub.downloadBytes.coerceIn(0, afterUpload), sub.totalBytes, sub.expireUnix)
        }
    }
}
