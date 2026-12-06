package com.notifilter.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Builds a real v1 database from the exported schema 1.json, migrates it with [MIGRATION_1_2] and lets Room open it
 * as v2: Room validates tables, columns and indices against the v2 entities and fails on any mismatch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "migration-test.db"

    private fun schema(version: Int): JsonObject {
        val file = File("schemas/com.notifilter.data.NotiFilterDatabase/$version.json")
        return Json.parseToJsonElement(file.readText()).jsonObject["database"]!!.jsonObject
    }

    private fun createV1() {
        val db = schema(1)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db1: SupportSQLiteDatabase) {
                        for (entity in db["entities"]!!.jsonArray) {
                            val e = entity.jsonObject
                            val table = e["tableName"]!!.jsonPrimitive.content
                            db1.execSQL(e["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                            for (index in (e["indices"] as? JsonArray).orEmpty()) {
                                db1.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                            }
                        }
                        for (q in db["setupQueries"]!!.jsonArray) db1.execSQL(q.jsonPrimitive.content)
                    }
                    override fun onUpgrade(db1: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        helper.writableDatabase.use { sql ->
            sql.execSQL(
                "INSERT INTO journal (notificationKey, packageName, appLabel, title, text, category, channelId, postedAt, " +
                    "action, reason, source, pImportant, createdAt) VALUES ('k', 'com.shop', 'Shop', 'T', 'X', NULL, NULL, " +
                    "10, 'REMOVE', 'r', 'RULE', NULL, 11)",
            )
            sql.execSQL("INSERT INTO app_rules (packageName, mode) VALUES ('com.shop', 'REMOVE')")
        }
        helper.close()
    }

    @Test fun `v1 data survives the migration and the v2 schema validates`() = runTest {
        assertEquals(1, schema(1)["version"]!!.jsonPrimitive.content.toInt())
        assertEquals(2, schema(2)["version"]!!.jsonPrimitive.content.toInt())
        createV1()
        val db = Room.databaseBuilder(context, NotiFilterDatabase::class.java, dbName)
            .addMigrations(MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()
        try {
            // Old rows are kept and gain a null datasetId.
            val entry = db.journalDao().getById(1)
            assertNotNull(entry)
            assertEquals("X", entry!!.text)
            assertNull(entry.datasetId)
            assertEquals(AppMode.REMOVE, db.appRuleDao().getAll().single().mode)

            // The new table works, including the unique dedup index.
            val record = DatasetRecord(
                id = "id1", dedupHash = "h", packageName = "p", appLabel = "P", category = null, channelId = null,
                anonTitle = "t", anonText = "x", postedAt = 1, ruleDecision = "KEEP", ruleReason = "r",
                sensitive = false, unsafe = false,
            )
            assertNotEquals(-1L, db.datasetDao().insertIgnore(record))
            assertEquals(-1L, db.datasetDao().insertIgnore(record.copy(id = "id2")))
            assertEquals(1, db.datasetDao().bumpDuplicate("h", "k", 5))
            assertEquals(2, db.datasetDao().getById("id1")!!.duplicates)
        } finally {
            db.close()
        }
    }
}
