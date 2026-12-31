package io.shellify.app.data.local

import androidx.sqlite.db.SupportSQLiteDatabase

/** The apps and categories as SQL text: the format of a backup, independent of the key of the database. */
object DatabaseDump {

    private const val INSERT = "INSERT OR REPLACE INTO `"
    private const val VALUES_KEYWORD = "VALUES"
    private val TABLES = listOf("categories", "web_apps")

    // SQL literals for columns that older backups omit and fresh Room tables declare NOT NULL without a SQL DEFAULT.
    internal val COLUMN_DEFAULTS: Map<String, Map<String, String>> = mapOf(
        "categories" to mapOf(
            "sortIndex" to "0",
            "icon" to "'folder'",
            "color" to "'#6D28D9'",
            "sharedSpace" to "0",
        ),
        "web_apps" to mapOf(
            "isFullscreen" to "0",
            "fullscreenShowStatusBar" to "0",
            "fullscreenShowNavBar" to "0",
            "fullscreenShowTopToolbar" to "0",
            "adBlockEnabled" to "1",
            "adBlockAllowUserToggle" to "0",
            "adBlockCustomRules" to "''",
            "translateEnabled" to "0",
            "translateTarget" to "'en'",
            "translateEngine" to "'AUTO'",
            "showTranslateButton" to "1",
            "autoTranslateOnLoad" to "0",
            "libreTranslateUrl" to "'https://libretranslate.com'",
            "libreTranslateApiKey" to "''",
            "uaMode" to "'CHROME_MOBILE'",
            "createdAt" to "0",
            "updatedAt" to "0",
            "lockType" to "'NONE'",
            "engineType" to "'SYSTEM_WEBVIEW'",
            "wipeOnFailedAttempts" to "0",
            "has_launcher_shortcut" to "0",
            "show_control_center" to "1",
            "notification_permission" to "'NOT_ASKED'",
            "dnd_start_hour" to "-1",
            "dnd_end_hour" to "-1",
            "background_notifications_enabled" to "0",
            "swipe_to_refresh_enabled" to "1",
            "background_audio_enabled" to "0",
            "picture_in_picture_enabled" to "0",
            "text_size_percent" to "100",
            "page_theme" to "'AUTO'",
            "stealth_mode" to "0",
            "cookie_auto_wipe" to "0",
            "always_incognito" to "0",
            "tracker_blocking_enabled" to "0",
            "allow_http" to "0",
            "use_tor" to "0",
            "preserve_tor_identity" to "0",
            "custom_proxy_type" to "'NONE'",
        ),
    )

    internal data class TableColumn(val name: String, val isNotNull: Boolean, val hasDefault: Boolean)

    private data class ParsedInsert(val table: String, val columns: List<String>, val values: List<String>)

    fun export(db: SupportSQLiteDatabase): String = buildString {
        TABLES.forEach { table ->
            db.query("SELECT * FROM `$table`").use { cursor ->
                val columns = cursor.columnNames.joinToString(",") { "`$it`" }
                while (cursor.moveToNext()) {
                    val values = cursor.columnNames.indices.joinToString(",") { literal(cursor.getString(it)) }
                    append(INSERT).append("$table` ($columns) VALUES ($values);\n")
                }
            }
        }
    }

    /**
     * Runs the inserts in [sql] and skips everything else: a backup file must not be able to run other statements.
     * Adapts each insert to the live table schema by dropping unknown columns and filling missing NOT NULL columns
     * with their defaults, so backups from older or newer versions restore cleanly.
     */
    fun restore(db: SupportSQLiteDatabase, sql: String) {
        val schemas = TABLES.associateWith { tableColumns(db, it) }
        db.beginTransaction()
        try {
            statements(sql)
                .filter { it.startsWith(INSERT) && it.removePrefix(INSERT).substringBefore("`") in TABLES }
                .forEach { statement -> db.execSQL(adapt(statement, schemas)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun tableColumns(db: SupportSQLiteDatabase, table: String): Map<String, TableColumn> {
        val columns = linkedMapOf<String, TableColumn>()
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            val notNullIndex = cursor.getColumnIndex("notnull")
            val defaultIndex = cursor.getColumnIndex("dflt_value")
            if (nameIndex < 0 || notNullIndex < 0 || defaultIndex < 0) return columns
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex)
                columns[name] = TableColumn(
                    name = name,
                    isNotNull = cursor.getInt(notNullIndex) != 0,
                    hasDefault = !cursor.isNull(defaultIndex),
                )
            }
        }
        return columns
    }

    internal fun adapt(statement: String, schemas: Map<String, Map<String, TableColumn>>): String {
        val parsed = parseInsert(statement) ?: throw IllegalArgumentException("Invalid backup insert statement")
        val schema = schemas[parsed.table].orEmpty()
        if (schema.isEmpty()) return statement
        val entries = linkedMapOf<String, String>()
        parsed.columns.zip(parsed.values).forEach { (column, value) ->
            if (column in schema) entries[column] = value
        }
        val defaults = COLUMN_DEFAULTS[parsed.table].orEmpty()
        schema.values.forEach { column ->
            if (column.name !in entries && column.isNotNull && !column.hasDefault) {
                defaults[column.name]?.let { entries[column.name] = it }
            }
        }
        val cols = entries.keys.joinToString(",") { "`$it`" }
        val vals = entries.values.joinToString(",")
        return "$INSERT${parsed.table}` ($cols) $VALUES_KEYWORD ($vals)"
    }

    private fun parseInsert(statement: String): ParsedInsert? {
        if (!statement.startsWith(INSERT)) return null
        val afterPrefix = statement.removePrefix(INSERT)
        val tableEnd = afterPrefix.indexOf('`')
        if (tableEnd <= 0) return null
        val table = afterPrefix.substring(0, tableEnd)
        if (table !in TABLES) return null
        val afterTable = afterPrefix.substring(tableEnd + 1).trimStart()
        val colsEnd = if (afterTable.startsWith('(')) afterTable.indexOf(')') else -1
        if (colsEnd < 0) return null
        val columns = afterTable.substring(1, colsEnd).split(',').map { it.trim().removeSurrounding("`") }
        val afterCols = afterTable.substring(colsEnd + 1).trimStart()
        if (columns.any { it.isEmpty() } || !afterCols.startsWith(VALUES_KEYWORD, ignoreCase = true)) return null
        val values = splitValues(afterCols.substring(VALUES_KEYWORD.length).trimStart()) ?: return null
        return ParsedInsert(table, columns, values).takeIf { columns.size == values.size }
    }

    private fun splitValues(tuple: String): List<String>? {
        val trimmed = tuple.trimEnd()
        if (trimmed.length < 2 || trimmed.first() != '(' || trimmed.last() != ')') return null
        val values = mutableListOf<String>()
        var start = 1
        var depth = 0
        var isInQuotes = false
        for (index in 1 until trimmed.lastIndex) {
            val ch = trimmed[index]
            if (ch == '\'') {
                isInQuotes = !isInQuotes
            } else if (!isInQuotes) {
                when (ch) {
                    '(' -> depth++
                    ')' -> if (--depth < 0) return null
                    ',' -> if (depth == 0) {
                        values += trimmed.substring(start, index).trim()
                        start = index + 1
                    }
                }
            }
        }
        if (isInQuotes || depth != 0) return null
        values += trimmed.substring(start, trimmed.lastIndex).trim()
        return values
    }

    // One line per statement, also for text with line breaks: releases before this one restore line by line.
    internal fun literal(value: String?): String {
        if (value == null) return "NULL"
        val quoted = "'${value.replace("'", "''")}'"
        if ('\n' !in value && '\r' !in value) return quoted
        var marker = "~br"
        while (marker in value) marker += "~"
        val line = quoted.replace("\n", "$marker.n").replace("\r", "$marker.r")
        return "replace(replace($line,'$marker.n',char(10)),'$marker.r',char(13))"
    }

    /** Splits at the semicolons outside quotes, so that older backups with line breaks inside a value are read too. */
    internal fun statements(sql: String): Sequence<String> = sequence {
        var start = 0
        var isInQuotes = false
        sql.forEachIndexed { index, char ->
            if (char == '\'') isInQuotes = !isInQuotes
            if (char == ';' && !isInQuotes) {
                yield(sql.substring(start, index).trim())
                start = index + 1
            }
        }
        yield(sql.substring(start).trim())
    }.filter { it.isNotEmpty() }
}
