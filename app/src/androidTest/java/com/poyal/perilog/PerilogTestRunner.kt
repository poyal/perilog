package com.poyal.perilog

import androidx.test.runner.AndroidJUnitRunner
import com.poyal.perilog.backup.deviceStore
import androidx.datastore.preferences.core.edit
import com.poyal.perilog.update.ReleaseInfo
import com.poyal.perilog.update.ReleaseSource
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry

class PerilogTestRunner : AndroidJUnitRunner() {
    override fun onStart() {
        val folderName = InstrumentationRegistry.getArguments().getString("releaseFixtureFolder")
        if (folderName != null) {
            val result = runCatching {
                require(targetContext.packageName == "com.poyal.perilog.debug" && folderName.startsWith("perilog-compat-backups-"))
                val resolver = targetContext.contentResolver
                val grant = resolver.persistedUriPermissions.single {
                    android.provider.DocumentsContract.isTreeUri(it.uri) && android.provider.DocumentsContract.getTreeDocumentId(it.uri) == "primary:$folderName"
                }
                resolver.releasePersistableUriPermission(grant.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                check(resolver.persistedUriPermissions.none { it.uri == grant.uri })
            }
            finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("folderGrant", if (result.isSuccess) "released" else result.exceptionOrNull()?.message)
            })
            return
        }
        // Observe native Settings/credential windows as well as the app window.
        // Some OS images do not report an active root until window tracking is on.
        uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        (targetContext.applicationContext as PerilogApplication).updateSource = object : ReleaseSource {
            override suspend fun latest(): ReleaseInfo? = null
        }
        if(androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("notificationPrompt")!="true") kotlinx.coroutines.runBlocking {
            targetContext.deviceStore.edit {it[com.poyal.perilog.backup.DeviceKeys.notificationRequested]=true}
        }
        super.onStart()
    }
}
