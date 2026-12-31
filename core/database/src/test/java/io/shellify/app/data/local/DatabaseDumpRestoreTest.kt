package io.shellify.app.data.local

import androidx.room.Room
import io.shellify.app.data.local.entity.CategoryEntity
import io.shellify.app.data.local.entity.WebAppEntity
import io.shellify.app.data.mapper.toDomain
import io.shellify.app.domain.model.PageTheme
import io.shellify.app.domain.model.ProxyType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class DatabaseDumpRestoreTest {

    @Test
    fun `every non-identity NOT NULL column without SQL default has a fallback default`() = withDatabase { db ->
        val raw = db.openHelper.readableDatabase
        val required = mapOf(
            "categories" to setOf("id", "name"),
            "web_apps" to setOf("id", "name", "url", "isolationId"),
        )
        required.forEach { (table, identityColumns) ->
            val missing = mutableListOf<String>()
            raw.query("PRAGMA table_info(`$table`)").use { cursor ->
                val nameIndex = cursor.getColumnIndexOrThrow("name")
                val notNullIndex = cursor.getColumnIndexOrThrow("notnull")
                val defaultIndex = cursor.getColumnIndexOrThrow("dflt_value")
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIndex)
                    val isNotNull = cursor.getInt(notNullIndex) != 0
                    val hasDefault = !cursor.isNull(defaultIndex)
                    if (isNotNull && !hasDefault && name !in identityColumns && name !in DatabaseDump.COLUMN_DEFAULTS[table].orEmpty()) {
                        missing += name
                    }
                }
            }
            assertEquals("Missing DatabaseDump.COLUMN_DEFAULTS entries for $table", emptyList<String>(), missing)
        }
    }

    @Test
    fun `a version 8 backup restores into a fresh version 12 database with expected defaults`() = withDatabase { db ->
        val rules = DatabaseDump.literal("||ads.example^\n||track,er(1)'s.example^")
        val sql = """
            INSERT OR REPLACE INTO `categories` (`id`,`name`,`sortIndex`,`icon`,`color`,`sharedSpace`)
            VALUES ('1','Work','0','folder','#6D28D9','0');
            INSERT OR REPLACE INTO `web_apps` (
                `id`,`name`,`url`,`iconPath`,`icon_source`,`themeColor`,`backgroundColor`,`description`,
                `categoryId`,`isolationId`,`isFullscreen`,`fullscreenShowStatusBar`,`fullscreenShowNavBar`,
                `fullscreenShowTopToolbar`,`adBlockEnabled`,`adBlockAllowUserToggle`,`adBlockCustomRules`,
                `translateEnabled`,`translateTarget`,`translateEngine`,`showTranslateButton`,
                `autoTranslateOnLoad`,`libreTranslateUrl`,`libreTranslateApiKey`,`uaMode`,`createdAt`,
                `updatedAt`,`passwordHash`,`lockType`,`engineType`,`wipeOnFailedAttempts`,
                `has_launcher_shortcut`,`show_control_center`,`notification_permission`,`dnd_start_hour`,
                `dnd_end_hour`,`background_notifications_enabled`,`swipe_to_refresh_enabled`,
                `stealth_mode`,`cookie_auto_wipe`,`always_incognito`,`tracker_blocking_enabled`,
                `use_tor`,`preserve_tor_identity`
            ) VALUES (
                '7','Mail','https://mail.example',NULL,NULL,'#112233',NULL,'Inbox, (work) ''main''',
                '1','iso-7','0','0','0','0','1','0',$rules,
                '0','en','AUTO','1','0','https://libretranslate.com','','CHROME_MOBILE','1000',
                '2000',NULL,'NONE','SYSTEM_WEBVIEW','0','0','1','NOT_ASKED','-1','-1','0','1',
                '0','0','0','0','0','0'
            );
        """.trimIndent()

        DatabaseDump.restore(db.openHelper.writableDatabase, sql)

        val restored = db.webAppDao().getById(7L)?.toDomain()
        assertNotNull(restored)
        assertEquals("Mail", restored!!.name)
        assertEquals("Inbox, (work) 'main'", restored.description)
        assertEquals("||ads.example^\n||track,er(1)'s.example^", restored.adBlockCustomRules)
        assertFalse(restored.allowHttp)
        assertEquals(ProxyType.NONE, restored.customProxy.type)
        assertFalse(restored.backgroundAudioEnabled)
        assertFalse(restored.pictureInPictureEnabled)
        assertEquals(100, restored.textSizePercent)
        assertEquals(PageTheme.AUTO, restored.pageTheme)
    }

    @Test
    fun `a version 1 backup restores into a fresh version 12 database`() = withDatabase { db ->
        val sql = """
            INSERT OR REPLACE INTO `categories` (`id`,`name`,`sortIndex`,`icon`,`color`)
            VALUES ('2','News','1','folder','#6D28D9');
            INSERT OR REPLACE INTO `web_apps` (
                `id`,`name`,`url`,`isolationId`
            ) VALUES ('3','Daily','https://daily.example','iso-3');
        """.trimIndent()

        DatabaseDump.restore(db.openHelper.writableDatabase, sql)

        val category = db.categoryDao().getById(2L)
        assertNotNull(category)
        assertFalse(category!!.sharedSpace)

        val restored = db.webAppDao().getById(3L)?.toDomain()
        assertNotNull(restored)
        assertEquals("Daily", restored!!.name)
        assertTrue(restored.showControlCenter)
        assertTrue(restored.swipeToRefreshEnabled)
        assertEquals(100, restored.textSizePercent)
        assertEquals(PageTheme.AUTO, restored.pageTheme)
    }

    @Test
    fun `a backup with unknown future columns drops them and restores the row`() = withDatabase { db ->
        db.categoryDao().insert(CategoryEntity(id = 1L, name = "Work"))
        db.webAppDao().insert(WebAppEntity(id = 5L, name = "Chat", url = "https://chat.example", isolationId = "iso-5", categoryId = 1L))
        val exported = DatabaseDump.export(db.openHelper.readableDatabase)
        val withFutureColumn = exported.replace(
            "`custom_proxy_password`) VALUES (",
            "`custom_proxy_password`,`future_flag`) VALUES (",
        ).replace(
            "NULL);",
            "NULL,'1');",
        )
        assertTrue(withFutureColumn.contains("`future_flag`"))

        withDatabase { target ->
            DatabaseDump.restore(target.openHelper.writableDatabase, withFutureColumn)
            val restored = target.webAppDao().getById(5L)
            assertNotNull(restored)
            assertEquals("Chat", restored!!.name)
        }
    }

    @Test
    fun `non-insert statements are ignored while broken inserts fail instead of dropping rows silently`() = withDatabase { db ->
        val safeSql = """
            DROP TABLE `web_apps`;
            INSERT OR REPLACE INTO `categories` (`id`,`name`,`sortIndex`,`icon`,`color`)
            VALUES ('1','Kept','0','folder','#6D28D9');
        """.trimIndent()
        DatabaseDump.restore(db.openHelper.writableDatabase, safeSql)
        assertEquals("Kept", db.categoryDao().getById(1L)?.name)

        val brokenSql = "INSERT OR REPLACE INTO `web_apps` (`id`,`name`) VALUES ('1','MissingUrl');"
        val result = runCatching { DatabaseDump.restore(db.openHelper.writableDatabase, brokenSql) }
        assertTrue("Expected broken insert to fail instead of being silently ignored", result.isFailure)
    }

    private fun withDatabase(block: suspend (AppDatabase) -> Unit) = runTest {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            block(db)
        } finally {
            db.close()
        }
    }
}
