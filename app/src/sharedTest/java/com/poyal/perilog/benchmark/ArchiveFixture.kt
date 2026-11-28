package com.poyal.perilog.benchmark

import com.poyal.perilog.data.*
import com.poyal.perilog.domain.calculateReplenishment
import kotlinx.serialization.encodeToString
import java.time.LocalDate

/** Deterministic archive used by both device journeys and the isolated benchmark APK. */
internal class ArchiveFixture(val days: Int, val end: LocalDate, val mixed: Boolean) {
    val fluid = Product(id = "fluid", name = "측정용 투석액")
    private val cap = Product(id = "cap", name = "측정용 마개", kind = "소모품")
    private val kits = if (mixed) listOf(Item(fluid.id, fluid.name, 2), Item(cap.id, cap.name, 1))
        else listOf(Item(fluid.id, fluid.name, 2))
    private val oldest = end.minusDays(days.toLong())

    fun build(): Snapshot {
        if (days == 0) return Snapshot(exportedAt = 0)
        val treatments = mutableListOf<Treatment>()
        val audit = mutableListOf<Audit>()
        val usages = mutableListOf<Usage>()
        fun add(record: Treatment, edited: Boolean) {
            treatments += record
            usages += Usage(record.id, record.date, record.items, record.kind, record.createdAt, !record.usageConfirmed)
            if (mixed) {
                val before = if (edited) record.copy(weightGrams = 63100) else record
                audit += Audit("save-${record.id}", record.createdAt, "치료 저장", record.id, "", codec.encodeToString(before))
                if (edited) audit += Audit("edit-${record.id}", record.createdAt + 1, "치료 저장", record.id,
                    codec.encodeToString(before), codec.encodeToString(record))
            }
        }
        for (offset in 1..days) {
            if (mixed && offset % 45 == 0 && offset != days) continue
            val date = end.minusDays(offset.toLong())
            val timestamp = (days - offset + 1L) * 4
            val daily = Treatment(id = "day-$offset", date = date.toString(), items = kits,
                weightGrams = 62000 + offset % 10 * 100, systolic = 120, diastolic = 80,
                initialDrain = 2300, machineUf = if (mixed && offset % 13 == 0) null else 600,
                usageConfirmed = true, saved = true, createdAt = timestamp)
            add(daily, mixed && offset % 7 == 0)
            if (mixed && date.dayOfMonth == 1) add(daily.copy(id = "extra-$offset", kind = "MANUAL",
                items = listOf(kits.last()), usageConfirmed = date.monthValue % 2 == 0, createdAt = timestamp + 2), false)
        }
        val receipts = if (mixed) usages.groupBy { it.date.take(7) }.map { (month, group) ->
            val lines = kits.map { item ->
                val total = group.filterNot { it.cancelled }.sumOf { use -> use.items.filter { it.productId == item.productId }.sumOf { it.quantity } }
                ReceiptLine("$month-${item.productId}", item.productId, total)
            }
            Receipt(id = "delivery-$month", date = group.minOf { it.date }, lines = lines, createdAt = 0)
        } else listOf(Receipt(id = "delivery", date = oldest.minusDays(1).toString(),
            lines = listOf(ReceiptLine("lot", fluid.id, days * 2 + 100)), createdAt = 0))
        val base = Snapshot(exportedAt = 0, products = if (mixed) listOf(fluid, cap) else listOf(fluid),
            templates = listOf(UsageTemplate("night", "측정 구성", kits)), receipts = receipts, treatments = treatments,
            usages = usages, audit = audit, counts = if (mixed) listOf(StockCount("opening", fluid.id,
                oldest.minusDays(1).toString(), 100, createdAt = 0)) else emptyList())
        if (!mixed) return base
        val visit = end.plusDays(7).toString()
        val input = ReplenishmentInput(visitDate = visit, nextVisitDate = end.plusDays(21).toString(),
            historyFrom = end.minusDays(28).toString(), historyTo = end.minusDays(1).toString(),
            requestOverrides = mapOf(cap.id to 20))
        val plan = ReplenishmentPlan("archive-plan", input, calculateReplenishment(base, input, end.toString()), createdAt = 1)
        val partial = Receipt(id = "partial", date = end.toString(), requestPlanId = plan.id,
            lines = listOf(ReceiptLine("partial-cap", cap.id, 5)), createdAt = days * 4L + 1)
        return base.copy(receipts = receipts + partial, replenishmentPlans = listOf(plan),
            appointments = listOf(Appointment(id = "archive-visit", date = visit, time = "09:00",
                departments = listOf(Department("clinic", "측정 진료과")), createdAt = 1)),
            departments = listOf(Department("clinic", "측정 진료과")))
    }

    fun firstBalance(): Int {
        if (!mixed) return days * 2 + 98
        val firstMonth = generateSequence(oldest) { it.plusDays(1) }.takeWhile {
            it < end && it.month == oldest.month
        }.count { date ->
            val offset = end.toEpochDay() - date.toEpochDay()
            offset == days.toLong() || offset % 45 != 0L
        }
        return 100 + 2 * firstMonth - 2
    }
}
