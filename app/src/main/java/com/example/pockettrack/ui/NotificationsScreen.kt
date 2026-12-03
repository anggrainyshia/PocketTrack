package com.example.pockettrack.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.example.pockettrack.ui.components.safeParseColor
import com.example.pockettrack.ui.theme.ExpenseRed
import com.example.pockettrack.ui.theme.IncomeGreen
import com.example.pockettrack.viewmodel.AppViewModel
import com.example.pockettrack.viewmodel.CurrencyManager

private enum class AlertSeverity { OVER, THRESHOLD, GOAL }

private data class Alert(
    val severity: AlertSeverity,
    val emoji: String,
    val title: String,
    val subtitle: String
)

/**
 * Notifications are computed live from the current budget/goal data every time this
 * screen is opened — no background job or persisted alert log (see the design handoff:
 * "live-computed" was chosen over a WorkManager job for this pass).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(nav: NavController, vm: AppViewModel) {
    val currency   = vm.currency.observeAsState("IDR").value
    val allTx      = vm.allTransactions.observeAsState(emptyList()).value
    val categories = vm.allCategories.observeAsState(emptyList()).value
    val budgets    = vm.allBudgets.observeAsState(emptyList()).value
    val goals      = vm.allGoals.observeAsState(emptyList()).value

    val month    = vm.currentMonth
    val monthTx  = allTx.filter { it.date.startsWith(month) }
    val spending = vm.spendingByCategory(monthTx, currency)

    val alerts = remember(budgets, spending, goals, categories, month) {
        val list = mutableListOf<Alert>()

        budgets.filter { it.month == month }.forEach { b ->
            val cat   = categories.find { it.id == b.categoryId }
            val limit = CurrencyManager.fromUsd(CurrencyManager.toUsd(b.limitAmount, b.currency), currency)
            val spent = spending[b.categoryId] ?: 0.0
            val progress = if (limit > 0) spent / limit else 0.0
            when {
                spent > limit -> list.add(
                    Alert(
                        AlertSeverity.OVER, "🔴",
                        "Over budget · ${cat?.name ?: "Category"}",
                        "Spent ${CurrencyManager.format(spent, currency)} of ${CurrencyManager.format(limit, currency)}"
                    )
                )
                progress in 0.8..1.0 -> list.add(
                    Alert(
                        AlertSeverity.THRESHOLD, "🟠",
                        "Nearing budget · ${cat?.name ?: "Category"}",
                        "${(progress * 100).toInt()}% used — ${CurrencyManager.format(limit - spent, currency)} left"
                    )
                )
            }
        }

        goals.forEach { g ->
            val progress = if (g.targetAmount > 0) g.savedAmount / g.targetAmount else 0.0
            if (progress >= 1.0) {
                list.add(Alert(AlertSeverity.GOAL, "🟢", "Goal reached · ${g.name}", "You've hit your savings target 🎉"))
            }
        }

        list
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text("Notifications") },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.Default.ArrowBack, "Back")
                    }
                }
            )
        }
    ) { padding ->
        if (alerts.isEmpty()) {
            Column(
                Modifier.padding(padding).fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Default.NotificationsNone, null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f), modifier = Modifier.size(40.dp))
                Spacer(Modifier.height(8.dp))
                Text("You're all caught up.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            }
        } else {
            LazyColumn(
                Modifier.padding(padding).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item { Spacer(Modifier.height(4.dp)) }
                items(alerts) { a -> AlertCard(a) }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun AlertCard(alert: Alert) {
    val tint = when (alert.severity) {
        AlertSeverity.OVER      -> ExpenseRed
        AlertSeverity.THRESHOLD -> Color(0xFFF59E0B)
        AlertSeverity.GOAL      -> IncomeGreen
    }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = tint.copy(alpha = 0.1f))
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(alert.emoji, fontSize = 22.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(alert.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = tint)
                Text(alert.subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
            }
        }
    }
}
