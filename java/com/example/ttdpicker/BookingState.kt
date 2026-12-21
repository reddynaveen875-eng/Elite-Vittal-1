package com.example.ttdpicker

enum class BookingPhase {
    IDLE,
    WAITING_DROP_TIME,
    CHECKING_QUEUE,
    SELECTING_HEADER_DROPDOWNS,
    CALENDAR_SCAN,
    CALENDAR_REFRESH_RETRY,
    SELECTING_CARD,
    SELECTING_TICKETS,
    FILLING_FORM,
    REVIEW_GATE,
    MANUAL_HANDOFF,
    COMPLETED,
    STOPPED,
    ERROR
}

enum class QuotaPace {
    AUTO,
    FAST,
    MODERATE
}

data class BookingConfig(
    val serviceType: String = "darshan",
    val dropTime: String = "",
    val waitSeconds: Int = 120,
    val skipTimer: Boolean = true,
    val pace: QuotaPace = QuotaPace.AUTO,
    val finalGate: Boolean = true,
    val pressPay: Boolean = false,
    val temple: String = "",
    val sevaName: String = "",
    val bookingDate: String = "",
    val tickets: String = "",
    val slotFilter: String = "",
    val pldCategory: String = "Senior Citizen",
    val pldSpouse: String = "NO",
    val accLocation: String = "",
    val accTimeSlot: String = ""
) {
    fun isFreeQuota(): Boolean =
        serviceType in setOf("agp", "pld", "seva", "edip")

    fun effectivePollDelayMs(): Long = when (pace) {
        QuotaPace.FAST -> 180L
        QuotaPace.MODERATE -> 520L
        QuotaPace.AUTO -> if (isFreeQuota()) 220L else 450L
    }

    fun breatherSeconds(): IntRange =
        if (isFreeQuota()) 20..25 else 60..90
}

data class BookingSnapshot(
    val phase: BookingPhase = BookingPhase.IDLE,
    val detail: String = "Idle",
    val refreshAttempts: Int = 0,
    val staleRecoveries: Int = 0,
    val active: Boolean = false
)
