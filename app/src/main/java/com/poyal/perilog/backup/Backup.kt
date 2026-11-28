package com.poyal.perilog.backup

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.documentfile.provider.DocumentFile
import androidx.work.*
import com.poyal.perilog.PerilogApplication
import com.poyal.perilog.data.*
import com.poyal.perilog.domain.validate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

val Context.deviceStore by preferencesDataStore("device")
object DeviceKeys {
    val notificationRequested=booleanPreferencesKey("notificationRequested")
    val folder=stringPreferencesKey("folder")
    val lastBackup=longPreferencesKey("lastBackup")
    val status=stringPreferencesKey("backupStatus")
}

private val automaticName = Regex("""perilog-auto-(\d+)\.json""")
internal fun automaticBackupTime(name: String?): Long? =
    name?.let { automaticName.matchEntire(it)?.groupValues?.get(1)?.toLongOrNull() }

@OptIn(ExperimentalSerializationApi::class)
class BackupManager(private val context: Context, private val repository: Repository) {
    private val mutex=Mutex()
    private fun decode(input: InputStream): Snapshot {
        val bounded = object : FilterInputStream(input) {
            var bytes = 0L
            fun account(n: Int) {
                if (n > 0) bytes += n
                require(bytes <= MAX_BYTES) { "50MB 이하의 백업을 선택해 주세요." }
            }
            override fun read(): Int = super.read().also { if (it >= 0) account(1) }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { account(it) }
        }
        return codec.decodeFromStream<Snapshot>(bounded).also(::validate)
    }
    suspend fun read(uri: Uri): Snapshot = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use(::decode) ?: error("파일을 열 수 없습니다.")
    }
    suspend fun export(uri: Uri) = withContext(Dispatchers.IO) { write(uri,repository.snapshot()) }
    private suspend fun write(uri: Uri,s: Snapshot) {
        val target = if (uri.scheme=="file") File(requireNotNull(uri.path)) else null
        val staged = File.createTempFile("export-", ".tmp", target?.absoluteFile?.parentFile ?: context.cacheDir)
        try {
            staged.outputStream().buffered().use { codec.encodeToStream(s, it) }
            require(staged.inputStream().use(::decode)==s) { "내보낼 백업을 확인하지 못했습니다." }
            if (target != null) {
                Files.move(staged.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
                return
            }
            writeDocument(uri, staged, s)
        } finally { staged.delete() }
    }
    private suspend fun writeDocument(uri: Uri, staged: File, expected: Snapshot) {
        val resolver = context.contentResolver
        val folder = File(context.filesDir,"protection").apply { mkdirs() }
        val previous = File.createTempFile("before-export-", ".tmp", folder)
        fun copyToDocument(file: File) {
            resolver.openOutputStream(uri,"wt")?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: error("파일을 쓸 수 없습니다.")
        }
        try {
            resolver.openInputStream(uri)?.use { input -> previous.outputStream().use { input.copyTo(it) } }
                ?: error("기존 파일을 확인할 수 없습니다.")
            val saved = if (previous.length() > 0) File(folder, previous.nameWithoutExtension + ".json").also {
                Files.move(previous.toPath(), it.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } else null
            try {
                copyToDocument(staged)
                require(read(uri)==expected) { "저장한 백업을 확인하지 못했습니다." }
            } catch (failure: Exception) {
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
        val temp = File.createTempFile("before-restore-${System.currentTimeMillis()}-", ".tmp", folder)
        val file = File(folder, temp.nameWithoutExtension + ".json")
        try {
            temp.outputStream().buffered().use { codec.encodeToStream(s,it) }
            require(temp.inputStream().use(::decode)==s)
            Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE)
        } finally { temp.delete() }
        file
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
    suspend fun automatic(force: Boolean=false) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val device=context.deviceStore.data.first()
            val uri=device[DeviceKeys.folder] ?: return@withContext
            val s=repository.snapshot()
            if(!force && System.currentTimeMillis()-(device[DeviceKeys.lastBackup] ?: 0L) < TimeUnit.DAYS.toMillis(s.preferences.backupDays.toLong())) return@withContext
            try {
                val folder=DocumentFile.fromTreeUri(context,Uri.parse(uri)) ?: error("백업 폴더를 다시 선택해 주세요.")
                require(folder.canWrite()) { "백업 폴더에 접근할 수 없습니다. 다시 선택해 주세요." }
                val name="perilog-auto-${System.currentTimeMillis()}.json"
                val output=folder.createFile("application/json",name) ?: error("백업 파일 생성 실패")
                try { write(output.uri,s) } catch(e: Exception) { output.delete(); throw e }
                folder.listFiles().filter { it.isFile }.mapNotNull { f -> automaticBackupTime(f.name)?.let { it to f } }
                    .sortedByDescending { it.first }.drop(s.preferences.keepBackups).forEach { (_, file) ->
                        check(file.delete()) { "이전 자동 백업을 정리하지 못했어요." }
                    }
                context.deviceStore.edit { it[DeviceKeys.lastBackup]=System.currentTimeMillis(); it[DeviceKeys.status]="자동 백업 완료" }
            } catch(e: Exception) {
                context.deviceStore.edit{it[DeviceKeys.status]="백업 실패: ${e.message ?: "폴더와 저장 공간을 확인해 주세요."}"}
                throw e
            }
        }
    }
    suspend fun chooseFolder(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        context.deviceStore.edit{it[DeviceKeys.folder]=uri.toString(); it[DeviceKeys.lastBackup]=0}
        schedule(context)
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
