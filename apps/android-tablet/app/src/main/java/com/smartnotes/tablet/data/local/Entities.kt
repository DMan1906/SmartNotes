package com.smartnotes.tablet.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "folders",
    indices = [Index("parentFolderId")],
)
data class FolderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val parentFolderId: String? = null,
    val colorHex: String = "#8B5CF6FF",
    val createdAt: Long,
)

@Entity(
    tableName = "documents",
    indices = [
        Index("folderId"),
        Index("mode"),
        Index("isTrashed"),
        Index("lastOpenedAt"),
    ],
)
data class DocumentEntity(
    @PrimaryKey val id: String,
    val title: String,
    val mode: String, // notebook | sketch | drawing
    val defaultTemplate: String = "dotted",
    val pageSizePreset: String = "A4", // A4 | A5 | LETTER | CUSTOM
    val pageOrientation: String = "portrait", // portrait | landscape
    val coverColorHex: String = "#8B5CF6FF",
    val folderId: String? = null,
    val tagsCsv: String = "",
    val isFavorite: Boolean = false,
    val isTrashed: Boolean = false,
    val trashedAt: Long? = null,
    val isImported: Boolean = false,
    val importedFilePath: String? = null,
    val importedMimeType: String? = null,
    val thumbnailPath: String? = null,
    val ocrSearchText: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val lastOpenedAt: Long = updatedAt,
    val isArchived: Boolean = false,
)

@Entity(
    tableName = "document_pages",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("documentId", "pageIndex", unique = true)],
)
data class PageEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val pageIndex: Int,
    val widthPt: Float,
    val heightPt: Float,
    val template: String,
    val marginLeftRatio: Float = 0f,
    val marginRightRatio: Float = 0f,
    val sourceAssetId: String? = null,
    val sourcePageNumber: Int? = null,
)

@Entity(
    tableName = "canvas_layers",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("documentId", "sortOrder")],
)
data class LayerEntity(
    @PrimaryKey val layerId: String,
    val documentId: String,
    val name: String,
    val kind: String,
    val sortOrder: Int,
    val visible: Boolean,
    val locked: Boolean,
    val opacity: Float,
    val blendMode: String,
    val alphaLock: Boolean,
    val clippingMask: Boolean,
    val isReferenceLayer: Boolean,
)

@Entity(
    tableName = "vector_strokes",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("documentId", "layerId"),
        Index("documentId", "minX", "maxX", "minY", "maxY"),
    ],
)
data class StrokeEntity(
    @PrimaryKey val strokeId: String,
    val documentId: String,
    val layerId: String,
    val pageIndex: Int?,
    val tool: String,
    val color: String,
    val baseWidth: Float,
    val blendMode: String,
    val createdAt: Long,
    val audioOffsetMs: Long?,
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
    val pointsJson: String,
    val shapeType: String = "freehand",
    val brushParamsJson: String? = null,
    val isEraserMask: Boolean = false,
    val eraserSoftness: Float = 0f,
    val orderIndex: Long = createdAt,
)

@Entity(
    tableName = "canvas_scenes",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("documentId", "sortOrder")],
)
data class SceneEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val name: String,
    val sortOrder: Int,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

@Entity(tableName = "favorite_brush_presets")
data class BrushPresetEntity(
    @PrimaryKey val id: String,
    val label: String,
    val tool: String,
    val colorHex: String,
    val baseWidth: Float,
    val opacity: Float,
    val stabilizerStrength: Float,
    val pressureCurve: String,
    val sortOrder: Int,
)

@Entity(
    tableName = "smart_tapes",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("documentId", "pageIndex")],
)
data class SmartTapeEntity(
    @PrimaryKey val tapeId: String,
    val documentId: String,
    val pageIndex: Int,
    val layerId: String,
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
    val isRevealed: Boolean = false,
    val createdAt: Long,
)

@Entity(
    tableName = "canvas_text_labels",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("documentId", "pageIndex")],
)
data class CanvasTextLabelEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val pageIndex: Int = 0,
    val layerId: String,
    val text: String,
    val worldX: Float,
    val worldY: Float,
    val width: Float = 160f,
    val height: Float = 48f,
    val fontSizeSp: Float = 28f,
    val scale: Float = 1.0f,
    val rotationDeg: Float = 0f,
    val colorHex: String,
    val sourceEquationId: String? = null,
    val createdAt: Long,
) {
    fun worldBoundingBox(): com.smartnotes.engine.model.BoundingBox {
        val effW = (width * scale).coerceAtLeast(40f)
        val effH = (height * scale).coerceAtLeast(24f)
        return com.smartnotes.engine.model.BoundingBox(
            minX = worldX,
            minY = worldY - effH,
            maxX = worldX + effW,
            maxY = worldY + effH * 0.25f,
        )
    }
}

@Entity(
    tableName = "canvas_ai_notes",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("documentId", "pageIndex")],
)
data class CanvasAiNoteEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val pageIndex: Int = 0,
    val layerId: String,
    val mode: String = "intuitive",
    val title: String,
    val contentMarkdown: String,
    val worldX: Float,
    val worldY: Float,
    val width: Float = 300f,
    val height: Float = 156f,
    val scale: Float = 1.0f,
    val isCollapsed: Boolean = false,
    val anchorWorldX: Float,
    val anchorWorldY: Float,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "tool_configs")
data class ToolConfigEntity(
    @PrimaryKey val toolId: String,
    val colorHex: String,
    val thickness: Float,
    val blendMode: String,
    val paramsJson: String,
    val updatedAt: Long,
)

@Entity(
    tableName = "dock_slots",
    primaryKeys = ["modeKey", "slotIndex"],
)
data class DockSlotEntity(
    val modeKey: String,
    val slotIndex: Int,
    val toolId: String,
)

@Entity(
    tableName = "crdt_sync_outbox",
    indices = [Index("documentId", "createdAt")],
)
data class CrdtOutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: String,
    val updatePayload: ByteArray,
    val createdAt: Long,
)
