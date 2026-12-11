package com.poyal.perilog.domain

import com.poyal.perilog.data.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit

fun ReplenishmentInput.validateDeliveryWindow() {
    val window = deliveryWindow ?: return
    val first = LocalDate.parse(firstDelivery())
    val visit = LocalDate.parse(visitDate)
    require(ChronoUnit.DAYS.between(visit, first) in 0..3650) { "첫 입고일은 방문 당일부터 3,650일 이내로 정해 주세요." }
    if (window.previous.isNotBlank()) {
        require(LocalDate.parse(window.previous) < first) { "지난 입고 기준일은 첫 입고일보다 앞서야 해요." }
    }
    if (!window.repeatInterval && nextVisitDate.isNotBlank()) {
        require(LocalDate.parse(nextDelivery()) >= LocalDate.parse(nextVisitDate)) { "다음 입고일은 다음 방문 당일 이후로 정해 주세요." }
    }
}

fun validateShipments(plan: ReplenishmentPlan) {
    val rows = plan.shipments
    require(rows.map { it.id }.toSet().size == rows.size && rows.none { it.id.isBlank() })
    val ids = plan.calculation.lines.mapTo(mutableSetOf()) { it.productId }
    rows.forEach { row ->
        require(row.fixed.keys.all { it in ids && it !in row.equal } && row.equal.all { it in ids })
        require(row.fixed.values.all { it in 0..1000000 }) { "배송별 수량을 확인해 주세요." }
        if (row.date.isNotBlank()) {
            val date = LocalDate.parse(row.date)
            require(date >= LocalDate.parse(plan.input.firstDelivery()) && date < LocalDate.parse(plan.input.nextDelivery())) {
                "배송일은 첫 입고일부터 다음 정기 입고 전날까지 선택해 주세요."
            }
        }
    }
    if (rows.isNotEmpty()) require(rows.first().date == plan.input.firstDelivery()) { "첫 배송일과 이번 입고일을 맞춰 주세요." }
}

data class DeliveryAllocation(
    val amounts: Map<String, Map<String, Int>>,
    val unassigned: Map<String, Long>,
    val completed: Set<String>
)

/** Receipted shipments are closed. Unscheduled receipts also count toward the request. */
fun allocateDeliveries(plan: ReplenishmentPlan, receipts: List<Receipt>): DeliveryAllocation {
    val actual = receipts.filter { it.requestPlanId == plan.id && !it.cancelled }
    val closed = actual.mapNotNullTo(mutableSetOf()) { it.shipmentId }
    val received = actual.flatMap { it.lines }.groupBy { it.productId }.mapValues { (_, lines) -> lines.sumOf { it.quantity.toLong() } }
    val open = plan.shipments.filter { it.id !in closed }.sortedBy { it.date.ifBlank { "9999-12-31" } }
    val amounts = open.associate { it.id to it.fixed.toMutableMap() }
    val left = mutableMapOf<String, Long>()
    for (line in plan.calculation.lines) {
        val id = line.productId
        val remaining = (line.requested - (received[id] ?: 0L)).coerceAtLeast(0)
        val available = remaining - open.sumOf { (it.fixed[id] ?: 0).toLong() }
        val equal = open.filter { id in it.equal }
        val pool = available.coerceAtLeast(0)
        equal.forEachIndexed { index, row ->
            val units = pool / equal.size + if (index < pool % equal.size) 1 else 0
            amounts.getValue(row.id)[id] = units.toInt()
        }
        left[id] = if (equal.isEmpty() || available < 0) available else 0
    }
    return DeliveryAllocation(amounts, left, closed)
}

data class DeliveryGap(val product: String, val through: String, val missing: SupplyAmount)

/** Forecast using the saved calculation basis. Replace a receipted slot with its actual quantities. */
fun deliveryGaps(plan: ReplenishmentPlan, receipts: List<Receipt>, allocation: DeliveryAllocation): List<DeliveryGap> {
    if (plan.shipments.isEmpty()) return emptyList()
    val first = LocalDate.parse(plan.input.firstDelivery())
    val end = LocalDate.parse(plan.input.nextDelivery())
    val c = plan.calculation
    val projection = UsageProjection(c.basis, plan.input.pattern,
        UsageEvidence(c.historyDays, c.historyTotalDays, c.basis.historyRates), plan.input.changes)
    val balances = c.lines.filter { it.usageKnown }.mapNotNull { line -> line.visitStock?.let { line.productId to it } }.toMap().toMutableMap()
    val events = sortedMapOf<LocalDate, MutableMap<String, Long>>()
    fun add(date: LocalDate, id: String, units: Int) {
        if (date >= end) return
        val day = events.getOrPut(maxOf(first, date)) { mutableMapOf() }
        day[id] = (day[id] ?: 0) + units
    }
    plan.shipments.filter { it.date.isNotBlank() }.forEach { row ->
        allocation.amounts[row.id]?.forEach { (id, units) -> add(LocalDate.parse(row.date), id, units) }
    }
    receipts.filter { !it.cancelled && it.requestPlanId == plan.id }.forEach { r ->
        r.lines.forEach { add(LocalDate.parse(r.date), it.productId, it.quantity) }
    }
    events.putIfAbsent(first, mutableMapOf())
    events[end] = mutableMapOf()
    val gaps = mutableListOf<DeliveryGap>()
    for ((from, until) in events.keys.zipWithNext()) {
        val usage = projection.sum(from, until)
        for (id in balances.keys) {
            val net = balances.getValue(id) + SupplyAmount(events.getValue(from)[id] ?: 0) - (usage[id] ?: SupplyAmount())
            if (net.numerator < 0) gaps += DeliveryGap(id, until.minusDays(1).toString(), SupplyAmount() - net)
            balances[id] = net.nonNegative()
        }
    }
    return gaps
}
