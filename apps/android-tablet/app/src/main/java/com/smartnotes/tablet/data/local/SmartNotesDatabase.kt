package com.smartnotes.tablet.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface SmartNotesDao {
    // --- Folders ---
    @Query("SELECT * FROM folders ORDER BY name ASC")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: FolderEntity)

    @Query("DELETE FROM folders WHERE id = :folderId")
    suspend fun deleteFolder(folderId: String)

    @Query("UPDATE documents SET folderId = NULL WHERE folderId = :folderId")
    suspend fun clearFolderFromDocuments(folderId: String)

    // --- Documents ---
    @Query("SELECT * FROM documents WHERE isTrashed = 0 ORDER BY lastOpenedAt DESC")
    fun observeActiveDocuments(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE isTrashed = 1 ORDER BY trashedAt DESC")
    fun observeTrashedDocuments(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun getDocumentById(id: String): DocumentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDocument(document: DocumentEntity)

    @Query("UPDATE documents SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun renameDocument(id: String, title: String, updatedAt: Long)

    @Query("UPDATE documents SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE documents SET folderId = :folderId, updatedAt = :updatedAt WHERE id = :id")
    suspend fun moveDocumentToFolder(id: String, folderId: String?, updatedAt: Long)

    @Query("UPDATE documents SET tagsCsv = :tagsCsv, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateTags(id: String, tagsCsv: String, updatedAt: Long)

    @Query("UPDATE documents SET ocrSearchText = :text, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateOcrSearchText(id: String, text: String, updatedAt: Long)

    @Query("UPDATE documents SET isTrashed = 1, trashedAt = :now WHERE id = :id")
    suspend fun moveToTrash(id: String, now: Long)

    @Query("UPDATE documents SET isTrashed = 0, trashedAt = NULL WHERE id = :id")
    suspend fun restoreFromTrash(id: String)

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun deleteDocumentPermanently(id: String)

    @Query("DELETE FROM documents WHERE isTrashed = 1")
    suspend fun emptyTrash()

    @Query("UPDATE documents SET lastOpenedAt = :now WHERE id = :id")
    suspend fun touchLastOpened(id: String, now: Long)

    @Query("UPDATE documents SET thumbnailPath = :path, updatedAt = :now WHERE id = :id")
    suspend fun updateThumbnail(id: String, path: String, now: Long)

    // --- Pages ---
    @Query("SELECT * FROM document_pages WHERE documentId = :documentId ORDER BY pageIndex ASC")
    suspend fun getPages(documentId: String): List<PageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPages(pages: List<PageEntity>)

    @Query("DELETE FROM document_pages WHERE documentId = :documentId")
    suspend fun clearPages(documentId: String)

    // --- Layers ---
    @Query("SELECT * FROM canvas_layers WHERE documentId = :documentId ORDER BY sortOrder ASC")
    suspend fun getLayers(documentId: String): List<LayerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLayers(layers: List<LayerEntity>)

    @Query("DELETE FROM canvas_layers WHERE documentId = :documentId")
    suspend fun clearLayers(documentId: String)

    // --- Strokes ---
    @Query("SELECT * FROM vector_strokes WHERE documentId = :documentId ORDER BY orderIndex ASC, createdAt ASC")
    suspend fun getStrokes(documentId: String): List<StrokeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStroke(stroke: StrokeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStrokes(strokes: List<StrokeEntity>)

    @Query("DELETE FROM vector_strokes WHERE strokeId = :strokeId")
    suspend fun deleteStroke(strokeId: String)

    @Query("UPDATE vector_strokes SET layerId = :targetLayerId WHERE documentId = :documentId AND layerId = :sourceLayerId")
    suspend fun reassignLayerStrokes(documentId: String, sourceLayerId: String, targetLayerId: String)

    // --- Scenes ---
    @Query("SELECT * FROM canvas_scenes WHERE documentId = :documentId ORDER BY sortOrder ASC")
    suspend fun getScenes(documentId: String): List<SceneEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertScene(scene: SceneEntity)

    @Query("DELETE FROM canvas_scenes WHERE id = :sceneId")
    suspend fun deleteScene(sceneId: String)

    // --- Favorite Brush Presets ---
    @Query("SELECT * FROM favorite_brush_presets ORDER BY sortOrder ASC")
    fun observeBrushPresets(): Flow<List<BrushPresetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBrushPreset(preset: BrushPresetEntity)

    @Query("DELETE FROM favorite_brush_presets WHERE id = :id")
    suspend fun deleteBrushPreset(id: String)

    // --- Smart Tapes (Strictly isolated per documentId & pageIndex) ---
    @Query("SELECT * FROM smart_tapes WHERE documentId = :documentId ORDER BY createdAt ASC")
    suspend fun getSmartTapes(documentId: String): List<SmartTapeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSmartTape(tape: SmartTapeEntity)

    @Query("UPDATE smart_tapes SET isRevealed = :revealed WHERE tapeId = :tapeId")
    suspend fun setSmartTapeRevealed(tapeId: String, revealed: Boolean)

    @Query("UPDATE smart_tapes SET isRevealed = :revealed WHERE documentId = :documentId AND pageIndex = :pageIndex")
    suspend fun setAllSmartTapesRevealed(documentId: String, pageIndex: Int, revealed: Boolean)

    @Query("DELETE FROM smart_tapes WHERE tapeId = :tapeId")
    suspend fun deleteSmartTape(tapeId: String)

    @Query("DELETE FROM smart_tapes WHERE documentId = :documentId AND pageIndex = :pageIndex")
    suspend fun deleteAllSmartTapesForPage(documentId: String, pageIndex: Int)

    // --- Canvas Text / Math Result Labels ---
    @Query("SELECT * FROM canvas_text_labels WHERE documentId = :documentId ORDER BY createdAt ASC")
    suspend fun getCanvasTextLabels(documentId: String): List<CanvasTextLabelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCanvasTextLabel(label: CanvasTextLabelEntity)

    @Query("DELETE FROM canvas_text_labels WHERE id = :id")
    suspend fun deleteCanvasTextLabel(id: String)

    // --- Interactive AI Note Cards (AI Explain pinned to canvas) ---
    @Query("SELECT * FROM canvas_ai_notes WHERE documentId = :documentId ORDER BY createdAt ASC")
    suspend fun getAiNoteCards(documentId: String): List<CanvasAiNoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAiNoteCard(card: CanvasAiNoteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAiNoteCards(cards: List<CanvasAiNoteEntity>)

    @Query("DELETE FROM canvas_ai_notes WHERE id = :id")
    suspend fun deleteAiNoteCard(id: String)

    // --- Independent Per-Tool Configs & Customizable Dock Slots ---
    @Query("SELECT * FROM tool_configs")
    suspend fun getAllToolConfigs(): List<ToolConfigEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertToolConfig(config: ToolConfigEntity)

    @Query("SELECT * FROM dock_slots WHERE modeKey = :modeKey ORDER BY slotIndex ASC")
    suspend fun getDockSlots(modeKey: String): List<DockSlotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDockSlots(slots: List<DockSlotEntity>)

    // --- CRDT Outbox ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueueCrdtUpdate(outbox: CrdtOutboxEntity)

    @Query("SELECT * FROM crdt_sync_outbox WHERE documentId = :documentId ORDER BY id ASC")
    suspend fun getPendingCrdtUpdates(documentId: String): List<CrdtOutboxEntity>
}

@Database(
    entities = [
        FolderEntity::class,
        DocumentEntity::class,
        PageEntity::class,
        LayerEntity::class,
        StrokeEntity::class,
        SceneEntity::class,
        BrushPresetEntity::class,
        SmartTapeEntity::class,
        CanvasTextLabelEntity::class,
        CanvasAiNoteEntity::class,
        ToolConfigEntity::class,
        DockSlotEntity::class,
        CrdtOutboxEntity::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class SmartNotesDatabase : RoomDatabase() {
    abstract fun dao(): SmartNotesDao

    companion object {
        @Volatile
        private var INSTANCE: SmartNotesDatabase? = null

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `canvas_ai_notes` (
                        `id` TEXT NOT NULL,
                        `documentId` TEXT NOT NULL,
                        `pageIndex` INTEGER NOT NULL DEFAULT 0,
                        `layerId` TEXT NOT NULL,
                        `mode` TEXT NOT NULL DEFAULT 'intuitive',
                        `title` TEXT NOT NULL,
                        `contentMarkdown` TEXT NOT NULL,
                        `worldX` REAL NOT NULL,
                        `worldY` REAL NOT NULL,
                        `width` REAL NOT NULL DEFAULT 300.0,
                        `height` REAL NOT NULL DEFAULT 156.0,
                        `scale` REAL NOT NULL DEFAULT 1.0,
                        `isCollapsed` INTEGER NOT NULL DEFAULT 0,
                        `anchorWorldX` REAL NOT NULL,
                        `anchorWorldY` REAL NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`documentId`) REFERENCES `documents`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_canvas_ai_notes_documentId_pageIndex` ON `canvas_ai_notes` (`documentId`, `pageIndex`)",
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `vector_strokes` ADD COLUMN `brushParamsJson` TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tool_configs` (
                        `toolId` TEXT NOT NULL,
                        `colorHex` TEXT NOT NULL,
                        `thickness` REAL NOT NULL,
                        `blendMode` TEXT NOT NULL,
                        `paramsJson` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`toolId`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `dock_slots` (
                        `modeKey` TEXT NOT NULL,
                        `slotIndex` INTEGER NOT NULL,
                        `toolId` TEXT NOT NULL,
                        PRIMARY KEY(`modeKey`, `slotIndex`)
                    )
                    """.trimIndent(),
                )
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `vector_strokes` ADD COLUMN `isEraserMask` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `vector_strokes` ADD COLUMN `eraserSoftness` REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE `vector_strokes` ADD COLUMN `orderIndex` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `vector_strokes` SET `orderIndex` = `createdAt` WHERE `orderIndex` = 0")
            }
        }

        fun getInstance(context: Context): SmartNotesDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SmartNotesDatabase::class.java,
                    "smart_notes_offline.db",
                )
                    .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
