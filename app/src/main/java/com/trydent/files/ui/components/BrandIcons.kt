package com.trydent.files.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * One-colour service marks, tinted like the app's other icons. Google Drive and Dropbox are the
 * Simple Icons outlines (CC0); OneDrive is our own cloud, as Microsoft's mark isn't openly available.
 */
object BrandIcons {
    val GoogleDrive: ImageVector by lazy {
        glyph(
            "GoogleDrive",
            "M12.01 1.485c-2.082 0-3.754.02-3.743.047.01.02 1.708 3.001 3.774 6.62l3.76 6.574h3.76c2.081 0 3.753-.02 " +
                "3.742-.047-.005-.02-1.708-3.001-3.775-6.62l-3.76-6.574zm-4.76 1.73a789.828 789.861 0 0 0-3.63 6.319L0 " +
                "15.868l1.89 3.298 1.885 3.297 3.62-6.335 3.618-6.33-1.88-3.287C8.1 4.704 7.255 3.22 7.25 3.214zm2.259 " +
                "12.653-.203.348c-.114.198-.96 1.672-1.88 3.287a423.93 423.948 0 0 1-1.698 2.97c-.01.026 3.24.042 7.222.042h7.244l1.796-3.157c" +
                ".992-1.734 1.85-3.23 1.906-3.323l.104-.167h-7.249z",
        )
    }

    val Dropbox: ImageVector by lazy {
        glyph(
            "Dropbox",
            "M6 1.807L0 5.629l6 3.822 6.001-3.822L6 1.807zM18 1.807l-6 3.822 6 3.822 6-3.822-6-3.822zM0 13.274l6 " +
                "3.822 6.001-3.822L6 9.452l-6 3.822zM18 9.452l-6 3.822 6 3.822 6-3.822-6-3.822zM6 18.371l6.001 " +
                "3.822 6-3.822-6-3.822L6 18.371z",
        )
    }

    /** Two overlapping clouds, the shape people know OneDrive by. */
    val OneDrive: ImageVector by lazy {
        glyph(
            "OneDrive",
            "M9.6 5.2a5.6 5.6 0 0 1 5.05 3.18A4.9 4.9 0 0 1 16.4 8.1a5.1 5.1 0 0 1 4.93 3.83A4.05 4.05 0 0 1 20 19.8H5.6" +
                "a4.6 4.6 0 0 1-1.38-8.99A5.6 5.6 0 0 1 9.6 5.2z",
        )
    }

    private fun glyph(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), fill = SolidColor(Color.Black))
        .build()
}
