package com.example.pockettrack.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import com.example.pockettrack.data.SavingsGoal
import com.example.pockettrack.ui.components.IconTile
import com.example.pockettrack.ui.components.safeParseColor
import com.example.pockettrack.ui.theme.ExpenseRed
import com.example.pockettrack.ui.theme.IncomeGreen
import com.example.pockettrack.viewmodel.AppViewModel
import com.example.pockettrack.viewmodel.CurrencyManager

private val goalIcons = listOf(
    "🏖️","🏠","🚗","💍","🎓","💻","📱","✈️","🏥","🎁","🐷","💰"
)
private val goalColors = listOf(
    "#7C3AED","#059669","#0EA5E9","#F59E0B","#EC4899","#3B82F6"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoalsScreen(nav: NavController, vm: AppViewModel) {
    val goals    = vm.allGoals.observeAsState(emptyList()).value
    val currency = vm.currency.observeAsState("IDR").value

    var showAdd     by remember { mutableStateOf(false) }
    var editGoal    by remember { mutableStateOf<SavingsGoal?>(null) }
    var deleteGoal  by remember { mutableStateOf<SavingsGoal?>(null) }
    var addFundsFor by remember { mutableStateOf<SavingsGoal?>(null) }

    deleteGoal?.let { g ->
        ConfirmDialog(
            title = "Delete Goal",
            message = { Text("Delete \"${g.name}\"? Progress will be lost.") },
            confirmLabel = "Delete",
            isDestructive = true,
            onConfirm = { vm.deleteGoal(g) },
            onDismiss = { deleteGoal = null }
        )
    }

    if (showAdd || editGoal != null) {
        GoalDialog(
            existing = editGoal,
            currentCurrency = currency,
            onSave = { g ->
                if (editGoal != null) vm.updateGoal(g) else vm.addGoal(g)
                showAdd = false; editGoal = null
            },
            onDismiss = { showAdd = false; editGoal = null }
        )
    }

    addFundsFor?.let { g ->
        AddFundsDialog(
            goal = g,
            onAdd = { amt -> vm.addToGoal(g, amt); addFundsFor = null },
            onDismiss = { addFundsFor = null }
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text("Savings Goals") },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.Default.ArrowBack, "Back")
                    }
                }
            )
        }
    ) { padding ->
        if (goals.isEmpty()) {
            Column(
                Modifier.padding(padding).fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("🎯", fontSize = 40.sp)
                Spacer(Modifier.height(8.dp))
                Text("No savings goals yet.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                Spacer(Modifier.height(16.dp))
                NewGoalCta { showAdd = true }
            }
        } else {
            LazyColumn(
                Modifier.padding(padding).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { Spacer(Modifier.height(4.dp)) }
                items(goals, key = { it.id }) { g ->
                    GoalCard(
                        goal = g,
                        currency = currency,
                        onAddFunds = { addFundsFor = g },
                        onEdit = { editGoal = g },
                        onDelete = { deleteGoal = g }
                    )
                }
                item { NewGoalCta { showAdd = true } }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun NewGoalCta(onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Add, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("New Savings Goal", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun GoalCard(
    goal: SavingsGoal,
    currency: String,
    onAddFunds: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val color    = safeParseColor(goal.color, IncomeGreen)
    val saved    = CurrencyManager.fromUsd(CurrencyManager.toUsd(goal.savedAmount, goal.currency), currency)
    val target   = CurrencyManager.fromUsd(CurrencyManager.toUsd(goal.targetAmount, goal.currency), currency)
    val progress = if (goal.targetAmount > 0) (goal.savedAmount / goal.targetAmount).coerceIn(0.0, 1.0) else 0.0

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(goal.icon, tint = color, size = 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(goal.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(
                        "${CurrencyManager.format(saved, currency)} of ${CurrencyManager.format(target, currency)}",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
                CircularArcIndicator(progress = progress.toFloat(), color = color, modifier = Modifier.size(56.dp), strokeWidth = 5.dp) {
                    Text("${(progress * 100).toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = color)
                }
            }
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = progress.toFloat(),
                modifier = Modifier.fillMaxWidth().height(5.dp),
                color = color,
                trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onAddFunds) { Text("Add funds") }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Edit, "Edit ${goal.name}", tint = Color.Gray, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Delete, "Delete ${goal.name}", tint = Color.Gray, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun GoalDialog(
    existing: SavingsGoal?,
    currentCurrency: String,
    onSave: (SavingsGoal) -> Unit,
    onDismiss: () -> Unit
) {
    var name     by remember { mutableStateOf(existing?.name ?: "") }
    var icon     by remember { mutableStateOf(existing?.icon ?: goalIcons.first()) }
    var color    by remember { mutableStateOf(existing?.color ?: goalColors.first()) }
    var target   by remember { mutableStateOf(existing?.targetAmount?.toString() ?: "") }
    var currency by remember { mutableStateOf(existing?.currency ?: currentCurrency) }
    var error    by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing != null) "Edit Goal" else "New Savings Goal") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it; error = "" },
                    label = { Text("Goal name") }, modifier = Modifier.fillMaxWidth(), singleLine = true
                )
                Text("Icon", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    goalIcons.forEach { e ->
                        FilterChip(selected = icon == e, onClick = { icon = e }, label = { Text(e, fontSize = 16.sp) })
                    }
                }
                Text("Color", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    goalColors.forEach { c ->
                        val parsed = safeParseColor(c)
                        FilterChip(
                            selected = color == c,
                            onClick = { color = c },
                            label = { if (color == c) Text("✓", color = androidx.compose.ui.graphics.Color.White) },
                            colors = FilterChipDefaults.filterChipColors(containerColor = parsed, selectedContainerColor = parsed)
                        )
                    }
                }
                OutlinedTextField(
                    value = target, onValueChange = { target = it; error = "" },
                    label = { Text("Target amount ($currency)") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(), isError = error.isNotEmpty()
                )
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = target.toDoubleOrNull()
                when {
                    name.isBlank()               -> error = "Please enter a goal name."
                    amt == null || amt <= 0      -> error = "Please enter a valid target amount."
                    else -> onSave(
                        SavingsGoal(
                            id = existing?.id ?: 0,
                            name = name.trim(), icon = icon, color = color,
                            targetAmount = amt, savedAmount = existing?.savedAmount ?: 0.0,
                            currency = currency,
                            syncId = existing?.syncId ?: java.util.UUID.randomUUID().toString(),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            }) { Text("Save") }
        },
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddFundsDialog(goal: SavingsGoal, onAdd: (Double) -> Unit, onDismiss: () -> Unit) {
    var amountStr by remember { mutableStateOf("") }
    var error     by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add funds to \"${goal.name}\"") },
        text = {
            OutlinedTextField(
                value = amountStr, onValueChange = { amountStr = it; error = "" },
                label = { Text("Amount (${goal.currency})") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                isError = error.isNotEmpty(),
                supportingText = { if (error.isNotEmpty()) Text(error) }
            )
        },
        confirmButton = {
            Button(onClick = {
                val amt = amountStr.toDoubleOrNull()
                if (amt == null || amt <= 0) error = "Enter a valid amount." else onAdd(amt)
            }) { Text("Add") }
        },
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
