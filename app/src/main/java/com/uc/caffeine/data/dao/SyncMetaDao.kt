package com.uc.caffeine.data.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.uc.caffeine.data.model.SyncMeta

@Dao
interface SyncMetaDao {

    @Upsert
    suspend fun upsert(meta: SyncMeta)

    @Query("SELECT * FROM sync_meta WHERE collection = :collection AND recordId = :recordId LIMIT 1")
    suspend fun get(collection: String, recordId: String): SyncMeta?

    @Query("SELECT * FROM sync_meta WHERE collection = :collection")
    suspend fun getAllForCollection(collection: String): List<SyncMeta>

    @Query("DELETE FROM sync_meta")
    suspend fun clearAll()
}
