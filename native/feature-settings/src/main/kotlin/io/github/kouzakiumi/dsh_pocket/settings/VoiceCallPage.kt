package io.github.kouzakiumi.dsh_pocket.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun VoiceCallDialog(
    strings: L10n, voice: VoiceSession, title: String, session: suspend () -> NativeChatSession?,
    reducedMotion: Boolean = false, requests: @Composable () -> Unit = {}, onDismiss: () -> Unit,
) = key(voice) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val conversation by rememberUpdatedState(session)
    val dismiss by rememberUpdatedState(onDismiss)
    val call = remember { VoiceCallController(scope, strings, voice, title) { conversation() } }
    var permission by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permission?.complete(voice.app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    DisposableEffect(call, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> call.backgrounded()
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> call.resumed()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            permission?.cancel()
            call.hangUp()
        }
    }
    LaunchedEffect(call) {
        call.start { background ->
            val wanted = buildList {
                if (voice.app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                    add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33 && background &&
                    voice.app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (wanted.isEmpty()) true else {
                val answer = CompletableDeferred<Boolean>()
                permission = answer
                try {
                    launcher.launch(wanted.toTypedArray())
                    answer.await()
                } finally { permission = null }
            }
        }
    }
    LaunchedEffect(call.ended) {
        val why = call.ended ?: return@LaunchedEffect
        delay(if (why == CallEnd.HungUp) 380 else 2600)
        dismiss()
    }
    Dialog(onDismissRequest = call::hangUp, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false,
        securePolicy = SecureFlagPolicy.SecureOn,
    )) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window, call.ended) {
            if (call.ended == null) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
        var settings by remember { mutableStateOf(false) }
        var transcript by remember { mutableStateOf(false) }
        VoiceCallPage(strings, title, call.phase, call.ended, call.muted, call.speaker, call.choices,
            call.since, call.heard, call.caption, call.error, reducedMotion, { call.level },
            call::toggleMute, call::hangUp, call::toggleSpeaker, call::skip, { transcript = true }, { settings = true }, requests)
        if (call.ended == null) {
            if (transcript) CallTranscript(strings, call.turns) { transcript = false }
            if (settings) VoiceCallSettings(strings, voice, call.choices, call::skip) { settings = false }
            call.prompt?.let { prompt ->
                DshConfirmDialog(prompt.title, prompt.detail, strings.commonContinue, strings.commonCancel,
                    { prompt.answer.complete(true) }, { prompt.answer.complete(false) })
            }
        }
    }
}

private fun L10n.callStatus(phase: CallPhase, end: CallEnd?, muted: Boolean): String {
    if (end != null) return when (end) {
        CallEnd.Permission -> speechCallEndPermission
        CallEnd.Microphone -> speechCallEndMicrophone
        CallEnd.NoRecognizer -> speechCallEndNoRecognizer
        CallEnd.Background -> speechCallEndBackground
        CallEnd.Failed -> speechCallEndFailed
        CallEnd.HungUp -> speechCallEnded
    }
    if (muted && phase != CallPhase.Speaking && phase != CallPhase.Thinking) return speechCallMuted
    return when (phase) {
        CallPhase.Starting -> speechCallStarting
        CallPhase.Listening -> speechCallListening
        CallPhase.Hearing -> speechCallHearing
        CallPhase.Thinking -> speechCallThinking
        CallPhase.Speaking -> speechCallSpeaking
        CallPhase.Ended -> speechCallEnded
    }
}

@Composable
internal fun VoiceCallPage(
    s: L10n, title: String, phase: CallPhase, end: CallEnd?, muted: Boolean, speaker: Boolean,
    choices: CallChoices, since: Long, heard: String, caption: String, error: String?, still: Boolean,
    level: () -> Float, mute: () -> Unit, hangUp: () -> Unit, route: () -> Unit, skip: () -> Unit,
    transcript: () -> Unit, settings: () -> Unit, requests: @Composable () -> Unit,
) {
    val dark = MaterialTheme.colorScheme.background.luminanceForCall() < .5f || choices.backdrop == "image"
    val ink = if (dark) Color.White else Color(0xff102239)
    val glass = ink.copy(alpha = if (dark) .105f else .075f)
    val status = s.callStatus(phase, end, muted)
    val warn = if (dark) Color(0xffffcda9) else Color(0xff953900)
    val live = end == null
    Box(Modifier.fillMaxSize().testTag("voice-call-page")) {
        CallBackdrop(choices, dark)
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CallKey("call-transcript", 0xe09a, s.speechCallTranscript, 40, live, ink, glass, transcript)
                Row(Modifier.weight(1f).height(40.dp).background(glass, CircleShape).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    if (since > 0) {
                        CallClock(since, live, ink)
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(title.ifBlank { s.speechCallTile }, Modifier.testTag("call-title"), color = ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                }
                CallKey("call-backdrop", 0xe03c, s.speechCallSettings, 40, live, ink, glass, settings)
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val key = if (phase == CallPhase.Speaking) Modifier.clickable(role = Role.Button,
                    onClickLabel = s.speechCallSkipHint, onClick = skip) else Modifier
                CallLight(choices.visual, phase, muted, level, still, Modifier.sizeIn(maxWidth = 340.dp,
                    maxHeight = 340.dp).fillMaxWidth(.86f).aspectRatio(1f).testTag("call-light").then(key))
            }
            Column(Modifier.weight(1f, fill = false).widthIn(max = 560.dp).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(status, Modifier.testTag("call-status").semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (!live && end != CallEnd.HungUp) warn else ink, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium)
                if (live) {
                    Column(Modifier.fillMaxWidth().testTag("call-captions")
                        .clickable(enabled = heard.isNotEmpty(), onClickLabel = s.speechCallTranscriptHint, onClick = transcript)
                        .padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (heard.isNotEmpty()) Text(heard, Modifier.padding(top = 14.dp), textAlign = TextAlign.Center,
                            color = ink.copy(alpha = .72f), fontSize = 15.sp, lineHeight = 23.sp)
                        if (error != null || caption.isNotEmpty()) Text(error ?: caption, Modifier.padding(top = 12.dp)
                            .testTag(if (error == null) "call-reply" else "call-error"),
                            color = if (error != null) warn else ink, textAlign = TextAlign.Center,
                            fontSize = 18.sp, lineHeight = 28.sp)
                    }
                }
            }
            if (live) Box(Modifier.heightIn(max = 225.dp)) { requests() }
            Row(Modifier.padding(top = 22.dp, bottom = 24.dp).fillMaxWidth(),
                verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceEvenly) {
                CallKey("call-mute", if (muted) 0xe0eb else 0xe016, if (muted) s.speechCallUnmute else s.speechCallMute,
                    62, live, ink, glass, mute, muted)
                CallKey("call-hang-up", 0xe0ea, s.speechCallHangUp, 74, live, ink, Color(0xffeb4048), hangUp)
                CallKey("call-speaker", if (speaker) 0xe0e8 else 0xe0ec,
                    if (speaker) s.speechCallSpeakerOn else s.speechCallEarpiece, 62, live, ink, glass, route, speaker)
            }
        }
    }
}

private fun Color.luminanceForCall() = .2126f * red + .7152f * green + .0722f * blue

@Composable
private fun CallClock(since: Long, live: Boolean, ink: Color) {
    var elapsed by remember(since) { mutableLongStateOf(0L) }
    LaunchedEffect(live, since) {
        while (live) {
            elapsed = (SystemClock.elapsedRealtime() - since).coerceAtLeast(0L) / 1000
            delay(1000)
        }
    }
    Text(String.format(Locale.ROOT, "%02d:%02d", elapsed / 60, elapsed % 60), color = ink.copy(alpha = .78f),
        maxLines = 1, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun CallKey(
    tag: String, icon: Int, label: String, size: Int, enabled: Boolean, ink: Color, fill: Color,
    onClick: () -> Unit, active: Boolean = false,
) {
    val assets = LocalContext.current.assets
    val family = remember(assets) { DshBundledFontLoader.loadBundledFontFamily(assets, FontResolver.FAMILY_DSH_ICONS) }
    val iconSize = with(LocalDensity.current) { (if (size == 40) 18 else if (size == 74) 31 else 24).dp.toSp() }
    Column(Modifier.widthIn(min = 48.dp, max = 102.dp).clip(RoundedCornerShape(30.dp))
        .testTag(tag).semantics { contentDescription = label }.clickable(enabled, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size.dp).background(if (active) ink else fill, CircleShape)
            .border(1.dp, ink.copy(alpha = .13f), CircleShape), contentAlignment = Alignment.Center) {
            val color = if (size == 74) Color.White else if (!active) ink else
                if (ink == Color.White) Color(0xff102239) else Color.White
            Text(icon.toChar().toString(), Modifier.clearAndSetSemantics {}, fontFamily = family, fontSize = iconSize,
                lineHeight = iconSize, color = color)
        }
        if (size > 40) Text(label, Modifier.padding(top = 10.dp).clearAndSetSemantics {}, color = ink, fontSize = 13.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CallTranscript(s: L10n, turns: List<CallTurn>, close: () -> Unit) {
    DshBottomSheet(close, title = s.speechCallTranscript) {
        val count = turns.size
        val state = rememberLazyListState(initialFirstVisibleItemIndex = (count - 1).coerceAtLeast(0))
        var previousCount by remember(state) { mutableIntStateOf(count) }
        SideEffect {
            // Inspect the previous layout before the appended row makes the list scrollable again.
            if (count > previousCount && !state.isScrollInProgress && !state.canScrollForward) {
                state.requestScrollToItem(count - 1)
            }
            previousCount = count
        }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.76f).testTag("call-transcript-rows"), state = state,
            contentPadding = PaddingValues(horizontal = DshSheetGutter, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (count == 0) item { Text(s.speechCallTranscriptEmpty) }
            items(count) { index ->
                val turn = turns[index]
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(turn.you, Modifier.align(Alignment.End)
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(16.dp)).padding(12.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                    if (turn.answer.isNotEmpty()) Text(turn.answer)
                    if (turn.cut) Text(s.speechCallTranscriptCut, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
