package com.example.pockettrack.sync

import com.example.pockettrack.data.*
import androidx.room.withTransaction
import com.example.pockettrack.repository.ReceiptRepository
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await

enum class SyncStatus { IDLE, SYNCING, OFFLINE, ERROR }

/** Room stores local data; each immutable account session owns its listeners and writes. */
class FirestoreSyncManager(private val db: AppDatabase, private val receipts: ReceiptRepository) {
    private val firestore by lazy { FirebaseFirestore.getInstance() }
    @Volatile private var session: SyncSession? = null
    private val listeners = mutableListOf<ListenerRegistration>()
    private val _status = MutableStateFlow(SyncStatus.IDLE)
    val status: StateFlow<SyncStatus> = _status
    private var lastError: Exception? = null
    val isReady: Boolean get() = session?.ready?.let { it.isCompleted && !it.isCancelled } == true

    private fun col(owner: SyncSession, name: String) =
        firestore.collection("users").document(owner.userId).collection(name)

    suspend fun start(userId: String) {
        if (session?.userId == userId && session?.job?.isActive == true) return
        stopAndJoin()
        val owner = SyncSession(userId)
        session = owner
        lastError = null
        _status.value = SyncStatus.SYNCING
        owner.scope.launch {
            try {
                // Durable deletions go first so a restart cannot resurrect a deleted row.
                db.pendingDeleteDao().getPending().forEach { deleteRemote(owner, it) }
                attach(owner, "categories", ::applyCategoryChange)
                if (db.categoryDao().getAllSync().isEmpty()) AppDatabase.seedCategories(db.categoryDao())
                attach(owner, "transactions", ::applyTransactionChange)
                attach(owner, "budgets", ::applyBudgetChange)
                attach(owner, "savingsGoals", ::applyGoalChange)
                dedupCategories()
                db.categoryDao().getAllSync().forEach(::pushCategory)
                db.budgetDao().getAllSync().forEach(::pushBudget)
                db.transactionDao().getAllSync().forEach(::pushTransaction)
                db.savingsGoalDao().getAllSync().forEach(::pushGoal)
                owner.drain()
                owner.ready.complete(Unit)
                if (lastError == null) _status.value = SyncStatus.IDLE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(owner, e)
                owner.ready.completeExceptionally(e)
            }
        }
    }

    fun stop() {
        synchronized(listeners) {
            session?.stop()
            session = null
            listeners.forEach { it.remove() }
            listeners.clear()
        }
        _status.value = SyncStatus.IDLE
    }

    suspend fun stopAndJoin() {
        val previous = session
        stop()
        previous?.join()
    }

    /** Do not erase Room on sign-out until every submitted write is acknowledged. */
    suspend fun awaitSynced() = withTimeout(30_000) {
        val owner = session ?: return@withTimeout
        owner.ready.await()
        owner.drain()
        lastError?.let { throw it }
        firestore.waitForPendingWrites().await()
    }

    private fun fail(owner: SyncSession, error: Exception) {
        if (session !== owner || !owner.job.isActive) return
        lastError = error
        _status.value = SyncStatus.ERROR
    }

    private fun enqueue(write: suspend (SyncSession) -> Unit) {
        val owner = session ?: return
        owner.enqueue {
            try {
                _status.value = SyncStatus.SYNCING
                write(owner)
                if (lastError == null) _status.value = SyncStatus.IDLE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(owner, e)
            }
        }
    }

    fun pushDelete(deletion: PendingDelete) = enqueue { owner -> deleteRemote(owner, deletion) }

    private suspend fun deleteRemote(owner: SyncSession, deletion: PendingDelete) {
        write(owner, deletion.collection, deletion.syncId, deletion.updatedAt,
            mapOf("isDeleted" to true, "updatedAt" to deletion.updatedAt))
        db.pendingDeleteDao().acknowledge(deletion.collection, deletion.syncId, deletion.updatedAt)
    }

    private suspend fun write(owner: SyncSession, name: String, id: String, updatedAt: Long, data: Map<String, Any>) {
        val ref = col(owner, name).document(id)
        firestore.runTransaction { transaction ->
            val remote = transaction.get(ref)
            if (!remote.exists() || (remote.getLong("updatedAt") ?: 0) < updatedAt) {
                transaction.set(ref, data)
            }
        }.await()
    }

    /** Metadata events allow an unchanged cache snapshot to become server-confirmed.
     * Waiting for the server (even offline) prevents false seeding and partial bootstraps.
     * Each collection's callbacks are applied in arrival order, including later changes.
     */
    private suspend fun attach(owner: SyncSession, name: String, apply: suspend (DocumentChange) -> Unit) {
        val ready = CompletableDeferred<Unit>()
        val snapshots = Channel<QuerySnapshot>(Channel.UNLIMITED)
        val registration = col(owner, name).addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (!owner.job.isActive) return@addSnapshotListener
            if (error != null) {
                fail(owner, error)
                ready.completeExceptionally(error)
            } else if (snapshot != null) {
                snapshots.trySend(snapshot)
                if (snapshot.metadata.isFromCache) _status.value = SyncStatus.OFFLINE
            }
        }
        synchronized(listeners) {
            if (session === owner && owner.job.isActive) listeners += registration
            else registration.remove()
        }
        owner.scope.launch {
            try {
                for (snapshot in snapshots) {
                    val changes = snapshot.documentChanges.sortedBy { change ->
                        when (name) {
                            "categories" -> if (change.document.getString("parentSyncId").isNullOrEmpty()) 0 else 1
                            "transactions" -> if (change.document.getBoolean("isRecurring") == true) 0 else 1
                            else -> 0
                        }
                    }
                    db.withTransaction { for (change in changes) apply(change) }
                    if (!snapshot.metadata.isFromCache) ready.complete(Unit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(owner, e)
                ready.completeExceptionally(e)
            } finally {
                snapshots.cancel()
            }
        }
        ready.await()
    }

    // Preserve the existing repair of categories duplicated by older app versions.
    // A stable cloud identity makes every device choose the same surviving category.
    private suspend fun dedupCategories() {
        db.withTransaction {
            val groups = db.categoryDao().getAllSync().groupBy { Triple(it.name, it.type, it.parentId) }
            for (group in groups.values.filter { it.size > 1 }) {
                val canonical = group.minBy { it.syncId }
                for (duplicate in group.filter { it.id != canonical.id }) {
                    db.transactionDao().getAllSync().filter { it.categoryId == duplicate.id }.forEach {
                        val reassigned = it.copy(categoryId = canonical.id, updatedAt = maxOf(System.currentTimeMillis(), it.updatedAt + 1))
                        db.transactionDao().update(reassigned)
                        pushTransaction(reassigned)
                    }
                    db.budgetDao().getAllSync().filter { it.categoryId == duplicate.id }.forEach {
                        val reassigned = it.copy(categoryId = canonical.id, updatedAt = maxOf(System.currentTimeMillis(), it.updatedAt + 1))
                        db.budgetDao().update(reassigned)
                        pushBudget(reassigned)
                    }
                    db.categoryDao().getAllSync().filter { it.parentId == duplicate.id }.forEach {
                        val reassigned = it.copy(parentId = canonical.id, updatedAt = maxOf(System.currentTimeMillis(), it.updatedAt + 1))
                        db.categoryDao().update(reassigned)
                        pushCategory(reassigned)
                    }
                    db.categoryDao().delete(duplicate)
                    val deletion = PendingDelete("categories", duplicate.syncId, maxOf(System.currentTimeMillis(), duplicate.updatedAt + 1))
                    db.pendingDeleteDao().insert(deletion)
                    pushDelete(deletion)
                }
            }
        }
    }

    // ── Categories ───────────────────────────────────────────────────────────────
    private suspend fun applyCategoryChange(change: DocumentChange) {
        val syncId = change.document.id
        val localDeletion = db.pendingDeleteDao().get("categories", syncId)
        if (change.type != DocumentChange.Type.REMOVED && change.document.getBoolean("isDeleted") != true &&
            localDeletion != null && localDeletion.updatedAt >= (change.document.getLong("updatedAt") ?: 0)) return
        if (change.type == DocumentChange.Type.REMOVED || change.document.getBoolean("isDeleted") == true) {
            val deletedAt = change.document.getLong("updatedAt") ?: 0L
            val pending = db.pendingDeleteDao().get("categories", syncId)
            if (pending == null || pending.updatedAt <= deletedAt) {
                db.pendingDeleteDao().insert(PendingDelete("categories", syncId, deletedAt, acknowledged = true))
            }
            db.categoryDao().getBySyncId(syncId)?.let {
                if (change.type == DocumentChange.Type.REMOVED ||
                    (change.document.getLong("updatedAt") ?: 0) >= it.updatedAt) db.categoryDao().delete(it)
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
        if (existing != null) db.categoryDao().update(entity) else db.categoryDao().insert(entity)
    }

    fun pushCategory(c: Category) {
        enqueue { session ->
            val parentSyncId = if (c.parentId != 0) db.categoryDao().getById(c.parentId)?.syncId else null
            write(session, "categories", c.syncId, c.updatedAt,
                mapOf(
                    "name" to c.name, "icon" to c.icon, "color" to c.color,
                    "type" to c.type, "parentSyncId" to (parentSyncId ?: ""),
                    "updatedAt" to c.updatedAt
                )
            )
        }
    }


    // ── Budgets ──────────────────────────────────────────────────────────────────
    private suspend fun applyBudgetChange(change: DocumentChange) {
        val syncId = change.document.id
        val localDeletion = db.pendingDeleteDao().get("budgets", syncId)
        if (change.type != DocumentChange.Type.REMOVED && change.document.getBoolean("isDeleted") != true &&
            localDeletion != null && localDeletion.updatedAt >= (change.document.getLong("updatedAt") ?: 0)) return
        if (change.type == DocumentChange.Type.REMOVED || change.document.getBoolean("isDeleted") == true) {
            val deletedAt = change.document.getLong("updatedAt") ?: 0L
            val pending = db.pendingDeleteDao().get("budgets", syncId)
            if (pending == null || pending.updatedAt <= deletedAt) {
                db.pendingDeleteDao().insert(PendingDelete("budgets", syncId, deletedAt, acknowledged = true))
            }
            db.budgetDao().getBySyncId(syncId)?.let {
                if (change.type == DocumentChange.Type.REMOVED ||
                    (change.document.getLong("updatedAt") ?: 0) >= it.updatedAt) db.budgetDao().delete(it)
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
        if (existing != null) db.budgetDao().update(entity) else db.budgetDao().insert(entity)
    }

    fun pushBudget(b: Budget) {
        enqueue { session ->
            val catSyncId = db.categoryDao().getById(b.categoryId)?.syncId ?: return@enqueue
            write(session, "budgets", b.syncId, b.updatedAt,
                mapOf(
                    "categorySyncId" to catSyncId, "limitAmount" to b.limitAmount,
                    "currency" to b.currency, "month" to b.month, "updatedAt" to b.updatedAt
                )
            )
        }
    }


    // ── Transactions ─────────────────────────────────────────────────────────────
    private suspend fun applyTransactionChange(change: DocumentChange) {
        val syncId = change.document.id
        val localDeletion = db.pendingDeleteDao().get("transactions", syncId)
        if (change.type != DocumentChange.Type.REMOVED && change.document.getBoolean("isDeleted") != true &&
            localDeletion != null && localDeletion.updatedAt >= (change.document.getLong("updatedAt") ?: 0)) return
        if (change.type == DocumentChange.Type.REMOVED || change.document.getBoolean("isDeleted") == true) {
            val deletedAt = change.document.getLong("updatedAt") ?: 0L
            val pending = db.pendingDeleteDao().get("transactions", syncId)
            if (pending == null || pending.updatedAt <= deletedAt) {
                db.pendingDeleteDao().insert(PendingDelete("transactions", syncId, deletedAt, acknowledged = true))
            }
            db.transactionDao().getBySyncId(syncId)?.let {
                if (change.type == DocumentChange.Type.REMOVED ||
                    (change.document.getLong("updatedAt") ?: 0) >= it.updatedAt) db.transactionDao().delete(it)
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
            receiptUri = existing?.receiptUri?.takeIf {
                existing.receiptStoragePath == data["receiptStoragePath"]
            },
            receiptStoragePath = (data["receiptStoragePath"] as? String)?.takeIf { it.isNotBlank() },
            syncId = syncId,
            updatedAt = remoteUpdatedAt
        )
        if (existing != null) db.transactionDao().update(entity) else db.transactionDao().insert(entity)
    }

    fun pushTransaction(t: Transaction) {
        enqueue { session ->
            val catSyncId = db.categoryDao().getById(t.categoryId)?.syncId ?: return@enqueue
            val receiptPath = receipts.upload(session.userId, t)
            val updatedAt = if (receiptPath != t.receiptStoragePath) maxOf(t.updatedAt + 1, System.currentTimeMillis()) else t.updatedAt
            if (receiptPath != t.receiptStoragePath) {
                // A concurrent edit owns the newer attachment; never overwrite it.
                db.transactionDao().getBySyncId(t.syncId)?.takeIf { it.updatedAt == t.updatedAt }?.let {
                    db.transactionDao().update(it.copy(receiptStoragePath = receiptPath, updatedAt = updatedAt))
                }
            }
            val recurringSourceSyncId = if (t.recurringSourceId != 0)
                db.transactionDao().getById(t.recurringSourceId)?.syncId else null
            write(session, "transactions", t.syncId, updatedAt,
                mapOf(
                    "title" to t.title, "amount" to t.amount, "type" to t.type,
                    "categorySyncId" to catSyncId, "currency" to t.currency,
                    "amountInUsd" to t.amountInUsd, "date" to t.date, "note" to t.note,
                    "isRecurring" to t.isRecurring, "recurringDay" to t.recurringDay,
                    "recurringMonth" to t.recurringMonth, "recurringYear" to t.recurringYear,
                    "isAutoGenerated" to t.isAutoGenerated,
                    "recurringSourceSyncId" to (recurringSourceSyncId ?: ""),
                    "receiptStoragePath" to (receiptPath ?: ""), "updatedAt" to updatedAt
                )
            )
        }
    }


    // ── Savings goals ────────────────────────────────────────────────────────────
    private suspend fun applyGoalChange(change: DocumentChange) {
        val syncId = change.document.id
        val localDeletion = db.pendingDeleteDao().get("savingsGoals", syncId)
        if (change.type != DocumentChange.Type.REMOVED && change.document.getBoolean("isDeleted") != true &&
            localDeletion != null && localDeletion.updatedAt >= (change.document.getLong("updatedAt") ?: 0)) return
        if (change.type == DocumentChange.Type.REMOVED || change.document.getBoolean("isDeleted") == true) {
            val deletedAt = change.document.getLong("updatedAt") ?: 0L
            val pending = db.pendingDeleteDao().get("savingsGoals", syncId)
            if (pending == null || pending.updatedAt <= deletedAt) {
                db.pendingDeleteDao().insert(PendingDelete("savingsGoals", syncId, deletedAt, acknowledged = true))
            }
            db.savingsGoalDao().getBySyncId(syncId)?.let {
                if (change.type == DocumentChange.Type.REMOVED ||
                    (change.document.getLong("updatedAt") ?: 0) >= it.updatedAt) db.savingsGoalDao().delete(it)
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
        if (existing != null) db.savingsGoalDao().update(entity) else db.savingsGoalDao().insert(entity)
    }

    fun pushGoal(g: SavingsGoal) {
        enqueue { session ->
            write(session, "savingsGoals", g.syncId, g.updatedAt,
                mapOf(
                    "name" to g.name, "icon" to g.icon, "color" to g.color,
                    "targetAmount" to g.targetAmount, "savedAmount" to g.savedAmount,
                    "currency" to g.currency, "updatedAt" to g.updatedAt
                )
            )
        }
    }

}
