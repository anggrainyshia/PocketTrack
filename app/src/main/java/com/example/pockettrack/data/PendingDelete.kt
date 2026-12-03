package com.example.pockettrack.data

import androidx.room.*

@Entity(tableName = "pending_deletes", primaryKeys = ["collection", "syncId"])
data class PendingDelete(val collection: String, val syncId: String, val updatedAt: Long, val acknowledged: Boolean = false)

@Dao
interface PendingDeleteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(delete: PendingDelete)
    @Query("SELECT * FROM pending_deletes")
    suspend fun getAll(): List<PendingDelete>
    @Query("SELECT * FROM pending_deletes WHERE collection = :collection AND syncId = :syncId LIMIT 1")
    suspend fun get(collection: String, syncId: String): PendingDelete?
    @Query("SELECT * FROM pending_deletes WHERE acknowledged = 0")
    suspend fun getPending(): List<PendingDelete>
    @Query("UPDATE pending_deletes SET acknowledged = 1 WHERE collection = :collection AND syncId = :syncId AND updatedAt = :updatedAt")
    suspend fun acknowledge(collection: String, syncId: String, updatedAt: Long)
    @Query("DELETE FROM pending_deletes")
    suspend fun clearAll()
}
