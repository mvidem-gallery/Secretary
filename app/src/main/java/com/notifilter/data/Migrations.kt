package com.notifilter.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v1 to v2 (plan step 4): the dataset table, and journal rows can point at their dataset record. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `journal` ADD COLUMN `datasetId` TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `dataset` (`id` TEXT NOT NULL, `dedupHash` TEXT NOT NULL, " +
                "`packageName` TEXT NOT NULL, `appLabel` TEXT NOT NULL, `category` TEXT, `channelId` TEXT, " +
                "`anonTitle` TEXT NOT NULL, `anonText` TEXT NOT NULL, `postedAt` INTEGER NOT NULL, " +
                "`ruleDecision` TEXT NOT NULL, `ruleReason` TEXT NOT NULL, `removalReason` INTEGER, " +
                "`shownSeconds` INTEGER, `weakLabel` INTEGER, `weakLabelSource` TEXT, `manualLabel` INTEGER, " +
                "`labeledAt` INTEGER, `sensitive` INTEGER NOT NULL, `unsafe` INTEGER NOT NULL, " +
                "`duplicates` INTEGER NOT NULL, `synced` INTEGER NOT NULL, `notificationKey` TEXT, " +
                "`lastPostedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_dataset_dedupHash` ON `dataset` (`dedupHash`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_dataset_notificationKey` ON `dataset` (`notificationKey`)")
    }
}
