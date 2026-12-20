package com.poyal.perilog.domain

import com.poyal.perilog.data.*

// Lower bounds use the KDCA general adult low-BP reference (국가건강정보포털, 저혈압).
// Upper bounds use the KSN 2025 PD treatment goal (section 7.2.1). These are display references.
internal val defaultVitalityTargets = PersonalTargets(
    systolic = PressureRange(lower = 90, upper = 140),
    diastolic = PressureRange(lower = 60, upper = 90)
)

// Older backups store no overrides as personal=null.
internal val VitalitySettings.targets get() = personal ?: defaultVitalityTargets

fun PersonalTargets.validationError(): String? {
    fun PressureRange.check(name: String): String? = when {
        lower == null || upper == null -> "$name 혈압의 하한과 상한을 모두 입력해 주세요."
        listOfNotNull(lower, upper, urgentLow, urgentHigh).any { it !in 1..999 } ->
            "$name 혈압 기준은 1~999 사이의 정수로 입력해 주세요."
        lower >= upper -> "$name 혈압 상한은 하한보다 높아야 해요."
        urgentLow != null && urgentLow >= lower -> "$name 긴급 하한은 목표 하한보다 낮아야 해요."
        urgentHigh != null && urgentHigh < upper -> "$name 긴급 상한은 목표 상한 이상이어야 해요."
        else -> null
    }
    return systolic.check("수축기") ?: diastolic.check("이완기") ?: when {
        requireNotNull(systolic.lower) <= requireNotNull(diastolic.lower) ||
            requireNotNull(systolic.upper) <= requireNotNull(diastolic.upper) ->
            "수축기 하한과 상한은 각각 이완기 하한과 상한보다 높아야 해요."
        dryWeightGrams != null && dryWeightGrams !in 1..10_000_000 -> "목표 건체중을 확인해 주세요."
        else -> null
    }
}

enum class PressureStatus {
    MISSING, INVALID, IN_RANGE, HIGH, LOW, MIXED, URGENT, SEVERE
}

private fun PressureRange.urgent(value: Int) =
    (urgentLow != null && value <= urgentLow) || (urgentHigh != null && value >= urgentHigh)

data class PressureMeasure(val value: Int, val lower: Int, val upper: Int, val status: PressureStatus)

fun pressureMeasure(value: Int, systolic: Boolean, targets: PersonalTargets?): PressureMeasure {
    val active = targets ?: defaultVitalityTargets
    val range = if (systolic) active.systolic else active.diastolic
    val upper = requireNotNull(range.upper)
    val lower = requireNotNull(range.lower)
    val status = when {
        value > (if (systolic) 180 else 120) -> PressureStatus.SEVERE
        range.urgent(value) -> PressureStatus.URGENT
        value >= upper -> PressureStatus.HIGH
        value < lower -> PressureStatus.LOW
        else -> PressureStatus.IN_RANGE
    }
    return PressureMeasure(value, lower, upper, status)
}

fun pressureStatus(sys: Int?, dia: Int?, targets: PersonalTargets?): PressureStatus {
    if (sys == null || dia == null) return PressureStatus.MISSING
    if (sys !in 1..999 || dia !in 1..999 || sys <= dia) return PressureStatus.INVALID
    val a = pressureMeasure(sys, true, targets).status
    val b = pressureMeasure(dia, false, targets).status
    return when {
        a == b -> a
        a == PressureStatus.SEVERE || b == PressureStatus.SEVERE -> PressureStatus.SEVERE
        a == PressureStatus.URGENT || b == PressureStatus.URGENT -> PressureStatus.URGENT
        a == PressureStatus.HIGH || b == PressureStatus.HIGH ->
            if (a == PressureStatus.LOW || b == PressureStatus.LOW) PressureStatus.MIXED else PressureStatus.HIGH
        else -> PressureStatus.LOW
    }
}

// Only use the latest earlier saved machine treatment with a result. An edited
// record can still have a saved copy with the same ID and a different date.
fun Treatment.fluidSource(records: List<Treatment>): Treatment? {
    if (totalUf() != null) return this
    val order = compareBy<Treatment>({ it.date }, { it.createdAt }, { it.id })
    return records.asSequence().filter {
        it.kind == "MACHINE" && it.saved && it.id != id && order.compare(it, this) < 0 && it.totalUf() != null
    }.maxWithOrNull(order)
}
