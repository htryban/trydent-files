package com.trydent.files.ui.autobackup

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.trydent.files.core.autobackup.BackupEnvironment
import com.trydent.files.core.autobackup.BackupPlan
import com.trydent.files.core.autobackup.BackupSources
import com.trydent.files.core.autobackup.SetupPart
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent

/**
 * The "Phone setup" section of the editor: which parts of the phone's own setup to save with the
 * backup (root only), and a pointer to Swift Backup for apps and their data.
 */
@Composable
fun SetupSection(
    draft: BackupPlan,
    env: BackupEnvironment,
    update: (BackupSources.() -> BackupSources) -> Unit,
    onStartSwift: () -> Unit,
) {
    SectionHeader("Phone setup")
    if (!env.rootGranted) {
        Text(
            "Saving root modules, LSPosed, the home screen and settings needs root.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    } else {
        val on = draft.sources.setup
        GroupCard {
            SetupPart.entries.forEach { part ->
                val (title, subtitle, icon) = partText(part)
                SwitchRow(
                    title, icon, tone(part), checked = part in on, subtitle = subtitle,
                    onChange = { yes -> update { copy(setup = if (yes) setup + part else setup - part) } },
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Column(Modifier.fillMaxWidth().padding(start = 8.dp)) {
        Text(
            "Apps and their data, messages and call logs: use Swift Backup",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (env.swiftBackup != null) {
            OutlinedButton(onClick = onStartSwift, modifier = Modifier.padding(top = 8.dp)) { Text("Back up Swift Backup") }
        }
    }
}

private data class PartText(val title: String, val subtitle: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private fun partText(part: SetupPart) = when (part) {
    SetupPart.RootModules -> PartText("Root and modules", "KernelSU or Magisk, modules, root grants", Icons.Rounded.Extension)
    SetupPart.LSPosed -> PartText("LSPosed", "Which modules are on and where they apply", Icons.Rounded.Widgets)
    SetupPart.HomeScreen -> PartText("Home screen", "Launcher layout, widgets, wallpaper settings", Icons.Rounded.Home)
    SetupPart.Settings -> PartText("Settings", "System settings, default apps, permissions", Icons.Rounded.Tune)
    SetupPart.Connections -> PartText("Wi-Fi and Bluetooth", "Includes Wi-Fi passwords and Bluetooth keys", Icons.Rounded.Wifi)
    SetupPart.AppList -> PartText("App list", "Installed apps and their versions", Icons.Rounded.Apps)
}

@Composable
private fun tone(part: SetupPart) = when (part) {
    SetupPart.RootModules -> Accent.Purple.tone()
    SetupPart.LSPosed -> Accent.Teal.tone()
    SetupPart.HomeScreen -> primaryTone()
    SetupPart.Settings -> Accent.Slate.tone()
    SetupPart.Connections -> Accent.Red.tone()
    SetupPart.AppList -> Accent.Amber.tone()
}
