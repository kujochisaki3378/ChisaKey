package com.padkeyext.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import com.padkeyext.data.prefs.SimpleJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/**
 * Pure-JVM contract tests for Room [AppDatabase] migrations and exported schema `3.json`.
 *
 * Verifies without an Android emulator that:
 * 1. `app/schemas/com.padkeyext.data.db.AppDatabase/3.json` declares version 3 and all 4 entities.
 * 2. [AppDatabase.MIGRATION_1_2] executes exact normalized DDL matching `user_words` and its indices.
 * 3. [AppDatabase.MIGRATION_2_3] executes exact normalized DDL matching `user_bigrams` and its indices.
 * 4. Every migration DDL statement is idempotent (`IF NOT EXISTS`).
 */
class AppDatabaseMigrationTest {

    private fun loadSchemaV3(): Map<String, Any?> {
        val file = listOf(
            File("schemas/com.padkeyext.data.db.AppDatabase/3.json"),
            File("app/schemas/com.padkeyext.data.db.AppDatabase/3.json")
        ).firstOrNull { it.isFile }
            ?: error("Cannot locate Room schema 3.json from ${File("").absolutePath}")
        return SimpleJson.parseObject(file.readText(Charsets.UTF_8))
            ?: error("Failed to parse Room schema JSON: ${file.absolutePath}")
    }

    @Suppress("UNCHECKED_CAST")
    private fun entityByTableName(schemaRoot: Map<String, Any?>, tableName: String): Map<String, Any?> {
        val db = schemaRoot["database"] as Map<String, Any?>
        val entities = db["entities"] as List<Map<String, Any?>>
        return entities.firstOrNull { it["tableName"] == tableName }
            ?: error("Table '$tableName' missing from Room schema 3.json")
    }

    private fun normalizeSql(sql: String): String =
        sql.trim()
            .replace(Regex("\\s+"), " ")
            .replace("( ", "(")
            .replace(" )", ")")

    private fun captureMigrationSql(run: (SupportSQLiteDatabase) -> Unit): List<String> {
        val executed = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty() && args[0] is String) {
                executed.add(args[0] as String)
                return@newProxyInstance null
            }
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                java.lang.Double.TYPE -> 0.0
                java.lang.Float.TYPE -> 0f
                else -> null
            }
        } as SupportSQLiteDatabase
        run(db)
        return executed
    }

    @Suppress("UNCHECKED_CAST")
    private fun expectedDdlFromEntity(entity: Map<String, Any?>): List<String> {
        val tableName = entity["tableName"] as String
        val tableSql = (entity["createSql"] as String).replace("\${TABLE_NAME}", tableName)
        val indices = (entity["indices"] as? List<Map<String, Any?>>).orEmpty()
        val indexSqls = indices.map { idx ->
            (idx["createSql"] as String).replace("\${TABLE_NAME}", tableName)
        }
        return listOf(tableSql) + indexSqls
    }

    @Test
    fun schemaV3MatchesDeclaredVersionAndEntities() {
        val schema = loadSchemaV3()
        @Suppress("UNCHECKED_CAST")
        val db = schema["database"] as? Map<String, Any?>
        assertNotNull("database section must exist in 3.json", db)
        assertEquals(3L, (db!!["version"] as Number).toLong())
        val hash = db["identityHash"] as? String
        assertTrue("identityHash must be non-empty", !hash.isNullOrBlank())

        @Suppress("UNCHECKED_CAST")
        val entities = db["entities"] as List<Map<String, Any?>>
        val tableNames = entities.map { it["tableName"] as String }.toSet()
        assertEquals(
            setOf("clipboard_items", "symbol_usage", "user_words", "user_bigrams"),
            tableNames
        )
    }

    @Test
    fun migration1To2MatchesSchemaV3UserWords() {
        assertEquals(1, AppDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, AppDatabase.MIGRATION_1_2.endVersion)

        val executed = captureMigrationSql { AppDatabase.MIGRATION_1_2.migrate(it) }
            .map(::normalizeSql)
        val expected = expectedDdlFromEntity(entityByTableName(loadSchemaV3(), "user_words"))
            .map(::normalizeSql)

        assertEquals(
            "MIGRATION_1_2 DDL must match Room schema 3.json for user_words",
            expected,
            executed
        )
        assertTrue(
            "All MIGRATION_1_2 DDL statements must use IF NOT EXISTS",
            executed.all { it.contains("IF NOT EXISTS", ignoreCase = true) }
        )
    }

    @Test
    fun migration2To3MatchesSchemaV3UserBigrams() {
        assertEquals(2, AppDatabase.MIGRATION_2_3.startVersion)
        assertEquals(3, AppDatabase.MIGRATION_2_3.endVersion)

        val executed = captureMigrationSql { AppDatabase.MIGRATION_2_3.migrate(it) }
            .map(::normalizeSql)
        val expected = expectedDdlFromEntity(entityByTableName(loadSchemaV3(), "user_bigrams"))
            .map(::normalizeSql)

        assertEquals(
            "MIGRATION_2_3 DDL must match Room schema 3.json for user_bigrams",
            expected,
            executed
        )
        assertTrue(
            "All MIGRATION_2_3 DDL statements must use IF NOT EXISTS",
            executed.all { it.contains("IF NOT EXISTS", ignoreCase = true) }
        )
    }
}
