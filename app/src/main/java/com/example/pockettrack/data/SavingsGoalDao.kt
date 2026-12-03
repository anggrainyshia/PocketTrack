package com.example.pockettrack.data

import androidx.lifecycle.LiveData
import androidx.room.*

@Dao
interface SavingsGoalDao {
    @Query("SELECT * FROM savings_goals ORDER BY id DESC")
    fun getAll(): LiveData<List<SavingsGoal>>

    @Query("SELECT * FROM savings_goals")
    suspend fun getAllSync(): List<SavingsGoal>

    @Query("SELECT * FROM savings_goals WHERE syncId = :syncId LIMIT 1")
    suspend fun getBySyncId(syncId: String): SavingsGoal?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(g: SavingsGoal)

    @Update
    suspend fun update(g: SavingsGoal)

    @Delete
    suspend fun delete(g: SavingsGoal)

    @Query("DELETE FROM savings_goals")
    suspend fun clearAll()
}
