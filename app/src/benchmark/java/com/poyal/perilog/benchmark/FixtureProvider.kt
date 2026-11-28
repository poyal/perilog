package com.poyal.perilog.benchmark

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.datastore.preferences.core.edit
import com.poyal.perilog.PerilogApplication
import com.poyal.perilog.backup.DeviceKeys
import com.poyal.perilog.backup.deviceStore
import com.poyal.perilog.data.*
import com.poyal.perilog.domain.*
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.LocalDate

/** Shell-only fixture in the isolated, minified benchmark application. */
class FixtureProvider : ContentProvider() {
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle = runBlocking {
        val app = requireNotNull(context).applicationContext as PerilogApplication
        val repo = app.repository
        val days = requireNotNull(arg).toInt()
        require(days in 0..4000)
        val file = File(app.cacheDir, "benchmark-backup.json")
        val uri = Uri.fromFile(file)
        var elapsedNs = 0L
        val end = extras?.getString("seedDate")?.let(LocalDate::parse) ?: LocalDate.now()
        val dataset = ArchiveFixture(days, end, extras?.getString("fixture") == "mixed")
        val details = Bundle()
        val baseline = app.getSharedPreferences("benchmark-seed", 0)
        when (method) {
            "memory" -> {
                val info = android.os.Debug.MemoryInfo()
                android.os.Debug.getMemoryInfo(info)
                details.putLong("pssKiB", info.totalPss.toLong())
                details.putLong("gc", android.os.Debug.getRuntimeStat("art.gc.gc-count").toLong())
                details.putLong("pid", android.os.Process.myPid().toLong())
            }
            "seed" -> {
                repo.restore(dataset.build())
                app.deviceStore.edit { it[DeviceKeys.notificationRequested] = true }
                val restored = repo.snapshot()
                if (days > 0) {
                    check(restored.treatments.maxOf { it.date } == end.minusDays(1).toString())
                    val first = end.minusDays(days.toLong()).toString()
                    check(restored.treatments.minOf { it.date } == first)
                    check(inventory(restored, first).products.getValue("fluid").balance == dataset.firstBalance())
                    check(inventory(restored).products.getValue("fluid").balance == 100)
                }
                if (dataset.mixed && days > 0) {
                    val progress = requestProgress(restored, restored.replenishmentPlans.single()).single { it.productId == "cap" }
                    check(progress.remaining == 15)
                }
                val valid = restored.treatments.filter { it.kind == "MACHINE" }
                fun range(n: Int) = valid.filter { it.date >= end.minusDays(n.toLong()).toString() }
                details.putInt("rows", restored.treatments.size)
                details.putInt("machines", valid.size)
                details.putInt("recent", range(89).size)
                // All nonmissing UF values in both fixtures are exactly 900 mL.
                for (records in listOf(valid, range(89))) {
                    val uf = records.mapNotNull { it.totalUf() }
                    check(uf.isEmpty() || uf.average() == 900.0)
                }
                details.putInt("active", restored.usages.count { !it.cancelled })
                check(baseline.edit().clear().putInt("rows", restored.treatments.size)
                    .putInt("active", restored.usages.count { !it.cancelled }).commit())
                details.putInt("audit", restored.audit.size)
                details.putInt("receipts", restored.receipts.size)
                details.putLong("dbBytes", app.databaseList().filterNot { it.endsWith("-shm") }
                    .sumOf { app.getDatabasePath(it).length() })
                file.delete()
            }
            "verifySave" -> {
                val snapshot = repo.snapshot()
                val record = snapshot.treatments.single { it.date == today() }
                check(record.saved && record.items.single { it.productId == "fluid" }.quantity == 2)
                check(snapshot.treatments.size == baseline.getInt("rows", -1) + 1)
                check(snapshot.usages.count { !it.cancelled } == baseline.getInt("active", -1) + 1)
                check(snapshot.usages.single { it.id == record.id }.let { !it.cancelled && it.items == record.items })
                val savedId = baseline.getString("savedId", null)
                if (savedId == null) check(baseline.edit().putString("savedId", record.id).commit())
                else check(savedId == record.id)
                check(inventory(snapshot).products.getValue("fluid").balance == 98)
            }
            "verifyDelivery" -> {
                val snapshot = repo.snapshot()
                val plan = snapshot.replenishmentPlans.single()
                val received = snapshot.receipts.filter { it.requestPlanId == plan.id && !it.cancelled }
                check(received.map { it.lines.single { line -> line.productId == "cap" }.quantity }.sorted() == listOf(5, 10))
                val cap = requestProgress(snapshot, plan).single { it.productId == "cap" }
                check(cap.received == 15L && cap.remaining == 5)
            }
            "export", "restore" -> {
                val expected = repo.snapshot().copy(exportedAt = 0)
                if (method == "export") {
                    val start = SystemClock.elapsedRealtimeNanos()
                    app.backup.export(uri)
                    elapsedNs = SystemClock.elapsedRealtimeNanos() - start
                    check(app.backup.read(uri).copy(exportedAt = 0) == expected)
                    details.putLong("jsonBytes", file.length())
                } else {
                    // Export B, then restore it over the complete A. Keep all measured phases inside the real restore path.
                    val other = if (expected.products.isEmpty()) expected.copy(products = listOf(dataset.fluid))
                        else expected.copy(products = expected.products.map { it.copy(memo = "복원 후보 B") })
                    repo.restore(other)
                    app.backup.export(uri)
                    repo.restore(expected)
                    val protectionFiles = File(app.filesDir, "protection")
                    val start = SystemClock.elapsedRealtimeNanos()
                    val incoming = app.backup.read(uri)
                    val parsed = SystemClock.elapsedRealtimeNanos()
                    val outcome = app.backup.restoreMeasured(incoming)
                    elapsedNs = SystemClock.elapsedRealtimeNanos() - start
                    details.putLong("readNs", parsed - start)
                    details.putLong("protectNs", outcome.protectionNs)
                    details.putLong("replaceNs", outcome.replaceNs)
                    check(repo.snapshot().copy(exportedAt = 0) == other)
                    val original = app.backup.read(Uri.fromFile(outcome.protection))
                    check(original.copy(exportedAt = 0) == expected)
                    val undo = app.backup.restoreMeasured(original)
                    check(repo.snapshot().copy(exportedAt = 0) == expected)
                    check(outcome.protection.parentFile == protectionFiles && outcome.protection.delete())
                    check(undo.protection.delete())
                }
            }
            else -> error("Unknown fixture operation: $method")
        }
        details.apply { putString("result", "OK"); putLong("elapsedNs", elapsedNs) }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
}
