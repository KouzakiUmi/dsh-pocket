package io.github.kouzakiumi.dsh_pocket.settings

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject

// The picker grants access only to the chosen content. Bound the input and the
// decoded image, and strip the original filename and camera metadata before upload.
private suspend fun forumImage(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
    require(uri.scheme == "content")
    val max = 12 * 1024 * 1024
    val bytes = checkNotNull(context.contentResolver.openInputStream(uri)).use { source ->
        val out = ByteArrayOutputStream()
        val block = ByteArray(32 * 1024)
        while (true) {
            ensureActive()
            val count = source.read(block)
            if (count < 0) break
            require(count > 0 && out.size() + count <= max)
            out.write(block, 0, count)
        }
        out.toByteArray()
    }
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    require(options.outWidth in 1..16384 && options.outHeight in 1..16384 &&
        options.outWidth.toLong() * options.outHeight <= 48_000_000)
    options.inJustDecodeBounds = false
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 2048) {
        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
    }
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
    try {
        val stream = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream))
        stream.toByteArray()
    } finally { bitmap.recycle() }
}

private enum class ForumPrompt { Image, Send }

@Composable
internal fun ForumComposer(
    api: ForumApi, s: L10n, site: JsonObject, draft: ForumDraft, onBack: () -> Unit,
    onPublishedReply: (JsonObject) -> Unit = {}, posted: (Long?) -> Unit,
) = key(api, draft) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val topic = draft.topic
    val reply = draft.reply
    val categories = remember(site) { site.writableCategories() }
    val caption = when {
        topic == null -> s.remoteForumNewTopic
        reply == null -> topic.info.forumTitle()
        else -> s.remoteForumReplyCaption(reply.field("username").orEmpty(), topic.info.forumTitle())
    }
    val action = if (topic == null) s.remoteForumPublish else s.commonReply
    val initial = remember { forumDrafts.saved(api, topic?.id) }
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var category by remember { mutableStateOf(initial?.category ?: draft.category) }
    var editor by remember {
        val text = initial?.body.orEmpty()
        mutableStateOf(TextFieldValue(text, TextRange(text.length)))
    }
    val body = editor.text
    var pendingImage by remember { mutableStateOf<Uri?>(null) }
    var prompt by remember { mutableStateOf<ForumPrompt?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val enabled = api.signedIn && !busy && prompt == null

    fun back() {
        if (!busy) onBack()
    }
    fun save() {
        forumDrafts.save(api, topic?.id, ForumTextDraft(title, editor.text, category))
        error = null
    }
    fun attach(text: String) {
        val next = editor.insertForumBlock(text)
        if (next.text.length > 100_000) error = s.remoteForumErrUploadImage else {
            editor = next
            save()
        }
    }
    fun validate() {
        error = when {
            topic == null && title.isBlank() -> s.remoteForumTitleRequired
            topic == null && categories.isNotEmpty() && categories.none { it.id() == category } -> s.remoteForumCategoryRequired
            body.isBlank() -> s.remoteForumBodyRequired
            topic != null && !topic.canReply -> s.remoteForumTopicClosed
            else -> null
        }
        if (error == null) prompt = ForumPrompt.Send
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { chosen ->
        if (chosen != null && !busy) {
            pendingImage = chosen
            prompt = ForumPrompt.Image
        }
    }
    BackHandler { back() }
    DshSettingsScaffold(caption, onNavigateBack = ::back, backContentDescription = s.commonBack,
        modifier = Modifier.testTag("forum-composer"), bottomBar = {
            Column(Modifier.navigationBarsPadding().imePadding().padding(12.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = ::validate, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().testTag("forum-send")) { Text(action) }
            }
        }) {
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        item { Text(api.base, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium) }
        if (topic == null) item {
            OutlinedTextField(title, { title = it.take(512); save() }, singleLine = true, enabled = enabled,
                label = { Text(s.remoteForumTitle) }, modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag("forum-title"))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in categories) FilterChip(selected = category == row.id(), enabled = enabled,
                    onClick = { category = row.id(); save() }, label = { Text(row.field("name").orEmpty().forumPlain()) })
            }
        }
        item {
            OutlinedTextField(editor, { if (it.text.length <= 100_000) {
                val changed = editor.text != it.text
                editor = it
                if (changed) save()
            } }, enabled = enabled,
                label = { Text(if (topic == null) s.remoteForumComposerHint else s.remoteForumReplyHint) },
                minLines = 6, maxLines = 15, modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag("forum-body"))
        }
        item {
            DshSettingsSection {
                DshSettingsRow(s.remoteForumImage, enabled = enabled, onClick = {
                    try { picker.launch("image/*") } catch (_: Exception) { error = s.remoteForumErrUploadImage }
                })
                DshSettingsRow(s.remoteForumAttachShareCode, enabled = enabled, onClick = {
                    // Reading the clipboard, like publishing, is always a separate user action.
                    val value = runCatching {
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .primaryClip?.getItemAt(0)?.text?.toString()?.trim()
                    }.getOrNull()?.let(::forumShare)
                    if (value == null || value.length + body.length > 99_900) error = s.stateCopyShareCodeFirst
                    else attach("[${s.stateShareCode}]($value)")
                })
            }
        }
    }
    val request = prompt
    if (request != null) {
        val (heading, detail, label) = when (request) {
            ForumPrompt.Image -> Triple(s.remoteForumImage, api.base + "\n\n" + caption, s.commonSend)
            ForumPrompt.Send -> Triple(action, api.base + "\n\n" + title.ifBlank { caption }.take(100) + "\n" + body.take(220), action)
        }
        DshConfirmDialog(heading, detail, label, s.commonCancel,
            destructive = false,
            onDismiss = { pendingImage = null; prompt = null }, onConfirm = {
                if (prompt == request && !busy) {
                    prompt = null
                    if (api.signedIn) {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                if (request == ForumPrompt.Image) {
                                    val bytes = forumImage(context, checkNotNull(pendingImage))
                                    ensureActive()
                                    attach(api.upload(bytes, "image/jpeg", "jpg"))
                                } else {
                                    val sent = forumDrafts.saved(api, topic?.id)
                                    val post = api.publish(title.trim(), body.trim(), category, topic?.id, reply?.id("post_number"))
                                    ensureActive()
                                    forumDrafts.clearSent(api, topic?.id, sent)
                                    if (topic != null && post != null) onPublishedReply(post)
                                    posted(post?.id("topic_id"))
                                }
                            } catch (failure: Exception) {
                                if (failure is CancellationException) throw failure
                                error = if (request == ForumPrompt.Image) s.remoteForumErrUploadImage else failure.forumMessage(s)
                            } finally {
                                busy = false
                                pendingImage = null
                            }
                        }
                    }
                }
            })
    }
    Unit
}
