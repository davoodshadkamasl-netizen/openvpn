package com.smhasnan.openvpn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.smhasnan.openvpn.BuildConfig
import com.smhasnan.openvpn.ui.components.BrandMark
import com.smhasnan.openvpn.ui.components.KeyValueRow
import com.smhasnan.openvpn.ui.components.ScreenHeader
import com.smhasnan.openvpn.ui.components.SectionCard
import com.smhasnan.openvpn.ui.components.SectionLabel

@Composable
fun AboutScreen(
    engineInfo: Map<String, String>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            ScreenHeader(
                eyebrow = "VANTIS",
                title = "About",
                subtitle = "Version information, engine details, and privacy.",
            )
        }
        item {
            SectionCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                ) {
                    BrandMark(size = 64.dp)
                    Spacer(Modifier.height(12.dp))
                    Text("VANTIS", style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "A profile-driven VPN client for Android.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            SectionLabel("Build information")
            SectionCard {
                KeyValueRow(
                    label = "App version",
                    value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    monospace = true,
                )
                KeyValueRow(
                    label = "OpenVPN Core",
                    value = engineInfo["coreVersion"] ?: "unknown",
                )
                KeyValueRow(
                    label = "Platform",
                    value = engineInfo["platform"] ?: "unknown",
                )
                KeyValueRow(
                    label = "Core revision",
                    value = BuildConfig.OPENVPN_CORE_REVISION.take(12),
                    monospace = true,
                )
                KeyValueRow(label = "License", value = "AGPL-3.0-only")
            }
        }
        item {
            SectionLabel("Privacy and security")
            SectionCard {
                Text(
                    "Profiles and credentials are stored locally. The optional public-IP check " +
                        "contacts its configured IP service. Connection metadata may be visible " +
                        "to the VPN provider. Logs are kept in memory and sanitized.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "OpenVPN profiles use the pinned OpenVPN 3 Core engine. Other protocol " +
                        "profiles must not be treated as live-tested merely because they can be imported.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        runCatching { uriHandler.openUri(BuildConfig.PRIVACY_POLICY_URL) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Privacy policy")
                }
            }
        }
        item {
            Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                Text("Back to Settings")
            }
        }
    }
}
