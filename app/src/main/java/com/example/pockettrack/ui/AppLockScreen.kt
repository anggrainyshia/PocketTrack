package com.example.pockettrack.ui

import kotlinx.coroutines.delay
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.pockettrack.ui.theme.DarkBackground
import com.example.pockettrack.ui.theme.Emerald900
import com.example.pockettrack.viewmodel.AppViewModel

enum class LockMode { VERIFY, SETUP }

private const val PIN_LENGTH = 4

/**
 * Full-screen dark gradient lock/setup screen. In VERIFY mode it gates app entry
 * (wired from MainActivity); in SETUP mode it's pushed from Settings to create a new PIN.
 */
@Composable
fun AppLockScreen(
    vm: AppViewModel,
    mode: LockMode = LockMode.VERIFY,
    onUnlocked: () -> Unit = {},
    onPinSet: (String) -> Unit = {},
    onCancel: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val biometricEnabled = vm.biometricEnabled.observeAsStateSafe(false)

    var stage        by remember { mutableStateOf(if (mode == LockMode.SETUP) SetupStage.ENTER else SetupStage.NONE) }
    var pin           by remember { mutableStateOf("") }
    var firstPin      by remember { mutableStateOf("") }
    var error         by remember { mutableStateOf("") }
    var retrySeconds by remember { mutableLongStateOf(vm.pinRetrySeconds()) }
    LaunchedEffect(mode) {
        while (mode == LockMode.VERIFY) {
            retrySeconds = vm.pinRetrySeconds()
            delay(500)
        }
    }

    fun reset() { pin = "" }

    fun submit() {
        when (mode) {
            LockMode.VERIFY -> {
                if (vm.verifyPin(pin)) {
                    onUnlocked()
                } else {
                    retrySeconds = vm.pinRetrySeconds()
                    error = "Incorrect PIN"
                    reset()
                }
            }
            LockMode.SETUP -> {
                if (stage == SetupStage.ENTER) {
                    firstPin = pin
                    stage = SetupStage.CONFIRM
                    reset()
                } else {
                    if (pin == firstPin) {
                        onPinSet(pin)
                    } else {
                        error = "PINs didn't match, try again"
                        stage = SetupStage.ENTER
                        firstPin = ""
                        reset()
                    }
                }
            }
        }
    }

    fun onDigit(d: String) {
        if ((mode == LockMode.SETUP || vm.pinRetrySeconds() == 0L) && pin.length < PIN_LENGTH) {
            error = ""
            pin += d
            if (pin.length == PIN_LENGTH) submit()
        }
    }

    // Auto-trigger biometric prompt on entry in VERIFY mode, if enabled and available.
    LaunchedEffect(mode, biometricEnabled) {
        if (mode == LockMode.VERIFY && biometricEnabled) {
            tryBiometric(context) { onUnlocked() }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Emerald900, DarkBackground)))
    ) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier.size(72.dp).background(Color.White.copy(alpha = 0.1f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Lock, null, tint = Color.White, modifier = Modifier.size(32.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text(
                when {
                    mode == LockMode.SETUP && stage == SetupStage.ENTER   -> "Set a PIN"
                    mode == LockMode.SETUP && stage == SetupStage.CONFIRM -> "Confirm PIN"
                    else -> "Unlock PocketTrack"
                },
                color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(20.dp))

            // PIN dots
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(PIN_LENGTH) { i ->
                    Box(
                        Modifier
                            .size(14.dp)
                            .background(
                                if (i < pin.length) Color.White else Color.White.copy(alpha = 0.25f),
                                CircleShape
                            )
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            if (retrySeconds > 0 && mode == LockMode.VERIFY) {
                Text("Too many attempts. Try again in ${retrySeconds}s", color = Color(0xFFFF8080), fontSize = 12.sp)
            } else if (error.isNotEmpty()) {
                Text(error, color = Color(0xFFFF8080), fontSize = 12.sp)
            }
            Spacer(Modifier.height(24.dp))

            // Numeric keypad
            val rows = listOf(
                listOf("1","2","3"), listOf("4","5","6"), listOf("7","8","9")
            )
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    row.forEach { d -> KeypadButton(d) { onDigit(d) } }
                }
                Spacer(Modifier.height(14.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Box(Modifier.size(64.dp)) // spacer to align 0 in the middle
                KeypadButton("0") { onDigit("0") }
                Box(
                    Modifier.size(64.dp).clickableNoRipple { if (pin.isNotEmpty()) pin = pin.dropLast(1) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Backspace, "Delete digit", tint = Color.White.copy(alpha = 0.8f))
                }
            }

            if (mode == LockMode.VERIFY && biometricEnabled) {
                Spacer(Modifier.height(24.dp))
                Row(
                    Modifier.clickableNoRipple { tryBiometric(context) { onUnlocked() } },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Fingerprint, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Use fingerprint instead", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                }
            }

            if (onCancel != null) {
                Spacer(Modifier.height(20.dp))
                TextButton(onClick = onCancel) { Text("Cancel", color = Color.White.copy(alpha = 0.7f)) }
            }
        }
    }
}

private enum class SetupStage { NONE, ENTER, CONFIRM }

@Composable
private fun KeypadButton(digit: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(64.dp)
            .background(Color.White.copy(alpha = 0.08f), CircleShape)
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(digit, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)

private fun tryBiometric(context: android.content.Context, onSuccess: () -> Unit) {
    val activity = context.fragmentActivity() ?: return
    val manager = BiometricManager.from(context)
    val canAuth = manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
    if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) return

    val executor = ContextCompat.getMainExecutor(context)
    val prompt = BiometricPrompt(
        activity, executor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }
        }
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Unlock PocketTrack")
        .setSubtitle("Use your fingerprint to continue")
        .setNegativeButtonText("Use PIN instead")
        .build()
    prompt.authenticate(info)
}

private tailrec fun Context.fragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.fragmentActivity()
    else -> null
}

@Composable
private fun androidx.lifecycle.LiveData<Boolean>.observeAsStateSafe(initial: Boolean): Boolean =
    this.observeAsState(initial).value
