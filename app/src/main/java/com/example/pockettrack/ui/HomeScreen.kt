package com.example.pockettrack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.example.pockettrack.data.Category
import com.example.pockettrack.data.Transaction
import com.example.pockettrack.ui.components.IconTile
import com.example.pockettrack.ui.theme.ExpenseRed
import com.example.pockettrack.ui.theme.IncomeGreen
import com.example.pockettrack.ui.theme.SageDark
import com.example.pockettrack.ui.theme.SagePrimary
import com.example.pockettrack.viewmodel.AppViewModel
import com.example.pockettrack.viewmodel.CurrencyManager
import java.time.LocalDate

private val MonthNames = listOf(
    "Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec"
)
private val FullMonthNames = listOf(
    "January","February","March","April","May","June",
    "July","August","September","October","November","December"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(nav: NavController, vm: AppViewModel) {
    val currency     = vm.currency.observeAsState("IDR").value
    val allTx        = vm.allTransactions.observeAsState(emptyList()).value
    val categories   = vm.allCategories.observeAsState(emptyList()).value
    val budgets      = vm.allBudgets.observeAsState(emptyList()).value

    val today        = LocalDate.now()
    val currentYear  = today.year
    val currentMonth = today.monthValue

    val selectedYear  = vm.selectedYear.observeAsState(currentYear).value
    val selectedMonth = vm.selectedMonth.observeAsState(null).value // null = Overview

    // The month used to scope Budget Overview / the over-budget banner: the selected
    // month, or the real current month when we're on Overview.
    val effectiveMonthKey = if (selectedMonth != null) "$selectedYear-${selectedMonth.toString().padStart(2, '0')}"
                            else vm.currentMonth

    val balance = vm.scopedBalance(allTx, selectedYear, selectedMonth, currency)
    val income  = vm.scopedIncome(allTx, selectedYear, selectedMonth, currency)
    val expense = vm.scopedExpense(allTx, selectedYear, selectedMonth, currency)
    val saving  = income - expense

    val effectiveMonthTx = allTx.filter { it.date.startsWith(effectiveMonthKey) }
    val spending          = vm.spendingByCategory(effectiveMonthTx, currency)

    val displayedTx = if (selectedMonth != null)
        allTx.filter { it.date.startsWith(effectiveMonthKey) }
    else
        allTx.take(5)

    val monthBudgets  = budgets.filter { it.month == effectiveMonthKey }
    val overBudgetCats = monthBudgets.filter { b ->
        val limit = CurrencyManager.fromUsd(CurrencyManager.toUsd(b.limitAmount, b.currency), currency)
        (spending[b.categoryId] ?: 0.0) > limit
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text("Pocket Track") },
                actions = {
                    IconButton(onClick = { nav.navigate("notifications") }) {
                        Icon(Icons.Default.Notifications, "Notifications")
                    }
                    Text(
                        currency,
                        modifier = Modifier.padding(end = 16.dp),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { nav.navigate("add") }) {
                Icon(Icons.Default.Add, "Add")
            }
        }
    ) { padding ->
        LazyColumn(Modifier
            .padding(padding)
            .padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {

            // ── Year switcher ──
            item {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    IconButton(onClick = { vm.setYear(selectedYear - 1) }) {
                        Icon(Icons.Default.ChevronLeft, "Previous year")
                    }
                    Text(
                        selectedYear.toString(),
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    IconButton(
                        onClick = { if (selectedYear < currentYear) vm.setYear(selectedYear + 1) },
                        enabled = selectedYear < currentYear
                    ) {
                        Icon(
                            Icons.Default.ChevronRight,
                            "Next year",
                            tint = if (selectedYear < currentYear) MaterialTheme.colorScheme.onSurface
                                   else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                        )
                    }
                }
            }

            // ── Overview / month chip row ──
            item {
                val lastMonth = if (selectedYear == currentYear) currentMonth else 12
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = selectedMonth == null,
                            onClick  = { vm.setMonth(null) },
                            label    = { Text("Overview") }
                        )
                    }
                    items((1..lastMonth).toList()) { m ->
                        FilterChip(
                            selected = selectedMonth == m,
                            onClick  = { vm.setMonth(m) },
                            label    = { Text(MonthNames[m - 1]) }
                        )
                    }
                }
            }

            // Balance card
            item {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(listOf(SagePrimary, SageDark)),
                            RoundedCornerShape(20.dp)
                        )
                        .padding(20.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "Total Balance",
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            CurrencyManager.format(balance, currency),
                            color = Color.White,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        if (selectedMonth != null) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "← Back to overview",
                                color = Color.White.copy(alpha = 0.95f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { vm.setMonth(null) }
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HeroMetric("Income", CurrencyManager.format(income, currency), Color(0xFF80FFAA), Modifier.weight(1f))
                            Divider(Modifier.height(40.dp).width(1.dp), color = Color.White.copy(alpha = 0.3f))
                            HeroMetric("Expense", CurrencyManager.format(expense, currency), Color(0xFFFF8080), Modifier.weight(1f))
                            Divider(Modifier.height(40.dp).width(1.dp), color = Color.White.copy(alpha = 0.3f))
                            val savingColor = if (saving >= 0) Color(0xFF80FFAA) else Color(0xFFFF8080)
                            val savingSign  = if (saving >= 0) "+" else "−"
                            HeroMetric(
                                "Saving",
                                "$savingSign${CurrencyManager.format(kotlin.math.abs(saving), currency)}",
                                savingColor,
                                Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Quick actions
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickAction("Add Income", Icons.Default.ArrowUpward, Modifier.weight(1f)) { nav.navigate("add/Income") }
                    QuickAction("Add Expense", Icons.Default.ArrowDownward, Modifier.weight(1f)) { nav.navigate("add/Expense") }
                    QuickAction("Scan Receipt", Icons.Default.PhotoCamera, Modifier.weight(1f)) { nav.navigate("add") }
                    QuickAction("Goals", Icons.Default.Savings, Modifier.weight(1f)) { nav.navigate("goals") }
                }
            }

            // Over-budget banner
            if (overBudgetCats.isNotEmpty()) {
                item {
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f))
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.WarningAmber, null, tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                if (overBudgetCats.size == 1) "You're over budget in 1 category this month."
                                else "You're over budget in ${overBudgetCats.size} categories this month.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Budget progress bars
            if (monthBudgets.isNotEmpty()) {
                item { Text("Budget Overview", fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
                items(monthBudgets.take(3)) { budget ->
                    val cat = categories.find { it.id == budget.categoryId }
                    val spent = spending[budget.categoryId] ?: 0.0
                    val limit = CurrencyManager.fromUsd(
                        CurrencyManager.toUsd(budget.limitAmount, budget.currency), currency
                    )
                    val progress = if (limit > 0) (spent / limit).coerceIn(0.0, 1.0) else 0.0
                    val overBudget = spent > limit
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconTile(cat?.icon ?: "📦", size = 34.dp, tintAlpha = 0.15f)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(cat?.name ?: "Unknown", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                    Text(
                                        "${CurrencyManager.format(spent, currency)} / ${CurrencyManager.format(limit, currency)}",
                                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                    )
                                }
                                Text(
                                    "${(progress * 100).toInt()}%",
                                    color = if (overBudget) ExpenseRed else SagePrimary,
                                    fontWeight = FontWeight.Bold, fontSize = 13.sp
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = progress.toFloat(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                color = if (overBudget) ExpenseRed else MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                            )
                        }
                    }
                }
            }

            // Recent / scoped transactions
            item {
                Text(
                    if (selectedMonth != null) "Transactions · ${MonthNames[selectedMonth - 1]} $selectedYear"
                    else "Recent Transactions",
                    fontWeight = FontWeight.SemiBold, fontSize = 16.sp
                )
            }
            if (displayedTx.isEmpty()) {
                item { Text("No transactions yet. Tap + to add one!", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)) }
            } else {
                items(displayedTx) { tx ->
                    TxCard(tx, categories, currency, onClick = { nav.navigate("edit/${tx.id}") })
                }
            }
            // Extra clearance so the FAB never covers the last item
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
}

@Composable
private fun HeroMetric(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
        Text(
            value,
            color = valueColor,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun QuickAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(
        modifier = modifier,
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Text(label, fontSize = 10.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TxCard(tx: Transaction, categories: List<Category>, currency: String, onClick: () -> Unit = {}) {
    val cat = categories.find { it.id == tx.categoryId }
    val isIncome = tx.type == "Income"
    val displayAmt = CurrencyManager.fromUsd(tx.amountInUsd, currency)

    // Income: emerald tinted card; Expense: red tinted card
    val cardBg = if (isIncome)
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    else
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)

    val accentColor = if (isIncome)
        MaterialTheme.colorScheme.primary
    else
        MaterialTheme.colorScheme.error

    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = cardBg)
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left colored accent stripe
            Box(
                Modifier
                    .width(3.dp)
                    .height(44.dp)
                    .background(accentColor, RoundedCornerShape(2.dp))
            )
            Spacer(Modifier.width(10.dp))
            IconTile(cat?.icon ?: "📦", tint = accentColor, size = 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(tx.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(
                    "${cat?.name ?: "?"} • ${tx.date}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
                if (tx.note.isNotBlank()) {
                    Text(
                        tx.note,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    )
                }
                if (tx.isAutoGenerated) {
                    Text(
                        "🔁 Auto-recurring",
                        fontSize = 10.sp,
                        color = accentColor.copy(alpha = 0.75f),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    "${if (isIncome) "+" else "-"}${CurrencyManager.format(displayAmt, currency)}",
                    color = accentColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    textAlign = TextAlign.End
                )
                Text(
                    tx.currency,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                )
            }
        }
    }
}
