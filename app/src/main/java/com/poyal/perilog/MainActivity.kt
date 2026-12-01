package com.poyal.perilog

import android.os.Bundle
import android.content.Intent
import android.os.Build
import android.content.res.Configuration
import androidx.core.view.WindowCompat
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.poyal.perilog.ui.*
import kotlinx.coroutines.launch
import com.poyal.perilog.widget.*
import com.poyal.perilog.data.codec
import com.poyal.perilog.data.Preferences
import kotlinx.serialization.encodeToString

class MainActivity: FragmentActivity() {
    private var themeMode by mutableStateOf("SYSTEM")
    private var authenticated by mutableStateOf(false)
    private var sessionReady by mutableStateOf(false)
    private val unlocked get() = sessionReady && (!lockEnabled || authenticated)
    private var lockEnabled by mutableStateOf(false)
    private var privacyLoaded by mutableStateOf(false)
    private var authMessage by mutableStateOf("")
    private var authenticating=false
    private var widgetRequest by mutableStateOf<WidgetOpenRequest?>(null)
    private val app get()=application as PerilogApplication
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetRequest=if(savedInstanceState==null)WidgetNavigation.read(intent)
            else savedInstanceState.getString("widget_request")?.let { runCatching {codec.decodeFromString<WidgetOpenRequest>(it)}.getOrNull() }
        // Android 15 can retain the old content-insets applier when reusing a
        // decor view. Reset it before enableEdgeToEdge obtains that view;
        // afterwards edge-to-edge enforcement makes this setter a no-op.
        if(savedInstanceState!=null && Build.VERSION.SDK_INT==35) {
            WindowCompat.setDecorFitsSystemWindows(window,false)
        }
        enableEdgeToEdge()
        setContent {
            androidx.activity.compose.ReportDrawnWhen { privacyLoaded }
            PerilogTheme(themeMode) { Box(Modifier.fillMaxSize()) {
            if(privacyLoaded) JournalApp(unlocked = unlocked,widgetRequest=widgetRequest,onWidgetHandled={widgetRequest=null})
            if(!unlocked) Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(32.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                    Text(getString(R.string.app_name),style=MaterialTheme.typography.headlineLarge)
                    Text(getString(R.string.app_description),style=MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(32.dp)); Text(authMessage)
                    Action("기록 열기",{authenticate()},enabled=sessionReady)
                }
            }
        } } }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.repository.snapshots.collect {
                    val entering = !sessionReady
                    applyPrivacy(it.preferences)
                    themeMode=it.preferences.darkMode
                    val dark=themeMode=="DARK" || (themeMode=="SYSTEM" && resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES)
                    WindowCompat.getInsetsController(window,window.decorView).apply { isAppearanceLightStatusBars=!dark;isAppearanceLightNavigationBars=!dark }
                    if (entering && lockEnabled && !authenticated) authenticate()
                }
            }
        }
    }
    private fun applyPrivacy(preferences: Preferences) {
        // Set the window policy before exposing content, including the first frame after restart.
        if(preferences.screenProtection) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        // Enabling the lock in this already open session applies on the next entry.
        if (sessionReady && !lockEnabled && preferences.lock) authenticated=true
        if (!preferences.lock) authenticated=false
        lockEnabled=preferences.lock
        privacyLoaded=true
        sessionReady=true
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        WidgetNavigation.read(intent)?.let {widgetRequest=it}
    }
    override fun onSaveInstanceState(outState: Bundle) {
        widgetRequest?.let {outState.putString("widget_request",codec.encodeToString(it))}
        super.onSaveInstanceState(outState)
    }
    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { runCatching{app.backup.automatic()} }
    }
    override fun onStop() {
        sessionReady=false
        authenticated=false
        super.onStop()
    }
    private fun authenticate() {
        if(!sessionReady || !lockEnabled) return
        if(authenticating) return
        val authenticators=BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if(BiometricManager.from(this).canAuthenticate(authenticators)!=BiometricManager.BIOMETRIC_SUCCESS) {
            authMessage="휴대폰 설정에서 화면 잠금을 설정한 뒤 다시 열어 주세요."; return
        }
        authenticating=true
        val prompt=BiometricPrompt(this,ContextCompat.getMainExecutor(this),object: BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                authenticating=false
                authenticated=lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                authMessage=""
            }
            override fun onAuthenticationError(errorCode: Int,errString: CharSequence) { authenticating=false; authMessage=errString.toString() }
        })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(getString(R.string.unlock_title)).setAllowedAuthenticators(authenticators).build())
    }
}
