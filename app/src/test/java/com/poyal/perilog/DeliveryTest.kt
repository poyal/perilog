package com.poyal.perilog

import com.poyal.perilog.data.*
import com.poyal.perilog.domain.*
import org.junit.Assert.*
import org.junit.Test

class DeliveryTest {
    private val part = Product(id = "a", name = "물품")
    private val visit = "2026-12-11"
    private val snapshot = Snapshot(products = listOf(part), counts = listOf(StockCount(productId = "a", date = visit, quantity = 10)))
    private val input = ReplenishmentInput(visitDate = visit, nextVisitDate = "2026-12-25", historyFrom = "2026-11-13",
        historyTo = "2026-12-10", pattern = UsagePattern(mode = "DIRECT", directPeriodDays = 1, directItems = listOf(Item("a","물품",2))),
        calculationVersion = 2, deliveryWindow = DeliveryWindow(first = DeliveryDate(afterDays = 3), next = DeliveryDate(afterDays = 3)))
    private fun plan(i: ReplenishmentInput = input) = ReplenishmentPlan(id = "request", input = i, calculation = calculateReplenishment(snapshot,i,visit))
    private val first = PlannedShipment("first", "2026-12-14", equal = setOf("a"))
    private val middle = PlannedShipment("middle", "2026-12-18", fixed = mapOf("a" to 10))
    private val last = PlannedShipment("last", "2026-12-22", equal = setOf("a"))

    @Test fun scheduledWindowUsesArrivalStockAndDayBeforeNextCycle() {
        val p = plan()
        val line = p.calculation.lines.single()
        assertEquals(14,p.calculation.days)
        assertEquals(SupplyAmount(4),line.visitStock)
        assertEquals(24,line.requested)
        assertEquals(24,plan(input.copy(nextVisitDate = "", deliveryWindow = input.deliveryWindow!!.copy(
            previous="2026-11-30",repeatInterval=true))).calculation.lines.single().requested)
        val observed = plan(input.copy(stockOverrides = mapOf("a" to 4))).calculation.lines.single()
        assertEquals(SupplyAmount(2),observed.beforeShortage)
        assertEquals(28,observed.requested)
        assertEquals(input,codec.decodeFromString<ReplenishmentInput>(codec.encodeToString(input)))
        assertNull(codec.decodeFromString<ReplenishmentInput>("{}").deliveryWindow)
    }

    @Test fun firstArrivalCanBeCheckedWithoutASecondDate() {
        val incomplete = input.copy(nextVisitDate="")
        assertEquals(SupplyAmount(4),previewArrival(snapshot,incomplete,visit).single().balance)
        val noHistory = incomplete.copy(pattern=UsagePattern(),deliveryWindow=DeliveryWindow())
        assertEquals(SupplyAmount(10),previewArrival(snapshot,noHistory,visit).single().balance)
        assertNull(previewArrival(snapshot,incomplete.copy(pattern=UsagePattern()),visit).single().balance)
        assertThrows(IllegalArgumentException::class.java) { DeliveryDate(pending=true).resolve(visit) }
        assertEquals("2026-12-28",incomplete.copy(deliveryWindow=incomplete.deliveryWindow!!.copy(
            next=DeliveryDate(date="2026-12-28"))).nextDelivery())
    }

    @Test fun oneReceiptAndMixedSharesRespectFixedAmountsAndActuals() {
        val p = plan(input.copy(requestOverrides = mapOf("a" to 51))).copy(shipments = listOf(first,middle,last))
        fun units(rows: List<PlannedShipment>, receipts: List<Receipt> = emptyList()) =
            allocateDeliveries(p.copy(shipments=rows),receipts).amounts.values.map { it["a"] }
        assertEquals(listOf(51),units(listOf(first)))
        assertEquals(listOf(21,10,20),units(p.shipments))
        assertEquals(listOf(41,10),units(listOf(first,middle)))
        assertEquals(listOf(17,17,17),units(listOf(first,middle.copy(fixed=emptyMap(),equal=setOf("a")),last)))
        val receipt = Receipt(id="actual",date=first.date,lines=listOf(ReceiptLine(productId="a",quantity=19)),requestPlanId=p.id,shipmentId=first.id)
        assertEquals(listOf(10,22),units(p.shipments,listOf(receipt)))
        assertEquals(listOf(21,10,20),units(p.shipments,listOf(receipt.copy(cancelled=true))))
        val corrected = receipt.copy(lines=listOf(ReceiptLine(productId="a",quantity=39)))
        assertEquals(2L, allocateDeliveries(p.copy(shipments=listOf(first,middle)),listOf(corrected)).unassigned["a"])
        validate(snapshot.copy(replenishmentPlans=listOf(p),receipts=listOf(receipt)))
        val large = receipt.copy(lines=listOf(ReceiptLine(productId="a",quantity=MAX_REQUEST_QUANTITY)))
        validate(snapshot.copy(replenishmentPlans=listOf(p),receipts=listOf(large)))
        assertThrows(IllegalArgumentException::class.java) {validate(snapshot.copy(receipts=listOf(receipt)))}
    }

    @Test fun gapBeforeSecondShipmentAndReceiptDoNotDoubleCount() {
        val early = first.copy(equal=emptySet(),fixed=mapOf("a" to 2))
        val second = middle.copy(fixed=emptyMap(),equal=setOf("a"))
        val p = plan().copy(shipments=listOf(early,second))
        val gap = DeliveryGap("a","2026-12-17",SupplyAmount(2))
        assertEquals(listOf(gap),deliveryGaps(p,emptyList(),allocateDeliveries(p,emptyList())))
        val actual = listOf(Receipt(date=early.date,lines=listOf(ReceiptLine(productId="a",quantity=2)),requestPlanId=p.id,shipmentId=early.id))
        assertEquals(listOf(gap),deliveryGaps(p,actual,allocateDeliveries(p,actual)))
    }

    @Test fun twoProductsCanFinishTogetherAfterOnlyOneWasPartlyDelivered() {
        val other = Product(id="b",name="물품 B")
        val s = snapshot.copy(products=listOf(part,other))
        val i = input.copy(requestOverrides=mapOf("a" to 24,"b" to 10))
        val early = first.copy(equal=emptySet(),fixed=mapOf("a" to 8))
        val later = last.copy(equal=setOf("a","b"))
        val p = ReplenishmentPlan(id="two-products",input=i,
            calculation=calculateReplenishment(s,i,visit),shipments=listOf(early,later))
        val firstReceipt = Receipt(date=early.date,requestPlanId=p.id,shipmentId=early.id,
            lines=listOf(ReceiptLine(productId="a",quantity=6)))
        val pending = mapOf("a" to 18,"b" to 10)
        assertEquals(pending,allocateDeliveries(p,listOf(firstReceipt)).amounts[later.id])
        val lastReceipt = Receipt(date=later.date,requestPlanId=p.id,shipmentId=later.id,
            lines=pending.map { (id,q) -> ReceiptLine(productId=id,quantity=q) })
        fun remaining(lastReceipt: Receipt) = requestProgress(s.copy(receipts=listOf(firstReceipt,lastReceipt)),p)
            .associate { it.productId to it.remaining }
        assertEquals(mapOf("a" to 0,"b" to 0),remaining(lastReceipt))
        assertEquals(pending,remaining(lastReceipt.copy(cancelled=true)))
    }

    @Test fun copyingBookingUsesElapsedDaysAndFixedDateStaysFixedOnEdit() {
        val booking = Appointment(date="2026-11-27", time="09:00", deliveryDate=DeliveryDate(date="2026-11-30"))
        assertEquals("2026-11-30",booking.deliveryDate!!.resolve("2026-11-28"))
        assertEquals("2026-12-14",booking.nextBooking().deliveryDate!!.resolve(visit))
    }
}
