package io.github.kouzakiumi.dsh_pocket.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A loader is supplied by the authenticated session, the inline data block or a checked plugin asset. */
class ChatPictureSource(val name: String, val caption: String? = null, val load: suspend () -> ByteArray)

class ChatPicture internal constructor(val bitmap: ImageBitmap, val fileName: String?, val original: ByteArray?)

internal fun pictureFileName(name: String, type: String): String {
    val safe = name.substringAfterLast('/').substringAfterLast('\\').filterNot {
        it.isISOControl() || it.category == CharCategory.FORMAT || it in ":*?\"<>|"
    }.trim('.',' ')
    return imageFileName(safe, type)
}

internal suspend fun loadPicture(source: ChatPictureSource, side: Int = MaxChatImageSide): ChatPicture = withContext(Dispatchers.IO) {
    val bytes = source.load()
    require(bytes.size in 1..MaxChatImagesTotalBytes)
    val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info)
    require(info.outWidth in 1..16384 && info.outHeight in 1..16384 && info.outWidth.toLong() * info.outHeight <= 40_000_000L)
    val bitmap = checkNotNull(decodeUpright(bytes, side)).asImageBitmap()
    val type = sniffImageType(bytes)
    ChatPicture(bitmap, type?.let { pictureFileName(source.name, it) }, bytes.takeIf { type != null })
}

internal class ChatPictureSelection(val pictures: List<ChatPictureSource>, val initial: Int, val menu: Boolean = false)

internal val LocalChatPictures = compositionLocalOf<((ChatPictureSelection) -> Unit)?> { null }

/** The dialog must survive disposal of a scrolled-off bubble, but never outlive its registration. */
@Composable
internal fun rememberPictureOpener(owner: Any, loader: Any?, strings: L10n?): (ChatPictureSelection) -> Unit {
    val open = remember(owner, loader, LocalChatWorkspacePictures.current) { mutableStateOf<ChatPictureSelection?>(null) }
    open.value?.let { selected ->
        key(selected) {
            if (selected.menu) {
                val actions = LocalVisualImageActions.current
                if (strings != null && actions != null) {
                    PictureMenu(selected.pictures[selected.initial], null, strings, actions) { open.value = null }
                }
            } else ChatPictureGallery(selected.pictures, selected.initial, strings, onDismiss = { open.value = null })
        }
    }
    return remember(open) { { choice: ChatPictureSelection -> open.value = choice } }
}

/** Holding a sent thumbnail uses the gallery's original-byte actions without opening the pager. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PictureMenu(
    source: ChatPictureSource, loaded: ChatPicture?, strings: L10n, actions: VisualImageActions, close: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    val result by produceState<Result<ChatPicture>?>(loaded?.let { Result.success(it) }, source, attempt) {
        if (loaded == null) {
            value = null
            value = try {
                Result.success(loadPicture(source))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                Result.failure(failure)
            }
        }
    }
    DshBottomSheet(onDismissRequest = close, title = source.name, closeContentDescription = strings.commonClose) {
        val picture = result?.getOrNull()
        when {
            result == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            picture == null -> DshSettingsRow(strings.commonRetry, subtitle = strings.viewArtifactImageFailed,
                showChevron = false, onClick = { attempt++ })
            else -> {
                Image(picture.bitmap, source.name, Modifier.align(Alignment.CenterHorizontally)
                    .size(96.dp).testTag("attachment-action-preview"), contentScale = ContentScale.Fit)
                DshSettingsRow(strings.chatSaveToPhotos, Modifier.testTag("attachment-action-save"),
                    showChevron = false, onClick = { close(); actions.original(true, picture) })
                DshSettingsRow(strings.commonShare, Modifier.testTag("attachment-action-share"),
                    showChevron = false, onClick = { close(); actions.original(false, picture) })
            }
        }
    }
}

@Composable
internal fun TimelinePictureScope(owner: ChatTimelineState, loader: Any?, strings: L10n?,
    reader: (() -> Unit)?, diffOwner: Any?, current: (() -> Boolean)?, content: @Composable () -> Unit) {
    val open = rememberPictureOpener(owner, loader, strings)
    val diff = LocalDiffSelection.current ?: if (diffOwner != null && strings != null) {
        rememberTimelineDiff(diffOwner, strings, current)
    } else null
    val cache = remember(owner, loader, LocalChatWorkspacePictures.current) { TimelineMarkdownCache() }
    CompositionLocalProvider(LocalChatPictures provides open, LocalChatReader provides reader, LocalDiffSelection provides diff,
        LocalTimelineMarkdown provides cache) { ChatTextScale(content) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatPictureGallery(
    pictures: List<ChatPictureSource>, initial: Int, strings: L10n?, plugin: Boolean = false,
    onDismiss: () -> Unit,
) {
    if (pictures.isEmpty()) return
    val pager = rememberPagerState(initialPage = initial.coerceIn(pictures.indices)) { pictures.size }
    val index = pager.currentPage
    val picture = pictures[index]
    val actions = LocalVisualImageActions.current
    val feedback = LocalDshFeedback.current
    val decoded = remember(pictures) { mutableStateMapOf<Int, ChatPicture>() }
    var controls by remember { mutableStateOf(true) }
    var menu by remember(index) { mutableStateOf<ChatPicture?>(null) }
    var zoomed by remember(index) { mutableStateOf(false) }
    var previous by remember { mutableIntStateOf(index) }
    LaunchedEffect(index) {
        if (previous != index) feedback.emit(DshBeat.Tick)
        previous = index
    }
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).testTag("attachment-gallery")) {
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed) { page ->
                val item = pictures[page]
                var attempt by remember(item) { mutableIntStateOf(0) }
                key(item, attempt) {
                    val result by produceState<Result<ChatPicture>?>(null) {
                        value = try {
                            Result.success(loadPicture(item).also { decoded[page] = it })
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (failure: Exception) {
                            Result.failure(failure)
                        }
                    }
                    DisposableEffect(Unit) { onDispose { decoded.remove(page) } }
                    val shown = result?.getOrNull()
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        when {
                            result == null -> CircularProgressIndicator(color = Color.White)
                            shown == null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(strings?.viewArtifactImageFailed ?: item.name, color = Color.White)
                                if (strings != null) Button(onClick = { attempt++ }) { Text(strings.commonRetry) }
                            }
                            else -> key(index == page) {
                                ZoomableMediaImage(
                                    onTap = { if (plugin) controls = !controls else onDismiss() },
                                    tapWhenZoomed = plugin,
                                    onZoomChanged = { if (index == page) zoomed = it },
                                    onLongPress = if (actions != null && strings != null && page == index) ({ menu = shown }) else null,
                                ) {
                                    Image(shown.bitmap, item.name, Modifier.fillMaxSize().testTag("attachment-picture-$page"),
                                        contentScale = ContentScale.Fit)
                                }
                            }
                        }
                    }
                }
            }
            if (controls) {
                val selected = decoded[index]
                Row(Modifier.align(Alignment.TopCenter).safeDrawingPadding().fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconButton(modifier = Modifier.background(Color.Black.copy(alpha = .6f), CircleShape), onClick = onDismiss) {
                        ChatGlyph(if (plugin) 0xe000 else 0xe002,
                            if (plugin) strings?.commonBack else strings?.commonClose, color = Color.White)
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (pictures.size > 1) Text("${index + 1} / ${pictures.size}", Modifier.testTag("attachment-gallery-page"),
                            color = Color.White, style = MaterialTheme.typography.bodyMedium)
                        if (picture.name.isNotBlank()) Text(picture.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = Color.White.copy(alpha = .75f), style = MaterialTheme.typography.bodySmall)
                    }
                    if (actions != null && strings != null) {
                        IconButton(enabled = selected != null && !pager.isScrollInProgress, onClick = {
                            if (selected != null) actions.original(true, selected)
                        }) { ChatGlyph(0xe02d, strings.chatSaveToPhotos, color = Color.White) }
                        if (plugin) IconButton(enabled = selected != null && !pager.isScrollInProgress, onClick = {
                            if (selected != null) actions.original(false, selected)
                        }) { ChatGlyph(0xe020, strings.commonShare, color = Color.White) }
                    } else Spacer(Modifier.size(48.dp))
                }
                picture.caption?.let {
                    Text(it, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp), color = Color.White)
                }
            }
        }
        val held = menu
        if (held != null && actions != null && strings != null) {
            PictureMenu(picture, held, strings, actions) { menu = null }
        }
    }
}
