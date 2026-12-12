package com.trydent.files.ui.category

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Theaters
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Work
import androidx.compose.ui.graphics.vector.ImageVector
import com.trydent.files.core.storage.Category
import com.trydent.files.core.storage.CategoryRef
import com.trydent.files.ui.theme.Accent

/** An icon a custom category can wear; [key] is what gets saved. Each comes with its own color. */
class CategoryIcon(val key: String, val icon: ImageVector, val accent: Accent)

object CategoryIcons {
    val all = listOf(
        CategoryIcon("folder", Icons.Rounded.Folder, Accent.Blue),
        CategoryIcon("star", Icons.Rounded.Star, Accent.Amber),
        CategoryIcon("favorite", Icons.Rounded.Favorite, Accent.Pink),
        CategoryIcon("work", Icons.Rounded.Work, Accent.Slate),
        CategoryIcon("school", Icons.Rounded.School, Accent.Purple),
        CategoryIcon("book", Icons.AutoMirrored.Rounded.MenuBook, Accent.Orange),
        CategoryIcon("music", Icons.Rounded.LibraryMusic, Accent.Orange),
        CategoryIcon("podcast", Icons.Rounded.Podcasts, Accent.Purple),
        CategoryIcon("mic", Icons.Rounded.Mic, Accent.Red),
        CategoryIcon("photos", Icons.Rounded.PhotoLibrary, Accent.Green),
        CategoryIcon("wallpaper", Icons.Rounded.Wallpaper, Accent.Teal),
        CategoryIcon("film", Icons.Rounded.Theaters, Accent.Red),
        CategoryIcon("games", Icons.Rounded.SportsEsports, Accent.Purple),
        CategoryIcon("chat", Icons.Rounded.Forum, Accent.Green),
        CategoryIcon("receipt", Icons.Rounded.Receipt, Accent.Green),
        CategoryIcon("shopping", Icons.Rounded.ShoppingBag, Accent.Pink),
        CategoryIcon("travel", Icons.Rounded.Flight, Accent.Teal),
        CategoryIcon("home", Icons.Rounded.Home, Accent.Orange),
        CategoryIcon("pets", Icons.Rounded.Pets, Accent.Amber),
        CategoryIcon("art", Icons.Rounded.Palette, Accent.Pink),
        CategoryIcon("code", Icons.Rounded.Code, Accent.Slate),
        CategoryIcon("terminal", Icons.Rounded.Terminal, Accent.Green),
        CategoryIcon("sparkle", Icons.Rounded.AutoAwesome, Accent.Orange),
        CategoryIcon("backup", Icons.Rounded.Backup, Accent.Blue),
        CategoryIcon("archive", Icons.Rounded.Inventory2, Accent.Amber),
        CategoryIcon("private", Icons.Rounded.Lock, Accent.Red),
    )
    val default: CategoryIcon get() = all.first()

    fun of(key: String): CategoryIcon = all.firstOrNull { it.key == key } ?: default
}

val Category.icon: ImageVector
    get() = when (this) {
        Category.Downloads -> Icons.Rounded.Download
        Category.Images -> Icons.Rounded.Image
        Category.Videos -> Icons.Rounded.Movie
        Category.Audio -> Icons.Rounded.MusicNote
        Category.Documents -> Icons.Rounded.Description
        Category.Apps -> Icons.Rounded.Android
        Category.Screenshots -> Icons.Rounded.Screenshot
        Category.Camera -> Icons.Rounded.PhotoCamera
        Category.Logs -> Icons.AutoMirrored.Rounded.ReceiptLong
        Category.Recents -> Icons.Rounded.History
    }

val Category.accent: Accent
    get() = when (this) {
        Category.Downloads -> Accent.Blue
        Category.Images -> Accent.Green
        Category.Videos -> Accent.Red
        Category.Audio -> Accent.Orange
        Category.Documents -> Accent.Purple
        Category.Apps -> Accent.Teal
        Category.Screenshots -> Accent.Pink
        Category.Camera -> Accent.Amber
        Category.Logs -> Accent.Slate
        Category.Recents -> Accent.Teal
    }

val CategoryRef.icon: ImageVector
    get() = when (this) {
        is CategoryRef.Builtin -> category.icon
        is CategoryRef.Custom -> CategoryIcons.of(custom.icon).icon
        // Home draws a pair's tile icon itself (PairIcon).
        is CategoryRef.Panes -> if (pair.stacked) Icons.Rounded.ViewAgenda else Icons.Rounded.VerticalSplit
    }

val CategoryRef.accent: Accent
    get() = when (this) {
        is CategoryRef.Builtin -> category.accent
        is CategoryRef.Custom -> CategoryIcons.of(custom.icon).accent
        is CategoryRef.Panes -> Accent.Teal
    }
