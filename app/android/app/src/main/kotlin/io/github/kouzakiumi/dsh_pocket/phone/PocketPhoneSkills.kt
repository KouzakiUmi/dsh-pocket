package io.github.kouzakiumi.dsh_pocket.phone

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import io.github.kouzakiumi.dsh_pocket.phoneui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlin.coroutines.resume

/** Both skills screens go through the existing serialized runtime worker and its validated store. */
class PocketPhoneSkills(context: Context) : PhoneSkillsHost, io.github.kouzakiumi.dsh_pocket.shell.PhoneRouteHost {
    override suspend fun inspectRoute(activity: android.app.Activity, sessionId: String, name: String) =
        inspectPocketRoute(activity, sessionId, name)
    private val app = context.applicationContext

    private suspend fun call(operation: String, fields: Map<String, Any?> = emptyMap()) =
        withContext(Dispatchers.IO) {
            val reply = suspendCancellableCoroutine<Map<String, Any?>> { pending ->
                PhoneControl.get(app).skillsCall("skills.$operation", fields) { pending.resume(it) }
            }
            val code = reply["error"] as? String
            if (code != null) throw SkillProblem(code, reply["acceptedFingerprint"] as? String)
            reply
        }

    private suspend fun record(operation: String, fields: Map<String, Any?>) =
        withContext(Dispatchers.IO) {
            decodePhone<SkillRecord>(call(operation, fields)).also { check(it.sections != null) }
        }

    override suspend fun catalog() = withContext(Dispatchers.IO) {
        decodePhone<SkillCatalog>(call("list"))
    }

    override suspend fun read(name: String) = record("get", mapOf("name" to name))

    override suspend fun save(name: String, edit: SkillDelta) = record("save", buildMap {
        put("name", name)
        edit.display?.let { put("display", it) }
        edit.description?.let { put("description", it) }
        edit.whenToUse?.let { put("whenToUse", it) }
        if (edit.sectionEdits.isNotEmpty()) put("sectionEdits", edit.sectionEdits)
    })

    override suspend fun setLearn(enabled: Boolean) {
        check(call("setLearn", mapOf("on" to enabled))["learn"] == enabled)
    }

    override suspend fun setEnabled(name: String, enabled: Boolean) =
        record("setEnabled", mapOf("name" to name, "on" to enabled)).detail()

    override suspend fun restore(name: String, expectedVersion: Long?) = record("restore", buildMap {
        put("name", name)
        expectedVersion?.let { put("expectedVersion", it) }
    }).detail()

    override suspend fun delete(name: String) {
        call("delete", mapOf("name" to name))
    }

    override suspend fun accept(id: String, edited: SkillSections?, acceptedFingerprint: String?) =
        record("accept", buildMap {
            put("draftId", id)
            edited?.let { put("edited", it.fields()) }
            acceptedFingerprint?.let { put("acceptedFingerprint", it) }
        })

    override suspend fun discardDraft(draftId: String) {
        call("discard", mapOf("draftId" to draftId))
    }

    override suspend fun preview(uri: String) = withContext(Dispatchers.IO) {
        val text = try {
            val source = Uri.parse(uri)
            require(source.scheme == "content")
            val resolver = app.contentResolver
            val meta = resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null)?.use { cursor ->
                check(cursor.moveToFirst())
                val name = cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                name to if (sizeIndex < 0 || cursor.isNull(sizeIndex)) null else cursor.getLong(sizeIndex)
            } ?: throw SkillProblem("unreadable")
            readSkillMarkdown(meta.first, meta.second) { resolver.openInputStream(source) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: SkillProblem) {
            throw failure
        } catch (_: Exception) {
            throw SkillProblem("unreadable")
        }
        SkillImport(text, record("previewImport", mapOf("markdown" to text)))
    }

    override suspend fun importMarkdown(text: String) = record("importMarkdown", mapOf("markdown" to text))

    override suspend fun removeScript(name: String) = record("removeScript", mapOf("name" to name))

    override suspend fun rename(name: String, script: SkillScript, parameter: SkillParameter, newName: String) =
        withContext(Dispatchers.IO) {
            require(parameter in script.parameters)
            // Pass the displayed steps. PhoneSkillScript compares the prefix up to the last use
            // of this parameter and tolerates an independent rename in another row.
            val target = mapOf(
                "label" to parameter.label, "screen" to script.screen,
                "apps" to script.apps.map { it.packageName },
                "steps" to Json.parseStrict(JsonArray(script.steps).toString(), maxDepth = 64),
            )
            record("renameScriptParameter", mapOf(
                "name" to name, "parameter" to parameter.name, "newName" to newName, "expectedTarget" to target,
            ))
        }
}

/** Convert only at the boundary of the existing Android service. No status maps enter a composable. */
private val phoneJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

internal inline fun <reified T> decodePhone(input: Any?): T = phoneJson.decodeFromString<T>(Json.write(input))
