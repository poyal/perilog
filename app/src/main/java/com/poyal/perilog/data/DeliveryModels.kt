package com.poyal.perilog.data

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A fixed date takes precedence over the relative offset. Source is a historical label. */
@Serializable
data class DeliveryDate(val date: String? = null, val afterDays: Int = 0,
    val source: String = "", val sourceId: String? = null, val pending: Boolean = false) {
    fun resolve(visit: String): String {
        require(!pending) { "입고 예정일을 정해 주세요." }
        require(afterDays in 0..3650) { "방문 후 일수는 0~3,650일로 입력해 주세요." }
        if (date == null) return LocalDate.parse(visit).plusDays(afterDays.toLong()).toString()
        val fixed = LocalDate.parse(date)
        if (visit.isNotBlank()) require(ChronoUnit.DAYS.between(LocalDate.parse(visit), fixed) in 0..3650) {
            "입고 예정일은 방문 당일부터 3,650일 이내로 정해 주세요."
        }
        return fixed.toString()
    }
}

@Serializable
data class DeliveryWindow(
    val first: DeliveryDate = DeliveryDate(), val next: DeliveryDate = DeliveryDate(),
    val previous: String = "", val previousSource: String = "", val previousId: String? = null,
    val repeatInterval: Boolean = false,
    val appointmentId: String? = null, val nextAppointmentId: String? = null
)

fun ReplenishmentInput.firstDelivery(): String = deliveryWindow?.first?.resolve(visitDate) ?: visitDate
fun ReplenishmentInput.nextDelivery(): String {
    val window = deliveryWindow ?: return nextVisitDate
    if (!window.repeatInterval) return window.next.resolve(nextVisitDate)
    require(window.previous.isNotBlank()) { "지난 입고 기준일을 선택해 주세요." }
    val first = LocalDate.parse(firstDelivery())
    val days = ChronoUnit.DAYS.between(LocalDate.parse(window.previous), first)
    require(days in 1..3650) { "지난 입고일은 이번 입고일보다 앞서야 해요." }
    return first.plusDays(days).toString()
}

@Serializable
data class PlannedShipment(
    val id: String = newId(), val date: String = "",
    val fixed: Map<String, Int> = emptyMap(), val equal: Set<String> = emptySet()
)
