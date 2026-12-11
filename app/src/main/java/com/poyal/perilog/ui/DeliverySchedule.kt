package com.poyal.perilog.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.poyal.perilog.data.*
import com.poyal.perilog.domain.*

@Composable
internal fun DeliverySchedule(plan: ReplenishmentPlan, receipts: List<Receipt>, change: (List<PlannedShipment>) -> Unit) {
    val rows = plan.shipments
    var editing by rememberSaveable(plan.id) { mutableStateOf(false) }
    val allocation = remember(plan, receipts) { allocateDeliveries(plan, receipts) }
    val lines = plan.calculation.lines.filter { it.requested > 0 }
    Paper {
        Section("배송별 수량")
        if (rows.isEmpty()) Hint("이번 입고일에 전량을 받거나, 배송 날짜와 품목별 수량을 나눠 정할 수 있어요.")
        SmallButton(onClick = { editing = !editing }) { Text(if (editing) "배송 설정 접기" else "배송 수량 정하기") }
        if (editing) {
            if (rows.isEmpty()) SmallButton(onClick = {
                change(listOf(PlannedShipment(date = plan.input.firstDelivery(), equal = lines.mapTo(mutableSetOf()) { it.productId })))
            }) { Text("첫 배송 설정") }
            else SmallButton(onClick = { change(rows + PlannedShipment(equal = lines.mapTo(mutableSetOf()) { it.productId })) }) { Text("배송 추가") }
            if (rows.isNotEmpty()) Hint("균등 분배를 선택한 배송끼리 고정 수량을 뺀 나머지를 나눠요. 날짜 미정인 배송은 마지막에 배분해요.")
        }
    }
    if (editing) rows.forEachIndexed { index, row -> key(row.id) {
        val closed = row.id in allocation.completed
        fun update(value: PlannedShipment) = change(rows.map { if (it.id == row.id) value else it })
        Paper {
            Section("${index + 1}차 배송" + if (closed) " · 수령 기록 있음" else "")
            if (index == 0 || closed) Hint("예정일 · ${row.date.ifBlank { "미정" }}")
            else {
                DateControl(row.date, { update(row.copy(date = it)) }, "${index + 1}차 예정일")
                if (row.date.isNotEmpty()) SmallButton(onClick = { update(row.copy(date = "")) }) { Text("날짜 미정") }
            }
            if (!closed) lines.forEach { line -> key(line.productId) {
                val id = line.productId
                val fixed = row.fixed[id]
                Text("${line.name} · 이 배송 ${allocation.amounts[row.id]?.get(id) ?: 0}개")
                ButtonRow {
                    SmallButton(emphasized = id in row.equal, onClick = { update(row.copy(equal = row.equal + id, fixed = row.fixed - id)) }) { Text("균등 분배") }
                    SmallButton(emphasized = fixed != null, onClick = { update(row.copy(equal = row.equal - id, fixed = row.fixed + (id to (fixed ?: 0)))) }) { Text("수량 지정") }
                    SmallButton(emphasized = id !in row.equal && fixed == null, onClick = { update(row.copy(equal = row.equal - id, fixed = row.fixed - id)) }) { Text("이번에 안 받음") }
                }
                if (fixed != null) NumberInput("${index + 1}차 ${line.name} 고정 수량", fixed, { update(row.copy(fixed = row.fixed + (id to (it ?: 0)))) }, "개")
            } }
            if (!closed && (index > 0 || rows.size == 1) && receipts.none { it.shipmentId == row.id }) {
                SmallButton(onClick = { change(rows.filterNot { it.id == row.id }) }, contentColor = MaterialTheme.colorScheme.error) { Text("배송 삭제") }
            }
        }
    } }
    if (rows.isNotEmpty()) Paper {
        DeliverySummary(plan, receipts, allocation)
    }
}

@Composable
internal fun DeliverySummary(plan: ReplenishmentPlan, receipts: List<Receipt>, allocation: DeliveryAllocation) {
    Section("배송 예정과 수령")
    plan.calculation.lines.filter { it.requested > 0 }.forEach { line ->
        val scheduled = allocation.amounts.values.sumOf { (it[line.productId] ?: 0).toLong() }
        Hint("${line.name} · 총 요청 ${line.requested}개 · 앞으로 배송 예정 ${scheduled}개")
    }
    plan.shipments.forEachIndexed { i, row ->
        val actual = receipts.filter { it.requestPlanId == plan.id && it.shipmentId == row.id && !it.cancelled }
        Text("${i + 1}차 · ${row.date.ifBlank { "날짜 미정" }}")
        if (actual.isEmpty()) {
            val quantities = allocation.amounts[row.id].orEmpty()
            Hint(plan.calculation.lines.filter { (quantities[it.productId] ?: 0) > 0 }
                .joinToString { "${it.name} ${quantities[it.productId]}개" }.ifEmpty { "배정된 수량 없음" })
        } else actual.forEach { receipt ->
            if (receipt.plannedQuantities.isNotEmpty()) Hint("수령 당시 예정 · " + plan.calculation.lines.mapNotNull { line ->
                receipt.plannedQuantities[line.productId]?.takeIf { it > 0 }?.let { "${line.name} ${it}개" }
            }.joinToString())
            Hint("${receipt.date} 수령 · " + receipt.lines.joinToString { item ->
                "${plan.calculation.lines.find { it.productId == item.productId }?.name ?: item.productId} ${item.quantity}개"
            })
        }
    }
    plan.calculation.lines.forEach { line ->
        val left = allocation.unassigned[line.productId] ?: 0
        if (left > 0) Hint("${line.name} · 미배정 ${left}개")
        if (left < 0) Text("${line.name} · 남은 요청량보다 ${-left}개 더 배정됐어요.", color = MaterialTheme.colorScheme.error)
    }
    if (plan.shipments.any { it.date.isBlank() && it.id !in allocation.completed }) Hint("날짜 미정인 물량을 뺀 예상이에요.")
    val gaps = remember(plan, receipts, allocation) {
        if (runCatching { validateShipments(plan) }.isSuccess) deliveryGaps(plan, receipts, allocation) else emptyList()
    }
    gaps.forEach { gap ->
        val name = plan.calculation.lines.first { it.productId == gap.product }.name
        Hint("${gap.through}까지 $name 약 ${gap.missing.label()}개 부족 예상")
    }
}
