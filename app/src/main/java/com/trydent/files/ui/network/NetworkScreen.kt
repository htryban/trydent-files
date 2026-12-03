package com.trydent.files.ui.network

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.trydent.files.LocalAppContainer
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.trydent.files.core.search.SearchOrigin
import com.trydent.files.core.search.SearchScope
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val notYet = { name: String -> c.ops.message("$name isn't built yet: it's on the roadmap") }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Network & cloud") },
                actions = {
                    IconButton(onClick = { nav.search(SearchOrigin(scope = SearchScope.Everywhere)) }) {
                        Icon(Icons.Rounded.Search, "Search everywhere")
                    }
                },
                scrollBehavior = scroll,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 96.dp),
        ) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Column(Modifier.padding(20.dp)) {
                        IconTile(Icons.Rounded.Hub, primaryTone(), size = 52.dp, shape = RoundedCornerShape(18.dp))
                        Spacer(Modifier.height(14.dp))
                        Text("No connections yet", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Connect cloud accounts and the shares on your NAS, then browse them like local storage: " +
                                "copy, move and stream between any of them.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            item { SectionHeader("Cloud") }
            item {
                GroupCard {
                    GroupRow("Google Drive", Icons.Rounded.Cloud, Accent.Blue.tone(), subtitle = "Sign in with your Google account",
                        onClick = { notYet("Google Drive") }, trailing = { Pill("Next", Accent.Blue.tone()) })
                    GroupRow("Dropbox", Icons.Rounded.CloudQueue, Accent.Slate.tone(), subtitle = "Planned",
                        onClick = { notYet("Dropbox") }, trailing = { Pill("Later", Accent.Slate.tone()) })
                    GroupRow("OneDrive", Icons.Rounded.CloudQueue, Accent.Slate.tone(), subtitle = "Planned",
                        onClick = { notYet("OneDrive") }, trailing = { Pill("Later", Accent.Slate.tone()) })
                }
            }
            item { SectionHeader("Local network") }
            item {
                GroupCard {
                    GroupRow("SMB / Windows share", Icons.Rounded.Lan, Accent.Teal.tone(), subtitle = "Synology, TrueNAS, Unraid, Windows, Samba",
                        onClick = { notYet("SMB") }, trailing = { Pill("Next", Accent.Teal.tone()) })
                    GroupRow("SFTP", Icons.Rounded.Terminal, Accent.Purple.tone(), subtitle = "Any SSH server",
                        onClick = { notYet("SFTP") }, trailing = { Pill("Soon", Accent.Purple.tone()) })
                    GroupRow("WebDAV", Icons.Rounded.Public, Accent.Orange.tone(), subtitle = "Nextcloud, ownCloud, NAS WebDAV",
                        onClick = { notYet("WebDAV") }, trailing = { Pill("Soon", Accent.Orange.tone()) })
                    GroupRow("FTP / FTPS", Icons.Rounded.Dns, Accent.Amber.tone(), subtitle = "Classic file servers",
                        onClick = { notYet("FTP") }, trailing = { Pill("Soon", Accent.Amber.tone()) })
                }
            }
        }
    }
}
