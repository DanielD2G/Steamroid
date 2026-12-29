package com.droiddeck.launcher.steam

import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import com.droiddeck.launcher.ui.entrance
import com.droiddeck.launcher.ui.DialogChoice
import com.droiddeck.launcher.ui.DeckSpinner
import com.droiddeck.launcher.ui.DeckDialogStage
import com.droiddeck.launcher.ui.DeckColors
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.black.BlackHost
import com.droiddeck.launcher.steam.SteamSignIn.Confirm
import com.droiddeck.launcher.steam.SteamSignIn.State
import com.droiddeck.launcher.steam.SteamSignIn.Why
import com.droiddeck.launcher.ui.DroidDeckTheme
import com.droiddeck.launcher.ui.PrimaryButton
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay

/** Signs in to Steam: a code to scan with Steam's phone app, or the name and password. Opens the game it was asked for next. */
class SteamSignInActivity : ComponentActivity() {
    private var scanning = false
    private var renewals = 5

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        com.droiddeck.launcher.ui.EdgeBack.install(window) { onBackPressedDispatcher.onBackPressed() }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // A screen Android brings back shows the attempt that is still going.
        if (saved == null || SteamSignIn.state.value == State.Idle) SteamSignIn.scan(this)
        setContent {
            DroidDeckTheme {
                val state by SteamSignIn.state.collectAsState()
                LaunchedEffect(state) {
                    // Steam gives up on a code nobody scanned after a few minutes; the screen shows the next one.
                    if (scanning && state == State.Failed(Why.EXPIRED) && renewals-- > 0) SteamSignIn.scan(this@SteamSignInActivity)
                    if (state is State.Scan) scanning = true else if (state !is State.Connecting) scanning = false
                    if (state !is State.SignedIn) return@LaunchedEffect
                    delay(SHOWN_MS)
                    intent.getStringExtra(EXTRA_GAME)?.let { BlackHost.play(this@SteamSignInActivity, it) }
                    finish()
                }
                SteamSignInScreen(state, onScan = { SteamSignIn.scan(this) }, onPassword = { name, password ->
                    SteamSignIn.password(this, name, password.toByteArray())
                }, onCode = SteamSignIn::code, onClose = ::finish)
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) SteamSignIn.cancel()
        super.onDestroy()
    }

    companion object {
        private const val SHOWN_MS = 1_200L
        private const val EXTRA_GAME = "game"

        fun open(context: Context, game: String? = null) = context.startActivity(
            Intent(context, SteamSignInActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_GAME, game))
    }
}

@Composable
internal fun SteamSignInScreen(
    state: State, onScan: () -> Unit, onPassword: (String, String) -> Unit, onCode: (String, Confirm) -> Unit, onClose: () -> Unit,
) {
    var typing by remember { mutableStateOf(false) }
    Box(Modifier.background(DeckColors.page).safeDrawingPadding().imePadding()) {
        DeckDialogStage(width = 780.dp) {
            val code = state as? State.Scan
            val text: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier.testTag("steam-sign-in"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(stringResource(R.string.steam_sign_in_title), fontSize = 28.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold, color = DeckColors.white)
                    when {
                        state is State.SignedIn -> Note(stringResource(R.string.steam_sign_in_done, state.account.name))
                        state is State.Waiting -> Confirmation(state, onCode)
                        state is State.Failed -> Note(stringResource(state.why.text), problem = true)
                        typing -> Unit
                        code != null -> Note(stringResource(if (code.scanned) R.string.steam_sign_in_scanned else R.string.steam_sign_in_scan))
                    }
                    if (typing && (state !is State.Waiting && state !is State.SignedIn)) NameAndPassword(busy = state == State.Connecting, onPassword)
                    if (state !is State.SignedIn) Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state is State.Failed && !typing) DialogChoice(stringResource(R.string.store_try_again), onClick = onScan)
                        val first = remember { FocusRequester() }
                        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
                        DialogChoice(stringResource(if (typing) R.string.steam_sign_in_use_code else R.string.steam_sign_in_use_password), Modifier.focusRequester(first)) {
                            typing = !typing
                            if (!typing) onScan()
                        }
                        DialogChoice(stringResource(R.string.common_cancel), onClick = onClose)
                    }
                }
            }
            val picture: @Composable () -> Unit = {
                if (!typing && code != null) QrCode(code.url, Modifier.size(270.dp).entrance(1, code.url))
                else if (state == State.Connecting || state == State.Idle) Box(Modifier.size(if (typing) 60.dp else 270.dp), contentAlignment = Alignment.Center) { DeckSpinner() }
            }
            if (LocalConfiguration.current.screenWidthDp >= 640) Row(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) { text(Modifier.weight(1f)); picture() }
            else { text(Modifier); picture() }
        }
    }
}

@Composable
private fun Note(text: String, problem: Boolean = false) = Text(
    text, fontSize = 15.sp, lineHeight = 22.sp,
    color = if (problem) MaterialTheme.colorScheme.error else DeckColors.text,
)

@Composable
private fun NameAndPassword(busy: Boolean, onPassword: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val ready = !busy && name.isNotBlank() && password.isNotEmpty()
    fun send() { if (ready) onPassword(name, password) }
    OutlinedTextField(name, { name = it }, Modifier.widthIn(max = 420.dp).fillMaxWidth().testTag("steam-name"), singleLine = true,
        label = { Text(stringResource(R.string.steam_sign_in_name)) }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next))
    OutlinedTextField(password, { password = it }, Modifier.widthIn(max = 420.dp).fillMaxWidth().testTag("steam-password"), singleLine = true,
        label = { Text(stringResource(R.string.steam_sign_in_password)) }, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { send() }))
    PrimaryButton(stringResource(R.string.steam_sign_in_title), enabled = ready, main = true, modifier = Modifier.testTag("steam-send"), onClick = ::send)
}

@Composable
private fun Confirmation(state: State.Waiting, onCode: (String, Confirm) -> Unit) {
    val kind = listOf(Confirm.APP_CODE, Confirm.EMAIL_CODE).firstOrNull { it in state.by }
    Note(stringResource(when {
        Confirm.APP in state.by -> R.string.steam_sign_in_approve
        kind == Confirm.EMAIL_CODE -> R.string.steam_sign_in_mail_code
        kind == Confirm.APP_CODE -> R.string.steam_sign_in_app_code
        Confirm.EMAIL in state.by -> R.string.steam_sign_in_mail
        else -> R.string.steam_sign_in_waiting
    }))
    if (kind == null) return
    var code by remember { mutableStateOf("") }
    if (state.wrongCode) Note(stringResource(R.string.steam_sign_in_wrong_code), problem = true)
    fun send() { if (code.length >= CODE_LENGTH) { onCode(code, kind); code = "" } }
    OutlinedTextField(code, { code = it.uppercase().filter(Char::isLetterOrDigit).take(CODE_LENGTH) }, Modifier.widthIn(max = 200.dp).testTag("steam-code"),
        singleLine = true, label = { Text(stringResource(R.string.steam_sign_in_code)) },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { send() }))
    PrimaryButton(stringResource(R.string.steam_sign_in_send), enabled = code.length >= CODE_LENGTH, main = true, onClick = ::send)
}

private const val CODE_LENGTH = 5

private val Why.text: Int get() = when (this) {
    Why.WRONG_PASSWORD -> R.string.steam_sign_in_wrong_password
    Why.EXPIRED -> R.string.steam_sign_in_expired
    Why.REFUSED -> R.string.steam_sign_in_refused
    Why.TOO_MANY_ATTEMPTS -> R.string.steam_sign_in_too_many
    Why.CONNECTION -> R.string.black_no_connection
    Why.OTHER -> R.string.steam_sign_in_failed
}

/** Black on white with its margin, whatever the theme: a phone's camera does not read it otherwise. */
@Composable
private fun QrCode(text: String, modifier: Modifier) {
    val code = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0)) }
    Box(modifier.background(Color.White, RoundedCornerShape(4.dp)).padding(18.dp)) {
        Canvas(Modifier.fillMaxSize().testTag("steam-qr")) {
            val module = size.minDimension / code.width
            // Half a pixel more, so no line shows between modules.
            for (y in 0 until code.height) for (x in 0 until code.width)
                if (code[x, y]) drawRect(Color.Black, Offset(x * module, y * module), Size(module + 0.5f, module + 0.5f))
        }
    }
}
