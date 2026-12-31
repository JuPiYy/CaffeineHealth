package com.uc.caffeine.data.model

import androidx.room.Entity

/**
 * Local sync metadata for one record, keyed by (collection, recordId). recordId is the
 * record's syncUuid (or "user_settings" for the settings singleton).
 *
 * The tuple (updatedAtMillis, revision, deviceId, changeId) is the record's current version
 * as last sent to or received from the server; contentHash is the SHA-256 of the canonical
 * payload as mapped from local state when this meta was written. Comparing the hash of the
 * current local payload against contentHash detects local additions, edits and deletes
 * without touching every CRUD call site — and records applied from a remote snapshot carry
 * the remote tuple plus the post-apply hash, so they are NOT re-detected as local changes.
 *
 * deleted=true is a tombstone: the local row is gone (or was never here) but the record
 * must keep participating in merges so deletions propagate.
 */
@Entity(tableName = "sync_meta", primaryKeys = ["collection", "recordId"])
data class SyncMeta(
    val collection: String,
    val recordId: String,
    val updatedAtMillis: Long,
    val revision: Long,
    val deviceId: String,
    val changeId: String,
    val deleted: Boolean,
    val contentHash: String,
)
