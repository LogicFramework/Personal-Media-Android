package ro.personalmedia.pms.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import ro.personalmedia.pms.AppViewModel
import ro.personalmedia.pms.CertPrompt
import ro.personalmedia.pms.Loadable
import ro.personalmedia.pms.R
import ro.personalmedia.pms.Stage
import ro.personalmedia.pms.data.Profile

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Pms.Accent, unfocusedBorderColor = Pms.Outline,
    focusedTextColor = Pms.TextHi, unfocusedTextColor = Pms.TextHi,
    focusedLabelColor = Pms.Accent, unfocusedLabelColor = Pms.TextMid, cursorColor = Pms.Accent,
)

@Composable
private fun Wordmark() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(34.dp).background(Pms.AccentBrush, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Text("▶", color = Pms.OnAccent, fontSize = 16.sp)
        }
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, color = Pms.TextHi)
    }
}

@Composable
fun ServerScreen(vm: AppViewModel, tv: Boolean) {
    val form by vm.serverForm.collectAsState()
    var address by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Box(Modifier.fillMaxSize().background(Pms.Bg).safeDrawingPadding().imePadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = if (tv) 720.dp else 480.dp).padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Wordmark()
            Text(stringResource(R.string.server_title), style = MaterialTheme.typography.headlineMedium, color = Pms.TextHi)
            Text(stringResource(R.string.server_hint), style = MaterialTheme.typography.bodyLarge, color = Pms.TextMid)
            OutlinedTextField(
                value = address, onValueChange = { address = it }, singleLine = true,
                label = { Text(stringResource(R.string.server_field)) },
                modifier = Modifier.fillMaxWidth().focusRequester(focus), colors = fieldColors(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (address.isNotBlank()) vm.connect(address) }),
                enabled = !form.busy,
            )
            form.error?.let { e ->
                if (form.cert == null) Text(errorText(e), color = Pms.Error, style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                PmsButton(stringResource(R.string.server_connect), onClick = { vm.connect(address) }, enabled = address.isNotBlank() && !form.busy)
                if (form.busy) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = Pms.Accent, strokeWidth = 3.dp)
                    Text(stringResource(R.string.server_checking), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.MODEL.contains("sdk", true) || android.os.Build.MODEL.contains("emulator", true)) {
                Text(stringResource(R.string.server_emulator_hint), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
            }
        }
        form.cert?.let { CertificateDialog(it, onTrust = vm::trustCertificate, onCancel = vm::dismissCertificate) }
    }
}

@Composable
fun CertificateDialog(c: CertPrompt, onTrust: () -> Unit, onCancel: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        containerColor = Pms.Surface,
        title = { Text(stringResource(R.string.cert_title), color = Pms.TextHi) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.cert_body), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                KeyValueRow(stringResource(R.string.cert_subject), c.subject)
                KeyValueRow(stringResource(R.string.cert_issuer), c.issuer)
                KeyValueRow(stringResource(R.string.cert_valid_until), c.validUntil)
                Text(stringResource(R.string.cert_fingerprint), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                Text(c.fingerprint, color = Pms.TextHi, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                Text(stringResource(R.string.cert_note), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
            }
        },
        confirmButton = { PmsButton(stringResource(R.string.cert_trust), onTrust) },
        dismissButton = { PmsButton(stringResource(R.string.cancel), onCancel, primary = false) },
    )
}

@Composable
fun SignInScreen(vm: AppViewModel, revoked: Boolean) {
    val form by vm.signInForm.collectAsState()
    val server by vm.serverUrl.collectAsState()
    var user by rememberSaveable { mutableStateOf("") }
    var pass by rememberSaveable { mutableStateOf("") }
    Box(Modifier.fillMaxSize().background(Pms.Bg).safeDrawingPadding().imePadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 480.dp).padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Wordmark()
            Text(stringResource(R.string.signin_title), style = MaterialTheme.typography.headlineMedium, color = Pms.TextHi)
            Text(stringResource(R.string.signin_server, server ?: ""), style = MaterialTheme.typography.bodyMedium, color = Pms.TextLow)
            if (revoked) Text(stringResource(R.string.signin_revoked), color = Pms.AccentHi, style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = user, onValueChange = { user = it }, singleLine = true, label = { Text(stringResource(R.string.signin_user)) },
                modifier = Modifier.fillMaxWidth(), colors = fieldColors(), enabled = !form.busy,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                value = pass, onValueChange = { pass = it }, singleLine = true, label = { Text(stringResource(R.string.signin_password)) },
                modifier = Modifier.fillMaxWidth(), colors = fieldColors(), enabled = !form.busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { vm.signIn(user, pass) }),
            )
            form.error?.let { Text(errorText(it), color = Pms.Error, style = MaterialTheme.typography.bodyMedium) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                PmsButton(stringResource(R.string.signin_button), onClick = { vm.signIn(user, pass) }, enabled = user.isNotBlank() && pass.isNotEmpty() && !form.busy)
                PmsButton(stringResource(R.string.change_server), onClick = vm::changeServer, primary = false)
            }
        }
    }
}

/** Television sign-in: the code, the address and a QR code; the password is typed on the phone, never here. */
@Composable
fun PairingScreen(vm: AppViewModel, revoked: Boolean) {
    val p by vm.pair.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val focus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Pms.Bg).padding(horizontal = 64.dp, vertical = 40.dp)) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Wordmark()
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.pair_title), style = MaterialTheme.typography.displayLarge, color = Pms.TextHi)
                if (revoked) Text(stringResource(R.string.signin_revoked), color = Pms.AccentHi, style = MaterialTheme.typography.bodyLarge)
                when {
                    p.denied -> {
                        Text(stringResource(R.string.pair_denied), color = Pms.Error, style = MaterialTheme.typography.titleLarge)
                        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                        PmsButton(stringResource(R.string.pair_retry), vm::startPairing, focusRequester = focus, height = 56.dp)
                    }
                    p.userCode == null -> {
                        p.error?.let { Text(errorText(it), color = Pms.Error, style = MaterialTheme.typography.bodyLarge) }
                        if (p.error == null) Text(stringResource(R.string.pair_starting), color = Pms.TextMid, style = MaterialTheme.typography.titleLarge)
                        if (p.error != null) {
                            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                            PmsButton(stringResource(R.string.retry), vm::startPairing, focusRequester = focus, height = 56.dp)
                        }
                    }
                    else -> {
                        Text(stringResource(R.string.pair_step1), color = Pms.TextMid, style = MaterialTheme.typography.bodyLarge)
                        Text(p.verificationUrl ?: "", color = Pms.AccentHi, style = MaterialTheme.typography.headlineMedium)
                        Text(stringResource(R.string.pair_step2), color = Pms.TextMid, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            p.userCode ?: "", color = Pms.TextHi, fontSize = 64.sp, fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace, letterSpacing = 6.sp,
                        )
                        val left = ((p.expiresAtMs - now) / 1000).coerceAtLeast(0)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(22.dp), color = Pms.Accent, strokeWidth = 3.dp)
                            Text(stringResource(R.string.pair_waiting) + "  " + formatTime(left * 1000), color = Pms.TextMid, style = MaterialTheme.typography.bodyLarge)
                        }
                        p.error?.let { Text(errorText(it), color = Pms.Error, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
                Spacer(Modifier.weight(1f))
                PmsButton(stringResource(R.string.change_server), vm::changeServer, primary = false)
            }
            if (p.qrText != null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    QrCode(p.qrText!!, 280.dp)
                    Text(stringResource(R.string.pair_scan), color = Pms.TextMid, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
fun ProfilesScreen(vm: AppViewModel, tv: Boolean) {
    val profiles by vm.profiles.collectAsState()
    val pin by vm.pin.collectAsState()
    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Pms.Bg)) {
        when (val l = profiles) {
            Loadable.Loading -> LoadingView()
            is Loadable.Failed -> MessageView(stringResource(R.string.offline_title), errorText(l.error), action = stringResource(R.string.retry), onAction = vm::loadProfiles,
                secondary = stringResource(R.string.change_server), onSecondary = vm::changeServer)
            is Loadable.Ready -> {
                if (l.value.isEmpty()) {
                    MessageView(stringResource(R.string.profiles_title), stringResource(R.string.profiles_empty), action = stringResource(R.string.retry), onAction = vm::loadProfiles,
                        secondary = stringResource(R.string.settings_sign_out), onSecondary = vm::signOut)
                } else {
                    LaunchedEffect(l.value) { runCatching { first.requestFocus() } }
                    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text(stringResource(R.string.profiles_title), style = MaterialTheme.typography.displayLarge, color = Pms.TextHi)
                        Spacer(Modifier.height(32.dp))
                        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(if (tv) 36.dp else 20.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)) {
                            itemsIndexed(l.value, key = { _, p -> p.id }) { i, p ->
                                ProfileTile(p, if (tv) 150.dp else 104.dp, if (i == 0) first else null) { vm.chooseProfile(p) }
                            }
                        }
                        Spacer(Modifier.height(40.dp))
                        PmsButton(stringResource(R.string.settings_sign_out), vm::signOut, primary = false)
                    }
                }
            }
        }
        pin?.let { PinDialog(it.profile, it.error, it.busy, onSubmit = vm::submitPin, onCancel = vm::cancelPin) }
    }
}

private fun avatarColor(avatar: String): Color = when (avatar) {
    "fox" -> Color(0xFFFF8A4C); "owl" -> Color(0xFF8E7CFF); "cat" -> Color(0xFF4CC9F0); "bear" -> Color(0xFFB5835A)
    "frog" -> Color(0xFF4CD8A0); "panda" -> Color(0xFFDDE1EA); "rocket" -> Color(0xFFFF5F52); else -> Color(0xFFFFD166)
}

@Composable
private fun ProfileTile(p: Profile, size: androidx.compose.ui.unit.Dp, focusRequester: FocusRequester?, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FocusBox(onClick, Modifier.size(size), shape = RoundedCornerShape(size / 2), container = avatarColor(p.avatar).copy(alpha = 0.22f), focusedContainer = avatarColor(p.avatar).copy(alpha = 0.4f), focusScale = 1.1f, focusRequester = focusRequester) {
            Text(p.name.take(1).uppercase(), color = avatarColor(p.avatar), fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Bold)
            if (p.hasPin) Text("🔒", Modifier.align(Alignment.BottomEnd).padding(end = (size.value * 0.16f).dp, bottom = (size.value * 0.1f).dp), fontSize = (size.value * 0.14f).sp)
        }
        Text(p.name, color = Pms.TextHi, style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }
}

@Composable
fun PinDialog(profile: Profile, error: ro.personalmedia.pms.data.ApiException?, busy: Boolean, onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    var pin by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel, containerColor = Pms.Surface,
        title = { Text(stringResource(R.string.pin_title, profile.name), color = Pms.TextHi) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = pin, onValueChange = { v -> pin = v.filter { it.isDigit() }.take(8) }, singleLine = true,
                    label = { Text(stringResource(R.string.pin_hint)) }, colors = fieldColors(), enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (pin.length >= 4) onSubmit(pin) }),
                    modifier = Modifier.focusRequester(focus),
                )
                error?.let {
                    val msg = if (it.code == "invalid_pin") stringResource(R.string.pin_invalid)
                    else if (it.code == "pin_locked") stringResource(R.string.pin_locked, it.retryAfterSec ?: 60) else errorText(it)
                    Text(msg, color = Pms.Error, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { PmsButton(stringResource(R.string.pin_confirm), { onSubmit(pin) }, enabled = pin.length >= 4 && !busy) },
        dismissButton = { PmsButton(stringResource(R.string.cancel), onCancel, primary = false) },
    )
}

@Composable
fun OfflineScreen(vm: AppViewModel, stage: Stage.Offline) {
    Box(Modifier.fillMaxSize().background(Pms.Bg)) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        MessageView(
            stringResource(R.string.offline_title), errorText(stage.error),
            action = stringResource(R.string.retry), onAction = vm::retryBoot, actionModifier = Modifier.focusRequester(focus),
            secondary = stringResource(R.string.change_server), onSecondary = vm::changeServer,
        )
    }
}

@Suppress("unused")
private val keepLocale = LocalConfiguration
