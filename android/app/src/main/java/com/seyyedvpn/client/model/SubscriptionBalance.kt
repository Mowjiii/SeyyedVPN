package com.seyyedvpn.client.model

/** A snapshot, so changes to the mutable account can be detected without reformatting every tick. */
internal data class SubscriptionBalance(val name: String, val remaining: Long, val total: Long) {
    val fraction: Float? get() = if (total > 0) remaining.toFloat() / total else null

    companion object {
        fun account(quota: AccountQuota): SubscriptionBalance {
            val total = quota.totalBytes.coerceAtLeast(0)
            return SubscriptionBalance(quota.appUsername.ifBlank { quota.pgUsername },
                total - quota.usedBytes.coerceIn(0, total), total)
        }

        fun external(sub: SubscriptionItem): SubscriptionBalance? {
            // Missing subscription-userinfo cannot be interpreted as unlimited.
            if (sub.totalBytes <= 0) return null
            val afterUpload = sub.totalBytes - sub.uploadBytes.coerceIn(0, sub.totalBytes)
            return SubscriptionBalance(sub.name, afterUpload - sub.downloadBytes.coerceIn(0, afterUpload), sub.totalBytes)
        }
    }
}
