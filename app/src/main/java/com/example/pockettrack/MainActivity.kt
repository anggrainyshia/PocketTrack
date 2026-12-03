package com.example.pockettrack

import android.app.Activity
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import android.view.WindowManager
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.platform.LocalView
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import com.example.pockettrack.ui.AppLockScreen
import com.example.pockettrack.ui.AppNavigation
import com.example.pockettrack.ui.LockMode
import com.example.pockettrack.ui.theme.PocketTrackTheme
import com.example.pockettrack.viewmodel.AppViewModel

// FragmentActivity (not plain ComponentActivity) is required to host BiometricPrompt
// for App Lock — it still supports Compose's setContent via the same extension.
class MainActivity : FragmentActivity() {
    private val vm: AppViewModel by viewModels()

    private val processObserver = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) { vm.lock() }
        override fun onStart(owner: LifecycleOwner) { vm.processRecurringExpenses() }
    }

    override fun onDestroy() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(processObserver)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        ProcessLifecycleOwner.get().lifecycle.addObserver(processObserver)
        setContent {
            val themeMode  = vm.themeMode.observeAsState("System").value
            val systemDark = isSystemInDarkTheme()
            val isDark = when (themeMode) {
                "Dark"  -> true
                "Light" -> false
                else    -> systemDark   // "System"
            }

            val view = LocalView.current
            if (!view.isInEditMode) {
                SideEffect {
                    val window = (view.context as Activity).window
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars     = !isDark
                        isAppearanceLightNavigationBars = !isDark
                    }
                }
            }

            PocketTrackTheme(darkTheme = isDark) {
                val lockEnabled = vm.lockEnabled.observeAsState(false).value
                val unlocked    = vm.unlocked.observeAsState(true).value

                SideEffect {
                    if (lockEnabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                Box {
                    AppNavigation(vm)
                    if (lockEnabled && !unlocked) {
                        Dialog(
                            onDismissRequest = {},
                            properties = DialogProperties(
                                dismissOnBackPress = false, dismissOnClickOutside = false,
                                usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
                                securePolicy = SecureFlagPolicy.SecureOn
                            )
                        ) {
                            AppLockScreen(vm = vm, mode = LockMode.VERIFY, onUnlocked = { vm.unlock() })
                        }
                    }
                }
            }
        }
    }
}
