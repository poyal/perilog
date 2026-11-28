package com.poyal.perilog

import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.poyal.perilog.data.*
import com.poyal.perilog.benchmark.ArchiveFixture
import com.poyal.perilog.domain.inventory
import com.poyal.perilog.domain.requestProgress
import android.os.SystemClock
import com.poyal.perilog.ui.JournalViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class LongHistoryFlowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<PerilogApplication>()

    @Test fun oneYearOfMixedRecords() = exerciseArchive(1)
    @Test fun fiveYearsOfMixedRecords() = exerciseArchive(5)
    @Test fun tenYearsOfMixedRecords() = exerciseArchive(10)

    private fun node(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
        return compose.onNode(matcher)
    }

    private fun tab(text: String) =
        node(hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performClick()

    private fun visible(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        val target = node(matcher)
        if (target.onAncestors().filter(hasScrollAction()).fetchSemanticsNodes().isNotEmpty()) target.performScrollTo()
        return target.assertIsDisplayed()
    }

    private fun click(text: String) = visible(hasText(text) and hasClickAction()).performClick()

    private fun awaitEditor(id: String) {
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[JournalViewModel::class.java] }
        compose.waitUntil(30_000) { vm.editor.value?.id == id }
    }

    private fun timing(years: Long, name: String, start: Long) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
            putString("archive_timing", "${years}y/$name=${SystemClock.elapsedRealtime() - start}")
        })
    }

    private fun exerciseArchive(years: Long) {
        val last = LocalDate.now().minusDays(1)
        val first = last.minusYears(years).minusDays(1)
        val span = ChronoUnit.DAYS.between(first, last)
        val days = span.toInt() + 1
        val generator = ArchiveFixture(days, last.plusDays(1), mixed = true)
        val fixture = generator.build()
        val records = fixture.treatments
        runBlocking { app.repository.restore(fixture) }

        tab("기록")
        val oldest = "day-$days"
        val list = node(hasTestTag("history-list"))
        list.performScrollToKey(oldest)
        node(hasTestTag("record-menu-$oldest")).performClick()
        click("수정")
        awaitEditor(oldest)
        Espresso.pressBack()

        tab("재고")
        click("이력")
        node(hasTestTag("history-list")).performScrollToKey("USAGE:$oldest")
        node(hasText("기록 보기") and hasAnyAncestor(hasTestTag("stock-history-USAGE:$oldest"))).performClick()
        awaitEditor(oldest)
        Espresso.pressBack()
        node(hasText("재고 이력"))
        Espresso.pressBack()

        tab("기록")
        node(hasTestTag("history-list")).performScrollToIndex(0)
        click("표"); click("필터")
        node(hasContentDescription("조회 기간")).performClick()
        node(hasText("기간 지정") and hasAnyAncestor(isPopup())).performClick()
        node(hasContentDescription("날짜 직접 입력")).performClick()
        val fields = compose.onAllNodes(hasSetTextAction())
        val until = first.plusDays(2)
        fields[0].performTextReplacement(first.toString())
        fields[1].performTextReplacement(until.toString())
        click("적용"); click("닫기")
        val count = records.count { it.date in first.toString()..until.toString() }
        val caption = "${first.toString().replace('-', '.')} ~ ${until.toString().replace('-', '.')} · ${count}건"
        node(hasText(caption)).assertIsDisplayed()
        node(hasTestTag("record-cell-$oldest-0")).performClick()
        click("기록 열기")
        awaitEditor(oldest)

        Espresso.pressBack()
        node(hasText("기록 표")).assertIsDisplayed()
        node(hasContentDescription("뒤로")).performClick()
        tab("홈")
        node(hasContentDescription("설정")).performClick()
        click("병원 일정")
        val forecastStart = SystemClock.elapsedRealtime()
        click("예상 잔량 계산 보기")
        visible(hasText("방문일에 약 86 EA 남을 예상"))
        timing(years, "forecastReadyMs", forecastStart)
        // The last 28 days contain one machine use per day and at most one confirmed additional use.
        val extraCapUse = records.count { it.date >= last.minusDays(27).toString() && it.kind == "MANUAL" && it.usageConfirmed }
        val shortage = if (extraCapUse == 0) "2" else "2.3"
        visible(hasText("방문 전 약 $shortage EA 부족 예상"))
        repeat(3) { Espresso.pressBack() }
        tab("재고")
        click("입고 요청 계산기")
        click("${last.plusDays(8)} 입고 요청")
        click("물품 받았어요")
        visible(hasContentDescription("측정용 마개 받음")).performClick()
        val quantity = visible(hasSetTextAction() and hasContentDescription("측정용 마개 이번에 받은 수량"))
        quantity.performTextReplacement("10")
        quantity.assertTextContains("10")
        compose.runOnIdle {
            val ime = compose.activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ime.hideSoftInputFromWindow(compose.activity.window.decorView.windowToken, 0)
        }
        compose.waitForIdle()
        val saveDelivery = visible(hasText("받은 수량 저장") and hasClickAction()).assertIsEnabled()
        val deliveryStart = SystemClock.elapsedRealtime()
        saveDelivery.performClick()
        node(hasText("물품 받았어요") and hasClickAction()).assertExists()
        val afterDelivery = runBlocking { app.repository.snapshot() }
        assertEquals(2, afterDelivery.receipts.count { it.requestPlanId == "archive-plan" })
        assertEquals(15, inventory(afterDelivery).products.getValue("cap").balance)
        assertEquals(5, requestProgress(afterDelivery, afterDelivery.replenishmentPlans.single()).single { it.productId == "cap" }.remaining)
        timing(years, "deliveryReadyMs", deliveryStart)

        val file = File(app.cacheDir, "long-history-$years.json")
        try {
            runBlocking {
                val expected = app.repository.snapshot().copy(exportedAt = 0)
                assertEquals(records.map { it.id }.toSet(), expected.treatments.map { it.id }.toSet())
                assertEquals(records.size, expected.usages.size)
                val uri = Uri.fromFile(file)
                app.backup.export(uri)
                assertTrue(file.length() > 0)
                val other = expected.copy(products = expected.products.map { it.copy(memo = "복원 전 원본") })
                app.repository.restore(other)
                val restore = app.backup.restoreMeasured(app.backup.read(uri))
                val restored = app.repository.snapshot().copy(exportedAt = 0)
                assertEquals(expected, restored)
                assertEquals(100, inventory(restored).products.getValue("fluid").balance)
                assertEquals(generator.firstBalance(), inventory(restored, first.toString()).products.getValue("fluid").balance)
                val original = app.backup.read(Uri.fromFile(restore.protection))
                assertEquals(other, original.copy(exportedAt = 0))
                val undo = app.backup.restoreMeasured(original)
                assertEquals(other, app.repository.snapshot().copy(exportedAt = 0))
                assertTrue(restore.protection.delete())
                assertTrue(undo.protection.delete())
                val summary = "$years years $first..$last: ${records.size} treatments, ${expected.receipts.size} receipts, ${expected.audit.size} audits, ${file.length()} JSON bytes"
                InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("archive_summary", summary) })
            }
        } finally {
            file.delete()
        }
    }
}
