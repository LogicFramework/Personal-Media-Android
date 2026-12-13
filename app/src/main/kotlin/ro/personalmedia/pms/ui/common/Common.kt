package ro.personalmedia.pms.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import ro.personalmedia.pms.R
import ro.personalmedia.pms.data.ApiException
import ro.personalmedia.pms.data.Codes

@Composable
fun errorText(e: ApiException): String = when {
    e.code == Codes.UNKNOWN_HOST -> stringResource(R.string.err_unknown_host)
    e.code == Codes.NETWORK -> stringResource(R.string.err_network)
    e.code == Codes.TIMEOUT -> stringResource(R.string.err_timeout)
    e.code == Codes.CERT -> stringResource(R.string.err_cert)
    e.code == Codes.NOT_PMS -> stringResource(R.string.err_not_pms)
    e.code == Codes.CLEARTEXT_PUBLIC -> stringResource(R.string.err_cleartext_public)
    e.code == Codes.BAD_ADDRESS -> stringResource(R.string.err_bad_address)
    e.code == Codes.BAD_RESPONSE -> stringResource(R.string.err_bad_response)
    e.code == "invalid_credentials" -> stringResource(R.string.err_invalid_credentials)
    e.code == "password_not_allowed" -> stringResource(R.string.err_password_not_allowed)
    e.code == "invalid_code" -> stringResource(R.string.err_code_invalid)
    e.code == "captcha_failed" -> stringResource(R.string.err_captcha_failed)
    e.code == "captcha_required" -> stringResource(R.string.err_captcha_required)
    e.code == "mail_not_configured" -> stringResource(R.string.err_mail_not_configured)
    e.code == "too_many_attempts" || e.status == 429 -> stringResource(R.string.err_rate_limited)
    e.code == "invitation_not_found" -> stringResource(R.string.err_invitation_not_found)
    e.code == "invitation_unreadable" -> stringResource(R.string.err_invitation_invalid)
    e.code == "transaction_expired" -> stringResource(R.string.err_transaction_expired)
    e.code == "account_suspended" -> stringResource(R.string.err_account_suspended)
    e.code == "access_expired" -> stringResource(R.string.err_access_expired)
    e.code == "access_denied" -> stringResource(R.string.err_access_denied)
    e.code == "expired" -> stringResource(R.string.err_expired)
    e.code == "pkce_mismatch" -> stringResource(R.string.err_pkce_mismatch)
    e.code == "state_mismatch" -> stringResource(R.string.err_state_mismatch)
    e.code == "unsupported_contract" -> stringResource(R.string.err_unsupported_contract)
    e.code == "instance_changed" -> stringResource(R.string.err_instance_changed)
    e.code == "device_limit_reached" -> stringResource(R.string.err_device_limit)
    e.code == "refresh_conflict" -> stringResource(R.string.err_refresh_conflict)
    e.code == "unauthenticated" -> stringResource(R.string.err_unauthenticated)
    e.code == "forbidden" -> stringResource(R.string.err_forbidden)
    e.code == "not_found" -> stringResource(R.string.err_not_found)
    e.code == "validation_failed" -> stringResource(R.string.err_validation)
    else -> stringResource(R.string.err_generic, e.code)
}

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

@Composable
fun LoadingView(modifier: Modifier = Modifier, label: String? = null) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(color = Pms.Accent)
            if (label != null) Text(label, color = Pms.TextMid, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun MessageView(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    secondary: String? = null,
    onSecondary: (() -> Unit)? = null,
    actionModifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 520.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Pms.TextHi, textAlign = TextAlign.Center)
            Text(body, style = MaterialTheme.typography.bodyLarge, color = Pms.TextMid, textAlign = TextAlign.Center)
            if (action != null && onAction != null) {
                PmsButton(action, onAction, modifier = actionModifier)
            }
            if (secondary != null && onSecondary != null) {
                PmsButton(secondary, onSecondary, primary = false)
            }
        }
    }
}

/** A drawn stand-in for a missing picture: a tinted gradient with the title's initials. */
@Composable
fun PosterPlaceholder(name: String, modifier: Modifier = Modifier) {
    val seed = name.hashCode()
    val hue = ((seed.toLong() and 0x7fffffff) % 40).toInt() + 215
    val top = Color.hsv(hue.toFloat(), 0.35f, 0.34f)
    val bottom = Color.hsv(((hue + 25) % 360).toFloat(), 0.45f, 0.18f)
    Box(modifier.background(Brush.verticalGradient(listOf(top, bottom))), contentAlignment = Alignment.Center) {
        val initials = name.split(' ', '-', ':').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "▶" }
        Text(initials, color = Color.White.copy(alpha = 0.55f), fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Clip)
    }
}

@Composable
fun Picture(url: String?, name: String, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    if (url == null) {
        PosterPlaceholder(name, modifier)
    } else {
        Box(modifier.background(Pms.SurfaceHigh)) {
            // The cache key carries the instance id: two servers can hold the same numeric id and even the same address over time.
            val key = ro.personalmedia.pms.Http.scope + "|" + url
            val request = coil3.request.ImageRequest.Builder(coil3.compose.LocalPlatformContext.current).data(url).memoryCacheKey(key).diskCacheKey(key).build()
            AsyncImage(
                model = request, contentDescription = name, contentScale = contentScale, modifier = Modifier.fillMaxSize(),
                error = null,
            )
        }
    }
}

/** QR code drawn from the matrix with a light quiet zone, so it scans on a dark screen. */
@Composable
fun QrCode(text: String, size: Dp, modifier: Modifier = Modifier) {
    val matrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0))
    }
    Box(modifier.size(size).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(Color.White).padding(size * 0.06f)) {
        Canvas(Modifier.fillMaxSize()) {
            val n = matrix.width
            val cell = this.size.width / n
            for (y in 0 until n) for (x in 0 until n) {
                if (matrix.get(x, y)) drawRect(Color(0xFF0B0D12), Offset(x * cell, y * cell), Size(cell + 0.6f, cell + 0.6f))
            }
        }
    }
}

@Composable
fun rememberContextLanguage(): String = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language

fun Modifier.clipRounded(radius: androidx.compose.ui.unit.Dp): Modifier = this.clip(androidx.compose.foundation.shape.RoundedCornerShape(radius))


fun Modifier.matchParentSizeCompat(): Modifier = this.fillMaxSize()
