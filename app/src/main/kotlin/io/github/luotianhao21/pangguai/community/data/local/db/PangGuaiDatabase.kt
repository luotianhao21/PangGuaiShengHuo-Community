package io.github.luotianhao21.pangguai.community.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Single Room database.
 *
 * Version 1 is the initial schema. Destructive migration is deliberately **not** enabled:
 * dropping tables would silently delete the offline outbox and every unsynced user change.
 * Future versions add explicit [androidx.room.migration.Migration] objects.
 */
@Database(
    entities = [
        AccountEntity::class,
        FolderEntity::class,
        PlacementEntity::class,
        HistoryEntity::class,
        OrderEntity::class,
        DeviceSnapshotEntity::class,
        OutboxEntity::class,
        FieldHlcEntity::class,
        SyncStateEntity::class,
    ],
    version = PangGuaiDatabase.VERSION,
    exportSchema = false,
)
abstract class PangGuaiDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun folderDao(): FolderDao
    abstract fun placementDao(): PlacementDao
    abstract fun historyDao(): HistoryDao
    abstract fun orderDao(): OrderDao
    abstract fun snapshotDao(): DeviceSnapshotDao
    abstract fun outboxDao(): OutboxDao
    abstract fun fieldHlcDao(): FieldHlcDao
    abstract fun syncStateDao(): SyncStateDao

    companion object {
        const val VERSION = 1
        const val NAME = "pangguai.db"

        fun build(context: Context, name: String = NAME): PangGuaiDatabase =
            Room.databaseBuilder(context, PangGuaiDatabase::class.java, name)
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
