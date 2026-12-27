package com.seyyedvpn.client.ui

internal enum class PaymentState { CHECKOUT, WAITING, PAID, REJECTED, EXPIRED;
    fun updated(status: String, submitted: Boolean = false): PaymentState {
        if (terminal) return this
        return when (status) {
            "paid" -> PAID
            "rejected" -> REJECTED
            "expired" -> EXPIRED
            else -> if (submitted) WAITING else this
        }
    }
    val terminal get() = this == PAID || this == REJECTED || this == EXPIRED
}
