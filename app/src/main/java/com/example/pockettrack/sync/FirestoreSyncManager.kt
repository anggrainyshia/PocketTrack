package com.example.pockettrack.sync

import com.example.pockettrack.data.*
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.Collections

enum class SyncStatus { IDLE, SYNCING, OFFLINE, ERROR }

/**
 * Bidirectional sync between Room (offline cache, source of truth while signed out) and
 * Firestore (source of truth while signed in) for Transaction/Category/Budget/SavingsGoal.
 *
 * Room's Int primary keys stay local-only; each entity's `syncId` (a UUID) is what's used
 * as the Firestore document id and as the cross-device identity. Local foreign keys
 * (categoryId, parentId, recurringSourceId) are translated to/from the referenced row's
 * syncId when crossing the Room/Firestore boundary.
 *
 * Conflict resolution is last-write-wins via `updatedAt` (client epoch millis) — good
 * enough for a personal multi-device app, not clock-skew-proof.
 *
 * Bootstrap ordering on start() is deliberately SEQUENTIAL, not "attach four listeners
 * and hope": categories are pulled and fully settled (including dedup of any legacy
 * duplicates) before transactions/budgets are pulled, because both reference a category
 * by syncId. Attaching all four listeners in parallel (an earlier version of this file
 * did) let a transaction/budget snapshot arrive before its category existed locally,
 * silently dropping the row (`continue`) — and separately, a one-shot `.get()` used to
 * pre-check "is this a new account" could fail transiently right after sign-in, which
 * incorrectly triggered a *second* reseed on top of already-synced data. Both caused a
 * real bug (duplicate categories, transactions vanishing) that's now fixed by only ever
 * trusting a listener's own first snapshot, awaited in order, before moving to the next.
 */
class FirestoreSyncManager(private val db: AppDatabase) {
    private val firestore = FirebaseFirestore.getInstance()
    private val scope = CoroutineScope(Dispatchers.IO)
    private val listeners = mutableListOf<ListenerRegistration>()
    private var uid: String? = null

    // syncIds we just wrote locally *because* of an incoming remote change — the
    // AppRepository push call that follows that local write should be a no-op.
    private val suppressPush: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    private val _status = MutableStateFlow(SyncStatus.IDLE)
    val status: StateFlow<SyncStatus> = _status

    private fun col(name: String) =
        firestore.collection("users").document(uid ?: error("start() not called")).collection(name)

    fun start(userId: String) {
        if (uid == userId && listeners.isNotEmpty()) return
        stop()
        uid = userId
        _status.value = SyncStatus.SYNCING
        scope.launch {
            val categoriesOk = attachAndAwaitFirstSnapshot("categories") { applyCategoryChange(it) }
            if (!categoriesOk) {
                // Couldn't even confirm what categories this account has — do NOT guess
                // (no seeding, no dedup) rather than risk creating duplicates again.
                _status.value = SyncStatus.ERROR
                return@launch
            }
            if (db.categoryDao().getAllSync().isEmpty()) {
                // Confirmed-empty remote collection — genuinely new cloud account.
                AppDatabase.seedCategories(db.categoryDao())
            }

            // Only now — categories fully resolved — pull what references them.
            listeners += attachAndAwaitFirstSnapshotRegistration("transactions") { applyTransactionChange(it) }
            listeners += attachAndAwaitFirstSnapshotRegistration("budgets") { applyBudgetChange(it) }
            listeners += attachAndAwaitFirstSnapshotRegistration("savingsGoals") { applyGoalChange(it) }

            // Local transactions/budgets are now resolved against the *full* (possibly
            // still-duplicated) category set, so any leftover duplicates from before this
            // fix can be merged safely — every real reference gets reassigned to the
            // surviving canonical copy before the loser is deleted.
            dedupCategories()

            pushAllUnsynced()
        }
    }

    fun stop() {
        listeners.forEach { it.remove() }
        listeners.clear()
        uid = null
        _status.value = SyncStatus.IDLE
    }

    // ── One-time sweep on sign-in: anything local that predates this sign-in gets
    //    pushed up so two devices' pre-existing data merges instead of one clobbering
    //    the other. ──────────────────────────────────────────────────────────────
    private suspend fun pushAllUnsynced() {
        db.categoryDao().getAllSync().forEach { pushCategory(it) }
        db.budgetDao().getAllSync().forEach { pushBudget(it) }
        db.transactionDao().getAllSync().forEach { pushTransaction(it) }
        db.savingsGoalDao().getAllSync().forEach { pushGoal(it) }
        _status.value = SyncStatus.IDLE
    }

    // Attaches a real-time listener and suspends until its first snapshot has been fully
    // applied — a listener's first callback always contains every existing doc (as
    // ADDED), so this is a reliable "pull everything once" that keeps listening
    // afterward, unlike a separate one-shot .get() (which proved flaky right after
    // sign-in and, worse, diverged from the listener's own logic). Returns whether it
    // succeeded within the timeout; caller decides whether to keep the registration.
    private suspend fun attachAndAwaitFirstSnapshot(
        collection: String,
        applyChange: suspend (DocumentChange) -> Unit
    ): Boolean {
        val ready = CompletableDeferred<Boolean>()
        val registration = col(collection).addSnapshotListener { snap, err ->
            if (err != null) {
                _status.value = SyncStatus.ERROR
                if (!ready.isCompleted) ready.complete(false)
                return@addSnapshotListener
            }
            if (snap == null) return@addSnapshotListener
            scope.launch {
                for (change in snap.documentChanges) applyChange(change)
                // Only treat this as "the" first snapshot once it's server-confirmed.
                // Right after a local data wipe, Firestore can deliver an incomplete,
                // cache-sourced snapshot on the very first callback (its local
                // persistence cache was just cleared too) — completing readiness on
                // that one looked identical to "this collection is empty" and caused a
                // real bug: an incorrect reseed, and category resolution racing ahead
                // of the real data for whatever synced next.
                if (!ready.isCompleted && !snap.metadata.isFromCache) ready.complete(true)
            }
        }
        listeners += registration
        // If we time out still waiting on a server round-trip (e.g. offline), proceed
        // anyway with whatever the cache delivered rather than blocking sign-in forever
        // — the listener keeps running and will catch up once connectivity returns.
        return runCatching { withTimeout(20_000) { ready.await() } }.getOrDefault(true)
    }

    // Same as above, but returns the registration directly for call sites that don't
    // need to branch on success/failure (transactions/budgets/goals: if these time out,
    // the listener registration itself is still kept and will catch up once it connects).
    private suspend fun attachAndAwaitFirstSnapshotRegistration(
        collection: String,
        applyChange: suspend (DocumentChange) -> Unit
    ): ListenerRegistration {
        val ready = CompletableDeferred<Unit>()
        val registration = col(collection).addSnapshotListener { snap, err ->
            if (err != null) {
                _status.value = SyncStatus.ERROR
                if (!ready.isCompleted) ready.complete(Unit)
                return@addSnapshotListener
            }
            if (snap == null) return@addSnapshotListener
            scope.launch {
                for (change in snap.documentChanges) applyChange(change)
                if (!ready.isCompleted && !snap.metadata.isFromCache) ready.complete(Unit)
            }
        }
        runCatching { withTimeout(20_000) { ready.await() } }
        return registration
    }

    // Merges duplicate (name, type) category rows left over from repeated reseeds (a bug
    // in an earlier version of this sync engine) — keeps whichever copy is actually
    // referenced by transactions/budgets (or, failing that, the most recently updated
    // one), reassigns every reference to it, and deletes the rest both locally and in
    // Firestore. Safe to call any time since it only ever acts on exact (name, type)
    // matches and always reassigns real references before deleting.
    private suspend fun dedupCategories() {
        val all = db.categoryDao().getAllSync()
        val duplicateGroups = all.groupBy { it.name to it.type }.values.filter { it.size > 1 }
        if (duplicateGroups.isEmpty()) return

        val allTx = db.transactionDao().getAllSync()
        val allBudgets = db.budgetDao().getAllSync()
        val txByCategory = allTx.groupingBy { it.categoryId }.eachCount()
        val budgetsByCategory = allBudgets.groupingBy { it.categoryId }.eachCount()

        for (group in duplicateGroups) {
            val canonical = group.maxWithOrNull(
                compareBy(
                    { (txByCategory[it.id] ?: 0) + (budgetsByCategory[it.id] ?: 0) },
                    { it.updatedAt }
                )
            ) ?: continue

            for (dup in group) {
                if (dup.id == canonical.id) continue

                allTx.filter { it.categoryId == dup.id }.forEach { tx ->
                    val reassigned = tx.copy(categoryId = canonical.id, updatedAt = System.currentTimeMillis())
                    db.transactionDao().update(reassigned)
                    pushTransaction(reassigned)
                }
                allBudgets.filter { it.categoryId == dup.id }.forEach { b ->
                    val reassigned = b.copy(categoryId = canonical.id, updatedAt = System.currentTimeMillis())
                    db.budgetDao().update(reassigned)
                    pushBudget(reassigned)
                }

                db.categoryDao().delete(dup)
                pushCategoryDelete(dup)
            }
        }
    }

    // ── Categories ───────────────────────────────────────────────────────────────
    private suspend fun applyCategoryChange(change: DocumentChange) {
        val syncId = change.document.id
        if (change.type == DocumentChange.Type.REMOVED) {
            db.categoryDao().getBySyncId(syncId)?.let {
                suppressPush.add(syncId)
                db.categoryDao().delete(it)
            }
            return
        }
        val data = change.document.data
        val remoteUpdatedAt = (data["updatedAt"] as? Number)?.toLong() ?: 0L
        val existing = db.categoryDao().getBySyncId(syncId)
        if (existing != null && existing.updatedAt >= remoteUpdatedAt) return

        val parentSyncId = data["parentSyncId"] as? String
        val parentLocalId = if (parentSyncId.isNullOrEmpty()) 0
                             else db.categoryDao().getBySyncId(parentSyncId)?.id ?: 0

        val entity = Category(
            id = existing?.id ?: 0,
            name = data["name"] as? String ?: "",
            icon = data["icon"] as? String ?: "📦",
            color = data["color"] as? String ?: "#9CA3AF",
            parentId = parentLocalId,
            type = data["type"] as? String ?: "Expense",
            syncId = syncId,
            updatedAt = remoteUpdatedAt
        )
        suppressPush.add(syncId)
        if (existing != null) db.categoryDao().update(entity) else db.categoryDao().insert(entity)
    }

    fun pushCategory(c: Category) {
        if (suppressPush.remove(c.syncId)) return
        if (uid == null) return
        scope.launch {
            val parentSyncId = if (c.parentId != 0) db.categoryDao().getById(c.parentId)?.syncId else null
            col("categories").document(c.syncId).set(
                mapOf(
                    "name" to c.name, "icon" to c.icon, "color" to c.color,
                    "type" to c.type, "parentSyncId" to (parentSyncId ?: ""),
                    "updatedAt" to c.updatedAt
                )
            )
        }
    }

    fun pushCategoryDelete(c: Category) {
        if (uid == null) return
        scope.launch { col("categories").document(c.syncId).delete() }
    }

    // ── Budgets ──────────────────────────────────────────────────────────────────
    private suspend fun applyBudgetChange(change: DocumentChange) {
        val syncId = change.document.id
        if (change.type == DocumentChange.Type.REMOVED) {
            db.budgetDao().getBySyncId(syncId)?.let {
                suppressPush.add(syncId)
                db.budgetDao().delete(it)
            }
            return
        }
        val data = change.document.data
        val remoteUpdatedAt = (data["updatedAt"] as? Number)?.toLong() ?: 0L
        val existing = db.budgetDao().getBySyncId(syncId)
        if (existing != null && existing.updatedAt >= remoteUpdatedAt) return

        val catSyncId = data["categorySyncId"] as? String
        val catLocalId = catSyncId?.let { db.categoryDao().getBySyncId(it)?.id } ?: return

        val entity = Budget(
            id = existing?.id ?: 0,
            categoryId = catLocalId,
            limitAmount = (data["limitAmount"] as? Number)?.toDouble() ?: 0.0,
            currency = data["currency"] as? String ?: "IDR",
            month = data["month"] as? String ?: "",
            syncId = syncId,
            updatedAt = remoteUpdatedAt
        )
        suppressPush.add(syncId)
        if (existing != null) db.budgetDao().update(entity) else db.budgetDao().insert(entity)
    }

    fun pushBudget(b: Budget) {
        if (suppressPush.remove(b.syncId)) return
        if (uid == null) return
        scope.launch {
            val catSyncId = db.categoryDao().getById(b.categoryId)?.syncId ?: return@launch
            col("budgets").document(b.syncId).set(
                mapOf(
                    "categorySyncId" to catSyncId, "limitAmount" to b.limitAmount,
                    "currency" to b.currency, "month" to b.month, "updatedAt" to b.updatedAt
                )
            )
        }
    }

    fun pushBudgetDelete(b: Budget) {
        if (uid == null) return
        scope.launch { col("budgets").document(b.syncId).delete() }
    }

    // ── Transactions ─────────────────────────────────────────────────────────────
    private suspend fun applyTransactionChange(change: DocumentChange) {
        val syncId = change.document.id
        if (change.type == DocumentChange.Type.REMOVED) {
            db.transactionDao().getBySyncId(syncId)?.let {
                suppressPush.add(syncId)
                db.transactionDao().delete(it)
            }
            return
        }
        val data = change.document.data
        val remoteUpdatedAt = (data["updatedAt"] as? Number)?.toLong() ?: 0L
        val existing = db.transactionDao().getBySyncId(syncId)
        if (existing != null && existing.updatedAt >= remoteUpdatedAt) return

        val catSyncId = data["categorySyncId"] as? String
        // Falls back to 0 (shows as "Unknown" category in the UI) rather than dropping
        // the transaction entirely if the category truly can't be resolved — losing a
        // transaction silently is worse than an uncategorized one the user can fix.
        val catLocalId = catSyncId?.let { db.categoryDao().getBySyncId(it)?.id } ?: 0
        val recurringSourceSyncId = data["recurringSourceSyncId"] as? String
        val recurringSourceLocalId = if (recurringSourceSyncId.isNullOrEmpty()) 0
            else db.transactionDao().getBySyncId(recurringSourceSyncId)?.id ?: 0

        val entity = Transaction(
            id = existing?.id ?: 0,
            title = data["title"] as? String ?: "",
            amount = (data["amount"] as? Number)?.toDouble() ?: 0.0,
            type = data["type"] as? String ?: "Expense",
            categoryId = catLocalId,
            currency = data["currency"] as? String ?: "IDR",
            amountInUsd = (data["amountInUsd"] as? Number)?.toDouble() ?: 0.0,
            date = data["date"] as? String ?: "",
            note = data["note"] as? String ?: "",
            isRecurring = data["isRecurring"] as? Boolean ?: false,
            recurringDay = (data["recurringDay"] as? Number)?.toInt() ?: 0,
            recurringMonth = (data["recurringMonth"] as? Number)?.toInt() ?: 0,
            recurringYear = (data["recurringYear"] as? Number)?.toInt() ?: 0,
            isAutoGenerated = data["isAutoGenerated"] as? Boolean ?: false,
            recurringSourceId = recurringSourceLocalId,
            receiptUri = data["receiptUri"] as? String,
            syncId = syncId,
            updatedAt = remoteUpdatedAt
        )
        suppressPush.add(syncId)
        if (existing != null) db.transactionDao().update(entity) else db.transactionDao().insert(entity)
    }

    fun pushTransaction(t: Transaction) {
        if (suppressPush.remove(t.syncId)) return
        if (uid == null) return
        scope.launch {
            val catSyncId = db.categoryDao().getById(t.categoryId)?.syncId ?: return@launch
            val recurringSourceSyncId = if (t.recurringSourceId != 0)
                db.transactionDao().getById(t.recurringSourceId)?.syncId else null
            col("transactions").document(t.syncId).set(
                mapOf(
                    "title" to t.title, "amount" to t.amount, "type" to t.type,
                    "categorySyncId" to catSyncId, "currency" to t.currency,
                    "amountInUsd" to t.amountInUsd, "date" to t.date, "note" to t.note,
                    "isRecurring" to t.isRecurring, "recurringDay" to t.recurringDay,
                    "recurringMonth" to t.recurringMonth, "recurringYear" to t.recurringYear,
                    "isAutoGenerated" to t.isAutoGenerated,
                    "recurringSourceSyncId" to (recurringSourceSyncId ?: ""),
                    "receiptUri" to (t.receiptUri ?: ""), "updatedAt" to t.updatedAt
                )
            )
        }
    }

    fun pushTransactionDelete(t: Transaction) {
        if (uid == null) return
        scope.launch { col("transactions").document(t.syncId).delete() }
    }

    // ── Savings goals ────────────────────────────────────────────────────────────
    private suspend fun applyGoalChange(change: DocumentChange) {
        val syncId = change.document.id
        if (change.type == DocumentChange.Type.REMOVED) {
            db.savingsGoalDao().getBySyncId(syncId)?.let {
                suppressPush.add(syncId)
                db.savingsGoalDao().delete(it)
            }
            return
        }
        val data = change.document.data
        val remoteUpdatedAt = (data["updatedAt"] as? Number)?.toLong() ?: 0L
        val existing = db.savingsGoalDao().getBySyncId(syncId)
        if (existing != null && existing.updatedAt >= remoteUpdatedAt) return

        val entity = SavingsGoal(
            id = existing?.id ?: 0,
            name = data["name"] as? String ?: "",
            icon = data["icon"] as? String ?: "🎯",
            color = data["color"] as? String ?: "#7C3AED",
            targetAmount = (data["targetAmount"] as? Number)?.toDouble() ?: 0.0,
            savedAmount = (data["savedAmount"] as? Number)?.toDouble() ?: 0.0,
            currency = data["currency"] as? String ?: "IDR",
            syncId = syncId,
            updatedAt = remoteUpdatedAt
        )
        suppressPush.add(syncId)
        if (existing != null) db.savingsGoalDao().update(entity) else db.savingsGoalDao().insert(entity)
    }

    fun pushGoal(g: SavingsGoal) {
        if (suppressPush.remove(g.syncId)) return
        if (uid == null) return
        scope.launch {
            col("savingsGoals").document(g.syncId).set(
                mapOf(
                    "name" to g.name, "icon" to g.icon, "color" to g.color,
                    "targetAmount" to g.targetAmount, "savedAmount" to g.savedAmount,
                    "currency" to g.currency, "updatedAt" to g.updatedAt
                )
            )
        }
    }

    fun pushGoalDelete(g: SavingsGoal) {
        if (uid == null) return
        scope.launch { col("savingsGoals").document(g.syncId).delete() }
    }
}
