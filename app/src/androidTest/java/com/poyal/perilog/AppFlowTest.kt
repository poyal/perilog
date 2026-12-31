package com.poyal.perilog

import android.app.KeyguardManager
import android.content.Context
import android.content.res.Configuration
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.PowerManager
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.poyal.perilog.data.*
import com.poyal.perilog.domain.*
import com.poyal.perilog.ui.JournalViewModel
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/** Device E2E: drive real Compose screens and verify persisted Room data/stock, without APIs. */
@RunWith(AndroidJUnit4::class)
class AppFlowTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    @get:Rule val failureCapture=object:TestWatcher() {
        override fun failed(e:Throwable,description:Description) {runCatching{screenshot("failure-${description.methodName}.png")}}
    }
    private val app get()=ApplicationProvider.getApplicationContext<PerilogApplication>()
    private val p=Product(id="test-fluid",name="투석액 1.5% · 테스트",color=0xFF2167B8)
    private val yesterday get()=LocalDate.now().minusDays(1).toString()
    private fun snapshot()=runBlocking{app.repository.snapshot()}
    @Before fun reset() {
        runBlocking {app.repository.restore(Snapshot(products=listOf(p),
            preferences=Preferences(darkMode="LIGHT",celebrate=false),
            templates=listOf(UsageTemplate(id="night",name="밤 구성",items=listOf(Item(p.id,p.name,2)))),
            receipts=listOf(Receipt(date=LocalDate.now().minusDays(10).toString(),createdAt=1,lines=listOf(ReceiptLine(productId=p.id,quantity=10))))))}
        await("Home after fixture restore"){compose.onAllNodesWithText("오늘 기록 시작").fetchSemanticsNodes(atLeastOneRootRequired=false).isNotEmpty()}
    }
    private fun await(description:String="Expected application state",timeoutMs:Long=10000,condition:()->Boolean) {
        try {compose.waitUntil(timeoutMs,condition)}
        catch(error:ComposeTimeoutException){
            val interactive=app.getSystemService(PowerManager::class.java).isInteractive
            val locked=app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
            val focused=runCatching{compose.activity.hasWindowFocus()}.getOrNull()
            throw AssertionError("$description was not ready after $timeoutMs ms (interactive=$interactive, keyguardLocked=$locked, windowFocused=$focused)",error)
        }
    }
    private fun node(text:String)=compose.onNodeWithText(text)
    private fun show(n:SemanticsNodeInteraction):SemanticsNodeInteraction {
        await("UI node before scrolling"){runCatching{n.fetchSemanticsNode()}.isSuccess}
        val parents=n.onAncestors().filter(hasScrollAction())
        for(index in parents.fetchSemanticsNodes().indices.reversed())runCatching{parents[index].performScrollTo()}
        runCatching{n.performScrollTo()}
        return n}
    private fun click(text:String) {
        val dialog=compose.onAllNodes(hasText(text) and hasClickAction() and hasAnyAncestor(isDialog()))
        if(dialog.fetchSemanticsNodes().isNotEmpty())show(dialog[0]).performClick()
        else show(compose.onNode(hasText(text) and hasClickAction())).performClick()
    }
    private fun select(label:String,value:String) {
        show(compose.onNodeWithContentDescription(label)).performClick()
        show(compose.onNode(hasText(value) and hasClickAction() and hasAnyAncestor(isPopup()))).performClick()
    }
    private fun selectedValue(label:String,value:String) {compose.onNodeWithContentDescription(label).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,value))}
    private fun tab(text:String) {
        hideKeyboard()
        val matcher=hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
        await("Navigation tab $text after keyboard dismissal"){compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()}
        compose.onNode(matcher).performClick()
    }
    private fun field(label:String)=compose.onNode(hasSetTextAction() and (hasText(label) or hasContentDescription(label)))
    private fun input(label:String,value:String) {show(field(label)).performTextReplacement(value)}
    private fun back() {deviceBack()}
    private fun visitTreatmentGuideAndReturn() {
        compose.onNodeWithContentDescription("이 화면 사용 안내").performClick()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        node("전체 사용 안내").assertExists()
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        instrumentation.waitForIdleSync()
        node("전체 사용 안내").assertDoesNotExist()
    }
    private fun deviceBack() {compose.runOnIdle{compose.activity.onBackPressedDispatcher.onBackPressed()};compose.waitForIdle()}
    private fun hideKeyboard() {compose.runOnIdle{(compose.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(compose.activity.window.decorView.windowToken,0)};compose.waitForIdle()}
    private fun showKeyboard(label:String,phase:String) {
        await("$phase window focus",30000){compose.activity.hasWindowFocus()}
        show(field(label)).performClick()
        compose.runOnIdle {
            val activity=compose.activity
            WindowCompat.getInsetsController(activity.window,activity.window.decorView).show(WindowInsetsCompat.Type.ime())
        }
        await("$phase software keyboard visible",30000) {
            ViewCompat.getRootWindowInsets(compose.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime())==true
        }
        await("$phase navigation hidden above keyboard",30000) {
            compose.onAllNodesWithText("재고",useUnmergedTree=true).fetchSemanticsNodes().isEmpty()
        }
    }
    private fun stock(q:Int) {assertEquals(q,inventory(snapshot()).products.getValue(p.id).balance)}
    private fun openTemplates(){compose.onNodeWithContentDescription("설정").performClick();click("사용 구성")}
    private fun beforeAndTemplate() {
        input("몸무게","62.3");input("수축기 혈압","120");input("이완기 혈압","80")
        click("밤 구성")
    }
    @Test fun aboutWorksOfflineAndDarkThemeSurvivesRecreation() {
        compose.onNodeWithContentDescription("설정").performClick()
        click("화면·표시");click("어둡게"); click("화면 설정 저장")
        await { snapshot().preferences.darkMode == "DARK" }
        back();click("앱 정보·문의")
        node("제작자  Poyal").assertExists();back();click("업데이트")
        click("업데이트 확인")
        await { compose.onAllNodesWithText("아직 공개된 정식 릴리즈가 없어요.").fetchSemanticsNodes().isNotEmpty() }
        screenshot("about-dark.png")
        show(node("다운로드 폴더 열기")).assertExists()
        show(node("업데이트와 데이터")).assertExists()
        compose.activityRule.scenario.recreate()
        await { compose.onAllNodesWithText("업데이트").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("DARK", snapshot().preferences.darkMode)
        back()
        await { compose.onAllNodesWithText("설정").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun machineEntryAndAdditionalUseWorkOffline() {
        click("오늘 기록 시작");beforeAndTemplate()
        input("초기배액량","2300");input("기계 제수량","600")
        show(node("900 mL")).assertIsDisplayed()
        node("초기배액량 − 이전 최종 주입 설정값 + 기계 제수량").assertDoesNotExist()
        show(compose.onNodeWithContentDescription("제수량 도움말")).performClick()
        node("초기배액량 − 이전 최종 주입 설정값 + 기계 제수량").assertIsDisplayed()
        fun changeBasisAndCheckTotal(basis: String, total: String) {
            input("이 기록의 이전 주입 기준", basis)
            click("닫기")
            // Android returns focus and resizes the editor after the dialog window closes.
            await("Treatment editor after calculation dialog") {
                compose.activity.hasWindowFocus() &&
                    compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() &&
                    ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                        ?.isVisible(WindowInsetsCompat.Type.ime()) == false
            }
            show(node(total)).assertIsDisplayed()
        }
        changeBasisAndCheckTotal("2100", "800 mL")
        show(compose.onNodeWithContentDescription("제수량 도움말")).performClick()
        changeBasisAndCheckTotal("2000", "900 mL")
        click("기록 저장");await{snapshot().treatments.size==1}
        node("오늘도 기록을 마쳤어요").assertExists()
        assertEquals(900,snapshot().treatments.single().totalUf());stock(8)
        tab("기록");compose.onNodeWithContentDescription("기록 추가").performClick();click("추가투석 기록 추가")
        await("Additional treatment editor after records navigation"){compose.onAllNodesWithText("이번 기록만 수량 조정").fetchSemanticsNodes().isNotEmpty()}
        click("밤 구성");click("기록 저장")
        await{snapshot().treatments.size==2}
        assertTrue(snapshot().treatments.single{it.kind=="MANUAL"}.complete())
        assertNull(snapshot().treatments.single{it.kind=="MANUAL"}.manualDrain);stock(6)
        tab("재고");node("6").assertExists()
    }
    @Test fun doubleTapSaveThenBackupAndRestoreKeepsOneUsageAndItsOriginalId() {
        click("오늘 기록 시작"); beforeAndTemplate()
        input("초기배액량","2300"); input("기계 제수량","600")
        hideKeyboard()
        show(node("기록 저장")).performTouchInput { doubleClick() }
        await { snapshot().treatments.size == 1 }
        val saved = snapshot().treatments.single()
        assertEquals(900, saved.totalUf()); stock(8)
        tab("기록")
        show(compose.onNodeWithTag("record-menu-${saved.id}")).performClick(); click("삭제")
        click("확인"); await { snapshot().treatments.isEmpty() }; stock(10)
        click("되돌리기"); await { snapshot().treatments.size == 1 }; stock(8)
        val file = File(app.cacheDir, "daily-round-trip.json")
        try {
            runBlocking {
                app.backup.export(file)
                app.repository.restore(Snapshot())
                app.backup.restore(app.backup.read(file))
            }
            compose.activityRule.scenario.recreate()
            val restored = snapshot()
            assertEquals(saved, restored.treatments.single())
            val usage = restored.usages.single()
            assertEquals(saved.id, usage.id); assertFalse(usage.cancelled)
            assertEquals(saved.items, usage.items); stock(8)
            tab("재고"); show(node("8")).assertIsDisplayed()
        } finally { file.delete() }
    }

    @Test fun longStockItemNameAndQuantityRemainReadableInHistory() {
        val name = "야간 치료를 위해 별도로 보관하는 투석액 고농도 포도당 보라색 포장 이천 밀리리터"
        runBlocking {
            val s = app.repository.snapshot()
            app.repository.restore(s.copy(products = listOf(p.copy(name = name))))
        }
        tab("재고"); click("이력")
        fun assertReadable(node: SemanticsNodeInteraction, description: String) {
            val layouts = mutableListOf<TextLayoutResult>()
            show(node).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            val last = layout.lineCount - 1
            val bounds = (0..last).map { line -> layout.getLineLeft(line) to layout.getLineRight(line) }
            // Compose measures glyph advances in fractional pixels but exposes integer layout sizes.
            val details = "$description: size=${layout.size}, lines=$bounds, bottom=${layout.getLineBottom(last)}"
            if (layout.hasVisualOverflow) android.util.Log.i("PerilogTextLayout", details)
            assertFalse(details, (0..last).any(layout::isLineEllipsized))
            assertEquals(details, layout.layoutInput.text.length, layout.getLineEnd(last, visibleEnd = true))
            assertTrue(details, bounds.all { (left, right) -> left >= -1f && right <= layout.size.width + 1f })
            assertTrue(details, layout.getLineBottom(last) <= layout.size.height + 1f)
        }
        for (theme in listOf("LIGHT", "DARK")) {
            runBlocking { app.repository.preferences(snapshot().preferences.copy(darkMode = theme)) }
            await("Rendered $theme background") {
                val pixels = compose.onRoot().captureToImage().toPixelMap()
                (pixels[1, pixels.height / 3].luminance() < .2f) == (theme == "DARK")
            }
            assertReadable(compose.onNodeWithText("전체 품목", useUnmergedTree = true), "$theme 전체 품목 필터")
            assertReadable(compose.onNodeWithText(name, useUnmergedTree = true), "$theme 재고 이력 품목명")
            assertReadable(compose.onNodeWithText("+10 EA", useUnmergedTree = true), "$theme 입고 수량과 단위")
            assertEquals(10, inventory(snapshot()).products.getValue(p.id).balance)
            screenshot("stock-history-long-name-$theme.png")
            select("이력 품목", name)
            val selected = hasText(name) and hasAnyAncestor(hasContentDescription("이력 품목"))
            assertReadable(compose.onNode(selected, useUnmergedTree = true), "$theme 선택한 품목 필터")
            select("이력 품목", "전체 품목")
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun backupSettingsExposeNamedReachableActions() {
        compose.onNodeWithContentDescription("설정").performClick()
        click("데이터 내보내기·가져오기")
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            compose.enableAccessibilityChecks()
            compose.onRoot().tryPerformAccessibilityChecks()
        }
        listOf("전체 데이터 내보내기", "백업 파일 가져오기").forEach { label ->
            show(compose.onNode(hasText(label) and hasClickAction())).assertIsDisplayed()
        }
    }

    @Test fun deletingRecordCancelsUsageAndUndoRestoresItWithoutAllocationWarnings() {
        runBlocking {
            val s=snapshot()
            app.repository.restore(s.copy(receipts=s.receipts.map{r->r.copy(lines=r.lines.map{it.copy(quantity=1)})}))
            app.repository.save(Treatment(id="delete-undo",items=listOf(Item(p.id,p.name,2))),true)
        }
        val before=snapshot();stock(-1)
        await{compose.onAllNodesWithText("이어서 입력하기").fetchSemanticsNodes().isNotEmpty()}
        node("재고 확인 필요").assertDoesNotExist()
        tab("재고")
        await{compose.onAllNodesWithText("-1").fetchSemanticsNodes().isNotEmpty()}
        compose.onAllNodesWithText("미배정",substring=true).assertCountEquals(0)
        show(node(p.name)).performClick()
        node("사용 내역 중 1EA의 입고·재고를 확인해 주세요.").assertDoesNotExist()
        back();tab("기록")
        show(compose.onNodeWithTag("record-menu-delete-undo")).performClick();click("삭제")
        node("연결된 물품 사용도 함께 취소해 재고에 반영해요. ‘되돌리기’로 기록과 사용 내역을 함께 복구할 수 있어요.").assertExists()
        click("확인");await{snapshot().treatments.isEmpty()}
        stock(1);assertTrue(snapshot().usages.single().cancelled)
        click("되돌리기");await{snapshot().treatments.size==1}
        stock(-1);assertEquals(before.treatments,snapshot().treatments);assertEquals(before.usages,snapshot().usages)
        show(compose.onNodeWithTag("record-menu-delete-undo")).performClick();click("삭제");click("확인")
        await{snapshot().treatments.isEmpty()};stock(1);assertTrue(snapshot().usages.single().cancelled)
    }
    @Test fun stockMenuCanAdjustWithReasonCancelAndSetObservedQuantity() {
        val expiry=LocalDate.now().plusDays(2).toString()
        runBlocking {
            val receipt=snapshot().receipts.single()
            app.repository.receipt(receipt.copy(lines=receipt.lines.map{it.copy(expiry=expiry)}))
        }
        tab("재고");show(node(p.name)).performClick()
        node("재고 상세").assertExists();field("직접 확인한 수량").assertDoesNotExist()
        compose.onAllNodesWithText("사용기한",substring=true).assertCountEquals(0)
        deviceBack();node("재고 관리").assertExists()
        show(compose.onNodeWithContentDescription("${p.name} 재고 메뉴")).performClick()
        click("수량 추가·차감");node("조정 저장").assertIsNotEnabled()
        input("변경 수량","2");node("조정 저장").assertIsNotEnabled()
        input("변경 사유 · 필수","포장 손상")
        input("변경 수량","1.5");node("조정 저장").assertIsNotEnabled()
        input("변경 수량","2");compose.activityRule.scenario.recreate()
        await{compose.onAllNodes(hasSetTextAction() and hasText("포장 손상")).fetchSemanticsNodes().isNotEmpty()}
        field("변경 수량").assertTextContains("2");stock(10)
        show(node("적용 후 현재 재고 8 EA")).assertIsDisplayed()
        click("조정 저장");click("확인");await{snapshot().adjustments.size==1};stock(8)
        assertTrue(snapshot().counts.isEmpty() && snapshot().usages.isEmpty())
        assertEquals(expiry,inventory(snapshot()).products.getValue(p.id).lots.single().expiry)
        show(node(p.name)).performClick();click("이 품목 이력");show(node("포장 손상")).assertIsDisplayed()
        click("조정 취소");click("확인");await{snapshot().adjustments.single().cancelled};stock(10)
        deviceBack();node("재고 상세").assertExists()
        click("수량 추가·차감");click("추가");input("변경 수량","1");input("변경 사유 · 필수","누락 수량 추가")
        click("조정 저장");click("확인");await{snapshot().adjustments.size==2};stock(11)
        assertEquals(listOf(-2,1),snapshot().adjustments.sortedBy{it.createdAt}.map{it.delta})
        back();show(compose.onNodeWithContentDescription("${p.name} 재고 메뉴")).performClick();click("수량 맞추기")
        input("직접 확인한 수량","7");stock(11);click("현재 수량 저장");click("확인")
        await{snapshot().counts.size==1};stock(7)
        assertEquals(2,snapshot().adjustments.size);assertEquals(10,snapshot().receipts.single().lines.single().quantity)
    }
    @Test fun productAndBulkReceiptCanBeCreatedEditedAndCancelled() {
        fun saveReceipt() {
            showKeyboard("입고 수량","Receipt save")
            var bounds=node("함께 저장").getBoundsInRoot()
            var stableSince=android.os.SystemClock.uptimeMillis()
            await("Receipt save button after keyboard animation") {
                val current=node("함께 저장").getBoundsInRoot()
                if(current!=bounds) {bounds=current;stableSince=android.os.SystemClock.uptimeMillis()}
                android.os.SystemClock.uptimeMillis()-stableSince>=500
            }
            node("함께 저장").assertIsDisplayed().assertIsEnabled().performClick()
        }
        runBlocking { app.repository.restore(Snapshot(preferences=Preferences(celebrate=false))) }
        tab("재고");click("첫 품목 등록");click("+ 품목 추가")
        input("제품명 · 농도 · 규격","카세트 테스트")
        field("제품명 · 농도 · 규격").performClick()
        node("저장").assertIsDisplayed().performClick()
        await{snapshot().products.size==1 && snapshot().products.single().name=="카세트 테스트"}
        back();click("입고 등록");input("입고 수량","12");saveReceipt()
        await{snapshot().receipts.size==1}
        assertEquals(12,inventory(snapshot()).products.values.single().balance)
        assertNull(snapshot().receipts.single().lines.single().expiry)
        click("이력");click("수정");input("입고 수량","15");saveReceipt()
        await{snapshot().receipts.single().lines.single().quantity==15}
        click("입고 취소");click("확인");await{snapshot().receipts.single().cancelled}
        assertEquals(0,inventory(snapshot()).products.values.single().balance)
    }
    @Test fun stockHistoryFiltersAllEventsAndSurvivesReceiptEditingAndRecreation() {
        val q=Product(id="history-line",name="라인 · 테스트",kind="소모품")
        val receipt=snapshot().receipts.single()
        runBlocking {
            app.repository.product(q)
            app.repository.receipt(receipt.copy(lines=receipt.lines+ReceiptLine(productId=q.id,quantity=4)))
            app.repository.save(Treatment(id="history-use",items=listOf(Item(p.id,p.name,2))),true)
            app.repository.adjustment(StockAdjustment(id="history-loss",productId=p.id,delta=-1,memo="포장 손상",cancelled=true))
            app.repository.adjustment(StockAdjustment(id="history-add",productId=p.id,delta=3,memo="누락 수량 추가"))
            app.repository.count(StockCount(id="history-count",productId=p.id,quantity=5))
        }
        tab("재고");click("이력");show(node("5건")).assertIsDisplayed()
        listOf("RECEIPT:${receipt.id}","USAGE:history-use","LOSS:history-loss","ADD:history-add","COUNT:history-count").forEach{
            compose.onNodeWithTag("stock-history-$it").assertExists()
        }
        show(node("기준 5 EA")).assertIsDisplayed();show(node("−2 EA")).assertIsDisplayed();show(node("+3 EA")).assertIsDisplayed()
        select("이력 종류","사용");compose.onNodeWithTag("stock-history-USAGE:history-use").assertExists()
        compose.onNodeWithTag("stock-history-RECEIPT:${receipt.id}").assertDoesNotExist()
        select("이력 종류","전체");select("이력 품목",q.name)
        node("+4 EA").assertExists();node(p.name).assertDoesNotExist()
        select("이력 기간","7D");node("선택한 조건에 해당하는 재고 이력이 없어요.").assertExists()
        select("이력 기간","전체 기간");select("이력 품목","전체 품목");select("이력 상태","취소된 내역")
        compose.onNodeWithTag("stock-history-LOSS:history-loss").assertExists()
        compose.onNodeWithTag("stock-history-USAGE:history-use").assertDoesNotExist()
        compose.activityRule.scenario.recreate()
        await{compose.onAllNodesWithTag("stock-history-LOSS:history-loss").fetchSemanticsNodes().isNotEmpty()}
        selectedValue("이력 상태","취소된 내역");node("취소됨").assertExists()
        select("이력 상태","유효한 내역");select("이력 종류","입고");select("이력 품목",q.name)
        click("수정");input("입고 메모","수정한 입고 메모");click("함께 저장")
        await{snapshot().receipts.single().memo=="수정한 입고 메모"}
        selectedValue("이력 종류","입고");selectedValue("이력 품목",q.name);selectedValue("이력 상태","유효한 내역")
        show(node("수정한 입고 메모")).assertIsDisplayed();stock(5)
        select("이력 종류","사용");select("이력 품목",p.name);click("기록 보기")
        await{compose.onAllNodesWithText("이번 기록만 수량 조정").fetchSemanticsNodes().isNotEmpty()}
        back();selectedValue("이력 종류","사용");selectedValue("이력 품목",p.name)
        click("사용 취소");click("확인");await{snapshot().usages.single().cancelled}
        assertFalse(snapshot().treatments.single().usageConfirmed);stock(5)
        select("이력 상태","취소된 내역");compose.onNodeWithTag("stock-history-USAGE:history-use").assertExists()
    }
    @Test fun templateQuantityCanBeClearedRetypedAndOnlyThisRecordAdjusted() {
        openTemplates();click("수정");input("${p.name} 수량","")
        field("${p.name} 수량").assertExists();node("저장").assertIsNotEnabled()
        input("${p.name} 수량","4");click("저장")
        await{snapshot().templates.single().items.single().quantity==4}
        stock(10);back();back();click("오늘 기록 시작");beforeAndTemplate()
        click("이번 기록만 수량 조정");input("${p.name} 수량","3");click("수량 조정 마치기")
        stock(10);click("기록 저장");await{snapshot().treatments.size==1};stock(7)
        assertEquals(4,snapshot().templates.single().items.single().quantity)
        assertEquals("night",snapshot().treatments.single().usageTemplateId)
        assertEquals("밤 구성",snapshot().treatments.single().compositionName(snapshot()))
        click("기록하기");input("초기배액량","2300");input("기계 제수량","600");click("기록 저장")
        await{snapshot().treatments.single().complete()};stock(7)
        assertEquals(1,snapshot().usages.size)
    }
    @Test fun productColorFollowsItsIdInManagementChooserAndSelectedChips() {
        tab("재고");click("품목 관리 · 색상");click(p.name)
        show(compose.onNodeWithContentDescription("색상 #47956E")).performClick();click("저장")
        await{snapshot().products.single().color==0xFF47956E}
        back();click("사용 구성 관리")
        compose.onNodeWithContentDescription("${p.name} 색상 #47956E").assertExists()
        click("수정");compose.onNodeWithContentDescription("${p.name} 색상 #47956E").assertExists()
        back();back();tab("홈");click("오늘 기록 시작")
        click("이번 기록만 수량 조정")
        compose.onNodeWithContentDescription("${p.name} 색상 #47956E").assertExists()
        click("수량 조정 마치기")
        click("밤 구성");compose.onNodeWithContentDescription("${p.name} 색상 #47956E").assertExists()
        stock(10)
    }
    @Test fun unsavedProductSurvivesRecreationAndBackRequiresDiscard() {
        tab("재고");click("품목 관리 · 색상");click(p.name)
        input("제품명 · 농도 · 규격","저장 전 이름")
        compose.activityRule.scenario.recreate()
        await{compose.onAllNodes(hasSetTextAction() and hasText("저장 전 이름")).fetchSemanticsNodes().isNotEmpty()}
        back();node("변경 내용을 버릴까요?").assertExists();compose.onNode(hasText("취소") and hasAnyAncestor(isDialog())).performClick()
        field("제품명 · 농도 · 규격").assertTextContains("저장 전 이름")
        back();click("확인")
        assertEquals(p.name,snapshot().products.single().name);stock(10)
    }
    @Test fun unsavedTemplateAndReceiptSurviveRecreationWithoutMovingStock() {
        openTemplates();click("수정");input("${p.name} 수량","5")
        field("${p.name} 수량").assertTextContains("5")
        compose.waitForIdle()
        compose.activityRule.scenario.recreate()
        await{compose.onAllNodes(hasSetTextAction() and hasText("5")).fetchSemanticsNodes().isNotEmpty()}
        stock(10);back();click("확인");assertEquals(2,snapshot().templates.single().items.single().quantity)
        back();back();tab("재고");click("입고 등록");input("입고 수량","8")
        field("입고 수량").assertTextContains("8")
        node("함께 저장").assertIsEnabled()
        compose.waitForIdle()
        compose.activityRule.scenario.recreate()
        await{compose.onAllNodes(hasSetTextAction() and hasText("8")).fetchSemanticsNodes().isNotEmpty()}
        stock(10);back();click("확인");assertEquals(1,snapshot().receipts.size)
    }
    @Test fun yesterdayMorningCompletionKeepsYesterdayAndHidesItsPrompt() {
        runBlocking {app.repository.save(Treatment(date=yesterday,weightGrams=62000,systolic=120,diastolic=80,items=listOf(Item(p.id,p.name,2))),true)}
        await{compose.onAllNodesWithText("어제의 기록").fetchSemanticsNodes().isNotEmpty()}
        click("어제 기록하기");compose.onNodeWithContentDescription("날짜 날짜 선택").assertTextContains(yesterday.replace("-", ". "),substring=true)
        input("초기배액량","2200");input("기계 제수량","500");click("기록 저장")
        await{snapshot().treatments.single().complete()}
        assertEquals(yesterday,snapshot().treatments.single().date);stock(8)
        node("어제의 기록").assertDoesNotExist();node("오늘 기록 시작").assertExists()
    }
    @Test fun pastDateCanBeChosenAndFutureDateDoesNotChangeTheRecord() {
        click("오늘 기록 시작");click("어제");compose.onNodeWithContentDescription("날짜 날짜 선택").assertTextContains(yesterday.replace("-", ". "),substring=true)
        show(compose.onNodeWithContentDescription("날짜 날짜 선택")).performClick()
        val future=LocalDate.now().plusDays(1)
        if(future.monthValue!=LocalDate.parse(yesterday).monthValue)compose.onNodeWithContentDescription("다음 달").performClick()
        show(compose.onNodeWithContentDescription(future.toString())).performClick()
        node("미래 날짜에는 치료 기록을 등록할 수 없어요.").assertExists()
        compose.onNodeWithContentDescription("날짜 날짜 선택").assertTextContains(yesterday.replace("-", ". "),substring=true)
        click("기록 저장");await{snapshot().treatments.isNotEmpty()}
        assertEquals(yesterday,snapshot().treatments.single().date)
    }
    private fun openPressure() {
        show(compose.onNodeWithTag("pressure-status")).performClick()
        show(node("혈압 상세")).assertIsDisplayed()
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }
    private fun previewVitals() {
        show(compose.onNodeWithContentDescription("통계 미리보기")).performClick()
        node("작성 중인 기록을 포함한 미리보기예요.").assertExists()
    }
    @Test fun vitalityTargetsPreserveEditorAndFollowCurrentSettings() {
        runBlocking {
            app.repository.save(Treatment(date=yesterday,weightGrams=54300,systolic=114,diastolic=73,
                initialDrain=2000,machineUf=880),true)
        }
        click("오늘 기록 시작")
        input("몸무게","54.5"); input("수축기 혈압","117"); input("이완기 혈압","77")
        hideKeyboard()
        show(node("정상")).assertIsDisplayed()
        openPressure()
        node("90 이상 140 미만").assertExists()
        node("60 이상 90 미만").assertExists()
        screenshot("vitality-initial-detail.png")
        click("닫기")
        previewVitals()
        node("117 / 77 mmHg").assertExists()
        click("건강 관리 기준 보기")
        node("기본 기준").assertDoesNotExist()
        node("개인 기준").assertDoesNotExist()
        screenshot("vitality-initial-settings.png")
        for(theme in listOf("DARK","LIGHT")) {
            runBlocking {app.repository.preferences(snapshot().preferences.copy(darkMode=theme))}
            await("Rendered $theme") {
                val pixels=compose.onRoot().captureToImage().toPixelMap()
                (pixels[1,pixels.height/3].luminance()<.2f)==(theme=="DARK")
            }
            click("혈압 범위")
            field("수축기 하한").assertTextContains("90")
            field("수축기 상한").assertTextContains("140")
            field("이완기 하한").assertTextContains("60")
            field("이완기 상한").assertTextContains("90")
            compose.waitForIdle()
            screenshot("vitality-range-$theme.png")
            if(theme=="DARK") click("취소")
        }
        input("수축기 하한","150")
        hideKeyboard();click("적용")
        node("수축기 혈압 상한은 하한보다 높아야 해요.").assertExists()
        input("수축기 하한","100"); hideKeyboard();click("적용")
        click("목표 건체중");input("목표 건체중 · 선택","54.2");hideKeyboard();click("적용")
        click("긴급 연락 기준");input("수축기 긴급 상한","160");hideKeyboard();click("적용")
        await {compose.onAllNodesWithContentDescription("긴급 연락 기준 닫기").fetchSemanticsNodes().isEmpty()}
        show(node("적용 미리보기")).assertIsDisplayed()
        compose.waitForIdle()
        screenshot("vitality-settings.png")
        click("기준 저장")
        await { snapshot().preferences.vitality.personal?.dryWeightGrams==54200 }
        await { compose.onAllNodesWithTag("pressure-status").fetchSemanticsNodes().isNotEmpty() }
        show(node("정상")).assertIsDisplayed()
        await {compose.onAllNodesWithText("건강 관리 기준을 저장했어요").fetchSemanticsNodes().isEmpty()}
        screenshot("vitality-preview.png")
        openPressure()
        node("100 이상 140 미만").assertExists()
        click("닫기")
        back()
        field("몸무게").assertTextContains("54.5")
        field("수축기 혈압").assertTextContains("117")
        assertEquals(yesterday,snapshot().treatments.single().date)
        show(compose.onNodeWithContentDescription("활력 상태 접기")).performClick()
        for(label in listOf("7일 평균","직전 기록","비교값 보기","최근 7일 변화"))node(label).assertDoesNotExist()
        show(node("정상")).assertIsDisplayed()
        screenshot("vitality-record.png")
        openPressure()
        node("수축기와 이완기 모두 설정한 참고 범위 안에 있어요.").assertExists()
        node("880 mL").assertExists()
        screenshot("vitality-detail.png")
        click("닫기")
        show(compose.onNodeWithContentDescription("활력 상태 수정")).performClick()
        input("수축기 혈압","155");hideKeyboard()
        compose.onNodeWithContentDescription("측정값 수정 닫기").performClick()
        assertEquals(117,editingRecord().systolic)
        click("기록 저장")
        await {snapshot().treatments.size==2 && compose.onAllNodesWithText("오늘의 기록").fetchSemanticsNodes().isNotEmpty()}
        show(node("정상")).assertIsDisplayed()
        await {compose.onAllNodesWithText("기록을 저장했어요").fetchSemanticsNodes().isEmpty()}
        screenshot("vitality-home.png")
        openPressure()
        click("닫기")
        await {compose.onAllNodesWithText("기록을 저장했어요").fetchSemanticsNodes().isEmpty()}
        compose.onNodeWithContentDescription("설정").performClick()
        click("건강 관리 기준")
        click("혈압 범위")
        field("수축기 하한").assertTextContains("100")
        click("취소")
        click("기본값으로 복원"); click("확인");click("기준 저장")
        await {snapshot().preferences.vitality==VitalitySettings()}
        await {compose.onAllNodesWithText("설정").fetchSemanticsNodes().isNotEmpty()}
        back()
        node("정상").assertExists()
        openPressure()
        node("90 이상 140 미만").assertExists()
        node("60 이상 90 미만").assertExists()
        click("닫기")
        assertEquals(117,snapshot().treatments.single { it.date==today() }.systolic)
    }

    @Test fun vitalityWarningsAndPastDates() {
        runBlocking {
            app.repository.save(Treatment(date=yesterday,weightGrams=54500,systolic=181,diastolic=80,
                initialDrain=2000,machineUf=-50),false)
        }
        click("오늘 기록 시작")
        input("몸무게","55.4");input("수축기 혈압","188");input("이완기 혈압","124")
        hideKeyboard();show(compose.onNodeWithContentDescription("활력 상태 접기")).performClick()
        show(node("위험")).assertIsDisplayed()
        compose.onNodeWithText("즉시 119",substring=true).assertExists()
        for(theme in listOf("LIGHT","DARK")) {
            runBlocking {app.repository.preferences(snapshot().preferences.copy(darkMode=theme))}
            await("Rendered $theme") {
                val pixels=compose.onRoot().captureToImage().toPixelMap()
                (pixels[1,pixels.height/3].luminance()<.2f)==(theme=="DARK")
            }
            show(compose.onNodeWithTag("pressure-status")).assertIsDisplayed()
            screenshot("vitality-warning-$theme.png")
            openPressure()
            node("혈압이 매우 높아요.").assertExists()
            node("-50 mL").assertExists()
            compose.onNodeWithText("지난 총 제수량",substring=true).assertExists()
            screenshot("vitality-sheet-$theme.png")
            for(label in listOf("닫기","함께 보는 수치","수축기 188","이완기 124")) {
                val layouts=mutableListOf<TextLayoutResult>()
                show(compose.onNodeWithText(label,useUnmergedTree=true)).assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult){it(layouts)}
                val layout=layouts.single()
                assertEquals(label,label.length,layout.getLineEnd(layout.lineCount-1,visibleEnd=true))
                assertFalse(label,(0 until layout.lineCount).any(layout::isLineEllipsized))
                // Centered lines have a nonzero origin inside the button.
                val width=(0 until layout.lineCount).maxOf { layout.getLineRight(it)-layout.getLineLeft(it) }
                val bottom=layout.getLineBottom(layout.lineCount-1)
                // Text metrics use fractional pixels, while layout bounds use integer pixels.
                assertTrue("$label width=$width bottom=$bottom size=${layout.size}",
                    width<=layout.size.width+1f && bottom<=layout.size.height+1f)
            }
            show(node("닫기")).assertIsDisplayed()
            screenshot("vitality-actions-$theme.png")
            click("닫기")
        }
        input("초기배액량","2000"); input("기계 제수량","0");hideKeyboard()
        openPressure()
        node("이번 총 제수량").assertExists()
        compose.onNode(hasText("0 mL") and hasAnySibling(hasText("이번 총 제수량"))).assertExists()
        click("닫기")
        click("어제");click("버리고 이동")
        await {editingRecord().date==yesterday}
        show(node("위험")).assertIsDisplayed()
        compose.onNodeWithText("즉시 119",substring=true).assertDoesNotExist()
        openPressure()
        node("과거 측정값을 현재 기준으로 표시했어요.").assertExists()
        compose.onNodeWithText("즉시 119",substring=true).assertDoesNotExist()
        click("닫기")
        previewVitals()
        node("181 / 80 mmHg").assertExists()
        back()
        assertEquals(yesterday,editingRecord().date)
    }

    @Test fun decimalTypingAndClearKeepExactValues() {
        click("오늘 기록 시작")
        input("몸무게","61.");field("몸무게").assertTextContains("61.")
        field("몸무게").performTextInput("5");field("몸무게").assertTextContains("61.5")
        show(compose.onNodeWithContentDescription("몸무게 전체 지우기")).performClick()
        input("몸무게","62.1234")
        show(compose.onNodeWithContentDescription("활력 상태 접기")).assertIsNotEnabled()
        input("몸무게","62.25")
        show(compose.onNodeWithContentDescription("활력 상태 접기")).performClick()
        field("몸무게").assertDoesNotExist()
        node("62.25 kg").assertExists()
        assertTrue(snapshot().drafts.isEmpty())
        compose.activityRule.scenario.recreate()
        show(compose.onNodeWithContentDescription("활력 상태 수정")).performClick()
        field("몸무게").assertTextContains("62.25")
        click("적용")
        click("기록 저장")
        await{snapshot().treatments.isNotEmpty()};assertEquals(62250,snapshot().treatments.single().weightGrams)
    }
    @Test fun invalidWholeQuantityCannotSaveThenCanBeCorrected() {
        tab("재고");click("입고 등록");input("입고 수량","1.5")
        node("함께 저장").assertIsNotEnabled()
        compose.activityRule.scenario.recreate()
        await{compose.onAllNodes(hasSetTextAction() and hasText("1.5")).fetchSemanticsNodes().isNotEmpty()}
        node("함께 저장").assertIsNotEnabled();stock(10)
        input("입고 수량","5")
        // OS keyboard movement is not a Compose animation. Let its layout
        // settle before injecting a physical tap into the now-enabled button.
        hideKeyboard()
        InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(500,5000)
        node("함께 저장").assertIsEnabled()
        click("함께 저장");await{snapshot().receipts.size==2};stock(15)
    }
    @Test fun statisticsSelectionSurvivesOpeningARecord() {
        val record=Treatment(weightGrams=62300,systolic=120,diastolic=80,initialDrain=2300,machineUf=600)
        runBlocking { app.repository.save(record,true) }
        tab("통계");select("통계 기간","30D");select("표시 방식","항목별 도표")
        show(compose.onNodeWithTag("chart-dates-UF")).performClick();click(today().replace('-','.'))
        for(metric in listOf("UF","WEIGHT","PRESSURE"))
            compose.onNodeWithTag("chart-value-$metric-${record.id}").assertExists()
        openPressure()
        node("이번 총 제수량").assertExists()
        click("닫기")
        show(compose.onNode(hasText("기록 열기") and hasAnyAncestor(hasTestTag("chart-value-UF-${record.id}")))).performClick()
        back()
        selectedValue("통계 기간","30D");selectedValue("표시 방식","항목별 도표")
        compose.onNodeWithTag("chart-value-PRESSURE-${record.id}").assertExists()
    }
    private fun editingRecord()=ViewModelProvider(compose.activity)[JournalViewModel::class.java].editor.value!!
    private fun awaitRecord(id:String) {await("Selected treatment $id"){editingRecord().id==id}}
    private fun assertDatabaseUnchanged(expected:Snapshot) {assertEquals(expected,snapshot().copy(exportedAt=expected.exportedAt))}
    @Test fun newRecordsStartEmptyAndDateChangesLoadSelectedRecords() {
        runBlocking {
            app.repository.preferences(snapshot().preferences.copy(basis=listOf(Basis("1970-01-01",2100),Basis(today(),2000))))
            app.repository.save(Treatment(id="previous",date=yesterday,weightGrams=61000,systolic=110,diastolic=75,
                initialDrain=2300,machineUf=600,basisMl=1900,items=listOf(Item(p.id,p.name,2)),
                usageTemplateId="night",usageTemplateName="밤 구성",usageTemplateColor=0xFF2167B8,
                memo="어제 메모",dwellMinutes=95,interrupted=true),true)
            app.repository.save(Treatment(id="previous-manual",kind="MANUAL",manualDrain=2150,drainUnit="kg",
                items=listOf(Item(p.id,p.name,2)),usageTemplateId="night"),true)
        }
        val original=snapshot()
        click("오늘 기록 시작")
        listOf("몸무게","수축기 혈압","이완기 혈압","초기배액량","기계 제수량").forEach{label->
            field(label).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText,AnnotatedString("")))
        }
        node("사용한 품목을 선택해 주세요.").assertExists()
        val emptyId=editingRecord().id
        click("오늘");assertEquals(emptyId,editingRecord().id)
        show(node("어제")).performTouchInput{doubleClick()};awaitRecord("previous")
        node("61.0 kg").assertExists();node("110 / 75").assertExists()
        field("초기배액량").assertTextContains("2300");field("기계 제수량").assertTextContains("600")
        assertEquals(original.treatments.first{it.id=="previous"},editingRecord())
        compose.onNodeWithContentDescription("평균저류시간 선택").assertTextContains("1시간 35분")
        click("메모 추가");field("메모").assertTextContains("어제 메모")
        compose.activityRule.scenario.recreate()
        field("메모").assertTextContains("어제 메모");awaitRecord("previous")
        click("오늘");await{editingRecord().date==today()}
        assertNotEquals(emptyId,editingRecord().id);assertEquals("MACHINE",editingRecord().kind)
        assertEquals(2000,editingRecord().basisMl);assertNull(editingRecord().dwellMinutes)
        listOf("몸무게","수축기 혈압","이완기 혈압","초기배액량","기계 제수량").forEach{label->
            field(label).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText,AnnotatedString("")))
        }
        node("사용한 품목을 선택해 주세요.").assertExists();field("메모").assertDoesNotExist()
        show(compose.onNodeWithContentDescription("날짜 날짜 선택")).performClick()
        if(LocalDate.now().monthValue!=LocalDate.parse(yesterday).monthValue)compose.onNodeWithContentDescription("이전 달").performClick()
        show(compose.onNodeWithContentDescription(yesterday)).performClick();awaitRecord("previous")
        assertDatabaseUnchanged(original);stock(6)
        back();node("저장하지 않은 변경사항이 있어요").assertDoesNotExist()
        tab("기록");compose.onNodeWithContentDescription("기록 추가").performClick();click("추가투석 기록 추가")
        await("New additional treatment editor"){compose.onAllNodesWithText("이번 기록만 수량 조정").fetchSemanticsNodes().isNotEmpty()}
        node("사용한 품목을 선택해 주세요.").assertExists()
        field("배액무게").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText,AnnotatedString("")))
        assertNotEquals("previous-manual",editingRecord().id);stock(6)
    }
    @Test fun dateSwitchSaveDiscardAndContinueKeepEachRecordAndStockSeparate() {
        runBlocking {
            app.repository.save(Treatment(id="yesterday",date=yesterday,systolic=110,items=listOf(Item(p.id,p.name,1))),true)
            app.repository.save(Treatment(id="today",systolic=120,items=listOf(Item(p.id,p.name,2))),true)
        }
        await{compose.onAllNodesWithText("이어서 입력하기").fetchSemanticsNodes().isNotEmpty()}
        val yesterdayOriginal=snapshot().treatments.first{it.id=="yesterday"}
        click("이어서 입력하기");input("수축기 혈압","125")
        click("이번 기록만 수량 조정");input("${p.name} 수량","3");click("수량 조정 마치기")
        click("어제");node("저장하고 이동").assertIsEnabled()
        compose.activityRule.scenario.recreate();click("계속 입력")
        assertEquals(today(),editingRecord().date);field("수축기 혈압").assertTextContains("125")
        click("어제");click("저장하고 이동");awaitRecord("yesterday")
        assertEquals(yesterdayOriginal,snapshot().treatments.first{it.id=="yesterday"})
        val savedToday=snapshot().treatments.first{it.id=="today"}
        assertEquals(today(),savedToday.date);assertEquals(125,savedToday.systolic)
        assertEquals(3,savedToday.items.single().quantity)
        assertEquals(2,snapshot().usages.size);stock(6)
        input("수축기 혈압","115");click("오늘");click("버리고 이동");awaitRecord("today")
        field("수축기 혈압").assertTextContains("125")
        assertEquals(yesterdayOriginal,snapshot().treatments.first{it.id=="yesterday"});stock(6)
        input("수축기 혈압","130");input("수축기 혈압","125")
        click("어제");awaitRecord("yesterday");node("저장하지 않은 변경사항이 있어요").assertDoesNotExist()
        click("오늘");awaitRecord("today")
        field("수축기 혈압").assertTextContains("125")
        assertEquals(2,snapshot().treatments.size);assertTrue(snapshot().drafts.isEmpty());stock(6)
    }
    @Test fun dateSwitchRejectsInvalidSaveAndClearsOnlyDiscardedInputErrors() {
        click("오늘 기록 시작");input("수축기 혈압","1.5")
        val id=editingRecord().id
        click("오늘");assertEquals(id,editingRecord().id);field("수축기 혈압").assertTextContains("1.5")
        click("어제");node("저장하고 이동").assertIsNotEnabled()
        compose.activityRule.scenario.recreate();node("저장하고 이동").assertIsNotEnabled()
        click("계속 입력");field("수축기 혈압").assertTextContains("1.5")
        click("어제");click("버리고 이동");await{editingRecord().date==yesterday}
        field("수축기 혈압").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText,AnnotatedString("")))
        node("기록 저장").assertIsEnabled();assertTrue(snapshot().treatments.isEmpty());stock(10)
    }
    @Test fun dateSwitchSaveFailureKeepsOriginalDateInputAndDestination() {
        click("오늘 기록 시작");input("수축기 혈압","125")
        compose.runOnIdle {
            val vm=ViewModelProvider(compose.activity)[JournalViewModel::class.java]
            vm.change(vm.editor.value!!.copy(items=listOf(Item("missing","삭제된 물품",1))))
        }
        val original=editingRecord()
        click("어제");click("저장하고 이동")
        await{compose.onAllNodesWithText("품목 또는 수량이 올바르지 않습니다.").fetchSemanticsNodes().isNotEmpty()}
        assertEquals(original,editingRecord());node("저장하고 이동").assertIsEnabled()
        click("계속 입력");field("수축기 혈압").assertTextContains("125")
        click("어제");click("버리고 이동");await{editingRecord().date==yesterday}
        assertTrue(snapshot().treatments.isEmpty());assertTrue(snapshot().usages.isEmpty());stock(10)
    }
    @Test fun dateSwitchLoadsLegacyDraftButPrefersSavedRecordWithSameId() {
        val legacy=Treatment(id="legacy-date",date=yesterday,systolic=115,items=listOf(Item(p.id,p.name,2)))
        runBlocking {app.repository.draft(legacy)}
        click("오늘 기록 시작");click("어제");awaitRecord(legacy.id)
        field("수축기 혈압").assertTextContains("115");assertFalse(editingRecord().saved)
        input("수축기 혈압","116");click("오늘");click("버리고 이동")
        await{editingRecord().date==today()};assertEquals(legacy,snapshot().drafts.single().treatment)
        click("어제");awaitRecord(legacy.id);input("수축기 혈압","117")
        click("오늘");click("저장하고 이동");await{editingRecord().date==today()}
        assertTrue(snapshot().drafts.isEmpty());stock(8)
        runBlocking {app.repository.draft(legacy.copy(systolic=90))}
        click("어제");awaitRecord(legacy.id);field("수축기 혈압").assertTextContains("117")
        assertTrue(editingRecord().saved);assertEquals(1,snapshot().treatments.size);stock(8)
    }
    @Test fun dateSwitchMissingDestinationDoesNotSaveCurrentEdits() {
        runBlocking {app.repository.save(Treatment(id="removed-target",date=yesterday,systolic=110),false)}
        click("오늘 기록 시작");input("수축기 혈압","125");val current=editingRecord()
        click("어제");node("저장하고 이동").assertIsEnabled()
        runBlocking {app.repository.deleteTreatment("removed-target")}
        val afterDeletion=snapshot()
        click("저장하고 이동")
        await{compose.onAllNodesWithText("기록이 바뀌었어요. 날짜를 다시 선택해 주세요.").fetchSemanticsNodes().isNotEmpty()}
        assertEquals(current,editingRecord());assertDatabaseUnchanged(afterDeletion)
        click("계속 입력");field("수축기 혈압").assertTextContains("125")
    }
    @Test fun manualDateSwitchChoosesAmongRecordsAndRestoresCancelledSelection() {
        runBlocking {
            app.repository.save(Treatment(id="machine-other",date=yesterday,systolic=110),false)
            app.repository.save(Treatment(id="manual-old",date=yesterday,kind="MANUAL",manualDrain=1800,drainUnit="mL",createdAt=1,
                items=listOf(Item(p.id,p.name,1))),true)
            app.repository.save(Treatment(id="manual-new",date=yesterday,kind="MANUAL",manualDrain=2150,drainUnit="kg",createdAt=2,
                items=listOf(Item(p.id,p.name,2))),true)
        }
        val original=snapshot()
        tab("기록");compose.onNodeWithContentDescription("기록 추가").performClick();click("추가투석 기록 추가")
        input("배액무게","2.5");val current=editingRecord()
        click("어제")
        show(compose.onNodeWithTag("date-record-manual-new")).assertIsDisplayed()
        compose.onNodeWithTag("date-record-machine-other").assertDoesNotExist()
        compose.activityRule.scenario.recreate();click("취소")
        assertEquals(current,editingRecord());assertDatabaseUnchanged(original)
        click("어제");show(compose.onNodeWithTag("date-record-manual-new")).performClick()
        click("계속 입력");assertEquals(current,editingRecord())
        click("어제");show(compose.onNodeWithTag("date-record-manual-old")).performClick()
        click("버리고 이동");awaitRecord("manual-old")
        field("배액량").assertTextContains("1800");assertEquals("MANUAL",editingRecord().kind)
        click("오늘");await{editingRecord().date==today()}
        click("어제");show(compose.onNodeWithTag("date-record-manual-new")).performClick();awaitRecord("manual-new")
        field("배액무게").assertTextContains("2.15")
        assertDatabaseUnchanged(original);stock(7)
    }
    @Test fun dateSwitchDialogsFitThemesLargeTextAndPreserveCancelledInput() {
        runBlocking {
            for(i in 1..3)app.repository.save(Treatment(id="choice-$i",date=yesterday,systolic=110+i,createdAt=i.toLong()),false)
        }
        click("오늘 기록 시작");input("몸무게","62.3");hideKeyboard()
        for(theme in listOf("LIGHT","DARK")) {
            runBlocking {app.repository.preferences(snapshot().preferences.copy(darkMode=theme))}
            click("어제");node("$yesterday 기록 선택").assertIsDisplayed()
            show(compose.onNodeWithTag("date-record-choice-3")).assertIsDisplayed()
            node("취소").assertIsDisplayed()
            InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(500,5000)
            screenshot("date-record-choice-$theme.png")
            show(compose.onNodeWithTag("date-record-choice-3")).performClick()
            listOf("계속 입력","버리고 이동","저장하고 이동").forEach{node(it).assertIsDisplayed()}
            InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(500,5000)
            screenshot("date-unsaved-$theme.png");click("계속 입력")
            field("몸무게").assertTextContains("62.3");assertEquals(today(),editingRecord().date)
        }
        assertEquals(3,snapshot().treatments.size);stock(10)
    }
    @Test fun manualDateSwitchSavesOriginalIdentityAndUsesSavedUnitForEmptyDay() {
        tab("기록");compose.onNodeWithContentDescription("기록 추가").performClick();click("추가투석 기록 추가")
        click("mL");input("배액량","2000");click("밤 구성")
        val original=editingRecord()
        click("어제");click("저장하고 이동");await{editingRecord().date==yesterday}
        assertEquals("MANUAL",editingRecord().kind);assertEquals("mL",editingRecord().drainUnit)
        assertNotEquals(original.id,editingRecord().id);assertNull(editingRecord().manualDrain)
        assertTrue(editingRecord().items.isEmpty());stock(8)
        val saved=snapshot().treatments.single()
        assertEquals(original.id,saved.id);assertEquals(today(),saved.date);assertEquals(2000,saved.manualDrain)
        click("오늘");awaitRecord(original.id);field("배액량").assertTextContains("2000")
        assertEquals(1,snapshot().usages.size);stock(8)
    }
    @Test fun statisticsUseTotalUfAndExcludeMissingValuesFromAverage() {
        runBlocking {
            val base=Treatment(initialDrain=2300,machineUf=600,basisMl=2000)
            app.repository.save(base.copy(id="positive"),true)
            app.repository.save(base.copy(id="negative",initialDrain=1800,machineUf=0),true)
            app.repository.save(base.copy(id="zero",initialDrain=2000,machineUf=0),true)
            app.repository.save(base.copy(id="missing-drain",initialDrain=null),true)
            app.repository.save(base.copy(id="missing-machine",machineUf=null),true)
            app.repository.save(base.copy(id="missing-basis",basisMl=null),true)
            app.repository.save(base.copy(id="manual",kind="MANUAL",manualDrain=5000,previousFill=2000),true)
        }
        tab("통계")
        assertTrue(node("투석 기록").getUnclippedBoundsInRoot().top<node("활력 상태").getUnclippedBoundsInRoot().top)
        show(compose.onNodeWithContentDescription("조회 기간 변경")).assertIsDisplayed();screenshot("updated-statistics.png")
        show(node("총 제수량")).assertIsDisplayed()
        node("초기배액량").assertDoesNotExist();node("기계 제수량").assertDoesNotExist()
        show(node("평균 233.3 mL")).assertIsDisplayed()
        select("표시 방식","항목별 도표")
        show(compose.onNodeWithTag("chart-dates-UF")).performClick();click(today().replace('-','.'))
        assertTrue(node("투석 기록").getUnclippedBoundsInRoot().top<node("활력 상태").getUnclippedBoundsInRoot().top)
        show(node("900 mL")).assertIsDisplayed();show(node("-200 mL")).assertIsDisplayed()
        show(node("0 mL")).assertIsDisplayed()
        compose.onAllNodesWithText("— mL").assertCountEquals(3)
        node("3000 mL").assertDoesNotExist()
        show(compose.onNode(hasText("기록 열기") and hasAnyAncestor(hasTestTag("chart-value-UF-positive")))).performClick()
        show(node("900 mL")).assertIsDisplayed();back()
        selectedValue("표시 방식","항목별 도표")
    }
    @Test fun treatmentOptionsHideLegacyTimesAndKeepThemWhenMemoChanges() {
        val original=Treatment(id="legacy-times",date=yesterday,weightGrams=54000,systolic=110,diastolic=70,
            initialDrain=2200,machineUf=500,basisMl=2000,startTime="22:00",endTime="07:00",dwellMinutes=95,
            memo="최종주입과 관련한 메모\n두 번째 줄\n세 번째 줄\n네 번째 줄")
        runBlocking{app.repository.save(original,false)}
        tab("기록")
        show(node("메모")).assertIsDisplayed();click("더 보기")
        show(node("접기")).assertIsDisplayed();screenshot("updated-record-memo.png")
        compose.onNodeWithTag("record-menu-${original.id}").performScrollTo().performClick();click("수정")
        node("오늘").assertExists();node("어제").assertExists()
        click("메모 추가")
        node("시작 시각 · 예: 22:00").assertDoesNotExist();node("종료 시각 · 예: 07:00").assertDoesNotExist()
        compose.onNodeWithContentDescription("평균저류시간 선택").assertTextContains("1시간 35분")
        input("메모","수정한 투석 메모");hideKeyboard();screenshot("updated-treatment-options.png");click("기록 저장")
        await{snapshot().treatments.single().memo=="수정한 투석 메모"}
        val saved=snapshot().treatments.single()
        assertEquals(original.startTime,saved.startTime);assertEquals(original.endTime,saved.endTime)
        assertEquals(original.dwellMinutes,saved.dwellMinutes)
        await("Record save feedback displayed"){compose.onAllNodesWithText("기록을 저장했어요").fetchSemanticsNodes().isNotEmpty()}
        await("Header available after save feedback"){compose.onAllNodesWithText("기록을 저장했어요").fetchSemanticsNodes().isEmpty()}
        compose.onNodeWithContentDescription("기록 추가").performClick();click("추가투석 기록 추가")
        click("메모 추가")
        compose.onNodeWithContentDescription("평균저류시간 선택").assertDoesNotExist()
        node("시작 시각 · 예: 22:00").assertDoesNotExist();node("종료 시각 · 예: 07:00").assertDoesNotExist()
        input("메모","추가투석 메모");hideKeyboard();click("기록 저장")
        await{snapshot().treatments.size==2}
        assertEquals("",snapshot().treatments.single{it.kind=="MANUAL"}.startTime)
    }
    @Test fun recordTableFiltersPeriodAndKeepsSelectionAfterEditing() {
        runBlocking {
            app.repository.save(Treatment(id="recent",date=yesterday,weightGrams=62300,systolic=120,diastolic=80,initialDrain=2300,machineUf=600),true)
            app.repository.save(Treatment(id="older",date=LocalDate.now().minusDays(15).toString(),weightGrams=61000),false)
            app.repository.save(Treatment(id="manual",date=yesterday,kind="MANUAL",manualDrain=2195,drainUnit="g"),true)
        }
        tab("기록");click("표");click("필터");selectedValue("조회 기간","7D");click("닫기")
        compose.onNodeWithTag("record-row-recent").assertExists()
        compose.onNodeWithTag("record-row-manual").assertExists()
        compose.onNodeWithTag("record-row-older").assertDoesNotExist()
        show(node("2195 g")).assertIsDisplayed()
        click("필터");select("조회 기간","30D");click("닫기");compose.onNodeWithTag("record-row-older").assertExists()
        show(compose.onNodeWithTag("record-cell-recent-0")).performClick();click("기록 열기")
        compose.onNodeWithContentDescription("날짜 날짜 선택").assertTextContains(yesterday.replace("-", ". "),substring=true);back()
        node("기록 표").assertIsDisplayed();click("필터");selectedValue("조회 기간","30D")
        select("조회 기간","기간 지정")
        compose.onNodeWithTag("date-range-dialog").assertExists()
        compose.onNodeWithContentDescription("기간 선택 취소").performClick();selectedValue("조회 기간","30D");click("닫기")
        back();node("리스트").assertIsSelected()
        click("캘린더");node("캘린더").assertIsSelected()
    }
    @Test fun deepRecordAndStockHistoryRowsOpenTheSameTreatment() {
        val items = listOf(Item(p.id, p.name, 1))
        val records = (1..45).map { day -> Treatment(id="history-$day",
            date=LocalDate.now().minusDays(day.toLong()).toString(), items=items,
            saved=true, usageConfirmed=true, createdAt=day.toLong()) }
        runBlocking {
            val initial = app.repository.snapshot()
            app.repository.restore(initial.copy(treatments=records,
                usages=records.map { Usage(it.id,it.date,items,it.kind,it.createdAt) }))
        }
        val oldest = records.last()
        tab("기록")
        val list = compose.onNodeWithTag("history-list")
        show(list).performScrollToKey(oldest.id)
        compose.onNodeWithTag("record-menu-${oldest.id}").performClick()
        click("수정"); awaitRecord(oldest.id)
        back(); tab("재고"); click("이력")
        list.performScrollToKey("USAGE:${oldest.id}")
        val row = hasTestTag("stock-history-USAGE:${oldest.id}")
        show(compose.onNode(hasText("기록 보기") and hasAnyAncestor(row))).performClick()
        awaitRecord(oldest.id)
        assertEquals(45, snapshot().usages.size)
    }

    @Test fun spreadsheetZoomPinchFrozenHeadersAndThousandRows() {
        val records=(0 until 1000).map{n->Treatment(id="many-$n",date=LocalDate.now().minusDays(n.toLong()).toString(),
            weightGrams=62250,systolic=120,diastolic=80,initialDrain=2200,machineUf=580,saved=true,usageConfirmed=true)}
        runBlocking{app.repository.restore(snapshot().copy(treatments=records,usages=records.map{Usage(it.id,it.date,it.items,it.kind,it.createdAt)}))}
        tab("기록");click("표");click("필터");select("조회 기간","전체");click("닫기")
        compose.onNodeWithTag("record-cell-many-0-8").assertIsDisplayed()
        val originalZoom=nodeZoom()
        val viewport=compose.onNodeWithTag("record-table-viewport")
        assertTrue(compose.onNodeWithTag("record-table-controls").getUnclippedBoundsInRoot().bottom<=viewport.getUnclippedBoundsInRoot().top)
        viewport.performTouchInput {
            val cy=center.y
            down(0,androidx.compose.ui.geometry.Offset(width*.4f,cy))
            down(1,androidx.compose.ui.geometry.Offset(width*.6f,cy))
            for(step in 1..8) {
                moveTo(0,androidx.compose.ui.geometry.Offset(width*(.4f-step*.025f),cy),delayMillis=16)
                moveTo(1,androidx.compose.ui.geometry.Offset(width*(.6f+step*.025f),cy),delayMillis=16)
            }
            up(0);up(1)
        }
        assertTrue(nodeZoom()>originalZoom)
        click("100%로");assertEquals(100,nodeZoom())
        // Zoom anchors the row under the fingers; return to the first row for edge checks.
        compose.onNodeWithTag("record-table-rows").performScrollToIndex(0)
        val dateLeft=compose.onNodeWithTag("record-cell-many-0-0").getUnclippedBoundsInRoot().left
        compose.onNodeWithTag("record-table-horizontal").performTouchInput{swipeLeft()}
        assertEquals(dateLeft,compose.onNodeWithTag("record-cell-many-0-0").getUnclippedBoundsInRoot().left)
        val headerTop=compose.onNodeWithTag("record-table-header").getUnclippedBoundsInRoot().top
        compose.onNodeWithTag("record-table-rows").performScrollToIndex(999)
        compose.onNodeWithTag("record-cell-many-999-0").assertIsDisplayed()
        assertEquals(headerTop,compose.onNodeWithTag("record-table-header").getUnclippedBoundsInRoot().top)
        compose.onNodeWithTag("record-cell-many-999-0").performClick()
        compose.activityRule.scenario.recreate()
        await{compose.onAllNodesWithTag("record-cell-detail").fetchSemanticsNodes().isNotEmpty()}
        assertEquals(100,nodeZoom());compose.onNodeWithTag("record-cell-many-999-0").assertIsDisplayed()
        screenshot("record-table-zoomed.png")
        val originalOrientation=compose.activity.requestedOrientation
        fun waitForRotatedTable(orientation: Int) = await("Restored table after orientation change") {
            compose.activity.resources.configuration.orientation == orientation &&
                compose.onAllNodesWithTag("table-zoom").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithTag("record-cell-detail").fetchSemanticsNodes().isNotEmpty()
        }
        try {
            compose.activityRule.scenario.onActivity{it.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE}
            waitForRotatedTable(Configuration.ORIENTATION_LANDSCAPE)
            assertEquals(100,nodeZoom());compose.onNodeWithTag("record-cell-detail").assertIsDisplayed()
            node("기록 열기").assertIsDisplayed();node("전체 열").assertIsDisplayed()
            screenshot("record-table-landscape.png")
        } finally {
            compose.activityRule.scenario.onActivity{it.requestedOrientation=originalOrientation}
            waitForRotatedTable(Configuration.ORIENTATION_PORTRAIT)
        }
        click("전체 열");compose.onNodeWithTag("record-cell-many-999-8").assertIsDisplayed()
        assertEquals(records.toSet(),snapshot().treatments.toSet())
    }
    private fun nodeZoom()=compose.onNodeWithTag("table-zoom").fetchSemanticsNode().config[SemanticsProperties.StateDescription].removeSuffix("%").toInt()

    @Test fun rangePickerCancelApplyAndRestoreAcrossAllThreeScreens() {
        tab("통계")
        show(compose.onNodeWithContentDescription("조회 기간 변경")).assertIsNotEnabled().performClick()
        compose.onNodeWithTag("date-range-dialog").assertDoesNotExist()
        select("통계 기간","30D")
        compose.onNodeWithContentDescription("조회 기간 변경").assertIsNotEnabled()
        select("통계 기간","기간 지정")
        compose.onNodeWithTag("date-range-dialog").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("date-range-dialog").assertIsDisplayed()
        compose.onNodeWithContentDescription("기간 선택 취소").performClick()
        selectedValue("통계 기간","30D")
        select("통계 기간","기간 지정");click("적용");selectedValue("통계 기간","기간 지정")
        show(compose.onNodeWithContentDescription("조회 기간 변경")).assertIsEnabled().performClick()
        compose.onNodeWithTag("date-range-dialog").assertIsDisplayed()
        compose.onNodeWithContentDescription("기간 선택 취소").performClick()
        tab("기록");select("조회 기간","7D")
        show(compose.onNodeWithContentDescription("조회 기간 변경")).assertIsNotEnabled()
        select("조회 기간","기간 지정");click("적용");selectedValue("조회 기간","기간 지정")
        show(compose.onNodeWithContentDescription("조회 기간 변경")).assertIsDisplayed().assertIsEnabled()
        click("표");click("필터");select("조회 기간","30D")
        compose.onNodeWithContentDescription("조회 기간 변경").assertIsNotEnabled()
        select("조회 기간","기간 지정");click("적용")
        compose.onNodeWithContentDescription("조회 기간 변경").assertIsEnabled()
        click("닫기");back()
        tab("재고");click("이력");select("이력 기간","기간 지정")
        compose.onNodeWithContentDescription("기간 선택 취소").performClick();selectedValue("이력 기간","전체 기간")
        select("이력 기간","7D")
        show(compose.onNodeWithContentDescription("조회 기간 변경")).assertIsNotEnabled()
        select("이력 기간","기간 지정");click("적용");selectedValue("이력 기간","기간 지정")
        show(compose.onNodeWithContentDescription("조회 기간 변경")).assertIsDisplayed().assertIsEnabled()
        screenshot("range-picker-applied.png")
    }

    @Test fun rangePickerDirectInputRejectsReversedDatesAndWorksInDarkLandscape() {
        runBlocking{app.repository.preferences(snapshot().preferences.copy(darkMode="DARK"))}
        tab("통계");select("통계 기간","기간 지정")
        compose.onNode(hasContentDescription("입력",substring=true) and hasClickAction()).performClick()
        val fields=compose.onAllNodes(hasSetTextAction())
        fields.assertCountEquals(2)
        show(fields[0]).performTextReplacement("20261231")
        show(fields[1]).performTextReplacement("20261230")
        await("Reversed date input validation") {
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)).fetchSemanticsNodes().isNotEmpty()
        }
        node("적용").assertIsNotEnabled()
        show(fields[1]).performTextReplacement("20270102")
        await("Valid date input validation"){compose.onAllNodes(hasText("적용") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        node("적용").assertIsEnabled()
        val originalOrientation=compose.activity.requestedOrientation
        try {
            compose.activityRule.scenario.onActivity{it.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE}
            await("Landscape range input"){compose.activity.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE}
            // Configuration changes before the recreated dialog finishes layout and IME insets.
            // Scroll and inspect the restored field only once its landscape window is ready.
            await("Landscape range dialog layout") {
                val decor=compose.activity.window.decorView
                decor.width>decor.height && runCatching {
                    show(field("종료일")).assertIsDisplayed().assertTextContains("20270102")
                    node("적용").assertIsDisplayed().assertIsEnabled()
                }.isSuccess
            }
            show(field("종료일")).assertIsDisplayed().assertTextContains("20270102")
            node("적용").assertIsDisplayed().assertIsEnabled()
            screenshot("range-picker-dark-landscape.png")
            click("적용")
            show(compose.onNodeWithContentDescription("조회 기간 변경")).assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"2026.12.31 ~ 2027.01.02 · 3일"))
        } finally {
            compose.activityRule.scenario.onActivity{it.requestedOrientation=originalOrientation}
        }
    }

    @Test fun backupRoundTripAndBrokenFilePreserveData()=runBlocking {
        val t=Treatment(id="backup-treatment",kind="MANUAL",items=listOf(Item(p.id,p.name,2)),manualDrain=2195,drainUnit="kg",basisMl=null)
        app.repository.save(t,true)
        val adjustment=StockAdjustment(productId=p.id,delta=3,memo="누락 수량 추가")
        app.repository.adjustment(adjustment)
        val file=File(app.cacheDir,"round-trip.json");app.backup.export(file)
        val imported=app.backup.read(file)
        app.repository.save(t.copy(items=listOf(Item(p.id,p.name,3))),true);app.backup.restore(imported)
        val restored=app.repository.snapshot()
        assertEquals(11,inventory(restored).products.getValue(p.id).balance)
        assertEquals(listOf(adjustment),restored.adjustments)
        assertEquals("kg",restored.treatments.single().drainUnit);assertEquals(2195,restored.treatments.single().manualDrain)
        assertTrue(File(app.filesDir,"protection").listFiles()!!.isNotEmpty())
        file.writeText("{broken")
        try{app.backup.read(file);fail("broken JSON must fail")}catch(_:Exception){}
        assertEquals(restored.treatments,app.repository.snapshot().treatments)
    }
    @Test fun typedDraftSurvivesActivityRecreationRotationAndDoesNotConsumeStock() {
        click("오늘 기록 시작");input("몸무게","61.5")
        // Establish the input before tearing down the activity. Otherwise an
        // uncommitted test edit is indistinguishable from failed restoration.
        field("몸무게").assertTextContains("61.5")
        compose.runOnIdle {
            assertEquals(61500,ViewModelProvider(compose.activity)[com.poyal.perilog.ui.JournalViewModel::class.java].editor.value?.weightGrams)
        }
        compose.activityRule.scenario.recreate()
        await("Draft text after activity recreation",30000){compose.onAllNodes(hasSetTextAction() and hasText("61.5")).fetchSemanticsNodes().isNotEmpty()}
        stock(10)
        val originalOrientation=compose.activity.requestedOrientation
        try {
            showKeyboard("몸무게","Portrait")
            compose.activityRule.scenario.onActivity{it.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE}
            await("Landscape configuration",30000){compose.activity.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE}
            await("Draft text after rotation",30000){compose.onAllNodes(hasSetTextAction() and hasText("61.5")).fetchSemanticsNodes().isNotEmpty()}
            showKeyboard("몸무게","Landscape")
            await("Landscape input fully visible above keyboard",30000) {
                val visible=field("몸무게").getBoundsInRoot().let{it.bottom-it.top}
                val full=field("몸무게").getUnclippedBoundsInRoot().let{it.bottom-it.top}
                full.value>0f && visible>=full*.95f
            }
            field("몸무게").assertTextContains("61.5").assertIsDisplayed()
            node("기록 저장").assertIsDisplayed();screenshot("landscape-keyboard.png")
            stock(10)
        } catch(error:Throwable) {
            runCatching{screenshot("failure-rotation-keyboard.png")};throw error
        } finally {
            compose.activityRule.scenario.onActivity{it.requestedOrientation=originalOrientation}
        }
    }
    @Test fun settingsUnsavedChangesSurviveRecreationAndDarkThemeCanBeSaved() {
        compose.onNodeWithContentDescription("설정").performClick();click("화면·표시");click("어둡게");node("어둡게").assertIsSelected()
        compose.activityRule.scenario.recreate()
        await{compose.onAllNodesWithText("어둡게").fetchSemanticsNodes().isNotEmpty()}
        show(node("어둡게")).assertIsSelected()
        click("화면 설정 저장");await{snapshot().preferences.darkMode=="DARK"}
        back();back();node("페리로그").assertExists();screenshot("dark-home.png")
    }
    @Test fun treatmentChangesAreTransientAndBackConfirmationSurvivesRecreation() {
        click("오늘 기록 시작");beforeAndTemplate()
        InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(600,3000)
        assertTrue(snapshot().drafts.isEmpty());assertTrue(snapshot().treatments.isEmpty());stock(10)
        hideKeyboard();compose.onNodeWithContentDescription("뒤로").performClick()
        node("저장하지 않은 변경사항이 있어요").assertExists()
        compose.activityRule.scenario.recreate()
        click("계속 입력")
        field("수축기 혈압").assertTextContains("120")
        back();click("변경사항 버리고 나가기")
        assertTrue(snapshot().drafts.isEmpty());assertTrue(snapshot().treatments.isEmpty());stock(10)
        click("오늘 기록 시작")
        field("수축기 혈압").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText,AnnotatedString("")))
        back();node("저장하지 않은 변경사항이 있어요").assertDoesNotExist()
    }
    @Test fun treatmentTabExitDiscardsOnlyEditsAndRevertedValuesNeedNoConfirmation() {
        runBlocking{app.repository.save(Treatment(systolic=120,diastolic=80,items=listOf(Item(p.id,p.name,2))),true)}
        val original=snapshot().treatments.single()
        await{compose.onAllNodesWithText("이어서 입력하기").fetchSemanticsNodes().isNotEmpty()}
        click("이어서 입력하기");input("수축기 혈압","135");tab("재고")
        click("변경사항 버리고 나가기")
        assertEquals(original,snapshot().treatments.single());stock(8);assertTrue(snapshot().drafts.isEmpty())
        tab("홈");click("이어서 입력하기")
        input("수축기 혈압","135");input("수축기 혈압","120");hideKeyboard();back()
        node("저장하지 않은 변경사항이 있어요").assertDoesNotExist()
        assertEquals(original,snapshot().treatments.single())
    }
    @Test fun invalidTreatmentInputSurvivesHelpAndCanBeDiscarded() {
        click("오늘 기록 시작");input("수축기 혈압","1.5");node("기록 저장").assertIsNotEnabled()
        hideKeyboard();visitTreatmentGuideAndReturn()
        field("수축기 혈압").assertTextContains("1.5")
        compose.activityRule.scenario.recreate()
        node("기록 저장").assertIsNotEnabled()
        back();click("변경사항 버리고 나가기")
        assertTrue(snapshot().treatments.isEmpty());assertTrue(snapshot().drafts.isEmpty());stock(10)
        click("오늘 기록 시작");node("기록 저장").assertIsEnabled()
    }
    @Test fun legacyDraftIsPreservedOnExitAndRemovedOnlyOnExplicitSave() {
        val legacy=Treatment(id="legacy",systolic=120,items=listOf(Item(p.id,p.name,2)))
        runBlocking{app.repository.draft(legacy)}
        await{compose.onAllNodesWithText("이어서 입력하기").fetchSemanticsNodes().isNotEmpty()}
        click("이어서 입력하기");input("수축기 혈압","130");back();click("변경사항 버리고 나가기")
        assertEquals(legacy,snapshot().drafts.single().treatment);assertTrue(snapshot().treatments.isEmpty());stock(10)
        click("이어서 입력하기");field("수축기 혈압").assertTextContains("120")
        input("이완기 혈압","80");click("기록 저장");await{snapshot().treatments.isNotEmpty()}
        assertTrue(snapshot().drafts.isEmpty());assertEquals(80,snapshot().treatments.single().diastolic);stock(8)
    }
    @Test fun invalidLegacyDraftCanBeDeletedWithoutSaving() {
        runBlocking{app.repository.draft(Treatment(id="legacy",systolic=120))}
        await{compose.onAllNodesWithText("이어서 입력하기").fetchSemanticsNodes().isNotEmpty()}
        click("이어서 입력하기");input("수축기 혈압","1.5")
        click("이 초안 버리기");click("확인");await{snapshot().drafts.isEmpty()}
        assertTrue(snapshot().treatments.isEmpty());stock(10)
    }
    @Test fun manualTreatmentAlsoRequiresExplicitSave() {
        tab("기록");compose.onNodeWithContentDescription("기록 추가").performClick();click("추가투석 기록 추가")
        input("배액무게","2000");back();click("계속 입력");field("배액무게").assertTextContains("2000")
        back();click("변경사항 버리고 나가기")
        assertTrue(snapshot().treatments.isEmpty());assertTrue(snapshot().drafts.isEmpty());stock(10)
    }
    @Test fun treatmentSaveFailureKeepsInputAndCanBeDiscarded() {
        click("오늘 기록 시작");input("수축기 혈압","125")
        compose.runOnIdle {
            val vm=ViewModelProvider(compose.activity)[JournalViewModel::class.java]
            vm.change(vm.editor.value!!.copy(items=listOf(Item("missing","삭제된 물품",1))))
        }
        click("기록 저장")
        await{compose.onAllNodesWithText("품목 또는 수량이 올바르지 않습니다.").fetchSemanticsNodes().isNotEmpty()}
        field("수축기 혈압").assertTextContains("125")
        assertTrue(snapshot().treatments.isEmpty());assertTrue(snapshot().drafts.isEmpty())
        back();click("변경사항 버리고 나가기")
    }
    private fun openDuration() {show(compose.onNodeWithContentDescription("평균저류시간 선택")).performClick()}
    @Test fun legacyOutOfRangeDwellTimeMustBeCorrectedBeforeSave() {
        val legacy=Treatment(id="too-long",dwellMinutes=348000,saved=true)
        runBlocking {app.repository.restore(snapshot().copy(treatments=listOf(legacy)))}
        await{compose.onAllNodesWithText("이어서 입력하기").fetchSemanticsNodes().isNotEmpty()}
        click("이어서 입력하기");node("기록 저장").assertIsNotEnabled();openDuration()
        show(field("평균저류 시간")).assertTextContains("5800")
        field("평균저류 시간").performTextReplacement("24");field("평균저류 시간").assertTextContains("5800")
        node("확인").assertIsNotEnabled()
        assertEquals(348000,snapshot().treatments.single().dwellMinutes)
        field("평균저류 시간").performTextReplacement("23");field("평균저류 분").performTextReplacement("59")
        click("확인");click("기록 저장");await{snapshot().treatments.single().dwellMinutes==1439}
    }
    @Test fun dwellInputIsTransientUntilSaveAndSurvivesRecreation() {
        click("오늘 기록 시작")
        field("메모").assertDoesNotExist()
        compose.onNodeWithContentDescription("평균저류시간 선택").assertTextContains("시간 선택")
        openDuration()
        field("평균저류 시간").assertIsFocused()
        field("평균저류 분").performTextReplacement("05")
        compose.activityRule.scenario.recreate()
        show(field("평균저류 시간")).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText,AnnotatedString("")))
        field("평균저류 분").assertTextContains("05")
        field("평균저류 시간").performTextReplacement("1");field("평균저류 분").performTextReplacement("35")
        field("평균저류 시간").performTextReplacement("24");field("평균저류 분").performTextReplacement("60")
        field("평균저류 시간").assertTextContains("1");field("평균저류 분").assertTextContains("35")
        assertTrue(snapshot().treatments.isEmpty());assertTrue(snapshot().drafts.isEmpty())
        click("확인");visitTreatmentGuideAndReturn()
        compose.onNodeWithContentDescription("평균저류시간 선택").assertTextContains("1시간 35분")
        click("메모 추가");field("메모").assertExists();click("메모 접기")
        field("메모").assertDoesNotExist()
        compose.onNodeWithContentDescription("평균저류시간 선택").assertTextContains("1시간 35분")
        openDuration();field("평균저류 분").performTextReplacement("10");click("취소")
        compose.onNodeWithContentDescription("평균저류시간 선택").assertTextContains("1시간 35분")
        back();click("계속 입력");click("기록 저장");await{snapshot().treatments.isNotEmpty()}
        assertEquals(95,snapshot().treatments.single().dwellMinutes)
        click("이어서 입력하기");openDuration()
        field("평균저류 시간").performTextReplacement("");field("평균저류 분").performTextReplacement("0")
        click("확인");click("기록 저장");await{snapshot().treatments.single().dwellMinutes==0}
        click("이어서 입력하기")
        show(compose.onNodeWithContentDescription("평균저류시간 해제")).performClick()
        click("기록 저장");await{snapshot().treatments.single().dwellMinutes==null}
    }
    @Test fun dwellInputAndUnsavedDialogRemainUsableInLandscapeAndBothThemes() {
        click("오늘 기록 시작")
        val originalOrientation=compose.activity.requestedOrientation
        try {
            compose.activityRule.scenario.onActivity{it.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE}
            await("Landscape",30000){compose.activity.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE}
            for(theme in listOf("LIGHT","DARK")) {
                runBlocking{app.repository.preferences(snapshot().preferences.copy(darkMode=theme))}
                openDuration()
                val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
                await("Dwell keyboard opens on first tap") {
                    automation.windows.any { it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                }
                show(field("평균저류 시간")).performTextReplacement("23")
                show(field("평균저류 분")).performTextReplacement("59")
                field("평균저류 분").assertTextContains("59")
                await("Dwell inputs visible above the keyboard") {
                    listOf("평균저류 시간","평균저류 분").all { label ->
                        val input=field(label)
                        val visible=input.getBoundsInRoot().let{it.bottom-it.top}
                        val full=input.getUnclippedBoundsInRoot().let{it.bottom-it.top}
                        full.value>0f && visible>=full*.95f
                    }
                }
                node("확인").assertIsDisplayed()
                screenshot("dwell-input-landscape-$theme.png");click("확인")
                node("기록 저장").assertIsDisplayed()
                back();node("계속 입력").assertIsDisplayed();node("변경사항 버리고 나가기").assertIsDisplayed()
                screenshot("treatment-unsaved-landscape-$theme.png");click("계속 입력")
            }
        } finally {compose.activityRule.scenario.onActivity{it.requestedOrientation=originalOrientation}}
    }
    @Test fun bloodPressureFieldsStayIndependentForNewRecords() {
        click("오늘 기록 시작")
        checkIndependentBloodPressure()
    }
    @Test fun bloodPressureFieldsStayIndependentForSavedRecords() {
        runBlocking {app.repository.save(Treatment(systolic=120),false)}
        await{compose.onAllNodesWithText("이어서 입력하기").fetchSemanticsNodes().isNotEmpty()}
        click("이어서 입력하기")
        checkIndependentBloodPressure()
    }
    @Test fun bloodPressureFieldsStayIndependentForLegacyDrafts() {
        runBlocking {app.repository.draft(Treatment(systolic=120))}
        await{compose.onAllNodesWithText("이어서 입력하기").fetchSemanticsNodes().isNotEmpty()}
        click("이어서 입력하기")
        checkIndependentBloodPressure()
    }
    private fun checkIndependentBloodPressure() {
        input("수축기 혈압","125")
        show(field("이완기 혈압")).performClick()
        field("이완기 혈압").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText,AnnotatedString("")))
        compose.runOnIdle{assertNull(ViewModelProvider(compose.activity)[JournalViewModel::class.java].editor.value!!.diastolic)}
        input("이완기 혈압","80");input("수축기 혈압","")
        field("이완기 혈압").assertTextContains("80")
        input("이완기 혈압","85")
        field("수축기 혈압").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText,AnnotatedString("")))
        compose.activityRule.scenario.recreate()
        field("수축기 혈압").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText,AnnotatedString("")))
        field("이완기 혈압").assertTextContains("85")
        input("수축기 혈압","0");input("이완기 혈압","90")
        field("수축기 혈압").assertTextContains("0")
        click("기록 저장");await{snapshot().treatments.size==1}
        assertEquals(0,snapshot().treatments.single().systolic)
        assertEquals(90,snapshot().treatments.single().diastolic)
    }
    private fun screenshot(name:String) {
        if(InstrumentationRegistry.getArguments().getString("skipScreenshots")=="true")return
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        // A sheet can be present in Compose semantics before its first frame reaches the display.
        if(name.startsWith("vitality-")) automation.waitForIdle(250,5000)
        val bitmap=automation.takeScreenshot()
        val dir=File(app.filesDir,"e2e-artifacts").apply{mkdirs()}
        File(dir,name).outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
    }
}
