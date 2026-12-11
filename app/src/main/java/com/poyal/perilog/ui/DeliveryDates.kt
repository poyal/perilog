package com.poyal.perilog.ui

import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.poyal.perilog.data.*
import com.poyal.perilog.domain.calculateReplenishment
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private fun Appointment.caption() = listOf(date, time, departments.joinToString { it.name }).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
internal fun DeliveryDateField(label: String, visit: String, value: DeliveryDate?, change: (DeliveryDate?) -> Unit,
    optional: Boolean = false, summary: String? = null) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val resolved = value?.let { runCatching { it.resolve(visit) }.getOrNull() }
    Section(label)
    Hint(summary ?: listOfNotNull(resolved ?: "미정", value?.takeIf { !it.pending && it.date == null }?.let { "방문 후 ${it.afterDays}일" },
        value?.source?.takeIf { it.isNotBlank() }).joinToString(" · "))
    SmallButton(onClick = { editing = !editing }) { Text(if (editing) "날짜 설정 접기" else "$label 설정") }
    if (editing) {
        DateControl(value?.date.orEmpty(), { change(DeliveryDate(date = it)) }, "$label 직접 지정")
        NumberInput("$label · 방문 후 일수", value?.takeIf { !it.pending && it.date == null }?.afterDays, { days ->
            change(days?.let { DeliveryDate(afterDays = it) })
        }, "일")
        if (optional && value != null) SmallButton(onClick = { change(null) }) { Text("입고일 미정") }
    }
}

@Composable
private fun BookingPicker(s: Snapshot, eligible: (Appointment) -> Boolean, dismiss: () -> Unit, choose: (Appointment) -> Unit) {
    SelectionDialog("병원 일정 선택", dismiss) {
        val choices = s.appointments.filter(eligible).sortedByDescending { it.date }
        if (choices.isEmpty()) Hint("선택할 병원 일정이 없어요.")
        choices.forEach { a -> SmallButton(onClick = { choose(a) }) {
            Text(a.caption() + (a.deliveryDate?.let { " · 입고 ${it.resolve(a.date)}" } ?: ""))
        } }
    }
}

@Composable
private fun ReceiptPicker(s: Snapshot, eligible: (Receipt) -> Boolean, dismiss: () -> Unit, choose: (Receipt) -> Unit) {
    SelectionDialog("실제 입고 이력 선택", dismiss) {
        val choices = s.receipts.filter { !it.cancelled && it.date <= today() && eligible(it) }.sortedByDescending { it.date }
        if (choices.isEmpty()) Hint("선택할 입고 이력이 없어요.")
        choices.forEach { r -> SmallButton(onClick = { choose(r) }) {
            val plan = r.requestPlanId?.let { id -> s.replenishmentPlans.find { it.id == id } }
            val slot = plan?.shipments?.indexOfFirst { it.id == r.shipmentId } ?: -1
            val delivery = if (slot >= 0) " · ${slot + 1}차 배송" else if (plan != null) " · 요청 연결 수령" else ""
            Text(r.date + delivery + " · " + r.lines.joinToString { line ->
                "${s.products.find { it.id == line.productId }?.name.orEmpty()} ${line.quantity}개"
            })
        } }
    }
}

@Composable
internal fun AppointmentDeliveryEditor(s: Snapshot, appointment: Appointment, change: (DeliveryDate?) -> Unit) {
    var pick by rememberSaveable { mutableStateOf("") }
    var previousVisitId by rememberSaveable { mutableStateOf("") }
    val previousVisit = s.appointments.find { it.id == previousVisitId }
    DeliveryDateField("입고 예정일", appointment.date, appointment.deliveryDate, change, optional = true)
    ButtonRow {
        SmallButton(onClick = { pick = "scheduled" }) { Text("이전 일정의 배송 일수") }
        SmallButton(onClick = { pick = "actualVisit" }) { Text("실제 수령까지 걸린 일수") }
    }
    if (pick == "scheduled" || pick == "actualVisit") {
        if (pick == "actualVisit") Hint("당시 방문한 일정을 고른 뒤 실제 입고를 선택해 주세요.")
        BookingPicker(s, { it.id != appointment.id && it.date <= appointment.date.ifBlank { today() } &&
            (pick != "scheduled" || it.deliveryDate != null) }, { pick = "" }) { prior ->
            if (pick == "actualVisit") { previousVisitId = prior.id; pick = "receipt" }
            else {
                val days = ChronoUnit.DAYS.between(LocalDate.parse(prior.date), LocalDate.parse(prior.deliveryDate!!.resolve(prior.date)))
                change(DeliveryDate(afterDays = days.toInt(), source = "${prior.date} 일정", sourceId = prior.id))
                pick = ""
            }
        }
    }
    if (pick == "receipt" && previousVisit != null) ReceiptPicker(s, { it.date >= previousVisit.date }, { pick = "" }) { r ->
        val days = ChronoUnit.DAYS.between(LocalDate.parse(previousVisit.date), LocalDate.parse(r.date))
        change(DeliveryDate(afterDays = days.toInt(), source = "${previousVisit.date} 방문 · ${r.date} 수령", sourceId = r.id))
        pick = ""
    }
}

internal fun ReplenishmentInput.useBooking(a: Appointment, first: Boolean): ReplenishmentInput {
    val window = deliveryWindow ?: DeliveryWindow()
    val rule = a.deliveryDate ?: DeliveryDate(source = "병원 일정 · 미정", pending = true)
    return if (first) copy(visitDate = a.date, deliveryWindow = window.copy(first = rule, appointmentId = a.id))
        else copy(nextVisitDate = a.date, deliveryWindow = window.copy(next = rule, nextAppointmentId = a.id, repeatInterval = false))
}

@Composable
internal fun RequestDeliveryDates(s: Snapshot, input: ReplenishmentInput, calculation: ReplenishmentCalculation?,
    frozenBasis: ReplenishmentBasis?, change: (ReplenishmentInput) -> Unit) {
    val window = input.deliveryWindow ?: return
    var pick by rememberSaveable { mutableStateOf("") }
    var previous by rememberSaveable { mutableStateOf(false) }
    fun update(value: DeliveryWindow) = change(input.copy(deliveryWindow = value))
    ButtonRow {
        SmallButton(onClick = { pick = "first" }) { Text("이번 병원 일정 불러오기") }
        SmallButton(onClick = { pick = "next" }) { Text("다음 병원 일정 불러오기") }
    }
    listOf(true to window.appointmentId, false to window.nextAppointmentId).forEach { (first, id) ->
        val a = s.appointments.find { it.id == id }
        if (a != null && input.useBooking(a, first) != input && (first || !window.repeatInterval)) {
            val updated = input.useBooking(a, first)
            val date = a.deliveryDate?.resolve(a.date) ?: "미정"
            val oldDate = runCatching { if (first) input.firstDelivery() else input.nextDelivery() }.getOrNull() ?: "미정"
            Hint("${if (first) "이번" else "다음 정기"} 입고 · 현재 $oldDate → 변경된 일정 $date")
            val preview = remember(s, updated, frozenBasis) {
                runCatching { calculateReplenishment(s, updated, today(), frozenBasis) }.getOrNull()
            }
            if (calculation != null && preview != null) preview.lines.forEach { line ->
                val old = calculation.lines.find { it.productId == line.productId }
                if (old != null && old.requested != line.requested) Hint("${line.name} 요청량 · ${old.requested}개 → ${line.requested}개")
            }
            SmallButton(onClick = { change(updated) }) { Text("변경된 병원 일정 적용 · 입고 $date") }
        }
    }
    DeliveryDateField("이번 입고 예정일", input.visitDate, window.first, { update(window.copy(first = it ?: DeliveryDate(), appointmentId = null)) })
    HorizontalDivider()
    DeliveryDateField("다음 정기 입고일", input.nextVisitDate, window.next, {
        update(window.copy(next = it ?: DeliveryDate(), repeatInterval = false, nextAppointmentId = null))
    }, summary = if (window.repeatInterval) runCatching { input.nextDelivery() + " · 지난 간격으로 추정" }.getOrDefault("지난 입고 기준일 확인") else null)
    SmallButton(onClick = { previous = !previous }) { Text("지난 입고 간격으로 예상") }
    if (previous || window.repeatInterval) {
        DateControl(window.previous, { update(window.copy(previous = it, previousSource = "직접 입력", previousId = null)) }, "지난 입고 기준일")
        if (window.previousSource.isNotBlank()) Hint(window.previousSource)
        ButtonRow {
            SmallButton(onClick = { pick = "previous" }) { Text("지난 병원 일정에서") }
            SmallButton(onClick = { pick = "receipt" }) { Text("실제 입고 이력에서") }
            SmallButton(enabled = window.previous.isNotBlank(), onClick = { update(window.copy(repeatInterval = !window.repeatInterval)) }) {
                Text(if (window.repeatInterval) "간격 추정 해제" else "지난 간격 적용")
            }
        }
    }
    if (pick == "first" || pick == "next" || pick == "previous") BookingPicker(s,
        { pick != "previous" || (it.deliveryDate != null && it.date <= today()) }, { pick = "" }) { a ->
        if (pick == "previous") update(window.copy(previous = a.deliveryDate!!.resolve(a.date), previousSource = "${a.date} 일정의 예정일", previousId = a.id))
        else change(input.useBooking(a, pick == "first"))
        pick = ""
    }
    if (pick == "receipt") ReceiptPicker(s, { true }, { pick = "" }) { r ->
        update(window.copy(previous = r.date, previousSource = "실제 수령일", previousId = r.id)); pick = ""
    }
}
