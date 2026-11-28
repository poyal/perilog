package com.poyal.perilog.measure

import android.os.Bundle
import android.os.SystemClock
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

private const val target = "com.poyal.perilog.benchmark"

class JournalBenchmark {
    @get:Rule val benchmark = MacrobenchmarkRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val args = InstrumentationRegistry.getArguments()
    private val days = args.getString("days", "30").toInt()
    private val seedDate = args.getString("seedDate")?.let(LocalDate::parse) ?: LocalDate.now()
    private val iterations = args.getString("iterations", "5").toInt().also { require(it >= 1) }
    private val idleTimeout = Configurator.getInstance().waitForIdleTimeout
    private var rowCount = 0
    private var machines = 0
    private var recentMachines = 0

    @Before fun prepare() {
        Configurator.getInstance().waitForIdleTimeout = 0
        val seed = fixture("seed")
        rowCount = number(seed, "rows").toInt()
        machines = number(seed, "machines").toInt()
        recentMachines = number(seed, "recent").toInt()
        instrumentation.sendStatus(2, Bundle().apply { putString("perilog_fixture", seed) })
        device.executeShellCommand("am force-stop $target")
    }
    @After fun restoreIdleTimeout() { Configurator.getInstance().waitForIdleTimeout = idleTimeout }

    private fun fixture(method: String): String {
        val shape = args.getString("fixture", "daily")
        require(shape in setOf("mixed", "daily"))
        val output = device.executeShellCommand("content call --uri content://$target.fixture --method $method --arg $days --extra seedDate:s:$seedDate --extra fixture:s:$shape")
        check("result=OK" in output) { "$method failed: $output" }
        return output
    }
    private fun number(result: String, key: String) =
        requireNotNull(Regex("""\b$key=(\d+)""").find(result)) { "Missing $key in $result" }.groupValues[1].toLong()

    private fun node(selector: BySelector) = checkNotNull(device.wait(Until.findObject(selector), 60_000)) {
        args.getString("additionalTestOutputDir")?.let { directory ->
            runCatching { device.dumpWindowHierarchy(File(directory, "missing-control.xml")) }
        }
        "Missing $selector on ${device.currentPackageName}, history=$days"
    }
    private fun click(selector: BySelector) {
        // A Compose transition can replace the node between lookup and input.
        try {
            node(selector).click()
        } catch (_: StaleObjectException) {
            node(selector).click()
        }
    }
    private fun click(text: String) = click(By.text(text))

    private fun selectReceiptItem() {
        val label = "측정용 마개 받음"
        val checkbox = By.desc(label).checkable(true)
        scrollTo(checkbox)
        val control = instrumentation.uiAutomation.rootInActiveWindow.nodes()
            .first { it.contentDescription?.toString() == label && it.isCheckable }
        check(!control.isChecked && control.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        check(device.wait(Until.hasObject(By.desc(label).checked(true)), 5_000)) { "Receipt item was not selected" }
    }

    private fun receiptQuantity(expected: String): UiObject2 {
        val label = By.desc("측정용 마개 이번에 받은 수량")
        scrollTo(label)
        val container = node(label)
        val field = if (container.className == "android.widget.EditText") container
            else container.findObject(By.clazz("android.widget.EditText")) ?: node(By.clazz("android.widget.EditText").textContains(expected))
        check(Regex("""(?<!\d)$expected(?!\d)""").containsMatchIn(field.text.orEmpty())) {
            "Expected remaining quantity $expected, accessibility text was ${field.text}"
        }
        return field
    }

    private fun allDatesOption(): UiObject2 {
        // "전체" is also the selected treatment type behind the popup. Start
        // inside the date menu and find the nearest container with its options.
        var menu = node(By.text("기간 지정")).parent
        while (menu != null) {
            if (menu.hasObject(By.text("30D"))) {
                menu.findObject(By.text("전체"))?.let { return it }
            }
            menu = menu.parent
        }
        error("Missing all-dates option in the date menu")
    }
    private fun scrollTo(text: String) = scrollTo(By.text(text))
    private fun scrollTo(selector: BySelector) {
        if (device.hasObject(selector)) return
        for (direction in listOf(Direction.DOWN, Direction.UP)) {
            for (step in 1..12) {
                val page = node(By.scrollable(true))
                val more = page.scroll(direction, .65f)
                if (device.hasObject(selector)) return
                if (!more) break
            }
        }
        args.getString("additionalTestOutputDir")?.let { directory ->
            runCatching { device.dumpWindowHierarchy(File(directory, "scroll-target.xml")) }
        }
        error("Could not scroll to $selector")
    }
    private fun swipe() {
        val x = device.displayWidth / 2
        device.swipe(x, device.displayHeight * 3 / 4, x, device.displayHeight / 3, 20)
        device.waitForIdle(300)
    }
    private fun visibleRows(selector: BySelector): Set<String> {
        val deadline = SystemClock.uptimeMillis() + 5_000
        var previous = emptySet<String>()
        do {
            val current = device.findObjects(selector).mapNotNull {
                try { it.resourceName } catch (_: StaleObjectException) { null }
            }.toSet()
            if (current.isNotEmpty() && current == previous) return current
            previous = current
            SystemClock.sleep(80)
        } while (SystemClock.uptimeMillis() < deadline)
        error("Visible row IDs did not settle for $selector")
    }
    private fun sample(name: String, ms: Double) {
        instrumentation.sendStatus(2, Bundle().apply { putString("perilog_sample", "$name=$ms") })
    }
    private fun awaitPresentedFrame(since: Long) {
        val limit = SystemClock.uptimeMillis() + 30_000
        do {
            val lines = device.executeShellCommand("dumpsys gfxinfo $target framestats").lineSequence()
            var vsync = -1
            var completed = -1
            for (line in lines) {
                val fields = line.trim().split(',')
                if (fields.first() == "Flags") {
                    vsync = fields.indexOf("IntendedVsync")
                    completed = fields.indexOf("FrameCompleted")
                } else if (vsync >= 0 && completed >= 0 && fields.size > maxOf(vsync, completed)) {
                    val frame = fields[vsync].toLongOrNull() ?: continue
                    val finish = fields[completed].toLongOrNull() ?: continue
                    if (frame >= since && finish in frame..System.nanoTime()) return
                }
            }
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < limit)
        error("No new completed target frame for the chart phase")
    }
    private fun startup(mode: StartupMode) = benchmark.measureRepeated(
        packageName = target, metrics = listOf(StartupTimingMetric()), iterations = iterations,
        compilationMode = CompilationMode.Full(), startupMode = mode, setupBlock = { pressHome() }
    ) {
        val start = SystemClock.elapsedRealtimeNanos()
        startActivityAndWait()
        node(By.text("오늘의 기록"))
        if (iteration != null) {
            sample(mode.name.lowercase() + "HomeReadyMs", (SystemClock.elapsedRealtimeNanos() - start) / 1e6)
        }
    }
    @Test fun coldStart() = startup(StartupMode.COLD)
    @Test fun warmStart() = startup(StartupMode.WARM)
    @Test fun hotStart() = startup(StartupMode.HOT)

    /** Reopen the launcher activity on each iteration, with a fresh navigation stack. */
    private fun journey(beforeLaunch: () -> Unit = {}, prepare: () -> Unit = {}, measure: () -> Unit) = benchmark.measureRepeated(
        packageName = target, metrics = listOf(FrameTimingMetric()), iterations = iterations,
        compilationMode = CompilationMode.Full(), setupBlock = {
            beforeLaunch()
            killProcess()
            startActivityAndWait()
            node(By.text("오늘의 기록"))
            prepare()
        }
    ) { measure() }

    @Test fun recordList() = journey {
        val start = SystemClock.elapsedRealtimeNanos()
        click("기록")
        node(By.text("리스트"))
        if (days == 0) node(By.text("아직 기록이 없어요.")) else node(By.res("record-card-day-1"))
        sample("listReadyMs", (SystemClock.elapsedRealtimeNanos() - start) / 1e6)
        if (rowCount > 30) {
            val cards = By.res(java.util.regex.Pattern.compile("record-card-.*"))
            val initial = visibleRows(cards)
            repeat(4) { node(By.res("history-list")).scroll(Direction.DOWN, .8f) }
            check((visibleRows(cards) - initial).isNotEmpty()) { "Record list did not show new records" }
        }
    }

    @Test fun tableScrollAndZoom() = journey(prepare = {
        click("기록"); click("표"); click("필터")
        click(By.desc("조회 기간"))
        try {
            allDatesOption().click()
        } catch (_: StaleObjectException) {
            allDatesOption().click()
        }
        check(device.wait(Until.gone(By.text("30D")), 10_000)) { "Date menu did not close" }
        click("닫기")
        node(By.text("전체 기간 · ${rowCount}건"))
    }) {
        val previous = node(By.res("table-zoom")).text
        val cells = By.res(java.util.regex.Pattern.compile("record-cell-.*-0"))
        val firstCells = visibleRows(cells)
        click(By.desc("표 확대"))
        check(node(By.res("table-zoom")).text != previous)
        repeat(4) { node(By.res("record-table-rows")).scroll(Direction.DOWN, .8f) }
        // Zoom pans horizontally around the centre. Tap a visible body cell in
        // that viewport and identify the actual selection from the detail strip.
        val body = node(By.res("record-table-viewport")).visibleBounds
        check(device.click(body.centerX(), body.centerY()))
        node(By.res("record-cell-detail"))
        val dateAndKind = Regex("""(\d{4}-\d{2}-\d{2}) · (기계투석|추가투석)""")
        val label = node(By.text(dateAndKind.toPattern())).text
        val match = requireNotNull(dateAndKind.matchEntire(label))
        val date = LocalDate.parse(match.groupValues[1])
        val kind = match.groupValues[2]
        val offset = seedDate.toEpochDay() - date.toEpochDay()
        check(offset in 1L..days.toLong())
        if (firstCells.size < rowCount) {
            val prefix = if (kind == "기계투석") "day" else "extra"
            check("record-cell-$prefix-$offset-0" !in firstCells) { "Table did not advance to a new record: $label" }
        }
        click(By.desc("표 축소"))
        check(node(By.res("table-zoom")).text == previous)
        node(By.text(label))
        click("기록 열기")
        node(By.text(if (kind == "기계투석") "치료 기록" else kind))
        val format = java.time.format.DateTimeFormatter.ofPattern("yyyy. MM. dd (E)", java.util.Locale.KOREAN)
        node(By.text(date.format(format)))
    }

    @Test fun statsPeriod() = journey(prepare = { click("통계"); node(By.desc("통계 기간")) }) {
        click(By.desc("통계 기간")); click("90D")
        node(By.text("90D"))
        if (recentMachines > 0) {
            node(By.descContains(" ${recentMachines}개 기록.").res("chart-UF"))
            node(By.text("평균 900 mL"))
        } else node(By.text("평균 — mL"))
        swipe()
    }

    private fun enterFullHistoryDates() {
        click("통계"); click(By.desc("통계 기간")); click("기간 지정"); click(By.desc("날짜 직접 입력"))
        val fields = By.clazz("android.widget.EditText")
        check(device.wait(Until.hasObject(fields), 10_000))
        val inputs = device.findObjects(fields)
        check(inputs.size == 2) { "Both date fields must be available" }
        inputs[0].text = seedDate.minusDays(days.toLong()).toString()
        device.findObjects(fields).last().text = seedDate.minusDays(1).toString()
    }

    @Test fun statsFullHistory() = journey(prepare = ::enterFullHistoryDates) {
        val start = SystemClock.elapsedRealtimeNanos()
        val inputAt = System.nanoTime()
        click("적용")
        node(By.descContains(" ${machines}개 기록.").res("chart-UF"))
        node(By.text("평균 900 mL"))
        sample("fullStatsReadyMs", (SystemClock.elapsedRealtimeNanos() - start) / 1e6)
        awaitPresentedFrame(inputAt)
        device.waitForIdle(500)
        val boundary = SystemClock.elapsedRealtimeNanos()
        val swipeAt = System.nanoTime()
        swipe()
        awaitPresentedFrame(swipeAt)
        device.waitForIdle(500)
        instrumentation.sendStatus(2, Bundle().apply {
            putString("perilog_chart_window", "$start,$boundary,${SystemClock.elapsedRealtimeNanos()}")
        })
    }

    @Test fun stockHistory() = journey(prepare = { click("재고"); node(By.text("이력")) }) {
        click("이력")
        node(By.text("재고 이력"))
        if (days == 0) scrollTo("선택한 조건에 해당하는 재고 이력이 없어요.")
        else {
            val rows = By.res(java.util.regex.Pattern.compile("stock-history-.*"))
            val before = device.findObjects(rows).mapNotNull {
                try { it.resourceName } catch (_: StaleObjectException) { null }
            }.toSet()
            repeat(4) { swipe() }
            val after = visibleRows(rows)
            check(rowCount <= 30 || (after - before).isNotEmpty()) {
                "Stock history did not show new rows after scrolling"
            }
        }
    }

    @Test fun visitForecast() = journey(prepare = {
        click(By.desc("설정")); scrollTo("병원 일정"); click("병원 일정")
        scrollTo("예상 잔량 계산 보기")
    }) {
        val start = SystemClock.elapsedRealtimeNanos()
        click("예상 잔량 계산 보기")
        scrollTo("방문일에 약 86 EA 남을 예상")
        sample("forecastReadyMs", (SystemClock.elapsedRealtimeNanos() - start) / 1e6)
    }

    @Test fun partialDelivery() = journey(beforeLaunch = { fixture("seed") }, prepare = {
        click("재고"); scrollTo("입고 요청 계산기"); click("입고 요청 계산기")
        val plan = "${seedDate.plusDays(7)} 입고 요청"
        scrollTo(plan); click(plan); scrollTo("물품 받았어요"); click("물품 받았어요")
        selectReceiptItem()
        receiptQuantity("15").text = "10"
        scrollTo("저장하면 받은 양이 15EA가 돼요.")
        scrollTo("받은 수량 저장")
    }) {
        val start = SystemClock.elapsedRealtimeNanos()
        click("받은 수량 저장")
        node(By.text("저장한 입고 요청"))
        node(By.text("물품 받았어요"))
        sample("deliveryReadyMs", (SystemClock.elapsedRealtimeNanos() - start) / 1e6)
        click("물품 받았어요")
        selectReceiptItem()
        receiptQuantity("5")
        fixture("verifyDelivery")
    }

    @Test fun saveAndCheckStock() {
        journey(beforeLaunch = { fixture("seed") }, prepare = {
            scrollTo("오늘 기록 시작"); click("오늘 기록 시작")
            scrollTo("측정 구성"); click("측정 구성")
            node(By.text("기록 저장"))
        }) {
            val start = SystemClock.elapsedRealtimeNanos()
            click("기록 저장")
            node(By.text("오늘의 기록"))
            val savedAt = SystemClock.elapsedRealtimeNanos()
            click("재고")
            node(By.text("98"))
            val visibleAt = SystemClock.elapsedRealtimeNanos()
            sample("saveToStockMs", (visibleAt - start) / 1e6)
            sample("saveReadyMs", (savedAt - start) / 1e6)
            sample("stockReadyMs", (visibleAt - savedAt) / 1e6)
            fixture("verifySave")
        }
        // Re-open the on-disk database in a new process after the timed UI journey.
        device.executeShellCommand("am force-stop $target")
        fixture("verifySave")
    }

    @Test fun backupRoundTrip() {
        repeat(iterations) {
            for (method in listOf("export", "restore")) {
                val result = fixture(method)
                val elapsed = requireNotNull(Regex("elapsedNs=(\\d+)").find(result)).groupValues[1].toLong()
                check(elapsed > 0)
                sample(method + "Ms", elapsed / 1e6)
                if (method == "restore") for (phase in listOf("read", "protect", "replace")) {
                    sample(phase + "Ms", number(result, phase + "Ns") / 1e6)
                } else instrumentation.sendStatus(2, Bundle().apply { putLong("perilog_json_bytes", number(result, "jsonBytes")) })
            }
        }
    }

    @Test fun historyMemory() {
        device.executeShellCommand("am start -W -n $target/com.poyal.perilog.MainActivity")
        enterFullHistoryDates()
        click("적용")
        val chart = By.descContains(" ${machines}개 기록.").res("chart-UF")
        node(chart)
        click("기록")
        node(By.res("record-card-day-1"))
        for (cycle in 0..20) {
            if (cycle > 0) {
                click("통계"); node(chart)
                click("기록"); node(By.res("record-card-day-1"))
            }
            if (cycle % 10 == 0) {
                device.waitForIdle(500)
                val value = fixture("memory")
                instrumentation.sendStatus(2, Bundle().apply {
                    putString("perilog_memory", "$cycle,${number(value,"pid")},${number(value,"pssKiB")},${number(value,"gc")}")
                })
            }
        }
    }
}
