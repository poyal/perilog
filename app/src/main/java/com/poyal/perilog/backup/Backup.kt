package com.poyal.perilog.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.documentfile.provider.DocumentFile
import androidx.work.*
import com.poyal.perilog.PerilogApplication
import com.poyal.perilog.data.*
import com.poyal.perilog.data.Preferences
import com.poyal.perilog.domain.validate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.DataInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

val Context.deviceStore by preferencesDataStore("device")
object DeviceKeys {
    val notificationRequested=booleanPreferencesKey("notificationRequested")
    val folder=stringPreferencesKey("folder")
    val lastBackup=longPreferencesKey("lastBackup")
    val status=stringPreferencesKey("backupStatus")
    internal val automaticFiles=stringPreferencesKey("automaticFiles")
}

@Serializable
internal data class AutomaticFile(val id: String, val name: String, val digest: String)

private val automaticName = Regex("""perilog-auto-(\d+)\.json""")
internal fun automaticBackupTime(name: String?): Long? =
    name?.let { automaticName.matchEntire(it)?.groupValues?.get(1)?.toLongOrNull() }

internal fun automaticDocumentUri(tree: Uri, created: Uri): Uri {
    require(created.scheme == "content" && created.authority == tree.authority)
    val root = DocumentsContract.getTreeDocumentId(tree)
    if (DocumentsContract.isTreeUri(created)) require(DocumentsContract.getTreeDocumentId(created) == root)
    val id = DocumentsContract.getDocumentId(created)
    require(id.isNotBlank() && id != root)
    return DocumentsContract.buildDocumentUriUsingTree(tree, id)
}

@OptIn(ExperimentalSerializationApi::class)
class BackupManager(private val context: Context, private val repository: Repository) {
    private val mutex=Mutex()
    private fun bounded(input: InputStream): InputStream =
        object : FilterInputStream(input) {
            var bytes = 0L
            fun account(n: Int) {
                if (n > 0) bytes += n
                require(bytes <= MAX_BYTES) { "50MB 이하의 백업을 선택해 주세요." }
            }
            override fun read(): Int = super.read().also { if (it >= 0) account(1) }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { account(it) }
        }
    private fun decode(input: InputStream): Snapshot =
        codec.decodeFromStream<Snapshot>(bounded(input)).also(::validate)

    private fun requireDocument(uri: Uri) {
        require(DocumentsContract.isDocumentUri(context, uri)) { "파일 선택기에서 백업 문서를 선택해 주세요." }
    }
    suspend fun read(uri: Uri): Snapshot = withContext(Dispatchers.IO) {
        requireDocument(uri)
        context.contentResolver.openInputStream(uri)?.use(::decode) ?: error("파일을 열 수 없습니다.")
    }
    internal suspend fun read(file: File): Snapshot = withContext(Dispatchers.IO) { file.inputStream().use(::decode) }
    suspend fun export(uri: Uri) = withContext(Dispatchers.IO) {
        mutex.withLock {
            requireDocument(uri)
            forgetManualDestination(uri)
            write(uri, repository.snapshot())
        }
    }
    internal suspend fun export(file: File): Unit = withContext(Dispatchers.IO) {
        withStagedSnapshot(requireNotNull(file.absoluteFile.parentFile), "export-", repository.snapshot()) { staged ->
            Files.move(staged.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
    }
    private fun <T> withStagedSnapshot(folder: File, prefix: String, s: Snapshot, action: (File) -> T): T {
        val staged = File.createTempFile(prefix, ".tmp", folder)
        try {
            staged.outputStream().buffered().use { codec.encodeToStream(s, it) }
            require(staged.inputStream().use(::decode)==s) { "내보낼 백업을 확인하지 못했습니다." }
            return action(staged)
        } finally { staged.delete() }
    }
    private fun write(uri: Uri, s: Snapshot) {
        withStagedSnapshot(context.cacheDir, "export-", s) { staged ->
            writeDocument(uri, staged)
        }
    }
    suspend fun exportProtection(uri: Uri, source: File) = withContext(Dispatchers.IO) {
        requireDocument(uri)
        val file = source.canonicalFile
        require(file.parentFile == File(context.filesDir, "protection").canonicalFile && file.extension == "json" && file.isFile)
        mutex.withLock {
            forgetManualDestination(uri)
            writeDocument(uri, file)
        }
    }
    private fun matchesFile(input: InputStream, file: File): Boolean = file.inputStream().use { source ->
        val saved = DataInputStream(input)
        val expected = ByteArray(DEFAULT_BUFFER_SIZE)
        val actual = ByteArray(DEFAULT_BUFFER_SIZE)
        var n = source.read(expected)
        while (n >= 0) {
            saved.readFully(actual, 0, n)
            if ((0 until n).any { expected[it] != actual[it] }) return false
            n = source.read(expected)
        }
        saved.read() == -1
    }
    private fun writeDocument(uri: Uri, staged: File, newDocument: Boolean = false) {
        val resolver = context.contentResolver
        val folder = File(context.filesDir,"protection").apply { mkdirs() }
        val previous = File.createTempFile("before-export-", ".tmp", folder)
        fun copyToDocument(file: File) {
            resolver.openOutputStream(uri,"wt")?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: error("파일을 쓸 수 없습니다.")
        }
        try {
            resolver.openInputStream(uri)?.use { input ->
                if (newDocument) require(input.read() == -1) { "새 자동 백업 파일을 확인하지 못했어요." }
                else previous.outputStream().use { bounded(input).copyTo(it) }
            }
                ?: error("기존 파일을 확인할 수 없습니다.")
            val saved = if (previous.length() > 0) File(folder, previous.nameWithoutExtension + ".json").also {
                Files.move(previous.toPath(), it.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } else null
            try {
                copyToDocument(staged)
                require(resolver.openInputStream(uri)?.use { matchesFile(it, staged) } == true) {
                    "저장한 백업을 확인하지 못했습니다."
                }
            } catch (failure: Exception) {
                if (newDocument) runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                if (saved != null) {
                    runCatching { copyToDocument(saved) }
                    throw IllegalStateException("내보내기에 실패했어요. 기존 파일은 보호 백업에 보관했어요.",failure)
                }
                throw failure
            }
            saved?.delete()
        } finally { previous.delete() }
    }
    suspend fun protect(): File = withContext(Dispatchers.IO) {
        val s=repository.snapshot()
        val folder=File(context.filesDir,"protection").apply{mkdirs()}
        withStagedSnapshot(folder, "before-restore-${System.currentTimeMillis()}-", s) { temp ->
            val file = File(folder, temp.nameWithoutExtension + ".json")
            Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE)
            file
        }
    }
    internal data class RestoreResult(val protection: File, val protectionNs: Long, val replaceNs: Long)

    suspend fun restore(s: Snapshot) { restoreMeasured(s) }

    internal suspend fun restoreMeasured(s: Snapshot): RestoreResult = mutex.withLock {
        validate(s)
        val start = SystemClock.elapsedRealtimeNanos()
        val protection = protect()
        val protectedAt = SystemClock.elapsedRealtimeNanos()
        repository.restore(s)
        RestoreResult(protection, protectedAt - start, SystemClock.elapsedRealtimeNanos() - protectedAt)
    }

    private fun automaticFiles(state: androidx.datastore.preferences.core.Preferences): List<AutomaticFile> =
        state[DeviceKeys.automaticFiles]?.let { codec.decodeFromString<List<AutomaticFile>>(it) } ?: emptyList()

    private suspend fun forgetManualDestination(uri: Uri) {
        context.deviceStore.edit { state ->
            val tree = state[DeviceKeys.folder]?.let(Uri::parse)
            if (tree?.authority == uri.authority) {
                val files = automaticFiles(state)
                val remaining = files.filterNot { it.id == DocumentsContract.getDocumentId(uri) }
                if (remaining.size != files.size) state[DeviceKeys.automaticFiles] = codec.encodeToString(remaining)
            }
        }
    }

    private fun digest(input: InputStream): String? {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var count = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            count += n
            if (count > MAX_BYTES) return null
            hash.update(buffer, 0, n)
        }
        return android.util.Base64.encodeToString(hash.digest(), android.util.Base64.NO_WRAP)
    }

    private fun pruneAutomatic(tree: Uri, file: AutomaticFile) {
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, file.id)
        val resolver = context.contentResolver
        val column = DocumentsContract.Document.COLUMN_DISPLAY_NAME
        try {
            val sameName = resolver.query(uri, arrayOf(column), null, null, null)?.use {
                it.moveToFirst() && it.getString(it.getColumnIndexOrThrow(column)) == file.name
            } ?: error("자동 백업 파일을 조회할 수 없어요.")
            if (!sameName) return
            val stream = resolver.openInputStream(uri) ?: error("이전 자동 백업 파일을 읽을 수 없어요.")
            val stored = stream.use { digest(it) }
            if (stored == file.digest) check(DocumentsContract.deleteDocument(resolver, uri)) { "이전 자동 백업을 정리하지 못했어요." }
        } catch (_: java.io.FileNotFoundException) {
            // The user has already removed or moved this document.
        }
    }
    suspend fun automatic(force: Boolean=false) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val device=context.deviceStore.data.first()
            val uri=device[DeviceKeys.folder]?.let(Uri::parse)
            releaseUnusedFolderGrants(uri)
            if (uri == null) return@withContext
            val s=repository.snapshot()
            val due = force || System.currentTimeMillis()-(device[DeviceKeys.lastBackup] ?: 0L) >= TimeUnit.DAYS.toMillis(s.preferences.backupDays.toLong())
            val files = automaticFiles(device).toMutableList()
            if (!due && files.size <= s.preferences.keepBackups) return@withContext
            try {
                if (due) {
                    val folder = DocumentFile.fromTreeUri(context,uri) ?: error("백업 폴더를 다시 선택해 주세요.")
                    require(folder.canWrite()) { "백업 폴더에 접근할 수 없습니다. 다시 선택해 주세요." }
                    val name = "perilog-auto-${System.currentTimeMillis()}.json"
                    val entry = withStagedSnapshot(context.cacheDir, "export-", s) { staged ->
                        val output = folder.createFile("application/json", name) ?: error("백업 파일 생성 실패")
                        val target = automaticDocumentUri(uri, output.uri)
                        val id = DocumentsContract.getDocumentId(target)
                        require(files.none { it.id == id }) { "새 자동 백업 파일을 확인하지 못했어요." }
                        writeDocument(target, staged, newDocument = true)
                        AutomaticFile(id, name, requireNotNull(staged.inputStream().use { digest(it) }))
                    }
                    files.add(entry)
                    context.deviceStore.edit {
                        it[DeviceKeys.automaticFiles] = codec.encodeToString(files)
                        it[DeviceKeys.lastBackup] = System.currentTimeMillis()
                    }
                }
                val expired = files.size - s.preferences.keepBackups
                if (expired > 0) {
                    files.take(expired).forEach { pruneAutomatic(uri, it) }
                    context.deviceStore.edit { it[DeviceKeys.automaticFiles] = codec.encodeToString(files.drop(expired)) }
                }
                context.deviceStore.edit { it[DeviceKeys.status]="자동 백업 완료" }
            } catch (e: CancellationException) {
                throw e
            } catch(e: Exception) {
                val message = "백업 실패: 백업 폴더의 접근 권한과 저장 공간을 확인해 주세요."
                context.deviceStore.edit { it[DeviceKeys.status] = message }
                throw IllegalStateException(message, e)
            }
        }
    }
    suspend fun chooseFolder(uri: Uri) = mutex.withLock {
        require(uri.scheme == "content" && DocumentsContract.isTreeUri(uri) && uri.pathSegments.size == 2) {
            "파일 선택기에서 백업 폴더를 선택해 주세요."
        }
        requireDocument(DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri)))
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        context.deviceStore.edit {
            if (it[DeviceKeys.folder] != uri.toString()) it.remove(DeviceKeys.automaticFiles)
            it[DeviceKeys.folder]=uri.toString(); it[DeviceKeys.lastBackup]=0
        }
        releaseUnusedFolderGrants(uri)
        schedule(context)
    }
    private fun releaseUnusedFolderGrants(current: Uri?) {
        // Automatic backup is the only feature that persists document tree grants.
        val resolver = context.contentResolver
        for (grant in resolver.persistedUriPermissions.toList()) {
            if (grant.uri == current || !DocumentsContract.isTreeUri(grant.uri)) continue
            val read = if (grant.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0
            val write = if (grant.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0
            try {
                resolver.releasePersistableUriPermission(grant.uri, read or write)
            } catch (_: SecurityException) {
                // The provider or the user can revoke the grant concurrently.
            }
        }
    }
    suspend fun reset() = mutex.withLock {
        protect()
        repository.restore(Snapshot())
        context.deviceStore.edit {
            val requested = it[DeviceKeys.notificationRequested]
            it.clear()
            requested?.let { value -> it[DeviceKeys.notificationRequested] = value }
        }
        releaseUnusedFolderGrants(null)
        WorkManager.getInstance(context).cancelUniqueWork("perilog-backup")
        Reminders.schedule(context, Preferences())
    }
    companion object {
        internal const val MAX_BYTES = 50L * 1024 * 1024
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("perilog-backup",ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<BackupWorker>(24,TimeUnit.HOURS).build())
        }
    }
}

class BackupWorker(context: Context,parameters: WorkerParameters): CoroutineWorker(context,parameters) {
    override suspend fun doWork(): Result = try {
        (applicationContext as PerilogApplication).backup.automatic(); Result.success()
    } catch(_: Exception) { Result.retry() }
}
