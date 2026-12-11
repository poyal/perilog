package com.poyal.perilog

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.poyal.perilog.data.*
import com.poyal.perilog.domain.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30,31,35],application=android.app.Application::class)
class ReplenishmentRepositoryTest {
    private lateinit var db:JournalDb
    private lateinit var repo:Repository
    private val p=Product(id="p",name="물품")
    private val date="2026-10-03"
    @Before fun setup() {db=Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),JournalDb::class.java).allowMainThreadQueries().build();repo=Repository(db)}
    @After fun close() {db.close()}
    private suspend fun prepare():ReplenishmentPlan {
        repo.product(p)
        val pattern=UsagePattern(mode="DIRECT",directItems=listOf(Item(p.id,p.name,7)))
        val input=ReplenishmentInput(visitDate=date,nextVisitDate="2026-11-02",historyFrom="2026-09-05",historyTo="2026-10-02",pattern=pattern)
        val plan=ReplenishmentPlan(id="plan",input=input,calculation=calculateReplenishment(repo.snapshot(),input,date))
        repo.replenishmentPlan(plan)
        return plan
    }
    @Test fun requestNeverChangesStockAndLinkedReceiptsAreIdempotent()=runBlocking {
        val plan=prepare()
        assertFalse(inventory(repo.snapshot(),date).products.getValue(p.id).registered)
        val one=Receipt(id="one",date=date,lines=listOf(ReceiptLine(productId=p.id,quantity=15)),requestPlanId=plan.id)
        repo.receipt(one);repo.receipt(one)
        assertEquals(15,inventory(repo.snapshot(),date).products.getValue(p.id).balance)
        assertEquals(15,requestProgress(repo.snapshot(),plan).single().remaining)
        repo.receipt(one.copy(id="two",lines=listOf(ReceiptLine(productId=p.id,quantity=15))))
        assertEquals(0,requestProgress(repo.snapshot(),plan).single().remaining)
        repo.receipt(one.copy(cancelled=true))
        assertEquals(15,inventory(repo.snapshot(),date).products.getValue(p.id).balance)
        assertEquals(15,requestProgress(repo.snapshot(),plan).single().remaining)
    }
    @Test fun editingRequestAfterReceivingDoesNotAlterActualReceipts()=runBlocking {
        val plan=prepare()
        val receipt=Receipt(date=date,lines=listOf(ReceiptLine(productId=p.id,quantity=15)),requestPlanId=plan.id)
        repo.receipt(receipt)
        val input=plan.input.copy(requestOverrides=mapOf(p.id to 10))
        val changed=plan.copy(input=input,calculation=calculateReplenishment(repo.snapshot(),input,date,plan.calculation.basis))
        repo.replenishmentPlan(changed)
        assertEquals(listOf(receipt),repo.snapshot().receipts)
        assertEquals(5L,requestProgress(repo.snapshot(),changed).single().excess)
        assertEquals(15,inventory(repo.snapshot(),date).products.getValue(p.id).balance)
    }
    @Test fun backupRoundTripPreservesRequestSnapshotsAndLinks()=runBlocking {
        val plan=prepare()
        repo.receipt(Receipt(date=date,lines=listOf(ReceiptLine(productId=p.id,quantity=15)),requestPlanId=plan.id))
        val source=repo.snapshot()
        val restored=codec.decodeFromString<Snapshot>(codec.encodeToString(source))
        repo.restore(Snapshot());repo.restore(restored)
        assertEquals(source.replenishmentPlans,repo.snapshot().replenishmentPlans)
        assertEquals(source.receipts,repo.snapshot().receipts)
        assertEquals(15,requestProgress(repo.snapshot(),plan).single().remaining)
        val old=codec.decodeFromString<Snapshot>("""{"products":[{"id":"p","name":"물품"}]}""")
        repo.restore(old);assertTrue(repo.snapshot().replenishmentPlans.isEmpty())
    }
    @Test fun partialShipmentPreservesPromisedQuantityThroughCorrectionsAndRestore()=runBlocking {
        val old=prepare()
        val window=old.input.copy(calculationVersion=2,deliveryWindow=DeliveryWindow())
        val first=PlannedShipment(date=date,equal=setOf(p.id))
        val second=PlannedShipment(date="2026-10-18",fixed=mapOf(p.id to 10))
        val plan=old.copy(input=window,calculation=calculateReplenishment(repo.snapshot(),window,date),shipments=listOf(first,second))
        repo.replenishmentPlan(plan,old)
        val r=Receipt(date=date,requestPlanId=plan.id,shipmentId=first.id,lines=listOf(ReceiptLine(productId=p.id,quantity=18)))
        repo.receipt(r);repo.receipt(r)
        val actual=repo.snapshot().receipts.single()
        assertEquals(20,actual.plannedQuantities[p.id])
        assertEquals(2L,allocateDeliveries(plan,listOf(actual)).unassigned[p.id])
        assertTrue(runCatching {repo.receipt(r.copy(id="duplicate"))}.isFailure)
        assertTrue(runCatching {repo.replenishmentPlan(plan.copy(shipments=listOf(second)),plan)}.isFailure)
        repo.receipt(actual.copy(lines=listOf(actual.lines.single().copy(quantity=19))))
        val saved=repo.snapshot()
        repo.restore(codec.decodeFromString<Snapshot>(codec.encodeToString(saved)))
        assertEquals(saved.receipts,repo.snapshot().receipts)
        assertEquals(20,saved.receipts.single().plannedQuantities[p.id])
        assertEquals(19,inventory(saved,date).products.getValue(p.id).balance)
        repo.receipt(saved.receipts.single().copy(cancelled=true))
        assertEquals(20,allocateDeliveries(plan,repo.snapshot().receipts).amounts[first.id]?.get(p.id))
    }

    @Test fun brokenReceiptLinkOrMalformedPlanCannotReplaceData()=runBlocking {
        prepare();val before=repo.snapshot()
        assertTrue(runCatching {repo.receipt(Receipt(date=date,lines=listOf(ReceiptLine(productId=p.id,quantity=1)),requestPlanId="missing"))}.isFailure)
        assertEquals(before.receipts,repo.snapshot().receipts)
        val malformed=before.copy(replenishmentPlans=before.replenishmentPlans.map { it.copy(calculation=it.calculation.copy(days=0)) })
        assertTrue(runCatching {repo.restore(malformed)}.isFailure)
        assertEquals(before.replenishmentPlans,repo.snapshot().replenishmentPlans)
    }
}
