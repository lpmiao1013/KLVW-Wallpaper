package com.klvw.wallpaper.data.model

import android.net.Uri
import androidx.compose.runtime.Immutable

@Immutable
data class WallpaperItem(
    val uri: Uri,
    val type: FolderType,
    val displayName: String,
    val folderUri: String,
    val lastModified: Long = 0L,
    /**
     * Source cell URIs when this item is a media grid (image collage or video multi-cell).
     * Empty for normal single wallpaper.
     */
    val gridCellUris: List<String> = emptyList(),
    /** Grid size (4/6/8) when [gridCellUris] is non-empty. */
    val gridSize: Int = 0
)
