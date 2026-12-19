package com.smhasnan.openvpn.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.smhasnan.openvpn.config.ProfileEngine
import com.smhasnan.openvpn.config.ProfileSummary
import com.smhasnan.openvpn.ui.components.ScreenHeader
import com.smhasnan.openvpn.ui.theme.Dimens

private data class ProtocolEntry(
    val name: String,
    val description: String,
    val profiles: List<ProfileSummary>,
)

@Composable
fun ProtocolsScreen(
    profiles: List<ProfileSummary>,
    importing: Boolean,
    onImport: () -> Unit,
    onSelectProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries = remember(profiles) {
        val definitions = listOf(
            Triple("VLESS", "Proxy protocol", "VLESS"),
            Triple("VMess", "Proxy protocol", "VMESS"),
            Triple("Trojan", "TLS-based proxy protocol", "TROJAN"),
            Triple("Shadowsocks", "Encrypted proxy protocol", "SHADOWSOCKS"),
            Triple("Hysteria2", "QUIC-based proxy protocol", "HYSTERIA2"),
            Triple("WireGuard", "Modern VPN tunnel", "WIREGUARD"),
            Triple("OpenVPN", "Open-source VPN protocol", "OPENVPN"),
            Triple("WARP", "Cloudflare tunnel profile", "WARP"),
        )
        definitions.map { (name, description, key) ->
            val matching = profiles.filter { profile ->
                if (key == "OPENVPN") profile.engine == ProfileEngine.OPENVPN
                else profile.metadata.protocolLabel
                    ?.replace("-", "")
                    ?.replace("_", "")
                    ?.contains(key.replace("-", "").replace("_", ""), ignoreCase = true) == true
            }
            ProtocolEntry(name, description, matching)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Dimens.ScreenPadding,
            end = Dimens.ScreenPadding,
            top = 14.dp,
            bottom = 28.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(Dimens.CardGap),
    ) {
        item {
            ScreenHeader(
                eyebrow = "CONNECTION TYPES",
                title = "Protocols",
                subtitle = "Protocols represented by profiles imported on this device.",
            )
        }
        items(entries, key = { it.name }) { entry ->
            val available = entry.profiles.isNotEmpty()
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (available) Modifier.clickable {
                            onSelectProfile(entry.profiles.first().id)
                        } else Modifier
                    ),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (available) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.outlineVariant,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.name, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            entry.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            if (available) "${entry.profiles.size} imported profile(s)"
                            else "No imported profile",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (available) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (available) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = "Imported profile available",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Availability", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "A protocol is marked available only when a matching profile exists. " +
                            "This screen does not claim that every protocol is implemented or has passed a live connection test.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onImport,
                        enabled = !importing,
                        shape = RoundedCornerShape(50),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(if (importing) "Importing…" else "Import profile")
                    }
                }
            }
        }
    }
}
