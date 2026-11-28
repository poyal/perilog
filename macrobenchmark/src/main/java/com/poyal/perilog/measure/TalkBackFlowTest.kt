package com.poyal.perilog.measure

import android.app.UiAutomation
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Before
import org.junit.Test

internal fun AccessibilityNodeInfo.nodes(): Sequence<AccessibilityNodeInfo> = sequence {
    yield(this@nodes)
    for (index in 0 until childCount) getChild(index)?.let { yieldAll(it.nodes()) }
}

/** Run separately on a disposable Google APIs image with TalkBack enabled. */
class TalkBackFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

    private fun shell(command: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(
        automation.executeShellCommand(command)
    ).bufferedReader().use { it.readText().trim() }

    private fun label(node: AccessibilityNodeInfo) = node.nodes().flatMap {
        listOfNotNull(it.text, it.contentDescription).asSequence()
    }.joinToString(" ")

    private fun waitFor(description: String, find: () -> AccessibilityNodeInfo?): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 10_000
        do {
            find()?.let { return it }
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < deadline)
        error("Could not find $description")
    }

    private fun node(matches: (AccessibilityNodeInfo) -> Boolean) = waitFor("screen control") {
        automation.rootInActiveWindow?.nodes()?.firstOrNull(matches)
    }

    private fun focus(node: AccessibilityNodeInfo, expected: String) {
        node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
        check(node.isAccessibilityFocused || node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS))
        waitFor("accessibility focus on $expected") {
            automation.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
                ?.takeIf { label(it).contains(expected) }
        }
    }

    private fun activate(node: AccessibilityNodeInfo, expected: String) {
        val clickable = generateSequence(node) { it.parent }.first { it.isClickable }
        focus(clickable, expected)
        check(clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun text(value: String) = node { it.text?.toString() == value }

    @Before fun openSyntheticJournal() {
        check(shell("getprop ro.boot.qemu.avd_name").startsWith("perilog_compat_"))
        val service = instrumentation.context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        check(service.isTouchExplorationEnabled && service.getEnabledAccessibilityServiceList(
            android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK
        ).any { it.id.contains("com.google.android.marvin.talkback") }) { "Enable TalkBack on the test AVD first" }
        val target = "com.poyal.perilog.benchmark"
        check("result=OK" in shell("content call --uri content://$target.fixture --method seed --arg 30"))
        shell("am force-stop $target")
        shell("am start -W -n $target/com.poyal.perilog.MainActivity")
    }

    @Test fun chartDateValueAndRecordAreAccessibleWithTalkBackEnabled() {
        activate(text("통계"), "통계")
        focus(node { it.viewIdResourceName == "chart-UF" }, "총 제수량")
        activate(node { it.viewIdResourceName == "chart-dates-UF" }, "날짜별 값 확인")
        val firstDate = node { it.text?.matches(Regex("\\d{4}\\.\\d{2}\\.\\d{2}")) == true }
        val day = firstDate.text.toString()
        activate(firstDate, day)
        val summary = node { it.text?.startsWith("$day · 기록") == true }
        focus(summary, day)
        // On a smaller viewport the date can be visible while its value is below the fold.
        if (automation.rootInActiveWindow?.nodes()?.none { it.text?.toString() == "900 mL" } == true) {
            val page = generateSequence(summary) { it.parent }.first { it.isScrollable }
            check(page.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
        }
        focus(text("900 mL"), "900 mL")
        activate(text("기록 열기"), "기록 열기")
        text("기록 저장")
    }

    @Test fun deletionExplainsStockEffectAndCancellationKeepsTheRecordReachable() {
        activate(text("기록"), "기록")
        val menuId = "record-menu-day-1"
        activate(node { it.viewIdResourceName == menuId }, "기계투석 메뉴")
        activate(text("삭제"), "삭제")
        focus(text("기록을 삭제할까요?"), "삭제할까요")
        focus(node { it.text?.startsWith("연결된 물품 사용도") == true }, "되돌리기")
        focus(text("확인"), "확인")
        activate(text("취소"), "취소")
        focus(node { it.viewIdResourceName == menuId }, "기계투석 메뉴")
    }

    @Test fun invalidReceiptQuantityExposesItsErrorAndAcceptsACorrection() {
        activate(text("재고"), "재고")
        activate(text("입고 등록"), "입고 등록")
        fun quantity() = node { it.isEditable && label(it).contains("입고 수량") }
        fun input(value: String) {
            val field = quantity()
            focus(field, "입고 수량")
            check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }))
        }
        input("1.5")
        val message = "숫자와 소수 자릿수를 확인해 주세요"
        focus(node { it.text?.contains(message) == true || it.contentDescription?.contains(message) == true }, message)
        fun saveButton() = generateSequence(text("함께 저장")) { it.parent }.first { it.isClickable }
        check(!saveButton().isEnabled)
        input("5")
        waitFor("enabled save button") { saveButton().takeIf { it.isEnabled } }
    }
}
