package com.poyal.perilog

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.poyal.perilog.backup.BackupManager
import com.poyal.perilog.backup.automaticBackupTime
import com.poyal.perilog.backup.DeviceKeys
import com.poyal.perilog.backup.deviceStore
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import com.poyal.perilog.data.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class BackupBoundaryTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: JournalDb
    private lateinit var repository: Repository
    private lateinit var backup: BackupManager

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, JournalDb::class.java).allowMainThreadQueries().build()
        repository = Repository(db)
        backup = BackupManager(context, repository)
    }
    @After fun close() = db.close()

    @Test fun onlyManagedTimestampsAreEligibleForRetention() {
        assertEquals(15L, automaticBackupTime("perilog-auto-15.json"))
        assertEquals(9L, automaticBackupTime("perilog-auto-9.json"))
        for (name in listOf(null, "personal.json", "perilog-auto-date.json", "perilog-auto-12.json.bak",
                "perilog-auto-999999999999999999999.json")) assertNull(automaticBackupTime(name))
    }

    @Test fun unavailableTreePreservesLastSuccessAndDatabaseAndReportsFailure() = runBlocking {
        repository.product(Product(name = "남겨 둘 기존 물품"))
        val before = repository.snapshot().copy(exportedAt = 0)
        context.deviceStore.edit {
            it[DeviceKeys.folder] = "content://unavailable.test/tree/old"
            it[DeviceKeys.lastBackup] = 123L
        }
        repeat(2) {
            assertTrue(runCatching { backup.automatic(true) }.isFailure)
            val state = context.deviceStore.data.first()
            assertEquals(123L, state[DeviceKeys.lastBackup])
            assertTrue(state[DeviceKeys.status].orEmpty().startsWith("백업 실패"))
            assertEquals(before, repository.snapshot().copy(exportedAt = 0))
        }
    }

    @Test fun validUtf8DocumentAtAndBelowLimitRestoresAndOneByteOverKeepsData() = runBlocking {
        val original = Product(id = "before", name = "원래 품목")
        val imported = Product(id = "after", name = "복원할 품목")
        val file = File(context.cacheDir, "boundary.json")
        val json = codec.encodeToString(Snapshot.serializer(), Snapshot(products = listOf(imported))).toByteArray()
        val spaces = ByteArray(8192) { 32 }
        file.outputStream().buffered().use { output ->
            output.write(json)
            var remaining = BackupManager.MAX_BYTES - 1 - json.size
            while (remaining > 0) {
                val size = minOf(remaining, spaces.size.toLong()).toInt()
                output.write(spaces, 0, size)
                remaining -= size
            }
        }
        val uri = Uri.fromFile(file)
        for (extra in -1L..1L) {
            if (extra > -1L) file.appendBytes(byteArrayOf(32))
            assertEquals(BackupManager.MAX_BYTES + extra, file.length())
            repository.restore(Snapshot(products = listOf(original)))
            val before = repository.snapshot().copy(exportedAt = 0)
            if (extra <= 0L) {
                backup.restore(backup.read(uri))
                assertEquals(listOf(imported), repository.snapshot().products)
            } else {
                assertThrows(IllegalArgumentException::class.java) { runBlocking { backup.restore(backup.read(uri)) } }
                assertEquals(before, repository.snapshot().copy(exportedAt = 0))
            }
        }
    }

    @Test fun failedExternalVerificationRestoresOriginalBytesAndKeepsProtectionCopy() = runBlocking {
        val doc = File(context.cacheDir, "provider.json")
        val previous = codec.encodeToString(Snapshot.serializer(), Snapshot(products = listOf(Product(name = "기존 자료"))))
        doc.writeText(previous)
        var invalidateNextRead = false
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
                if (mode == "r" && invalidateNextRead) {
                    invalidateNextRead = false
                    doc.writeText("{")
                } else if (mode != "r") invalidateNextRead = true
                return ParcelFileDescriptor.open(doc, ParcelFileDescriptor.parseMode(mode))
            }
            override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
            override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
            override fun getType(uri: Uri) = "application/json"
        }
        val authority = "com.poyal.perilog.test.backup"
        provider.attachInfo(context, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        val uri = Uri.parse("content://$authority/document")
        repository.product(Product(name = "새 자료"))
        val before = repository.snapshot().copy(exportedAt = 0)
        assertThrows(IllegalStateException::class.java) { runBlocking { backup.export(uri) } }
        assertEquals(previous, doc.readText())
        val protections = File(context.filesDir, "protection").listFiles().orEmpty()
        assertTrue(protections.any { it.extension == "json" && it.readText() == previous })
        assertFalse(protections.any { it.extension == "tmp" })
        assertEquals(before, repository.snapshot().copy(exportedAt = 0))
    }
}
