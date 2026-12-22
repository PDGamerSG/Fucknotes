package com.example.fucknotes

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncMigrationTest {
    @get:Rule val migrations = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java,
    )

    @Test fun v9NotesKeepTheirContentAndStartWithoutADocument() {
        val name = "document-migration-test"
        migrations.createDatabase(name, 9).apply {
            execSQL(
                "INSERT INTO notes (id, title, body, type, checklistJson, drawingJson, colorArgb, paperStyle, lineColorArgb, " +
                    "lineSpacingDp, pageFormat, pageCount, pagesExplicitlyCreated, pinned, archived, locked, createdAt, updatedAt, position, appearance) " +
                    "VALUES (7, 'Physics', 'words', 'NOTEBOOK', '', '[ink]', 5, 'DOTTED', 0, 0, '', 3, 1, 1, 0, 1, 11, 22, 33, 'DARK')"
            )
            close()
        }
        migrations.runMigrationsAndValidate(name, 10, true, AppDatabase.migrationForTests(9, 10)).use { db ->
            db.query("SELECT title, body, type, drawingJson, pageCount, locked, updatedAt, position, documentJson FROM notes WHERE id = 7").use { row ->
                assertEquals(true, row.moveToFirst())
                assertEquals(listOf("Physics", "words", "NOTEBOOK", "[ink]", "3", "1", "22", "33", ""), (0..8).map(row::getString))
            }
        }
    }

    @Test fun v8FoldersKeepTheirCreationTimeAndPdfMappingsSurvive() {
        val name = "sync-migration-test"
        migrations.createDatabase(name, 8).apply {
            execSQL("INSERT INTO folders (id, name, colorArgb, createdAt) VALUES (12, 'Old folder', 123, 3456)")
            execSQL("INSERT INTO drive_folders (folderKey, fileId, name) VALUES ('folder:12', 'pdfs', 'Old folder')")
            close()
        }

        migrations.runMigrationsAndValidate(name, 9, true, AppDatabase.migrationForTests(8, 9)).use { db ->
            db.query("SELECT name, createdAt, updatedAt FROM folders WHERE id = 12").use { row ->
                row.moveToFirst()
                assertEquals("Old folder", row.getString(0))
                assertEquals(3456L, row.getLong(1))
                assertEquals(3456L, row.getLong(2))
            }
            db.query("SELECT fileId FROM drive_folders WHERE folderKey = 'folder:12'").use { row ->
                row.moveToFirst()
                assertEquals("pdfs", row.getString(0))
            }
            for (table in listOf("sync_items", "sync_blobs")) {
                db.query("SELECT COUNT(*) FROM $table").use { row ->
                    row.moveToFirst()
                    assertEquals(0, row.getInt(0))
                }
            }
        }
    }
}
