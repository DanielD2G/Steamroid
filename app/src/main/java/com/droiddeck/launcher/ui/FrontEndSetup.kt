package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.core.AppLanguage
import com.droiddeck.launcher.core.DeviceSupport
import com.droiddeck.launcher.session.FullscreenMode
import com.droiddeck.launcher.R
import com.droiddeck.launcher.black.BlackLogs


internal enum class CheckState { OK, WARN, BUSY }

internal object SetupTabs {
    var openSection by mutableStateOf<SettingsSection?>(null)
}

@Composable
internal fun CheckRow(state: CheckState, title: String, detail: String?, divider: Boolean = true, detailLines: Int = 2, action: (@Composable () -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val tint = when (state) {
        CheckState.OK -> pal.good
        CheckState.WARN -> AttentionAmber
        CheckState.BUSY -> pal.signal
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth()
            .background(if (state == CheckState.WARN) AttentionAmber.copy(alpha = 0.07f) else Color.Transparent)
            .heightIn(min = 60.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(28.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f))) {
            Icon(
                when (state) {
                    CheckState.OK -> Icons.Filled.Check
                    CheckState.WARN -> Icons.Filled.PriorityHigh
                    CheckState.BUSY -> Icons.Filled.Refresh
                },
                contentDescription = when (state) {
                    CheckState.OK -> stringResource(R.string.setup_check_done)
                    CheckState.WARN -> stringResource(R.string.setup_check_warn)
                    CheckState.BUSY -> stringResource(R.string.setup_check_busy)                },
                tint = tint, modifier = Modifier.size(16.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground)
            if (detail != null) Text(detail, fontSize = 13.sp, color = colors.onSurfaceVariant, maxLines = detailLines, overflow = TextOverflow.Ellipsis)
        }
        if (action != null) action()
    }
    if (divider) Box(Modifier.fillMaxWidth().height(1.dp).background(pal.line))
}

@Composable
internal fun SetupPanel(
    s: FrontEndState,
    a: FrontEndActions,
) {
    val host = rememberMenuHost()
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val gpu = remember { com.droiddeck.launcher.gpu.GpuInfo.detect() }
    val gpuOk = gpu.tested
    val gpuName = remember { DeviceSupport.gpuName(ctx) }
    val signedIn = s.offlineAccount != null
    var editSgdbKey by remember { mutableStateOf(false) }
    if (editSgdbKey) SgdbKeyDialog(s.sgdbUserKey, onSave = { a.onSgdbKey(it); editSgdbKey = false }, onDismiss = { editSgdbKey = false })

    val tabs = SettingsSection.entries.map { stringResource(it.title) }
    var tab by rememberSaveable { mutableStateOf(SetupTabs.openSection ?: SettingsSection.OVERVIEW) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var logsRefresh by remember { mutableStateOf(0) }
    var deleteLog by remember { mutableStateOf<java.io.File?>(null) }
    LaunchedEffect(SetupTabs.openSection) {
        SetupTabs.openSection?.let { tab = it; searching = false; query = "" }
        SetupTabs.openSection = null
    }
    val sectionFocus = remember { SettingsSection.entries.map { FocusRequester() } }
    var stepped by remember { mutableStateOf(0) }
    remember { SettingsSearchHistory.load(ctx) }
    var fromHistory by remember { mutableStateOf(false) }
    val keepSearch = { if (searching && SettingsIndex.search(ctx, query).isNotEmpty()) SettingsSearchHistory.add(ctx, query) }
    val pick: (SettingsSection) -> Unit = { section -> keepSearch(); tab = section; searching = false; query = ""; if (section == SettingsSection.DEVELOPER) logsRefresh++ }
    val inputModeManager = LocalInputModeManager.current
    LaunchedEffect(stepped) {
        if (stepped > 0 && inputModeManager.inputMode == InputMode.Keyboard) focusSoon { sectionFocus[tab.ordinal] }
    }
    val checks = listOf(gpuOk, signedIn)
    val passing = checks.count { it }
    var showChecks by rememberSaveable { mutableStateOf(false) }
    val turn = { step: Int -> pick(SettingsSection.entries[(tab.ordinal + step + tabs.size) % tabs.size]); stepped++ }
    val body: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            val listing = searching && query.isNotBlank()
            val history = searching && query.isBlank() && SettingsSearchHistory.items.isNotEmpty()
            Column(modifier = Modifier.weight(1f).fillMaxWidth().pageScroll(rememberScrollState(), bottom = DeckFooterHeight).padding(bottom = 24.dp + DeckFooterHeight)) {
                if (listing) SettingsSearchResults(query, focusFirst = fromHistory, onSearched = keepSearch) { section -> pick(section) }
                else if (history) SettingsSearchHistoryList(onPick = { fromHistory = true; query = it }) { SettingsSearchHistory.clear(ctx) }
                else when (tab) {
                    SettingsSection.OVERVIEW -> {
                        val gpuCheck: @Composable (Boolean) -> Unit = { divider ->
                            CheckRow(
                                if (gpuOk) CheckState.OK else CheckState.WARN,
                                stringResource(if (gpuOk) R.string.setup_gpu_supported else R.string.setup_gpu_untested),
                                if (gpuOk) stringResource(R.string.setup_gpu_detail, gpu.displayName(ctx), gpuName)
                                else stringResource(R.string.black_gpu_untested, gpu.displayName(ctx)),
                                divider = divider,
                            )
                        }
                        val accountCheck: @Composable (Boolean) -> Unit = { divider ->
                            CheckRow(
                                if (signedIn) CheckState.OK else CheckState.WARN,
                                stringResource(R.string.setup_account),
                                s.offlineAccount?.let { if (it.isEmpty()) stringResource(R.string.setup_signed_in_unnamed) else stringResource(R.string.setup_signed_in, it) }
                                    ?: stringResource(R.string.setup_sign_in),
                                divider = divider,
                                action = if (signedIn) null else { {
                                    PrimaryButton(stringResource(R.string.deck_library_sign_in_button), fill = true, modifier = if (LocalNarrowPane.current) Modifier else Modifier.width(ControlWidth)) { com.droiddeck.launcher.stores.StoresState.signIn(ctx, com.droiddeck.launcher.stores.Store.STEAM) }
                                } },
                            )
                        }
                        val all = listOf(gpuCheck, accountCheck)
                        ReadinessCard(
                            passing, checks.size,
                            listOfNotNull(
                                gpu.displayName(ctx),
                                s.offlineAccount?.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.setup_ready_signed_in, it) },
                            ).joinToString(" · "),
                            open = showChecks, onDetails = { showChecks = !showChecks },
                        ) {
                            val shownChecks = all.filterIndexed { i, _ -> checks[i] }
                            shownChecks.forEachIndexed { i, check -> check(i < shownChecks.lastIndex) }
                        }
                        val needsAttention = all.filterIndexed { i, _ -> !checks[i] }
                        if (needsAttention.isNotEmpty()) {
                            GroupTitle(stringResource(R.string.setup_needs_you))
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                needsAttention.forEach { check ->
                                    Column(Modifier.fillMaxWidth().clip(Shape12).background(colors.surface).border(1.dp, AttentionAmber.copy(alpha = 0.5f), Shape12)) { check(false) }
                                }
                            }
                        }
                        BlackVersionsGroup()
                        AboutGroup()
                    }
                    SettingsSection.CONTROLLER -> ControllerSettings(host, s.controllerHaptics, a.onControllerHaptics)
                    SettingsSection.LAUNCHER -> {
                        val look: @Composable () -> Unit = {
                            SettingsGroup(stringResource(R.string.setup_group_look)) {
                                ChoiceRow(
                                    host, "app-scale", stringResource(R.string.setup_app_scale), stringResource(R.string.setup_app_scale_hint),
                                    com.droiddeck.launcher.core.AppUiPrefs.scales.map { percent ->
                                        percent to stringResource(
                                            if (percent == com.droiddeck.launcher.core.AppUiPrefs.DEFAULT_SCALE) R.string.setup_app_scale_default
                                            else R.string.ctrl_percent, percent,
                                        )
                                    }, s.appScale, onPick = a.onAppScale,
                                )
                                ChoiceRow(
                                    host, "launcher-orientation", stringResource(R.string.setup_launcher_orientation), null,
                                    com.droiddeck.launcher.core.AppUiPrefs.orientationOptions.map { (value, label) -> value to stringResource(label) },
                                    s.launcherOrientation, onPick = a.onLauncherOrientation,
                                )
                                ChoiceRow(
                                    host, "launcher-fullscreen", stringResource(R.string.setup_launcher_fullscreen), stringResource(R.string.setup_fullscreen_on),
                                    FullscreenMode.entries.map { it to stringResource(it.label) }, s.launcherFullscreenMode, onPick = a.onLauncherFullscreenMode,
                                )
                                ChoiceRow(
                                    host, "launcher-icon", stringResource(R.string.setup_launcher_icon), null,
                                    com.droiddeck.launcher.LauncherIcon.options.map { (style, label) -> style to stringResource(label) },
                                    s.launcherIcon, onPick = a.onLauncherIcon,
                                )
                                ToggleRow(host, "launcher-animations", stringResource(R.string.setup_animations), null,
                                    s.animationsEnabled, onChange = a.onAnimationsEnabled)
                            }
                        }
                        val sound: @Composable () -> Unit = {
                            SettingsGroup(stringResource(R.string.setup_group_sound)) {
                                LanguageRow(host, s.language, a.onLanguage)
                                ToggleRow(host, "ui-sounds", stringResource(R.string.setup_ui_sounds), stringResource(R.string.setup_ui_sounds_hint), s.uiSounds) { a.onUiSounds(it) }
                            }
                        }
                        val art: @Composable () -> Unit = {
                            SettingsGroup(stringResource(R.string.setup_group_art)) {
                                ToggleRow(host, "added-art", stringResource(R.string.mode_added_art), stringResource(R.string.mode_added_art_hint), s.addedGamesArt) { a.onAddedGamesArt(it) }
                                ActionRow(
                                    stringResource(R.string.mode_sgdb_key), if (s.sgdbUserKey) stringResource(R.string.mode_sgdb_key_yours) else null,
                                    stringResource(R.string.mode_sgdb_edit), onClick = { editSgdbKey = true },
                                )
                            }
                        }
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            if (maxWidth >= 840.dp && !LocalNarrowPane.current) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                                Column(Modifier.weight(1f)) { look() }
                                Column(Modifier.weight(1f)) { sound(); art() }
                            } else Column { look(); sound(); art() }
                        }
                    }
                    SettingsSection.DEVELOPER -> {
                        var manageLogs by rememberSaveable { mutableStateOf(false) }
                        SettingsGroup(stringResource(R.string.dev_tools_title)) {
                            ToggleRow(host, "developer-tools", stringResource(R.string.dev_tools_show), stringResource(R.string.dev_tools_hint), DeveloperTools.on) {
                                DeveloperTools.set(ctx, it)
                            }
                            if (DeveloperTools.on) ToggleRow(host, "agent-commands", stringResource(R.string.setup_agent_commands), stringResource(R.string.setup_agent_commands_hint), s.agentCommands) { a.onAgentCommands() }
                            if (DeveloperTools.on && ctx.packageName == DeviceReservation.STANDARD) ActionRow(
                                stringResource(R.string.reservations_title), stringResource(R.string.reservations_hint),
                                stringResource(R.string.reservations_manage),
                                onClick = { ctx.startActivity(android.content.Intent(ctx, ReservationActivity::class.java)) },
                            )
                        }
                        SettingsGroup(stringResource(R.string.dev_group_log_files)) {
                            ActionRow(stringResource(R.string.setup_latest_logs), stringResource(R.string.drawer_logs_hint), stringResource(R.string.drawer_share_logs), { a.onShareLog(null) },
                                progress = BlackLogs.progress)
                            ActionRow(
                                stringResource(R.string.setup_saved_logs), stringResource(R.string.dev_log_manage_hint),
                                stringResource(if (manageLogs) R.string.common_close else R.string.setup_manage),
                                onClick = { manageLogs = !manageLogs },
                            )
                            if (manageLogs) {
                                Text(stringResource(R.string.setup_log_sessions), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                                val logs = remember(ctx, logsRefresh) { BlackLogs.list(ctx) }
                                if (logs.isEmpty()) {
                                    Text(stringResource(R.string.setup_log_empty), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                                }
                                logs.forEach { log ->
                                    val active = BlackLogs.inUse(log)
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                                        Text(log.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val at = java.util.Date(log.lastModified())
                                        Text(
                                            stringResource(R.string.setup_log_size_date, android.text.format.Formatter.formatShortFileSize(ctx, log.length()),
                                                "${android.text.format.DateFormat.getDateFormat(ctx).format(at)} ${android.text.format.DateFormat.getTimeFormat(ctx).format(at)}"),
                                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        if (active) Text(stringResource(R.string.setup_log_current), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            SecondaryButton(stringResource(R.string.setup_log_share), enabled = BlackLogs.progress == null, compact = true, modifier = Modifier.weight(1f)) { a.onShareLog(log) }
                                            SecondaryButton(stringResource(R.string.setup_log_save), enabled = BlackLogs.progress == null, compact = true, modifier = Modifier.weight(1f)) { a.onSaveLog(log) }
                                            SecondaryButton(stringResource(R.string.setup_log_delete), compact = true, enabled = !active, modifier = Modifier.weight(1f)) { deleteLog = log }
                                        }
                                    }
                                    androidx.compose.material3.HorizontalDivider()
                                }
                                ActionRow(stringResource(R.string.setup_saved_logs_hint, BlackLogs.KEEP),
                                    null, stringResource(R.string.setup_clear_logs),
                                    onClick = { a.onClearLogs { logsRefresh++ } })
                            }
                        }
                        SettingsGroup(stringResource(R.string.dev_group_reset)) {
                            ActionRow(stringResource(R.string.setup_reset_settings), stringResource(R.string.setup_reset_settings_hint),
                                stringResource(R.string.setup_reset_settings_button), a.onResetSettings)
                        }
                    }
                    SettingsSection.DISPLAY -> DisplaySettings(host)
                    SettingsSection.DOWNLOADS -> DownloadSettings(host, s, a)
                    SettingsSection.STORAGE -> {
                        StoragePanel(s, a)
                        LibrarySettings(host, s.library, a.library)
                    }
                }
            }
        }
    }
    val search: @Composable (Modifier) -> Unit = { m ->
        SettingsPillSearch(
            m, searching, query, { query = it; fromHistory = false },
            onOpen = { searching = true }, onClose = { keepSearch(); searching = false; query = "" },
            keepOpen = SettingsSearchHistory.items.isNotEmpty(), onSearch = keepSearch,
        )
    }
    DeckSettingsLayout(tab, sectionFocus, attention = setupNeedsAttention(s), searching = searching, onPick = pick, onStep = { turn(it) }, search = search, content = body)
    deleteLog?.let { log ->
        ConfirmDialog(stringResource(R.string.setup_log_delete_title), stringResource(R.string.setup_log_delete_message, log.name), stringResource(R.string.setup_log_delete),
            onConfirm = { a.onDeleteLog(log) { logsRefresh++ } }, onDismiss = { deleteLog = null })
    }
}

@Composable
internal fun ReadinessCard(
    passing: Int, total: Int, line: String, open: Boolean, onDetails: () -> Unit, title: String? = null, ready: Boolean = passing == total,
    checks: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).card()) {
        Row(
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            val tint = if (ready) pal.good else AttentionAmber
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(52.dp)) {
                androidx.compose.material3.CircularProgressIndicator(
                    progress = { passing / total.toFloat().coerceAtLeast(1f) }, strokeWidth = 4.dp,
                    color = tint, trackColor = tint.copy(alpha = 0.18f), modifier = Modifier.size(52.dp),
                )
                Text("$passing/$total", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.onBackground)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title ?: stringResource(if (ready) R.string.setup_ready else R.string.setup_not_ready),
                    fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.onBackground,
                )
                if (line.isNotEmpty()) Text(line, fontSize = 13.sp, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (passing > 0) SecondaryButton(stringResource(if (open) R.string.common_hide else R.string.setup_details), compact = true, onClick = onDetails)
        }
        AnimatedVisibility(open, enter = expandVertically(Motion.sp(1f)) + fadeIn(Motion.sp(1f)), exit = shrinkVertically(Motion.sp(1f)) + fadeOut(Motion.sp(1f))) {
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(pal.line))
                checks()
            }
        }
    }
}

@Composable
private fun LanguageRow(host: MenuHost, chosen: String, onPick: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val systemName = AppLanguage.displayName(AppLanguage.system(context))
    val systemLabel = stringResource(R.string.setup_language_system, systemName)
    SettingsRow(stringResource(R.string.setup_language), stringResource(R.string.setup_language_hint)) {
        Box {
            ValueChip(if (chosen == AppLanguage.SYSTEM) stringResource(R.string.setup_language_system_short) else AppLanguage.nativeName(chosen),
                host.open == "language") { host.open = if (host.open == "language") null else "language" }
            AnchoredMenu(host.open == "language", onDismiss = { if (host.open == "language") host.open = null }, title = stringResource(R.string.setup_language)) { firstItemFocus ->
                MenuItem(systemLabel, checked = chosen == AppLanguage.SYSTEM, focusRequester = firstItemFocus.takeIf { chosen !in AppLanguage.supported }) {
                    host.open = null
                    onPick(AppLanguage.SYSTEM)
                }
                AppLanguage.supported.forEach { tag ->
                    MenuItem(AppLanguage.nativeName(tag), checked = chosen == tag, focusRequester = firstItemFocus.takeIf { chosen == tag }) {
                        host.open = null
                        onPick(tag)
                    }
                }
            }
        }
    }
}
