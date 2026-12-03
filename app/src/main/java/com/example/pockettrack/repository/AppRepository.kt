package com.example.pockettrack.repository

import android.content.Context
import androidx.lifecycle.LiveData
import com.example.pockettrack.data.*
import com.example.pockettrack.sync.FirestoreSyncManager

class AppRepository(context: Context) {
    private val db = AppDatabase.getDatabase(context)
    private val txDao   = db.transactionDao()
    private val catDao  = db.categoryDao()
    private val budDao  = db.budgetDao()
    private val goalDao = db.savingsGoalDao()

    // Owned here (not passed in) so every write path in this repository can push to
    // Firestore through the same instance AppViewModel starts/stops on auth changes.
    val syncManager = FirestoreSyncManager(db)

    // Transactions
    val allTransactions: LiveData<List<Transaction>> = txDao.getAll()
    fun getByMonth(month: String)          = txDao.getByMonth(month)
    fun search(q: String)                  = txDao.search(q)
    fun getByCategory(id: Int)             = txDao.getByCategory(id)
    fun getByType(type: String)            = txDao.getByType(type)
    suspend fun getAllSync()               = txDao.getAllSync()
    suspend fun getRecurringExpenses()    = txDao.getRecurringExpenses()
    suspend fun insertTx(t: Transaction)  { txDao.insert(t); syncManager.pushTransaction(t) }
    suspend fun updateTx(t: Transaction)  { txDao.update(t); syncManager.pushTransaction(t) }
    suspend fun deleteTx(t: Transaction)  { txDao.delete(t); syncManager.pushTransactionDelete(t) }

    // Categories
    val allCategories: LiveData<List<Category>>   = catDao.getAll()
    val topCategories: LiveData<List<Category>>   = catDao.getTopLevel()
    fun subCategories(pid: Int)                   = catDao.getSubCategories(pid)
    suspend fun insertCat(c: Category)  { catDao.insert(c); syncManager.pushCategory(c) }
    suspend fun updateCat(c: Category)  { catDao.update(c); syncManager.pushCategory(c) }
    suspend fun deleteCat(c: Category)  { catDao.delete(c); syncManager.pushCategoryDelete(c) }

    // Budgets
    val allBudgets: LiveData<List<Budget>>        = budDao.getAll()
    fun budgetsByMonth(m: String)                 = budDao.getByMonth(m)
    suspend fun getBudgetsByMonthSync(m: String)  = budDao.getByMonthSync(m)
    suspend fun insertBudget(b: Budget)  { budDao.insert(b); syncManager.pushBudget(b) }
    suspend fun updateBudget(b: Budget)  { budDao.update(b); syncManager.pushBudget(b) }
    suspend fun deleteBudget(b: Budget)  { budDao.delete(b); syncManager.pushBudgetDelete(b) }

    // Savings goals
    val allGoals: LiveData<List<SavingsGoal>>     = goalDao.getAll()
    suspend fun insertGoal(g: SavingsGoal)  { goalDao.insert(g); syncManager.pushGoal(g) }
    suspend fun updateGoal(g: SavingsGoal)  { goalDao.update(g); syncManager.pushGoal(g) }
    suspend fun deleteGoal(g: SavingsGoal)  { goalDao.delete(g); syncManager.pushGoalDelete(g) }

    /**
     * Wipes every local table, WITHOUT pushing any of those deletes to Firestore
     * (deliberately bypasses the insert/update/delete wrappers above, which push). Used
     * on sign-out and on detecting an account switch on the same device — see
     * AppViewModel — so one account's local data can never bleed into another account's
     * Firestore on the next sync sweep.
     *
     * [reseedDefaults] restores the default category set immediately after clearing —
     * only safe when nothing will sync afterward (sign-out, pure local mode). During an
     * account switch this must be false: FirestoreSyncManager.start() will pull whatever
     * that account already has, and only seeds defaults itself if the account is
     * genuinely new — reseeding here too would create duplicate categories under new
     * syncIds every time (this was a real bug: 3 copies of every default category piled
     * up in Firestore across repeated sign-ins before this fix).
     */
    suspend fun clearAllLocalData(reseedDefaults: Boolean = true) {
        txDao.clearAll()
        budDao.clearAll()
        goalDao.clearAll()
        catDao.clearAll()
        if (reseedDefaults) AppDatabase.seedCategories(catDao)
    }
}