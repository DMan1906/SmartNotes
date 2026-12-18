package com.smartnotes.tablet.ui.library

import com.smartnotes.engine.model.DocumentMode
import com.smartnotes.engine.model.PageOrientation
import com.smartnotes.engine.model.PageTemplate
import com.smartnotes.engine.notebook.PageSizePreset

enum class LibrarySection {
    ALL,
    RECENT,
    FAVORITES,
    NOTEBOOKS,
    SKETCHES,
    DRAWINGS,
    IMPORTED,
    FOLDERS,
    TRASH,
}

enum class LibrarySortOrder {
    UPDATED_DESC,
    TITLE_ASC,
    TYPE_ASC,
}

data class NewDocumentSpec(
    val title: String,
    val mode: DocumentMode,
    val pageSizePreset: PageSizePreset = PageSizePreset.A4,
    val customWidthPt: Float = 595.28f,
    val customHeightPt: Float = 841.89f,
    val orientation: PageOrientation = PageOrientation.PORTRAIT,
    val template: PageTemplate = PageTemplate.DOTTED,
    val coverColorHex: String = "#8B5CF6FF",
    val folderId: String? = null,
)
