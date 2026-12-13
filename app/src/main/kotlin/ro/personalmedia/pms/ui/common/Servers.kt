package ro.personalmedia.pms.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ro.personalmedia.pms.AppViewModel
import ro.personalmedia.pms.Loadable
import ro.personalmedia.pms.R
import ro.personalmedia.pms.Route
import ro.personalmedia.pms.data.ServerEntry

/** The selected server, always visible and always a way to the others. One line, never an aggregate of several servers. */
@Composable
fun ServerChip(vm: AppViewModel, modifier: Modifier = Modifier) {
    val servers by vm.servers.collectAsState()
    val activeId by vm.activeId.collectAsState()
    val active = servers.firstOrNull { it.instanceId == activeId } ?: return
    val desc = stringResource(R.string.chip_desc, active.label)
    FocusBox(
        onClick = { vm.push(Route.Servers) },
        modifier = modifier.semantics { contentDescription = desc },
        shape = RoundedCornerShape(16.dp), container = Pms.Surface,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(Pms.Accent, RoundedCornerShape(4.dp)))
            Text(active.label, color = Pms.TextHi, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
            if (servers.size > 1) Text("▾", color = Pms.TextMid, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Asked when switching would end a title that is playing. */
@Composable
fun SwitchDialog(vm: AppViewModel) {
    val id by vm.switchPrompt.collectAsState()
    val servers by vm.servers.collectAsState()
    val target = servers.firstOrNull { it.instanceId == id } ?: return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = vm::dismissSwitch, containerColor = Pms.Surface,
        title = { Text(stringResource(R.string.switch_title, target.label), color = Pms.TextHi) },
        text = { Text(stringResource(R.string.switch_body), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = { PmsButton(stringResource(R.string.switch_confirm), vm::confirmSwitch) },
        dismissButton = { PmsButton(stringResource(R.string.cancel), vm::dismissSwitch, primary = false) },
    )
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Pms.Surface, RoundedCornerShape(14.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

private enum class Confirm { None, SignOut, Remove }

@Composable
fun ServersScreen(vm: AppViewModel) {
    val servers by vm.servers.collectAsState()
    val activeId by vm.activeId.collectAsState()
    val pending by vm.pendingRevocations.collectAsState()
    var renaming by remember { mutableStateOf<ServerEntry?>(null) }
    var confirm by remember { mutableStateOf<Pair<ServerEntry, Confirm>?>(null) }
    LaunchedEffect(Unit) { vm.retryPendingRevocations() }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp)) {
            item { Text(stringResource(R.string.servers_title), style = MaterialTheme.typography.headlineMedium, color = Pms.TextHi) }
            item { Text(stringResource(R.string.servers_hint), style = MaterialTheme.typography.bodyMedium, color = Pms.TextLow) }
            items(servers, key = { it.instanceId }) { e ->
                val active = e.instanceId == activeId
                val signedIn = vm.hasCredential(e.instanceId)
                Card {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(e.label, style = MaterialTheme.typography.titleMedium, color = Pms.TextHi, modifier = Modifier.weight(1f))
                        if (active) Text(stringResource(R.string.servers_active), color = Pms.Accent, style = MaterialTheme.typography.labelLarge)
                    }
                    if (e.alias != null) Text(e.serverName, color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                    Text(e.baseUrl, color = Pms.TextLow, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (signedIn) stringResource(R.string.servers_signed_in_as, e.displayName ?: e.accountEmail ?: "—") else stringResource(R.string.servers_signed_out),
                        color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!active) PmsButton(stringResource(R.string.servers_switch), { vm.requestSwitch(e.instanceId) })
                        PmsButton(stringResource(R.string.servers_rename), { renaming = e }, primary = false)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (signedIn) PmsButton(stringResource(R.string.servers_sign_out), { confirm = e to Confirm.SignOut }, primary = false)
                        PmsButton(stringResource(R.string.servers_remove), { confirm = e to Confirm.Remove }, primary = false)
                    }
                }
            }
            if (pending.isNotEmpty()) item {
                Card {
                    Text(stringResource(R.string.servers_pending_title), color = Pms.AccentHi, style = MaterialTheme.typography.titleMedium)
                    pending.forEach { Text("• " + it.label, color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium) }
                    Text(stringResource(R.string.servers_pending_body), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                    PmsButton(stringResource(R.string.retry), vm::retryPendingRevocations, primary = false)
                }
            }
            item { PmsButton(stringResource(R.string.servers_add), vm::addServer) }
        }
    }

    renaming?.let { e ->
        var text by remember(e.instanceId) { mutableStateOf(e.alias ?: "") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renaming = null }, containerColor = Pms.Surface,
            title = { Text(stringResource(R.string.servers_rename), color = Pms.TextHi) },
            text = {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(60) }, singleLine = true, label = { Text(e.serverName) },
                    supportingText = { Text(stringResource(R.string.servers_rename_hint), color = Pms.TextLow) },
                )
            },
            confirmButton = { PmsButton(stringResource(R.string.save), { vm.rename(e.instanceId, text); renaming = null }) },
            dismissButton = { PmsButton(stringResource(R.string.cancel), { renaming = null }, primary = false) },
        )
    }
    confirm?.let { (e, kind) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = null }, containerColor = Pms.Surface,
            title = { Text(stringResource(if (kind == Confirm.Remove) R.string.servers_remove_title else R.string.servers_sign_out_title, e.label), color = Pms.TextHi) },
            text = { Text(stringResource(if (kind == Confirm.Remove) R.string.servers_remove_body else R.string.servers_sign_out_body), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                PmsButton(stringResource(if (kind == Confirm.Remove) R.string.servers_remove else R.string.servers_sign_out), {
                    if (kind == Confirm.Remove) vm.removeServer(e.instanceId) else vm.signOutOf(e.instanceId)
                    confirm = null
                })
            },
            dismissButton = { PmsButton(stringResource(R.string.cancel), { confirm = null }, primary = false) },
        )
    }
}

/** The sessions of this account on the open server only: last activity, and (when the session may) revoking one or all others. */
@Composable
fun DevicesScreen(vm: AppViewModel) {
    val ui by vm.devices.collectAsState()
    val active = vm.activeEntry
    val limited = vm.deviceScope == "view"
    val context = LocalContext.current
    LaunchedEffect(active?.instanceId) { vm.loadDevices() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp)) {
            item { Text(stringResource(R.string.devices_title), style = MaterialTheme.typography.headlineMedium, color = Pms.TextHi) }
            item { Text(stringResource(R.string.devices_on, active?.label ?: ""), style = MaterialTheme.typography.bodyMedium, color = Pms.TextLow) }
            if (limited) item {
                Card {
                    Text(stringResource(R.string.devices_limited), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                    vm.webSettingsUrl()?.let { url ->
                        Text(url, color = Pms.AccentHi, style = MaterialTheme.typography.bodyMedium)
                        if (!vm.isTv) PmsButton(stringResource(R.string.devices_open_web), {
                            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }, primary = false)
                    }
                }
            }
            when (val r = ui.rows) {
                Loadable.Loading -> item { LoadingView() }
                is Loadable.Failed -> item {
                    Text(errorText(r.error), color = Pms.Error, style = MaterialTheme.typography.bodyMedium)
                    PmsButton(stringResource(R.string.retry), vm::loadDevices, primary = false)
                }
                is Loadable.Ready -> {
                    items(r.value, key = { it.id }) { d ->
                        Card {
                            Text(d.name + if (d.current) "  ·  " + stringResource(R.string.devices_this) else "", color = Pms.TextHi, style = MaterialTheme.typography.titleMedium)
                            Text(listOf(d.platform, d.kind).filter { it.isNotBlank() }.joinToString(" · "), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                            Text(stringResource(R.string.devices_last, d.lastUsedAt ?: "—"), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                            if (!d.current && !limited) PmsButton(stringResource(R.string.devices_revoke), { vm.revokeDevice(d.id) }, primary = false, enabled = !ui.busy)
                        }
                    }
                    if (!limited && r.value.count { !it.current } > 0) item { PmsButton(stringResource(R.string.devices_revoke_all), vm::revokeOtherDevices, primary = false, enabled = !ui.busy) }
                }
            }
            ui.error?.let { e -> item { Text(errorText(e), color = Pms.Error, style = MaterialTheme.typography.bodyMedium) } }
        }
    }
}

/** The one personal identity of this account on this server: no profile list, no PIN. Preferences are shown as the server holds them. */
@Composable
fun AccountScreen(vm: AppViewModel) {
    val identity by vm.identity.collectAsState()
    val perms by vm.permissions.collectAsState()
    val active = vm.activeEntry
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp)) {
            item { Text(stringResource(R.string.account_title), style = MaterialTheme.typography.headlineMedium, color = Pms.TextHi) }
            item {
                Card {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(56.dp).background(Pms.AccentBrush, RoundedCornerShape(28.dp)), contentAlignment = Alignment.Center) {
                            Text((identity?.displayName ?: active?.displayName ?: "?").take(1).uppercase(), color = Pms.OnAccent, style = MaterialTheme.typography.titleLarge)
                        }
                        Column {
                            Text(identity?.displayName ?: active?.displayName ?: "—", color = Pms.TextHi, style = MaterialTheme.typography.titleMedium)
                            Text(active?.accountEmail ?: "", color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(stringResource(R.string.account_on, active?.label ?: ""), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                }
            }
            identity?.let { i ->
                item {
                    Card {
                        Text(stringResource(R.string.account_prefs), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                        KeyValueRow(stringResource(R.string.account_audio), i.preferredAudioLang ?: stringResource(R.string.off))
                        KeyValueRow(stringResource(R.string.account_subs), i.preferredSubtitleLang ?: stringResource(R.string.off))
                        KeyValueRow(stringResource(R.string.account_autoplay), stringResource(if (i.autoplayNext) R.string.on else R.string.off))
                        Text(stringResource(R.string.account_edit_web), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            perms?.let { p ->
                item {
                    Card {
                        Text(stringResource(R.string.account_shared), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                        // Deny by default: no active grant, nothing to see. The sources say why each thing is visible.
                        if (p.access.all) Text(stringResource(R.string.account_shared_all), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                        else if (p.access.sources.isEmpty()) Text(stringResource(R.string.account_shared_none), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                        else p.access.sources.forEach { src -> Text("• " + src.label, color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium) }
                        p.membership.accessExpiresAt?.let { Text(stringResource(R.string.account_membership_until, it), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium) }
                    }
                }
                item {
                    Card {
                        Text(stringResource(R.string.account_limits), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                        KeyValueRow(stringResource(R.string.account_streams), p.limits.maxStreams?.toString() ?: stringResource(R.string.account_unlimited))
                        KeyValueRow(stringResource(R.string.account_devices), p.limits.maxDevices?.toString() ?: stringResource(R.string.account_unlimited))
                        KeyValueRow(stringResource(R.string.account_quality), p.limits.maxHeight?.let { "${it}p" } ?: stringResource(R.string.account_unlimited))
                        KeyValueRow(stringResource(R.string.account_transcode), stringResource(if (p.limits.transcoding) R.string.on else R.string.off))
                        KeyValueRow(stringResource(R.string.account_download), stringResource(if (p.limits.download) R.string.on else R.string.off))
                    }
                }
            }
        }
    }
}
