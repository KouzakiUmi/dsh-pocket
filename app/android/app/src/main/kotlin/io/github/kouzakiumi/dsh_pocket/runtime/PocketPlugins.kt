package io.github.kouzakiumi.dsh_pocket.runtime

import io.github.kouzakiumi.dsh_pocket.phone.Json
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.security.MessageDigest
import java.util.TreeMap
import java.util.zip.ZipInputStream

/**
 * Bundled web plugins: seed a new profile once, then re-deliver only Pocket-managed,
 * untouched packages on APK upgrades. Anything a user (or pnpm, or an unknown writer)
 * changed is skipped conservatively — the update is all-or-nothing and never downgrades.
 *
 * Management proof is the `.pocket-managed.json` fingerprint marker. A package hashes its
 * files (relative paths under `node_modules/<name>/`, '/'-joined, ordered by UTF-8 bytes):
 * for each file `path UTF8 + NUL + sha256hex(content) + LF`, then the sha256 hex of the
 * concatenation. The zip's marker pins the current release; its `legacy` section pins the
 * 2.0.1 baseline used to adopt pre-marker profiles.
 */
internal object PocketPlugins {
    const val ASSET = "dsh-pocket-plugins.zip"
    private const val MARKER = ".pocket-managed.json"
    private val HEX = Regex("[0-9a-f]{64}")
    private val VERSION = Regex("(?:0|[1-9][0-9]{0,8})(?:\\.(?:0|[1-9][0-9]{0,8})){2}")
    private const val ROUTER = "dsh-unified-router"
    private val direct = setOf("dsh-prompt-zh", "dsh-subusage", ROUTER)
    private val managed = direct + "playwright-core"

    enum class Outcome {
        /** Already matches the bundled marker; the package.json lock was never needed. */
        CURRENT,
        /** One or more packages were replaced and the manifest rewritten. */
        UPDATED,
        /** Content already matched the bundled release; only the marker/deps were written. */
        ADOPTED,
        /** Some package cannot be proven pristine; nothing was changed. */
        SKIPPED,
        /** No existing web profile to update. */
        NO_PROFILE,
        /** Safe mode never reads or writes user profiles here. */
        SAFE,
        /** The profile lock is held; nothing was changed. Retry on a later start. */
        LOCKED,
        /** An IO/parse failure. Preserve backups if rollback could not complete. */
        FAILED,
    }

    class Result(val outcome: Outcome, val detail: String) {
        override fun toString() = "$outcome($detail)"
    }

    fun installIfNew(rootfs: File, safe: Boolean, open: () -> InputStream): Boolean {
        if (safe) return false
        var parent = rootfs.toPath()
        for (part in listOf("root", ".dsh", "profiles")) {
            parent = parent.resolve(part)
            if (!Files.exists(parent, NOFOLLOW_LINKS)) Files.createDirectory(parent)
            // Never place files through a user-managed link, even if it is dangling.
            if (!Files.isDirectory(parent, NOFOLLOW_LINKS)) return false
        }
        val profile = parent.resolve("web")
        if (Files.exists(profile, NOFOLLOW_LINKS)) return false

        // Stage beside the profiles directory so Core cannot discover a partial profile.
        val stage = Files.createTempDirectory(parent.parent, ".pocket-web-")
        try {
            ZipInputStream(open().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = entry.name
                    require(!entry.isDirectory && '\\' !in path && path.split('/').none { it == ".." || it == "." || it.isEmpty() })
                    val target = stage.resolve(path)
                    Files.createDirectories(target.parent)
                    Files.newOutputStream(target, CREATE_NEW).use { zip.copyTo(it) }
                }
            }
            check(Files.isRegularFile(stage.resolve("package.json"))) { "Missing bundled web profile" }
            // No REPLACE_EXISTING. A concurrent import must never lose its profile.
            Files.move(stage, profile)
            return true
        } finally {
            stage.toFile().deleteRecursively()
        }
    }

    /** `version` + `sha256` pins for one managed package. */
    data class Pin(val version: String, val sha256: String)

    /** Parsed `.pocket-managed.json`: current release pins plus the adoption baseline. */
    class Manifest(val packages: Map<String, Pin>, val legacy: Map<String, Pin>)

    /** The APK carries one reviewed fix for cold-session model lookup, with no upstream version
     * bump. Never derive permission to replace same-version code from the profile or archive. */
    internal val bundledQuotaRepair = RouterQuotaRepair(
        original = "55d2451c748fc60aa8fc432d4781f3af0df47fdb17099eec2ee4a8d1c8c227ee",
        patched = "6bb6d24076e46b3e8a1b56ea445f208c43581bee566eb672d4606aefb51c4adc",
    )

    internal class RouterQuotaRepair(original: String, patched: String) {
        val source = Pin("0.10.20", original)
        val target = Pin("0.10.20", patched)

        fun matches(previous: Manifest?, next: Manifest, deps: Map<*, *>): Boolean =
            previous != null && previous.packages[ROUTER] == source && next.packages[ROUTER] == target &&
                previous.legacy == next.legacy && previous.packages - ROUTER == next.packages - ROUTER &&
                deps == direct.associateWith { next.packages.getValue(it).version }
    }

    /** Strict marker parse; any deviation means the document is not management proof. */
    internal fun parseManifest(text: String): Manifest? {
        val root = try { Json.parseStrict(text) } catch (_: Exception) { return null } as? Map<*, *> ?: return null
        if (root["schema"] != 1L) return null
        fun section(key: String): Map<String, Pin>? {
            val obj = root[key] as? Map<*, *> ?: return null
            val pins = LinkedHashMap<String, Pin>()
            for ((k, v) in obj) {
                val name = k as? String ?: return null
                if (name !in managed) return null
                val entry = v as? Map<*, *> ?: return null
                val version = entry["version"] as? String ?: return null
                val sha = entry["sha256"] as? String ?: return null
                if (!VERSION.matches(version) || !HEX.matches(sha)) return null
                pins[name] = Pin(version, sha)
            }
            return pins
        }
        val packages = section("packages") ?: return null
        val legacy = section("legacy") ?: return null
        if (packages.keys != managed || legacy.keys != managed) return null
        return Manifest(packages, legacy)
    }

    private fun newer(next: String, old: String): Boolean {
        val a = next.split('.').map { it.toInt() }
        val b = old.split('.').map { it.toInt() }
        val different = a.indices.firstOrNull { a[it] != b[it] } ?: return false
        return a[different] > b[different]
    }

    /**
     * Management fingerprint of one installed package directory, or null when anything is
     * missing, unreadable, a link, or not a regular file — unknown states are never pristine.
     */
    internal fun fingerprint(dir: File): String? {
        if (!Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) return null
        val files = TreeMap<ByteArrayKey, File>()
        val base = dir.toPath()
        try {
            Files.walk(base).use { stream ->
                stream.forEach { path ->
                    if (path == base) return@forEach
                    if (Files.isDirectory(path, NOFOLLOW_LINKS)) return@forEach
                    if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw NotPristine()
                    val rel = base.relativize(path).joinToString("/") { it.toString() }
                    if (rel.isEmpty() || rel.split('/').any { it == ".." || it == "." || it.isEmpty() }) throw NotPristine()
                    files[ByteArrayKey(rel.toByteArray(Charsets.UTF_8))] = path.toFile()
                }
            }
        } catch (_: Exception) {
            return null
        }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        val hash = MessageDigest.getInstance("SHA-256")
        for ((key, file) in files) {
            digest.update(key.bytes)
            digest.update(0)
            try {
                Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { input ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        hash.update(buffer, 0, count)
                    }
                }
            } catch (_: Exception) { return null }
            digest.update(hash.digest().joinToString("") { "%02x".format(it) }.toByteArray(Charsets.US_ASCII))
            digest.update('\n'.code.toByte())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private class NotPristine : RuntimeException()

    /** TreeMap key ordering file paths by their UTF-8 bytes, as the spec requires. */
    private class ByteArrayKey(val bytes: ByteArray) : Comparable<ByteArrayKey> {
        override fun compareTo(other: ByteArrayKey): Int {
            val n = minOf(bytes.size, other.bytes.size)
            for (i in 0 until n) {
                val a = bytes[i].toInt() and 0xff
                val b = other.bytes[i].toInt() and 0xff
                if (a != b) return a - b
            }
            return bytes.size - other.bytes.size
        }
        override fun equals(other: Any?) = other is ByteArrayKey && bytes.contentEquals(other.bytes)
        override fun hashCode() = bytes.contentHashCode()
    }

    /** The first entry can be checked on every launch without inflating any plugin. */
    private fun readZipManifest(open: () -> InputStream): Pair<Manifest, ByteArray>? {
        return try {
            ZipInputStream(open().buffered()).use { zip ->
                if (zip.nextEntry?.name != MARKER) return null
                val bytes = zip.readBytes()
                val manifest = parseManifest(bytes.toString(Charsets.UTF_8)) ?: return null
                manifest to bytes
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun File.existsNoFollow() = Files.exists(toPath(), NOFOLLOW_LINKS)
    private fun File.regular() = Files.isRegularFile(toPath(), NOFOLLOW_LINKS)
    private fun File.directory() = Files.isDirectory(toPath(), NOFOLLOW_LINKS)
    private fun File.marker() = if (regular() && length() < 65536) parseManifest(readText()) else null

    private fun profile(rootfs: File): File? {
        var dir = rootfs
        for (part in listOf("root", ".dsh", "profiles", "web")) {
            dir = File(dir, part)
            if (!dir.directory()) return null
        }
        return dir
    }

    private fun userManaged(web: File): Boolean {
        if (!File(web, "node_modules").directory() || Files.isSymbolicLink(File(web, ".plugin-manager").toPath())) return true
        return listOf("pnpm-lock.yaml", "yarn.lock", "package-lock.json", "npm-shrinkwrap.json",
            "node_modules/.pnpm", "node_modules/.modules.yaml", "node_modules/.package-lock.json",
            ".plugin-manager/run.json").any { File(web, it).existsNoFollow() }
    }

    /** A pnpm profile must be upgraded by pnpm, not by swapping its files underneath
     * the lockfile. Offer only exact, intact direct pins, independently of siblings. */
    fun pnpmUpdates(rootfs: File, history: File? = null, open: () -> InputStream): Map<String, String> {
        val web = profile(rootfs) ?: return emptyMap()
        val modules = File(web, "node_modules")
        val pkg = File(web, "package.json")
        if (!modules.directory() || !pkg.regular() || pkg.length() > 1048576 ||
            !File(web, "pnpm-lock.yaml").regular() || Files.isSymbolicLink(File(web, ".plugin-manager").toPath()) ||
            listOf(".plugin-manager/run.json", ".pocket-plugin-backup", "package.json.lock", "yarn.lock",
                "package-lock.json", "npm-shrinkwrap.json").any { File(web, it).existsNoFollow() }) return emptyMap()
        val target = readZipManifest(open)?.first ?: return emptyMap()
        val marker = File(web, MARKER)
        val old = if (!marker.existsNoFollow()) target.legacy else {
            if (!marker.regular() || marker.length() > 65536) return emptyMap()
            parseManifest(marker.readText())?.packages ?: return emptyMap()
        }
        val profile = Json.parseStrict(pkg.readBytes().decodeToString(throwOnInvalidSequence = true), 32) as? Map<*, *>
        val deps = profile?.get("dependencies") as? Map<*, *> ?: return emptyMap()
        // Once pnpm applies an offered pin, the original seed marker stays unchanged.
        // Keep previously offered npm hashes outside the guest so later APKs can
        // recognise that exact installation, even after skipping several releases.
        val known = if (history != null && history.regular() && history.length() <= 65536) {
            runCatching { history.readLines().takeLast(300) }.getOrDefault(emptyList())
        } else emptyList()
        val offered = mutableListOf<String>()
        return buildMap {
            for (name in direct) {
                val installed = deps[name] as? String ?: continue
                val next = target.packages.getValue(name)
                if (!VERSION.matches(installed) || !newer(next.version, installed)) continue
                val hash = fingerprint(File(modules, name)) ?: continue
                if (Pin(installed, hash) != old.getValue(name) && "$name $installed $hash" !in known) continue
                put(name, next.version)
                // pnpm installs the registry tarball, never the APK's offline repair.
                val npm = if (name == ROUTER && next == bundledQuotaRepair.target) bundledQuotaRepair.source else next
                offered += "$name ${npm.version} ${npm.sha256}"
            }
            if (history != null && offered.any { it !in known }) runCatching {
                SafeMode.writeAtomic(history, (known + offered).distinct().takeLast(300).joinToString("\n", postfix = "\n"))
            }
        }
    }

    /**
     * Applies a bundled plugin update to an existing web profile. Conservative all-or-nothing:
     * any user-modified, missing, unknown or downgraded package skips the whole update and the
     * user's profile keeps exactly what it had. Errors never block startup — callers treat
     * every outcome as advisory.
     */
    fun upgrade(
        rootfs: File,
        safe: Boolean,
        open: () -> InputStream,
        busyConfig: String = "插件配置正被别的程序修改，稍后再试", // l10n:keep test default
        pid: () -> Int = { android.os.Process.myPid() },
        quotaRepair: RouterQuotaRepair? = null,
    ): Result {
        if (safe) return Result(Outcome.SAFE, "safe mode never touches the regular profile")
        val web = profile(rootfs) ?: return Result(Outcome.NO_PROFILE, "no regular web profile")
        val pkgFile = File(web, "package.json")
        if (!pkgFile.regular()) return Result(Outcome.NO_PROFILE, "no web profile package.json")

        val zipPair = readZipManifest(open)
            ?: return Result(Outcome.FAILED, "bundled archive has no valid $MARKER")
        val (zipManifest, zipMarkerBytes) = zipPair

        // Fast path: the installed marker already records exactly this release. No hashing.
        val installedMarker = File(web, MARKER)
        val skip = Result(Outcome.SKIPPED, "user-managed or unknown plugin state")
        if (userManaged(web)) return skip
        val backup = File(web, ".pocket-plugin-backup")
        if (!backup.existsNoFollow() && installedMarker.marker()?.packages == zipManifest.packages) {
            return Result(Outcome.CURRENT, "bundled plugins already at this release")
        }
        return try {
            LastKnownGood.withLock(pkgFile, busyConfig, pid) {
                if (profile(rootfs) != web || userManaged(web) || !pkgFile.regular() || pkgFile.length() > 1048576)
                    return@withLock skip
                var previous = installedMarker.marker()
                if (installedMarker.existsNoFollow() && previous == null) return@withLock skip
                val pkgText = pkgFile.readBytes().decodeToString(throwOnInvalidSequence = true)
                val pkg = Json.parseStrict(pkgText, 32) as? Map<*, *> ?: return@withLock skip
                val deps = pkg["dependencies"] as? Map<*, *> ?: return@withLock skip
                if ("playwright-core" in deps || direct.any { it !in deps }) return@withLock skip
                val modules = File(web, "node_modules")
                if (backup.existsNoFollow()) {
                    if (!recover(backup, modules, previous, zipManifest.legacy, deps, quotaRepair)) return@withLock skip
                    previous = installedMarker.marker()
                    if (previous?.packages == zipManifest.packages) return@withLock Result(Outcome.ADOPTED, "recovered update")
                }
                val old = previous?.packages ?: zipManifest.legacy
                val repairing = quotaRepair?.matches(previous, zipManifest, deps) == true
                val replace = mutableListOf<String>()
                for ((name, next) in zipManifest.packages) {
                    val before = old.getValue(name)
                    val dir = File(modules, name)
                    val digest = fingerprint(dir) ?: return@withLock skip
                    val atTarget = digest == next.sha256 && internalVersion(dir) == next.version
                    if (name in direct && deps[name] != before.version && !(atTarget && deps[name] == next.version))
                        return@withLock skip
                    if (next != before && !newer(next.version, before.version)) {
                        if (!repairing || name != ROUTER || digest != before.sha256) return@withLock skip
                    }
                    if (!atTarget) {
                        if (digest != before.sha256 || internalVersion(dir) != before.version) return@withLock skip
                        replace.add(name)
                    }
                }
                val updates = direct.associateWith { zipManifest.packages.getValue(it).version }
                    .filter { (name, version) -> deps[name] != version }
                val nextText = repinDependencies(pkgText, updates)
                val nextDeps = (Json.parseStrict(nextText, 32) as Map<*, *>)["dependencies"] as Map<*, *>
                if (updates.any { (name, v) -> nextDeps[name] != v }) return@withLock skip
                if (replace.isEmpty()) {
                    if (nextText != pkgText) SafeMode.writeAtomic(pkgFile, nextText)
                    SafeMode.writeAtomic(installedMarker, zipMarkerBytes.toString(Charsets.UTF_8))
                    return@withLock Result(Outcome.ADOPTED, "matched existing packages")
                }
                applyUpgrade(zipManifest, zipMarkerBytes, web, replace, old, pkgText, nextText, open, repairing)
            }
        } catch (e: IllegalStateException) {
            Result(Outcome.LOCKED, e.message ?: "profile lock busy")
        } catch (e: Exception) {
            Result(Outcome.FAILED, e.message ?: e.javaClass.simpleName)
        }
    }

    /** The `version` field of a package's own package.json, or null when unreadable/unknown. */
    private fun internalVersion(dir: File): String? {
        val file = File(dir, "package.json")
        if (!file.isFile) return null
        val text = try { file.readText() } catch (_: Exception) { return null }
        val json = try { Json.parseStrict(text, 32) as? Map<*, *> } catch (_: Exception) { null } ?: return null
        return (json["version"] as? String)?.takeIf { it.isNotEmpty() }
    }

    /**
     * Rewrites the direct dependencies pins of managed packages inside the profile's
     * package.json with surgical string replacement, preserving the user's formatting.
     * Throws when any pin cannot be rewritten exactly once.
     */
    internal fun repinDependencies(pkgText: String, updates: Map<String, String>): String {
        var text = pkgText
        for ((name, version) in updates) {
            val pattern = Regex(
                "(" + Regex.escape("\"$name\"") + "\\s*:\\s*\")([^\"]*)\"",
            )
            val matches = pattern.findAll(text).toList()
            require(matches.size == 1) { "dependency pin for $name not unique in package.json" }
            val match = matches[0]
            val range = match.groups[2]!!.range
            text = text.replaceRange(range, version)
        }
        return text
    }

    /** Use the interrupted transaction's own target, not the APK now installed.
     * A complete set commits; a partial swap rolls back before replanning. */
    private fun recover(
        backup: File, modules: File, previous: Manifest?, legacy: Map<String, Pin>, deps: Map<*, *>,
        quotaRepair: RouterQuotaRepair?,
    ): Boolean {
        val old = previous?.packages ?: legacy
        if (!backup.directory()) return false
        val proof = File(backup, MARKER)
        val names = backup.list()?.filterNot { it == MARKER } ?: return false
        if (names.any { it !in managed }) return false
        val web = modules.parentFile!!
        if (!proof.existsNoFollow() && names.isEmpty()) return backup.delete()
        if (!proof.regular() || proof.length() > 65536) return false
        val text = proof.readText()
        val journal = parseManifest(text)
        // A truncated legacy proof with no moved packages cannot own a live slot.
        if (journal == null) {
            if (names.isNotEmpty()) return false
            return retireBackup(backup, preserve = true)
        }
        val target = journal.packages
        val committed = direct.all { deps[it] == target.getValue(it).version } && managed.all {
            val dir = File(modules, it)
            val pin = target.getValue(it)
            fingerprint(dir) == pin.sha256 && internalVersion(dir) == pin.version
        }
        if (committed) {
            // A quota repair swaps only one directory. After its second rename the original
            // package in the journal is still required as proof before committing the marker.
            val repaired = quotaRepair?.matches(previous, journal, deps) == true && names == listOf(ROUTER) &&
                fingerprint(File(backup, ROUTER)) == old.getValue(ROUTER).sha256
            if (!repaired && target.any { (name, pin) -> pin != old.getValue(name) && !newer(pin.version, old.getValue(name).version) })
                return false
            val preserve = names.any { fingerprint(File(backup, it)) != old.getValue(it).sha256 }
            SafeMode.writeAtomic(File(web, MARKER), text)
            return retireBackup(backup, preserve)
        }
        // Do not erase the staged replacement until the original is back. A crash
        // between renames leaves a missing slot which this loop also handles.
        for (name in names.sortedBy { File(modules, it).existsNoFollow() }) {
            val saved = File(backup, name)
            val current = File(modules, name)
            val before = old.getValue(name)
            if (name in direct && deps[name] != before.version) return false
            if (fingerprint(saved) != before.sha256) return false
            if (current.existsNoFollow()) {
                val after = target.getValue(name)
                if (!newer(after.version, before.version) || fingerprint(current) != after.sha256) return false
                val discarded = Files.createTempDirectory(web.toPath(), ".pocket-rollback-")
                Files.move(current.toPath(), discarded.resolve(name))
                Files.move(saved.toPath(), current.toPath())
                discarded.toFile().deleteRecursively()
            } else {
                Files.move(saved.toPath(), current.toPath())
            }
        }
        return proof.delete() && backup.delete()
    }

    // Detach the journal atomically before potentially slow recursive cleanup.
    // Unknown leftovers from an older interrupted cleanup are never destroyed.
    private fun retireBackup(backup: File, preserve: Boolean): Boolean {
        val retired = Files.createTempDirectory(backup.parentFile!!.toPath(), ".pocket-retired-")
        Files.move(backup.toPath(), retired.resolve("backup"))
        if (!preserve) retired.toFile().deleteRecursively()
        return true
    }

    /**
     * Replaces the planned packages with the staged archive content. Staging and verification
     * happen before any swap; each swap rolls itself back on failure, and a mid-way abort
     * restores already swapped packages. Returns the outcome without throwing for content
     * problems — a corrupt archive simply changes nothing.
     */
    private fun applyUpgrade(
        zipManifest: Manifest,
        zipMarkerBytes: ByteArray,
        web: File,
        needed: List<String>,
        old: Map<String, Pin>,
        pkgText: String,
        nextText: String,
        open: () -> InputStream,
        repairing: Boolean,
    ): Result {
        val modules = File(web, "node_modules")
        val stage = Files.createTempDirectory(web.toPath(), ".pocket-stage-")
        val backup = File(web, ".pocket-plugin-backup")
        val pkgFile = File(web, "package.json")
        try {
            // Extract only the managed packages, then prove the archive against its own marker.
            try {
                ZipInputStream(open().buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val path = entry.name
                        require(!entry.isDirectory && '\\' !in path && path.split('/').none { it == ".." || it == "." || it.isEmpty() })
                        val parts = path.split('/')
                        if (parts.size >= 3 && parts[0] == "node_modules" && parts[1] in needed) {
                            val target = stage.resolve("pkg").resolve(parts[1]).resolve(parts.drop(2).joinToString("/"))
                            Files.createDirectories(target.parent)
                            Files.newOutputStream(target, CREATE_NEW).use { zip.copyTo(it) }
                        }
                    }
                }
            } catch (e: Exception) {
                return Result(Outcome.FAILED, "archive extraction failed: ${e.message}")
            }
            for (name in needed) {
                val staged = File(stage.toFile(), "pkg/$name")
                val fp = fingerprint(staged)
                val pin = zipManifest.packages.getValue(name)
                if (fp == null || fp != pin.sha256 || internalVersion(staged) != pin.version) {
                    return Result(Outcome.FAILED, "archive content does not match its manifest for $name")
                }
            }
            val recheck = if (repairing) old.keys else needed
            if (userManaged(web) || !pkgFile.regular() || pkgFile.readText() != pkgText ||
                recheck.any { fingerprint(File(modules, it)) != old.getValue(it).sha256 } ||
                repairing && File(web, MARKER).marker()?.let { it.packages == old && it.legacy == zipManifest.legacy } != true)
                return Result(Outcome.SKIPPED, "profile changed while staging")
            val journal = Files.createDirectory(stage.resolve("journal"))
            Files.newOutputStream(journal.resolve(MARKER), CREATE_NEW).use { it.write(zipMarkerBytes) }
            Files.move(journal, backup.toPath())
            val proof = File(backup, MARKER)
            val moved = mutableListOf<String>()
            try {
                for (name in needed) {
                    val current = modules.toPath().resolve(name)
                    Files.move(current, backup.toPath().resolve(name))
                    moved.add(name)
                    Files.move(stage.resolve("pkg/$name"), current)
                }
                if (nextText != pkgText) SafeMode.writeAtomic(pkgFile, nextText)
            } catch (e: Exception) {
                for (name in moved.asReversed()) {
                    val current = File(modules, name)
                    if (current.existsNoFollow()) {
                        if (fingerprint(current) != zipManifest.packages.getValue(name).sha256) continue
                        Files.move(current.toPath(), stage.resolve("pkg/$name"))
                    }
                    Files.move(backup.toPath().resolve(name), current.toPath())
                }
                if (moved.none { File(backup, it).existsNoFollow() }) {
                    proof.delete()
                    backup.delete()
                }
                throw e
            }
            // Never recursively delete an active journal. A crash before this
            // rename leaves the complete proof and all rollback copies intact.
            val preserve = moved.any { fingerprint(File(backup, it)) != old.getValue(it).sha256 }
            SafeMode.writeAtomic(File(web, MARKER), zipMarkerBytes.toString(Charsets.UTF_8))
            retireBackup(backup, preserve)
            return Result(Outcome.UPDATED, if (repairing) "repaired $ROUTER@0.10.20 quota model lookup"
                else "updated ${moved.joinToString(", ")}")
        } finally {
            stage.toFile().deleteRecursively()
        }
    }
}
