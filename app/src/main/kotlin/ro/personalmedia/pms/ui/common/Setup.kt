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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import ro.personalmedia.pms.FoundServer
import ro.personalmedia.pms.R
import ro.personalmedia.pms.Recovery
import ro.personalmedia.pms.Stage
import ro.personalmedia.pms.data.LocalError
import ro.personalmedia.pms.data.SignInFlow
import ro.personalmedia.pms.data.Step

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

/** The common frame of the setup screens: centred, scrollable and above the keyboard, so large fonts never hide a button. */
@Composable
private fun SetupFrame(tv: Boolean, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Pms.Bg).safeDrawingPadding().imePadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = if (tv) 720.dp else 480.dp).padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

/** Connect to server / Add server: the address, an optional invitation, and the server's own name and identity to confirm. */
@Composable
fun ServerScreen(vm: AppViewModel, tv: Boolean) {
    val form by vm.serverForm.collectAsState()
    var address by rememberSaveable { mutableStateOf(vm.suggestedAddress.orEmpty()) }
    var invite by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val go = { if (address.isNotBlank() || invite.isNotBlank()) vm.connect(address, invite) }

    SetupFrame(tv) {
        Wordmark()
        Text(stringResource(R.string.server_title), style = MaterialTheme.typography.headlineMedium, color = Pms.TextHi)
        Text(stringResource(R.string.server_hint), style = MaterialTheme.typography.bodyLarge, color = Pms.TextMid)
        Text(stringResource(R.string.server_network_hint), style = MaterialTheme.typography.bodyMedium, color = Pms.TextLow)
        if (vm.suggestedAddress != null && address == vm.suggestedAddress) Text(stringResource(R.string.server_legacy_note), style = MaterialTheme.typography.bodyMedium, color = Pms.AccentHi)
        OutlinedTextField(
            value = address, onValueChange = { address = it }, singleLine = true,
            label = { Text(stringResource(R.string.server_field)) },
            modifier = Modifier.fillMaxWidth().focusRequester(focus), colors = fieldColors(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            enabled = !form.busy,
        )
        OutlinedTextField(
            value = invite, onValueChange = { invite = it }, singleLine = true,
            label = { Text(stringResource(R.string.invite_field)) },
            supportingText = { Text(stringResource(R.string.invite_hint), color = Pms.TextLow) },
            modifier = Modifier.fillMaxWidth(), colors = fieldColors(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { go() }),
            enabled = !form.busy,
        )
        form.error?.let { e -> if (form.cert == null) Text(errorText(e), color = Pms.Error, style = MaterialTheme.typography.bodyMedium) }
        form.unsupported?.let { Text(stringResource(R.string.server_unsupported, it), color = Pms.Error, style = MaterialTheme.typography.bodyMedium) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PmsButton(stringResource(R.string.server_connect), onClick = { go() }, enabled = (address.isNotBlank() || invite.isNotBlank()) && !form.busy)
            if (vm.canCancelAdd) PmsButton(stringResource(R.string.cancel), onClick = vm::cancelAuth, primary = false)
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
    form.found?.let { FoundDialog(it, onConfirm = vm::confirmFound, onCancel = vm::dismissFound) }
}

/** Name, address and identity of the server, shown before anything is stored or signed in to. */
@Composable
private fun FoundDialog(f: FoundServer, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val title = when (f.kind) {
        FoundServer.Kind.New -> R.string.found_title_new
        FoundServer.Kind.AlreadyAdded -> R.string.found_title_existing
        FoundServer.Kind.NewAddress -> R.string.found_title_address
        FoundServer.Kind.IdentityChanged -> R.string.found_title_changed
    }
    val body = when (f.kind) {
        FoundServer.Kind.New -> null
        FoundServer.Kind.AlreadyAdded -> R.string.found_body_existing
        FoundServer.Kind.NewAddress -> R.string.found_body_address
        FoundServer.Kind.IdentityChanged -> R.string.found_body_changed
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        containerColor = Pms.Surface,
        title = { Text(stringResource(title), color = if (f.kind == FoundServer.Kind.IdentityChanged) Pms.Error else Pms.TextHi) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                body?.let { Text(stringResource(it), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium) }
                KeyValueRow(stringResource(R.string.found_name), f.name)
                KeyValueRow(stringResource(R.string.found_address), f.base.toString())
                KeyValueRow(stringResource(R.string.found_id), f.instanceId.take(12))
                if (f.invitationToken != null) Text(stringResource(R.string.found_invitation), color = Pms.AccentHi, style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.found_note), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
            }
        },
        confirmButton = { PmsButton(stringResource(if (f.kind == FoundServer.Kind.AlreadyAdded) R.string.found_switch else R.string.found_continue), onConfirm) },
        dismissButton = { PmsButton(stringResource(R.string.cancel), onCancel, primary = false) },
    )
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

/**
 * Phone and tablet sign-in. Members: email and a six-digit code. A server that requires reCAPTCHA is signed in to through the external
 * browser (native authorization, PKCE, approval and polling). Administrators may choose a password instead where the server allows it;
 * that choice is the same link for every visitor and never depends on what was typed.
 */
@Composable
fun SignInScreen(vm: AppViewModel, flow: SignInFlow, tv: Boolean = false) {
    val st by flow.state.collectAsState()
    val server by vm.authServer.collectAsState()
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var pass by rememberSaveable { mutableStateOf("") }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(st.step) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    // A wrong code is cleared so the next try starts empty; a finished sign-in leaves nothing behind.
    LaunchedEffect(st.error, st.step) { if (st.error != null || st.step != Step.Code) code = "" }
    val focus = remember { FocusRequester() }
    LaunchedEffect(st.step) { runCatching { focus.requestFocus() } }

    SetupFrame(tv) {
        Wordmark()
        Text(stringResource(if (st.step == Step.Admin) R.string.admin_title else R.string.signin_title), style = MaterialTheme.typography.headlineMedium, color = Pms.TextHi)
        server?.let { Text(stringResource(R.string.signin_server, it.name + " · " + it.base.host), style = MaterialTheme.typography.bodyMedium, color = Pms.TextLow) }
        if (flow.hasInvitation) {
            Text(stringResource(if (st.invitationProblem) R.string.invite_problem else R.string.invite_banner), color = if (st.invitationProblem) Pms.Error else Pms.AccentHi, style = MaterialTheme.typography.bodyMedium)
            // What the server says about the invitation (it consumes nothing): the hinted address and what it grants.
            st.invitation?.let { inv ->
                inv.emailHint?.let { Text(it, color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium) }
                if (inv.grantsSummary.isNotEmpty()) Text(inv.grantsSummary.joinToString(" · "), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
            }
        }
        when (st.step) {
            Step.Loading -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = Pms.Accent, strokeWidth = 3.dp)
                    Text(stringResource(R.string.signin_loading), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Step.Email -> if (st.browserOnly) {
                // The server requires a challenge that cannot run natively: the external browser is the way in (native authorization).
                Text(stringResource(R.string.browser_only_note), color = Pms.TextMid, style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PmsButton(stringResource(R.string.browser_continue), onClick = flow::startBrowser, enabled = !st.busy)
                    if (vm.canCancelAdd || vm.activeEntry != null) PmsButton(stringResource(R.string.cancel), onClick = vm::cancelAuth, primary = false)
                    if (st.busy) CircularProgressIndicator(Modifier.size(24.dp), color = Pms.Accent, strokeWidth = 3.dp)
                }
            } else {
                OutlinedTextField(
                    value = email, onValueChange = { email = it }, singleLine = true, label = { Text(stringResource(R.string.signin_email)) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus), colors = fieldColors(), enabled = !st.busy,
                    isError = st.localError == LocalError.BadEmail,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { flow.submitEmail(email) }),
                )
                if (st.localError == LocalError.BadEmail) Text(stringResource(R.string.signin_email_bad), color = Pms.Error, style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.signin_email_note), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PmsButton(stringResource(R.string.signin_send_code), onClick = { flow.submitEmail(email) }, enabled = email.isNotBlank() && !st.busy)
                    if (vm.canCancelAdd || vm.activeEntry != null) PmsButton(stringResource(R.string.cancel), onClick = vm::cancelAuth, primary = false)
                    if (st.busy) CircularProgressIndicator(Modifier.size(24.dp), color = Pms.Accent, strokeWidth = 3.dp)
                }
                if (st.info?.adminPassword == true) PmsButton(stringResource(R.string.admin_link), onClick = { flow.adminPasswordChoice(true) }, primary = false)
                if (st.info?.nativeSignIn == true) PmsButton(stringResource(R.string.browser_instead), onClick = flow::startBrowser, primary = false, enabled = !st.busy)
            }
            Step.Browser -> {
                Text(stringResource(R.string.browser_title), color = Pms.TextHi, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.browser_body), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                st.authorizationUrl?.let { Text(it, color = Pms.AccentHi, style = MaterialTheme.typography.bodyMedium) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = Pms.Accent, strokeWidth = 3.dp)
                    PmsButton(stringResource(R.string.browser_open), onClick = flow::reopenBrowser, primary = false)
                    PmsButton(stringResource(R.string.cancel), onClick = flow::changeEmail, primary = false)
                }
            }
            Step.Code -> {
                Text(stringResource(R.string.code_sent, st.email), color = Pms.TextMid, style = MaterialTheme.typography.bodyLarge)
                val label = stringResource(R.string.code_field)
                OutlinedTextField(
                    // Paste works with spaces or a dash; only digits stay, so a leading zero is never lost (it is text, not a number).
                    value = code, onValueChange = { code = it.filter(Char::isDigit).take(SignInFlow.CODE_LENGTH) }, singleLine = true,
                    label = { Text(label) }, enabled = !st.busy && !st.codeDead, isError = st.localError == LocalError.BadCode || st.error != null,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 28.sp, letterSpacing = 8.sp, fontFamily = FontFamily.Monospace, color = Pms.TextHi),
                    colors = fieldColors(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { flow.submitCode(code) }),
                )
                if (st.localError == LocalError.BadCode) Text(stringResource(R.string.code_bad), color = Pms.Error, style = MaterialTheme.typography.bodyMedium)
                val expiresIn = ((st.codeExpiresAtMs - now) / 1000).coerceAtLeast(0)
                st.attemptsLeft?.let { if (!st.codeDead && it < 5) Text(stringResource(R.string.code_attempts, it), color = Pms.TextMid, style = MaterialTheme.typography.labelMedium) }
                Text(
                    if (st.codeDead || expiresIn == 0L) stringResource(R.string.code_dead) else stringResource(R.string.code_expires, formatTime(expiresIn * 1000)),
                    color = if (st.codeDead || expiresIn == 0L) Pms.Error else Pms.TextLow, style = MaterialTheme.typography.labelMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PmsButton(stringResource(R.string.code_verify), onClick = { flow.submitCode(code) }, enabled = code.length == SignInFlow.CODE_LENGTH && !st.busy && !st.codeDead)
                    if (st.busy) CircularProgressIndicator(Modifier.size(24.dp), color = Pms.Accent, strokeWidth = 3.dp)
                }
                val wait = ((st.resendAtMs - now) / 1000).coerceAtLeast(0)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PmsButton(
                        if (wait > 0) stringResource(R.string.code_resend_in, wait.toInt()) else stringResource(R.string.code_resend),
                        onClick = flow::resend, primary = false, enabled = wait == 0L && !st.busy,
                    )
                    PmsButton(stringResource(R.string.code_change_email), onClick = flow::changeEmail, primary = false)
                }
            }
            Step.Admin -> {
                OutlinedTextField(
                    value = user, onValueChange = { user = it }, singleLine = true, label = { Text(stringResource(R.string.signin_user)) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus), colors = fieldColors(), enabled = !st.busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = pass, onValueChange = { pass = it }, singleLine = true, label = { Text(stringResource(R.string.signin_password)) },
                    modifier = Modifier.fillMaxWidth(), colors = fieldColors(), enabled = !st.busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { flow.submitAdminPassword(user, pass) }),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PmsButton(stringResource(R.string.signin_button), onClick = { flow.submitAdminPassword(user, pass) }, enabled = user.isNotBlank() && pass.isNotEmpty() && !st.busy)
                    if (st.busy) CircularProgressIndicator(Modifier.size(24.dp), color = Pms.Accent, strokeWidth = 3.dp)
                }
                PmsButton(stringResource(R.string.admin_use_code), onClick = { flow.adminPasswordChoice(false) }, primary = false)
            }
        }
        st.error?.let { Text(errorText(it), color = Pms.Error, style = MaterialTheme.typography.bodyMedium) }
        if (st.step != Step.Browser) PmsButton(stringResource(R.string.change_server), onClick = vm::cancelAuth, primary = false)
    }
}

/** Television sign-in: the code, the address and a QR code; approval happens on a signed-in phone or computer, nothing is typed here. */
@Composable
fun PairingScreen(vm: AppViewModel) {
    val p by vm.pair.collectAsState()
    val server by vm.authServer.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val focus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Pms.Bg).padding(horizontal = 64.dp, vertical = 40.dp)) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Wordmark()
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.pair_title), style = MaterialTheme.typography.displayLarge, color = Pms.TextHi)
                server?.let { Text(stringResource(R.string.signin_server, it.name + " · " + it.base.host), color = Pms.TextLow, style = MaterialTheme.typography.bodyLarge) }
                when {
                    p.denied || p.expired -> {
                        Text(stringResource(if (p.denied) R.string.pair_denied else R.string.pair_expired), color = Pms.Error, style = MaterialTheme.typography.titleLarge)
                        LaunchedEffect(p.denied, p.expired) { runCatching { focus.requestFocus() } }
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
                        val spoken = (p.userCode ?: "").replace("-", " ").toCharArray().joinToString(" ")
                        Text(
                            p.userCode ?: "", color = Pms.TextHi, fontSize = 64.sp, fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace, letterSpacing = 6.sp, modifier = Modifier.semantics { contentDescription = spoken },
                        )
                        val left = ((p.expiresAtMs - now) / 1000).coerceAtLeast(0)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(22.dp), color = Pms.Accent, strokeWidth = 3.dp)
                            Text(
                                stringResource(R.string.pair_waiting) + "  " + formatTime(left * 1000), color = Pms.TextMid, style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.semantics { contentDescription = "" },
                            )
                        }
                        Text(stringResource(R.string.pair_no_typing), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
                        p.error?.let { Text(errorText(it), color = Pms.Error, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PmsButton(stringResource(R.string.pair_cancel), vm::cancelAuth, primary = false)
                }
            }
            if (p.qrText != null && !p.denied && !p.expired) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    QrCode(p.qrText!!, 280.dp)
                    Text(stringResource(R.string.pair_scan), color = Pms.TextMid, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/** The selected server cannot be shown. Every way out keeps the other servers' sessions untouched. */
@Composable
fun RecoveryScreen(vm: AppViewModel, st: Stage.Problem, tv: Boolean) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val others = vm.servers.collectAsState().value.filter { it.instanceId != st.entry.instanceId }
    SetupFrame(tv) {
        Wordmark()
        Text(st.entry.label, style = MaterialTheme.typography.headlineMedium, color = Pms.TextHi)
        Text(st.entry.baseUrl, style = MaterialTheme.typography.bodyMedium, color = Pms.TextLow)
        when (val r = st.recovery) {
            is Recovery.Unreachable -> {
                Text(stringResource(R.string.recover_offline), color = Pms.TextHi, style = MaterialTheme.typography.titleMedium)
                Text(errorText(r.error), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                PmsButton(stringResource(R.string.retry), vm::retryBoot, focusRequester = focus)
            }
            is Recovery.SignedOut -> {
                Text(stringResource(R.string.recover_signed_out), color = Pms.TextHi, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(if (r.code == "account_suspended") R.string.recover_suspended else if (r.code == "access_expired") R.string.recover_expired else R.string.signin_revoked), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                PmsButton(stringResource(R.string.recover_sign_in), vm::reauth, focusRequester = focus)
            }
            is Recovery.IdentityChanged -> {
                Text(stringResource(R.string.recover_identity), color = Pms.Error, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.recover_identity_body), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                PmsButton(stringResource(R.string.retry), vm::retryBoot, focusRequester = focus, primary = false)
            }
            Recovery.Unsupported -> {
                Text(stringResource(R.string.recover_unsupported), color = Pms.Error, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.recover_unsupported_body), color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
                PmsButton(stringResource(R.string.retry), vm::retryBoot, focusRequester = focus, primary = false)
            }
        }
        if (others.isNotEmpty()) {
            Text(stringResource(R.string.recover_switch), color = Pms.TextLow, style = MaterialTheme.typography.labelMedium)
            others.forEach { o -> PmsButton(o.label, { vm.requestSwitch(o.instanceId) }, primary = false) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PmsButton(stringResource(R.string.servers_add), vm::addServer, primary = false)
            PmsButton(stringResource(R.string.servers_remove), { vm.removeServer(st.entry.instanceId) }, primary = false)
        }
    }
}
