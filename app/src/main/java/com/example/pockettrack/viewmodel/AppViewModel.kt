package com.example.pockettrack.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.*
import com.example.pockettrack.auth.AuthRepository
import com.example.pockettrack.data.*
import com.example.pockettrack.repository.AppRepository
import com.example.pockettrack.repository.LockRepository
import com.example.pockettrack.repository.PreferencesRepository
import com.example.pockettrack.sync.SyncStatus
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.net.URL
import java.time.LocalDate
import javax.net.ssl.HttpsURLConnection

data class ExchangeRateInfo(
    val base: String,
    val rates: Map<String, Double>,
    val updatedOn: String,
    val sourceLabel: String
)

data class ExchangeRateUiState(
    val isLoading: Boolean = false,
    val info: ExchangeRateInfo? = null,
    val errorMessage: String? = null
)

object CurrencyManager {
    val currencies = listOf("USD", "SGD", "IDR")
    val symbols    = mapOf("USD" to "$", "SGD" to "S$", "IDR" to "Rp")

    @Volatile
    private var usdPerCurrency = mapOf("USD" to 1.0, "SGD" to 0.74, "IDR" to 0.000062)

    fun usdPerCurrency(currency: String): Double = usdPerCurrency[currency] ?: 1.0

    fun updateUsdPerCurrency(updated: Map<String, Double>) {
        usdPerCurrency = usdPerCurrency + updated.filterKeys { it in currencies }
    }

    fun toUsd(amount: Double, from: String): Double   = amount * usdPerCurrency(from)
    fun fromUsd(amount: Double, to: String): Double   = amount / usdPerCurrency(to)

    fun format(amount: Double, currency: String): String {
        val sym = symbols[currency] ?: currency
        return if (currency == "IDR")
            "$sym${"%,.0f".format(amount)}"
        else
            "$sym${"%.2f".format(amount)}"
    }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo  = AppRepository(app)
    private val prefs = PreferencesRepository(app)
    private val lockRepo = LockRepository(app)
    private val authRepo = AuthRepository(app)

    // ── Theme mode: persisted via DataStore ───────────────────────────────
    private val _themeMode = MutableLiveData("System")
    val themeMode: LiveData<String> = _themeMode

    fun setThemeMode(mode: String) {
        _themeMode.value = mode
        viewModelScope.launch { prefs.setThemeMode(mode) }
    }

    // ── Currency: persisted via DataStore ─────────────────────────────────
    private val _currency = MutableLiveData("IDR")
    val currency: LiveData<String> = _currency

    fun setCurrency(c: String) {
        _currency.value = c
        viewModelScope.launch { prefs.setCurrency(c) }
    }

    // ── Exchange rates ────────────────────────────────────────────────────
    private val _exchangeRates = MutableLiveData(
        ExchangeRateUiState(
            info = ExchangeRateInfo(
                base = "USD",
                rates = mapOf(
                    "SGD" to 1 / CurrencyManager.usdPerCurrency("SGD"),
                    "IDR" to 1 / CurrencyManager.usdPerCurrency("IDR")
                ),
                updatedOn = "Using built-in fallback rates",
                sourceLabel = "Local fallback"
            )
        )
    )
    val exchangeRates: LiveData<ExchangeRateUiState> = _exchangeRates

    // ── Transactions ──────────────────────────────────────────────────────
    val allTransactions = repo.allTransactions
    fun txByMonth(m: String)    = repo.getByMonth(m)
    fun search(q: String)       = repo.search(q)
    fun txByCategory(id: Int)   = repo.getByCategory(id)
    fun txByType(t: String)     = repo.getByType(t)

    fun addTransaction(t: Transaction)    = viewModelScope.launch { repo.insertTx(t) }
    fun updateTransaction(t: Transaction) = viewModelScope.launch { repo.updateTx(t) }
    fun deleteTransaction(t: Transaction) = viewModelScope.launch { repo.deleteTx(t) }

    // ── Categories ────────────────────────────────────────────────────────
    val allCategories = repo.allCategories
    val topCategories = repo.topCategories
    fun subCategories(pid: Int)        = repo.subCategories(pid)
    fun addCategory(c: Category)       = viewModelScope.launch { repo.insertCat(c) }
    fun updateCategory(c: Category)    = viewModelScope.launch { repo.updateCat(c) }
    fun deleteCategory(c: Category)    = viewModelScope.launch { repo.deleteCat(c) }

    // ── Budgets ───────────────────────────────────────────────────────────
    val allBudgets = repo.allBudgets
    fun budgetsByMonth(m: String) = repo.budgetsByMonth(m)
    fun addBudget(b: Budget)      = viewModelScope.launch { repo.insertBudget(b) }
    fun updateBudget(b: Budget)   = viewModelScope.launch { repo.updateBudget(b) }
    fun deleteBudget(b: Budget)   = viewModelScope.launch { repo.deleteBudget(b) }

    fun copyBudgetsFromMonth(fromMonth: String, toMonth: String) {
        viewModelScope.launch {
            repo.getBudgetsByMonthSync(fromMonth).forEach { b ->
                repo.insertBudget(
                    b.copy(
                        id = 0, month = toMonth,
                        syncId = java.util.UUID.randomUUID().toString(),
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    // ── Savings goals ─────────────────────────────────────────────────────
    val allGoals = repo.allGoals
    fun addGoal(g: SavingsGoal)    = viewModelScope.launch { repo.insertGoal(g) }
    fun updateGoal(g: SavingsGoal) = viewModelScope.launch { repo.updateGoal(g) }
    fun deleteGoal(g: SavingsGoal) = viewModelScope.launch { repo.deleteGoal(g) }
    fun addToGoal(g: SavingsGoal, amount: Double) =
        viewModelScope.launch {
            repo.updateGoal(g.copy(savedAmount = g.savedAmount + amount, updatedAt = System.currentTimeMillis()))
        }

    // ── Home scope: Year → Month(nullable) selector ─────────────────────────
    private val _selectedYear = MutableLiveData(LocalDate.now().year)
    val selectedYear: LiveData<Int> = _selectedYear

    private val _selectedMonth = MutableLiveData<Int?>(null) // null = Overview
    val selectedMonth: LiveData<Int?> = _selectedMonth

    fun setYear(year: Int) {
        _selectedYear.value = year
        _selectedMonth.value = null // changing year always resets scope to Overview
    }

    fun setMonth(month: Int?) {
        _selectedMonth.value = month
    }

    private fun monthKey(year: Int, month: Int) = "$year-${month.toString().padStart(2, '0')}"

    /** Income for the active scope: all-time when month is null, that month otherwise. */
    fun scopedIncome(allTx: List<Transaction>, year: Int, month: Int?, currency: String): Double =
        if (month == null) totalInCurrency(allTx, "Income", currency)
        else totalInCurrency(allTx.filter { it.date.startsWith(monthKey(year, month)) }, "Income", currency)

    fun scopedExpense(allTx: List<Transaction>, year: Int, month: Int?, currency: String): Double =
        if (month == null) totalInCurrency(allTx, "Expense", currency)
        else totalInCurrency(allTx.filter { it.date.startsWith(monthKey(year, month)) }, "Expense", currency)

    /** Balance-at-scope-end: all-time balance for Overview, cumulative balance through the
     *  end of the selected month otherwise (not just that month's net). */
    fun scopedBalance(allTx: List<Transaction>, year: Int, month: Int?, currency: String): Double =
        if (month == null) balanceInCurrency(allTx, currency)
        else balanceInCurrency(allTx.filter { it.date <= "${monthKey(year, month)}-31" }, currency)

    /** Saving = Income − Expense for the active scope; always derived, never stored. */
    fun scopedSaving(allTx: List<Transaction>, year: Int, month: Int?, currency: String): Double =
        scopedIncome(allTx, year, month, currency) - scopedExpense(allTx, year, month, currency)

    // ── App Lock ──────────────────────────────────────────────────────────
    private val _lockEnabled = MutableLiveData(lockRepo.isLockEnabled())
    val lockEnabled: LiveData<Boolean> = _lockEnabled

    private val _biometricEnabled = MutableLiveData(lockRepo.isBiometricEnabled())
    val biometricEnabled: LiveData<Boolean> = _biometricEnabled

    // In-memory only: resets to locked on process death, so the lock re-triggers on cold start.
    private val _unlocked = MutableLiveData(!lockRepo.isLockEnabled())
    val unlocked: LiveData<Boolean> = _unlocked

    val hasPin: Boolean get() = lockRepo.isPinSet()

    fun setPin(pin: String) {
        lockRepo.setPin(pin)
        lockRepo.setLockEnabled(true)
        _lockEnabled.value = true
    }

    fun disableLock() {
        lockRepo.clearPin()
        lockRepo.setLockEnabled(false)
        _lockEnabled.value = false
        _unlocked.value = true
    }

    fun setBiometricEnabled(enabled: Boolean) {
        lockRepo.setBiometricEnabled(enabled)
        _biometricEnabled.value = enabled
    }

    fun verifyPin(pin: String): Boolean = lockRepo.verifyPin(pin)

    fun unlock() { _unlocked.value = true }

    // ── Cloud Sync (Firebase Auth + Firestore) ──────────────────────────────
    private val _authUser = MutableLiveData<FirebaseUser?>(authRepo.currentUserOrNull())
    val authUser: LiveData<FirebaseUser?> = _authUser

    private val _syncStatus = MutableLiveData(SyncStatus.IDLE)
    val syncStatus: LiveData<SyncStatus> = _syncStatus

    private val _authError = MutableLiveData<String?>(null)
    val authError: LiveData<String?> = _authError

    /** [activityContext] must be an Activity context — required by Credential Manager's UI. */
    fun signInWithGoogle(activityContext: Context) {
        viewModelScope.launch {
            authRepo.signInWithGoogle(activityContext)
                .onSuccess { _authError.value = null }
                .onFailure { _authError.value = it.message ?: "Sign-in failed" }
        }
    }

    /**
     * Stops syncing and wipes local data *before* Firebase actually signs out, so there's
     * no window where a stale sync could push this account's data anywhere, and no local
     * data left behind for a different account to inherit if someone else signs in next
     * on this device (see the Cloud Sync security review — local Room was previously
     * shared across accounts with no isolation).
     */
    fun signOut() {
        viewModelScope.launch {
            repo.syncManager.stop()
            repo.clearAllLocalData()
            prefs.setLastSyncedUid(null)
            authRepo.signOut()
        }
    }

    init {
        viewModelScope.launch {
            authRepo.currentUser.collect { user ->
                _authUser.postValue(user)
                if (user != null) {
                    val lastUid = prefs.lastSyncedUidFlow.first()
                    if (lastUid != null && lastUid != user.uid) {
                        // A different account just signed in on this device — clear the
                        // previous account's local data first so it can't get swept up
                        // and pushed into the new account's Firestore. Don't reseed
                        // defaults here — syncManager.start() below pulls whatever this
                        // account already has, and only seeds if it's genuinely new.
                        repo.clearAllLocalData(reseedDefaults = false)
                    }
                    prefs.setLastSyncedUid(user.uid)
                    repo.syncManager.start(user.uid)
                    viewModelScope.launch { repo.syncManager.status.collect { _syncStatus.postValue(it) } }
                } else {
                    repo.syncManager.stop()
                    _syncStatus.postValue(SyncStatus.IDLE)
                }
            }
        }
    }

    // ── Export & backup ──────────────────────────────────────────────────
    fun exportTransactionsToCsv(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val txs  = repo.getAllSync()
            val cats = repo.allCategories.value ?: emptyList()
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.bufferedWriter().use { w ->
                        w.write("Date,Title,Type,Category,Amount,Currency,Note\n")
                        txs.forEach { t ->
                            val catName = cats.find { it.id == t.categoryId }?.name ?: ""
                            val note = t.note.replace(",", ";").replace("\n", " ")
                            w.write("${t.date},${t.title.replace(",", ";")},${t.type},$catName,${t.amount},${t.currency},$note\n")
                        }
                    }
                }
            }
        }
    }

    init {
        // Restore persisted preferences into LiveData
        viewModelScope.launch { prefs.currencyFlow.collect   { _currency.postValue(it)   } }
        viewModelScope.launch { prefs.themeModeFlow.collect  { _themeMode.postValue(it)  } }
        refreshExchangeRates()
        processRecurringExpenses()
    }

    // ── Exchange rate fetch ───────────────────────────────────────────────
    fun refreshExchangeRates() {
        val currentInfo = _exchangeRates.value?.info
        _exchangeRates.value = ExchangeRateUiState(isLoading = true, info = currentInfo)

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val connection = (URL("https://api.frankfurter.dev/v2/rates?base=USD&quotes=SGD,IDR")
                    .openConnection() as HttpsURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout    = 10_000
                    requestMethod  = "GET"
                }
                val response = connection.inputStream.bufferedReader().use { it.readText() }

                // /v2/rates returns a JSON ARRAY of {date, base, quote, rate} objects —
                // one entry per requested quote currency — not a single object with a
                // "rates" map (that's the older v1-style shape this was originally,
                // incorrectly, written against).
                val ratesArray = JSONArray(response)
                val latestRates = mutableMapOf<String, Double>()
                var updatedOn = ""
                for (i in 0 until ratesArray.length()) {
                    val entry = ratesArray.getJSONObject(i)
                    latestRates[entry.getString("quote")] = entry.getDouble("rate")
                    updatedOn = entry.optString("date", updatedOn)
                }

                CurrencyManager.updateUsdPerCurrency(
                    latestRates.mapValues { (_, rate) -> 1.0 / rate } + ("USD" to 1.0)
                )

                _exchangeRates.postValue(
                    ExchangeRateUiState(
                        info = ExchangeRateInfo(
                            base         = "USD",
                            rates        = latestRates,
                            updatedOn    = updatedOn,
                            sourceLabel  = "Frankfurter API"
                        )
                    )
                )
            } catch (e: Exception) {
                _exchangeRates.postValue(
                    ExchangeRateUiState(info = currentInfo, errorMessage = "Couldn't refresh rates right now.")
                )
            }
        }
    }

    // ── Recurring expense engine ──────────────────────────────────────────
    fun processRecurringExpenses() {
        viewModelScope.launch(Dispatchers.IO) {
            val today     = LocalDate.now()
            val templates = repo.getRecurringExpenses()
            val allTx     = repo.getAllSync()
            val currentYM = "${today.year}-${today.monthValue.toString().padStart(2, '0')}"

            templates.forEach { template ->
                if (template.recurringDay != today.dayOfMonth) return@forEach

                val startYM = "${template.recurringYear}-${template.recurringMonth.toString().padStart(2, '0')}"
                if (currentYM < startYM) return@forEach

                val alreadyDone = allTx.any {
                    it.isAutoGenerated && it.recurringSourceId == template.id && it.date.startsWith(currentYM)
                }
                if (alreadyDone) return@forEach

                repo.insertTx(
                    template.copy(
                        id = 0, date = today.toString(),
                        isRecurring = false, isAutoGenerated = true,
                        recurringSourceId = template.id,
                        note = if (template.note.isBlank()) "Auto-deducted recurring expense"
                               else "${template.note} (auto)",
                        // A new row needs its own sync identity — .copy() would otherwise
                        // clone the recurring template's syncId, colliding in Firestore.
                        syncId = java.util.UUID.randomUUID().toString(),
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    // ── Derived stats ─────────────────────────────────────────────────────
    val currentMonth: String get() = LocalDate.now().toString().substring(0, 7)

    fun totalInCurrency(list: List<Transaction>, type: String, toCurrency: String): Double =
        list.filter { it.type == type }.sumOf { CurrencyManager.fromUsd(it.amountInUsd, toCurrency) }

    fun balanceInCurrency(list: List<Transaction>, toCurrency: String): Double {
        val inc = totalInCurrency(list, "Income", toCurrency)
        val exp = totalInCurrency(list, "Expense", toCurrency)
        return inc - exp
    }

    fun spendingByCategory(list: List<Transaction>, toCurrency: String): Map<Int, Double> =
        list.filter { it.type == "Expense" }
            .groupBy { it.categoryId }
            .mapValues { (_, txs) -> txs.sumOf { CurrencyManager.fromUsd(it.amountInUsd, toCurrency) } }

    fun monthlyTotals(list: List<Transaction>, toCurrency: String): List<Pair<String, Pair<Double, Double>>> {
        val months = (5 downTo 0).map {
            LocalDate.now().minusMonths(it.toLong()).toString().substring(0, 7)
        }
        return months.map { m ->
            val txs = list.filter { it.date.startsWith(m) }
            val inc = txs.filter { it.type == "Income"  }.sumOf { CurrencyManager.fromUsd(it.amountInUsd, toCurrency) }
            val exp = txs.filter { it.type == "Expense" }.sumOf { CurrencyManager.fromUsd(it.amountInUsd, toCurrency) }
            m.substring(5) to Pair(inc, exp)
        }
    }
}
