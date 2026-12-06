package com.notifilter.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [JournalEntry::class, AppRule::class, AppStats::class],
    version = 1,
    exportSchema = true,
)
abstract class NotiFilterDatabase : RoomDatabase() {
    abstract fun journalDao(): JournalDao
    abstract fun appRuleDao(): AppRuleDao
    abstract fun appStatsDao(): AppStatsDao

    companion object {
        const val NAME = "notifilter.db"
    }
}
