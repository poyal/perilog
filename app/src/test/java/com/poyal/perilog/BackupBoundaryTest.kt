package com.poyal.perilog

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.poyal.perilog.backup.BackupManager
import com.poyal.perilog.backup.automaticBackupTime
import com.poyal.perilog.backup.automaticDocumentUri
import com.poyal.perilog.backup.AutomaticFile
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.io.RandomAccessFile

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

    @Test fun personalTargetsSurviveBackupAndInvalidTargetsDoNotReplaceData() = runBlocking {
        val settings=VitalitySettings(PersonalTargets(PressureRange(100,140,90,170),
            PressureRange(60,90,50,110),54500),ComparisonMode.PREVIOUS)
        repository.preferences(Preferences(vitality=settings))
        val doc=File(context.cacheDir,"vitality.json").apply { writeText("") }
        val uri=document(doc)
        backup.export(uri)
        repository.preferences(Preferences())
        backup.restore(backup.read(doc))
        assertEquals(settings,repository.snapshot().preferences.vitality)
        val invalid=Snapshot(preferences=Preferences(vitality=VitalitySettings(PersonalTargets())))
        doc.writeText(codec.encodeToString(Snapshot.serializer(),invalid))
        assertThrows(IllegalArgumentException::class.java){runBlocking{backup.restore(backup.read(doc))}}
        assertEquals(settings,repository.snapshot().preferences.vitality)
        doc.writeText("""{"preferences":{}}""")
        backup.restore(backup.read(doc))
        assertEquals(VitalitySettings(),repository.snapshot().preferences.vitality)
    }

    @Test fun onlyAutomaticNamesAreRecognizedInBackupList() {
        assertEquals(15L, automaticBackupTime("perilog-auto-15.json"))
        assertEquals(9L, automaticBackupTime("perilog-auto-9.json"))
        for (name in listOf(null, "personal.json", "perilog-auto-date.json", "perilog-auto-12.json.bak",
                "perilog-auto-999999999999999999999.json")) assertNull(automaticBackupTime(name))
    }

    @Test fun automaticDestinationStaysInSelectedProviderAndTree() {
        val tree = DocumentsContract.buildTreeDocumentUri("backup.test", "folder")
        val doc = DocumentsContract.buildDocumentUri("backup.test", "new")
        val anchored = DocumentsContract.buildDocumentUriUsingTree(tree, "new")
        assertEquals(anchored, automaticDocumentUri(tree, doc))
        assertEquals(anchored, automaticDocumentUri(tree, anchored))
        for (invalid in listOf(DocumentsContract.buildDocumentUri("other.test", "new"),
            DocumentsContract.buildDocumentUriUsingTree(DocumentsContract.buildTreeDocumentUri("backup.test", "other"), "new"),
            DocumentsContract.buildDocumentUriUsingTree(tree, "folder"))) {
            assertThrows(IllegalArgumentException::class.java) { automaticDocumentUri(tree, invalid) }
        }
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
        for (extra in -1L..1L) {
            if (extra > -1L) file.appendBytes(byteArrayOf(32))
            assertEquals(BackupManager.MAX_BYTES + extra, file.length())
            repository.restore(Snapshot(products = listOf(original)))
            val before = repository.snapshot().copy(exportedAt = 0)
            if (extra <= 0L) {
                backup.restore(backup.read(file))
                assertEquals(listOf(imported), repository.snapshot().products)
            } else {
                assertThrows(IllegalArgumentException::class.java) { runBlocking { backup.restore(backup.read(file)) } }
                assertEquals(before, repository.snapshot().copy(exportedAt = 0))
            }
        }
    }

    private fun document(doc: File, beforeOpen: (String) -> Unit = {}): Uri {
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
                beforeOpen(mode)
                return ParcelFileDescriptor.open(doc, ParcelFileDescriptor.parseMode(mode))
            }
            override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
            override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
            override fun getType(uri: Uri) = "application/json"
        }
        val authority = "com.poyal.perilog.test.backup"
        val info = ProviderInfo().apply {
            this.authority = authority
            packageName = context.packageName
            name = provider.javaClass.name
            applicationInfo = context.applicationInfo
        }
        provider.attachInfo(context, info)
        shadowOf(context.packageManager).addResolveInfoForIntent(Intent(DocumentsContract.PROVIDER_INTERFACE),
            ResolveInfo().apply { providerInfo = info })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        return DocumentsContract.buildDocumentUri(authority, "backup")
    }

    @Test fun pickerUrisMustRepresentDocuments() = runBlocking {
        val file = File(context.cacheDir, "original.json")
        file.writeText("{}")
        val protected = backup.protect()
        for (uri in listOf(Uri.fromFile(file), Uri.parse("content://com.android.calendar/events/1"))) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { backup.read(uri) } }
            assertThrows(IllegalArgumentException::class.java) { runBlocking { backup.export(uri) } }
            assertThrows(IllegalArgumentException::class.java) { runBlocking { backup.exportProtection(uri, protected) } }
        }
        assertEquals("{}", file.readText())
    }

    @Test fun oversizedExistingDocumentIsRejectedBeforeOpeningForWrite() = runBlocking {
        val doc = File(context.cacheDir, "existing.json")
        RandomAccessFile(doc, "rw").use { it.setLength(BackupManager.MAX_BYTES + 1) }
        val uri = document(doc) { mode -> assertEquals("r", mode) }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { backup.export(uri) } }
        assertEquals(BackupManager.MAX_BYTES + 1, doc.length())
        assertTrue(File(context.filesDir, "protection").listFiles().orEmpty().isEmpty())
    }

    @Test fun protectionExportPreservesExactBytesAndRejectsOtherSources() = runBlocking {
        val doc = File(context.cacheDir, "export.json").apply { writeText("") }
        val uri = document(doc)
        val protected = backup.protect()
        assertThrows(IllegalArgumentException::class.java) { runBlocking { backup.exportProtection(uri, doc) } }
        backup.exportProtection(uri, protected)
        assertArrayEquals(protected.readBytes(), doc.readBytes())
        assertEquals(backup.read(protected), backup.read(uri))
    }

    @Test fun manualExportTransfersDestinationOutOfAutomaticRetention() = runBlocking {
        val file = File(context.cacheDir, "manual.json").apply { writeText("") }
        val uri = document(file)
        val tree = DocumentsContract.buildTreeDocumentUri(requireNotNull(uri.authority), "folder")
        val tracked = AutomaticFile(DocumentsContract.getDocumentId(uri), "perilog-auto-1.json", "old")
        val other = AutomaticFile("other", "perilog-auto-2.json", "other")
        context.deviceStore.edit {
            it[DeviceKeys.folder] = tree.toString()
            it[DeviceKeys.automaticFiles] = codec.encodeToString(listOf(tracked, other))
        }
        backup.export(uri)
        val entries = context.deviceStore.data.first()[DeviceKeys.automaticFiles]!!
        assertEquals(listOf(other), codec.decodeFromString<List<AutomaticFile>>(entries))
    }

    @Test fun automaticBackupReleasesOnlyObsoleteFolderPermissions() = runBlocking {
        val resolver = context.contentResolver
        val old = Uri.parse("content://backup.test/tree/old")
        val current = Uri.parse("content://backup.test/tree/current")
        val document = Uri.parse("content://backup.test/document/other")
        for (uri in listOf(old, current, document)) {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.deviceStore.edit { it[DeviceKeys.folder] = current.toString(); it[DeviceKeys.lastBackup] = System.currentTimeMillis() }
        backup.automatic()
        assertEquals(setOf(current, document), resolver.persistedUriPermissions.map { it.uri }.toSet())
    }

    @Test fun failedExternalVerificationRestoresOriginalBytesAndKeepsProtectionCopy() = runBlocking {
        val doc = File(context.cacheDir, "provider.json")
        val previous = codec.encodeToString(Snapshot.serializer(), Snapshot(products = listOf(Product(name = "기존 자료"))))
        doc.writeText(previous)
        var invalidateNextRead = false
        val uri = document(doc) { mode ->
            if (mode == "r" && invalidateNextRead) {
                invalidateNextRead = false
                doc.writeText("{")
            } else if (mode != "r") invalidateNextRead = true
        }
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
