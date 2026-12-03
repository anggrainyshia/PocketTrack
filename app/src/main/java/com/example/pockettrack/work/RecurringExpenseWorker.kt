package com.example.pockettrack.work

import android.content.Context
import androidx.work.*
import com.example.pockettrack.repository.AppRepository
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

class RecurringExpenseWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        // Local generation works offline; the next foreground sync uploads new rows.
        AppRepository(applicationContext).processRecurringExpenses()
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.retry()
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "recurring-expenses", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<RecurringExpenseWorker>(24, TimeUnit.HOURS).build()
            )
        }
    }
}
