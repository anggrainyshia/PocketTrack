package com.example.pockettrack.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppDatabaseTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun `upgrading version one preserves money and adds receipt and sync fields`() = runBlocking {
        val name = "migration-${UUID.randomUUID()}"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE transactions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, amount REAL NOT NULL, type TEXT NOT NULL, categoryId INTEGER NOT NULL, currency TEXT NOT NULL, amountInUsd REAL NOT NULL, date TEXT NOT NULL, note TEXT NOT NULL, category TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE categories (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, icon TEXT NOT NULL, color TEXT NOT NULL, parentId INTEGER NOT NULL, type TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE budgets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, categoryId INTEGER NOT NULL, limitAmount REAL NOT NULL, currency TEXT NOT NULL, month TEXT NOT NULL)")
                        db.execSQL("INSERT INTO transactions VALUES (1, 'Rent', 125.5, 'Expense', 1, 'USD', 125.5, '2024-01-01', 'existing note', '')")
                        db.execSQL("INSERT INTO categories VALUES (1, 'Rent', '🏠', '#000000', 0, 'Expense')")
                        db.execSQL("INSERT INTO budgets VALUES (1, 1, 200, 'USD', '2024-01')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        helper.writableDatabase
        helper.close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5).build()
        try {
            val transaction = db.transactionDao().getAllSync().single()
            assertEquals(125.5, transaction.amount, 0.001)
            assertEquals("existing note", transaction.note)
            assertEquals(1, transaction.categoryId)
            assertFalse(transaction.isRecurring)
            assertNull(transaction.receiptStoragePath)
            assertTrue(transaction.syncId.isNotBlank())
            assertTrue(transaction.updatedAt > 0)
            assertEquals(200.0, db.budgetDao().getAllSync().single().limitAmount, 0.001)
            assertTrue(db.savingsGoalDao().getAllSync().isEmpty())
            assertTrue(db.pendingDeleteDao().getAll().isEmpty())
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun `pending deletion survives reopening and stale acknowledgements cannot erase a newer deletion`() = runBlocking {
        val name = "outbox-${UUID.randomUUID()}"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        var db = open()
        try {
            db.pendingDeleteDao().insert(PendingDelete("transactions", "rent", 10))
            db.close()
            db = open()
            assertEquals(listOf(PendingDelete("transactions", "rent", 10)), db.pendingDeleteDao().getAll())
            db.pendingDeleteDao().insert(PendingDelete("transactions", "rent", 20))
            db.pendingDeleteDao().acknowledge("transactions", "rent", 10)
            assertEquals(20L, db.pendingDeleteDao().getAll().single().updatedAt)
            db.pendingDeleteDao().acknowledge("transactions", "rent", 20)
            assertTrue(db.pendingDeleteDao().getPending().isEmpty())
            assertEquals(20L, db.pendingDeleteDao().getAll().single().updatedAt)
        } finally { db.close(); context.deleteDatabase(name) }
    }
}
