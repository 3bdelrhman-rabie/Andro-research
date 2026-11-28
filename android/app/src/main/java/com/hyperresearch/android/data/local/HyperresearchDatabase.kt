package com.hyperresearch.android.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        InvestigationEntity::class,
        StepProgressEntity::class,
        SourceEntity::class,
        ExtractedQuoteEntity::class,
        ContradictionEntity::class,
        FinalReportEntity::class,
        McpConnectionLogEntity::class,
        VaultNoteEntity::class,
        ClaimEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class HyperresearchDatabase : RoomDatabase() {
    abstract fun dao(): HyperresearchDao

    companion object {
        @Volatile
        private var INSTANCE: HyperresearchDatabase? = null

        fun getInstance(context: Context): HyperresearchDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    HyperresearchDatabase::class.java,
                    "hyperresearch_vault.db"
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
        }
    }
}
