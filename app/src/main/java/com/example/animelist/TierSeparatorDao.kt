package com.example.animelist

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface TierSeparatorDao {

    @Query("SELECT * FROM tier_separators WHERE listType = :type ORDER BY position ASC")
    fun observeByType(type: String): Flow<List<TierSeparator>>

    @Query("SELECT * FROM tier_separators WHERE listType = :type ORDER BY position ASC")
    suspend fun getByType(type: String): List<TierSeparator>

    @Query("SELECT COALESCE(MAX(position), 0) FROM tier_separators WHERE listType = :type")
    suspend fun getMaxPosition(type: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(sep: TierSeparator): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(seps: List<TierSeparator>)

    @Query("DELETE FROM tier_separators WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM tier_separators WHERE listType = :type")
    suspend fun deleteByType(type: String)

    @Query("UPDATE tier_separators SET position = :position WHERE id = :id")
    suspend fun updatePosition(id: Long, position: Int)

    @Transaction
    suspend fun replaceAll(seps: List<TierSeparator>) {
        ListType.entries.forEach { deleteByType(it.name) }
        if (seps.isNotEmpty()) insertAll(seps)
    }
}
