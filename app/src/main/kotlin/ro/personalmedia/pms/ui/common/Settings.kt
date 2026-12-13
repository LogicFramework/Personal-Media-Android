package ro.personalmedia.pms.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ro.personalmedia.pms.AppViewModel
import ro.personalmedia.pms.BuildConfig
import ro.personalmedia.pms.R
import ro.personalmedia.pms.Route

@Composable
private fun Block(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Pms.Surface, RoundedCornerShape(14.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
        content()
    }
}

@Composable
fun SettingsScreen(vm: AppViewModel, tv: Boolean) {
    val active = vm.activeEntry
    var mode by remember { mutableStateOf(vm.uiModeSetting) }
    var certs by remember(active?.instanceId) { mutableStateOf(active?.let { vm.trustedCount(it.instanceId) } ?: 0) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp)) {
            item { Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineMedium, color = Pms.TextHi) }
            item {
                Block(stringResource(R.string.settings_server)) {
                    Text(active?.label ?: "", color = Pms.TextHi, style = MaterialTheme.typography.bodyLarge)
                    Text(active?.baseUrl ?: "", color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                    PmsButton(stringResource(R.string.settings_servers), { vm.push(Route.Servers) }, primary = false)
                }
            }
            item {
                Block(stringResource(R.string.settings_account)) {
                    Text(active?.displayName ?: active?.accountEmail ?: "", color = Pms.TextHi, style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(if (vm.deviceScope == "view") R.string.settings_device_scope_view else R.string.settings_device_scope_full) + " · " + vm.deviceName, color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PmsButton(stringResource(R.string.settings_my_account), { vm.push(Route.Account) }, primary = false)
                        PmsButton(stringResource(R.string.settings_devices), { vm.push(Route.Devices) }, primary = false)
                    }
                    PmsButton(stringResource(R.string.servers_sign_out), { active?.let { vm.signOutOf(it.instanceId) } }, primary = false)
                }
            }
            item {
                Block(stringResource(R.string.settings_certs)) {
                    Text(stringResource(R.string.settings_certs_count, certs), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                    if (certs > 0) PmsButton(stringResource(R.string.settings_certs_clear), { active?.let { vm.clearTrustedCertificates(it.instanceId) }; certs = 0 }, primary = false)
                }
            }
            item {
                Block(stringResource(R.string.settings_interface)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("auto" to R.string.settings_ui_auto, "phone" to R.string.settings_ui_phone, "tv" to R.string.settings_ui_tv).forEach { (m, label) ->
                            item(key = m) { Chip(stringResource(label), mode == m, { vm.setUiMode(m); mode = m }) }
                        }
                    }
                    Text(stringResource(R.string.settings_restart_hint), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                }
            }
            item {
                Block(stringResource(R.string.settings_about)) {
                    Text(stringResource(R.string.app_name), color = Pms.TextHi, style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.settings_car_note), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
