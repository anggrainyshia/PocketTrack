package com.example.pockettrack.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp

@Composable
fun ConfirmDialog(
    title: String,
    message: @Composable ColumnScope.() -> Unit,
    confirmLabel: String = "Confirm",
    dismissLabel: String = "Cancel",
    isDestructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    // Guards every confirm dialog in the app (save/delete transaction, budget, category,
    // goal, etc.) against a double-tap firing onConfirm() twice before the dialog
    // actually dismisses — Compose doesn't remove a Button from composition instantly on
    // click, so two taps in quick succession could otherwise create two rows for one save.
    var confirmed by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { message() } },
        confirmButton = {
            Button(
                onClick = {
                    if (confirmed) return@Button
                    confirmed = true
                    onConfirm()
                    onDismiss()
                },
                enabled = !confirmed,
                colors = if (isDestructive)
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                else ButtonDefaults.buttonColors()
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss, enabled = !confirmed) { Text(dismissLabel) }
        }
    )
}