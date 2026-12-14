// SPDX-FileCopyrightText: 2026 Fei2411 and the DS Bot contributors
// SPDX-License-Identifier: Apache-2.0
// See THIRD_PARTY_NOTICES.md.
// Modified: the `show_view` description and prompt rule (`ds-bot/src/host/tools.js`, `prompt.js`)
// rewritten as Chinese instructions for a ```dsh-ui fenced block in a phone chat.
package io.github.kouzakiumi.dsh_pocket.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.system.ErrnoException
import android.system.Os
import io.github.kouzakiumi.dsh_pocket.files.GuestFiles
import io.github.kouzakiumi.dsh_pocket.phone.PhoneGuest
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Small files inside the rootfs that must reflect the device before each start. */
object GuestSetup {
    // Pocket's r26 image puts Python in /opt. The Root job launcher and distro
    // scripts use an absolute shebang, so PATH alone cannot start them.
    internal fun ensureToolPython(rootfs: File) {
        val root = rootfs.canonicalFile.toPath()
        val bin = root.resolve("usr/bin")
        val python = bin.resolve("python3")
        if (Files.exists(python, LinkOption.NOFOLLOW_LINKS)) return
        if (bin.toRealPath() != bin) throw IOException("Unexpected guest usr/bin path")
        val target = bin.fileSystem.getPath("../../opt/python/bin/python3")
        if (!Files.isExecutable(bin.resolve(target))) throw IOException("Bundled Python unavailable")
        Files.createSymbolicLink(python, target)
    }

    // The r26 runtime image hardcodes four guest work slots, while the current
    // guardian provisions ten. Update the copied launcher in place until the
    // bundled runtime image is rebuilt.
    private const val TOOL_BUDGET_SLOTS_OLD = "for number in (\"0\", \"1\", \"2\", \"3\"):"
    private const val TOOL_BUDGET_SLOTS_NEW = "for number in (\"0\", \"1\", \"2\", \"3\", \"4\", \"5\", \"6\", \"7\", \"8\", \"9\"):"
    private const val TOOL_BUDGET_DOC_OLD = "one of four fixed DSH guest work slots"
    private const val TOOL_BUDGET_DOC_NEW = "one of ten fixed DSH guest work slots"

    internal fun ensureToolBudgetSlots(rootfs: File) {
        val script = rootfs.canonicalFile.toPath().resolve("opt/dsh-go/direct/dsh-go-tool-run")
        if (!Files.isRegularFile(script, LinkOption.NOFOLLOW_LINKS)) return
        val original = script.toFile().readText()
        if (TOOL_BUDGET_SLOTS_OLD !in original) return
        val updated = original
            .replace(TOOL_BUDGET_SLOTS_OLD, TOOL_BUDGET_SLOTS_NEW)
            .replace(TOOL_BUDGET_DOC_OLD, TOOL_BUDGET_DOC_NEW)
        val mode = Files.getPosixFilePermissions(script)
        val temp = script.resolveSibling(".${script.fileName}.dsh-tool-slots-${System.nanoTime()}")
        try {
            temp.toFile().writeText(updated)
            Files.setPosixFilePermissions(temp, mode)
            Files.move(temp, script, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private val FALLBACK_DNS = listOf("223.5.5.5", "119.29.29.29", "8.8.8.8")

    private const val AGENTS_MARKER = "<!-- dsh-app:managed"
    private const val MAX_LINKS = 40

    // l10n:keep agent prompt
    private val AGENTS_MD = """
        |<!-- dsh-app:managed — 删除这一行后，DSH App 不再覆盖本文件 -->
        |# 运行环境（DSH 手机版）
        |
        |- {RUNTIME}
        |- 运行 shell 命令时使用当前工具公布的参数。只有任务确实需要更宽的权限、且工具提供相应选项时，才为该命令申请并说明原因。
        |- 默认工作目录是 `/root/workspace`。{STORAGE_LINE}
        |- 已预装 node / npm / pnpm、python3 / pip、git；npm 和 pnpm 默认使用 registry.npmjs.org，可在自己的配置里指定其他源。缺别的工具可以 `apt-get update && apt-get install -y <包名>`（需要联网）。
        |- 手机屏幕小：回复尽量简洁，代码块不要太宽；用用户使用的语言回答。
        |
        |## 界面与技能
        |
        |- 手机对话使用 Flutter 原生界面。改 App 的界面配置用 dsh-go-ui（ui.json）；加原生胶囊、菜单项、状态条、面板和工具卡用 dsh-go-plugin。开发 Cordis 宿主、Harness 网页组件或插件自带设置页时，加载官方 dsh-doc，读 references/plugin-development.md。
        |- 没点名界面载体时，手机上的默认目标是 dsh-go 原生界面；先确定载体再选技能，不要按加载顺序决定。
        |- dsh-go 原生插件作为 DSH bundle 安装：dsh.bundle.patch 挂载 Cordis 行，dshGo 声明手机端贡献。新包在工作区创建，使用 plugin_manager 的 install_bundle 安装；已装的本地链接包沿用原目录。手机终端也可用 `dsh plugin --profile web add <目录>`。按宿主的 application 和 warnings 确认生效。
        |- 用户报障、排查问题、写 bug 反馈时加载 `dsh-go-support` 技能：它教你怎么读本机诊断、按症状定位、生成脱敏的 issue 草稿。
        |""".trimMargin()

    private val AGENTS_MD_EN = """
        |<!-- dsh-app:managed — Remove this line to prevent DSH App from overwriting this file -->
        |# Runtime environment (DSH mobile app)
        |
        |- {RUNTIME}
        |- Use the arguments advertised by the active shell tool. Request wider permissions for an individual command only when the task requires them and the tool offers that option. Explain why it is needed.
        |- The default working directory is `/root/workspace`. {STORAGE_LINE}
        |- node / npm / pnpm, python3 / pip, and git are preinstalled; npm and pnpm default to registry.npmjs.org unless configured otherwise. If other tools are missing, you can use `apt-get update && apt-get install -y <package-name>` (requires network access).
        |- Phone screens are small: keep replies as concise as possible and avoid overly wide code blocks; reply in the language the user uses.
        |
        |## Interface and skills
        |
        |- The phone chat uses Flutter. Use dsh-go-ui (ui.json) for app configuration and dsh-go-plugin for native capsules, menu items, status strips, panels and tool cards. For Cordis host code, Harness web components or a plugin’s own settings page, load the official dsh-doc skill and read references/plugin-development.md.
        |- If the user does not specify an interface, the default target on the phone is the dsh-go native interface. Identify the interface first, then choose a skill; do not choose based on loading order.
        |- A native dsh-go plugin installs as a DSH bundle. dsh.bundle.patch mounts the Cordis entry and dshGo declares the phone contributions. Create new packages in the workspace and install with plugin_manager install_bundle. Update existing linked packages in their original directories. The phone terminal also supports `dsh plugin --profile web add <directory>`. Check application and warnings to verify activation.
        |- When the user reports an issue, when troubleshooting, or when writing a bug report, load the `dsh-go-support` skill: it explains how to read local diagnostics, investigate by symptom, and generate a redacted issue draft.
        |""".trimMargin()

    /**
     * Appended while 「可视化回复」 is on (default): only what every reply needs to write a
     * ```dsh-ui card. The rest (live cards, every chart kind, ```dsh-app) is the
     * dsh-go-visual skill (app/assets/skills/dsh-go-visual/), which the last line points
     * to. EngineChannel.swift and RuntimeController.ets carry the same Chinese text
     * (app/test/chat/dsh_ui/dsh_ui_skill_examples_test.dart compares them).
     */
    // l10n:keep agent prompt
    private val DSH_UI_SECTION = ("""
        |
        |## 可视化回复（dsh-ui）
        |
        |- 这个 App 能把 ```dsh-ui 围栏里的 JSON 画成原生卡片。只在比文字更清楚时用：比较数值、看趋势或占比、几个关键数字、方案对比、步骤进度、要用户点选；闲聊、单个数字、普通列表都不用。
        |- 写法：第一行单独写 ```dsh-ui，下一行起是 JSON，最后一行单独写 ```。直接写在正文里的 JSON 画不出来。
        |- 先用一两句话给结论，再放卡片；一条回复最多两张，同一份数据不要文字、表格、图表各写一遍。
        |- 围栏里只放一个 JSON 对象，不写注释和尾逗号，不超过 4 KB（交互卡 8 KB）。数据必须真实，估算或示例在 caption 里说明。
        |- 根节点用 stack，先写 type、title（交互卡还有 v、data、calc），最后写 children：卡片边写边出。
        |- 常用组件：stack / row {children}；text {text}；metric {label, value, tone?: good|warn|bad, caption?}；chart {kind: bar|hbar|line|area|donut, categories, series: [{name?, values}], unit?, caption?}（values 与 categories 等长）；compare {items: [{title, badge?, rows: [[名称, 值]]}]}（2–4 项）；steps {items: [{label, status: done|current|todo|failed}]}；callout {text, tone?: info|good|warn|bad}；options {id, options: [{label, description?}], multi?, freetext?}（≤8 项）；confirm {id, confirmLabel?, cancelLabel?}。
""" +
        // l10n:keep agent prompt
        """        |- 例：
        |```dsh-ui
        |{"type":"stack","title":"近 4 个月支出","children":[{"type":"metric","label":"月均","value":"¥4,180"},{"type":"chart","kind":"bar","categories":["5月","6月","7月","8月"],"series":[{"values":[3800,4100,4520,4300]}],"unit":"元"}]}
        |```
        |- 含 options 或 confirm 的卡片放在回复最后，然后结束这一轮；用户的选择会以 "[dsh-ui reply]" 开头的消息发回来。只问一个简单问题时用 ask_user_question。不要用卡片收集密码、密钥或验证码。
        |- 要写交互卡（"v":2，滑块、输入、公式）、题目或表单、函数图 plot、计时器 / 倒计时 / 清单、bar/hbar/line/area/donut 以外的图表，或 ```dsh-app 单文件 HTML 小应用（游戏、动画模拟这类 dsh-ui 做不到的）时，先加载 `dsh-go-visual` 技能，照它写。
        |""").trimMargin()

    private val DSH_UI_SECTION_EN = """
        |
        |## Visual replies (dsh-ui)
        |
        |- This App draws the JSON in a ```dsh-ui fence as a native card. Use one only when it is clearer than text: comparing values, trends or shares, a few key numbers, comparing options, steps and progress, or when the user needs to pick; not for casual conversation, a single number or an ordinary list.
        |- Format: put ```dsh-ui alone on the first line, the JSON from the next line, and ``` alone on the last line. JSON written straight into the reply does not render.
        |- Give the conclusion in one or two sentences first, then the card; at most two cards per reply, and do not repeat the same data in prose, a table and a chart.
        |- Put exactly one JSON object in the fence, with no comments or trailing commas, within 4 KB (8 KB for a live card). The data must be real; say in caption what is estimated or an example.
        |- Use a stack as the root and write type and title first (and v, data, calc for a live card), children last: the card appears as you write it.
        |- Common components: stack / row {children}; text {text}; metric {label, value, tone?: good|warn|bad, caption?}; chart {kind: bar|hbar|line|area|donut, categories, series: [{name?, values}], unit?, caption?} (values as long as categories); compare {items: [{title, badge?, rows: [[name, value]]}]} (2–4 items); steps {items: [{label, status: done|current|todo|failed}]}; callout {text, tone?: info|good|warn|bad}; options {id, options: [{label, description?}], multi?, freetext?} (at most 8); confirm {id, confirmLabel?, cancelLabel?}.
        |- Example:
        |```dsh-ui
        |{"type":"stack","title":"Spending over the last 4 months","children":[{"type":"metric","label":"Monthly average","value":"¥4,180"},{"type":"chart","kind":"bar","categories":["May","June","July","August"],"series":[{"values":[3800,4100,4520,4300]}],"unit":"yuan"}]}
        |```
        |- Put a card with options or confirm at the end of the reply, then end this turn; the user's choice comes back as a message starting with "[dsh-ui reply]". Use ask_user_question for a single simple question. Never use a card to collect passwords, secret keys or verification codes.
        |- Before writing a live card ("v":2: sliders, inputs, formulas), a quiz or form, a plot, a timer / countdown / checklist, a chart kind other than bar/hbar/line/area/donut, or a ```dsh-app single-file HTML mini app (games, animated simulations and other things dsh-ui cannot do), load the `dsh-go-visual` skill and follow it.
        |""".trimMargin()

    // l10n:keep agent prompt
    private val DIAGNOSTICS_SECTION = """
        |
        |## 本机诊断
        |
        |- 用户报障（卡顿、发热、连不上、更新失败、闪退、插件不生效、手机操控失败）时，读取可用诊断：用户刚主动发布时优先读同目录的 `diagnostics-manual.md`，否则先读自动快照 `{PATH}`。核对报告时间、版本和设备，再分析引擎状态、连接方式、性能与有限日志；有一份可用就不要因另一份缺失反复要求刷新，读取前不用另问。
        |- 用户点过「让 AI 看诊断」后，同目录的 `diagnostics-manual.md` 保留最近一次手动报告（可能含本次同意采集的输入法证据）；存在时也读它并核对采集时间。后续自动快照不会覆盖它；下一次手动发布才替换，清除 App 内存证据不会撤回已发布文件。
        |- 新版本提供 `mcp__phone__diagnostics` 时，报障后先自行刷新并按 summary/evidence/appErrors/voice/engine/failure 段读取，无需先读屏、开启手机操控或授予高权限。核对采集时间、refreshed 和错误码；不支持时读已有快照。工具不采系统输入法证据，不替用户外发报告。
        |- 需要更多细节时，再让用户在 设置 → 诊断 里导出诊断包（zip）；它仍受日志数量和大小限制。数据不足就直说，不要凭猜测下结论。
        |- 报告会尝试脱敏，但不能保证没有遗漏。外发前人工检查凭据、路径和设备信息，不把完整报告或秘密原样贴到聊天或 issue 里。
        |- 完整的排查流程（症状清单、issue 模板、隐私红线）在 `dsh-go-support` 技能里；用户报障时加载它再动手。
        |""".trimMargin()

    private val DIAGNOSTICS_SECTION_EN = """
        |
        |## Local diagnostics
        |
        |- When the user reports a problem (slowdowns, overheating, connection failures, failed updates, crashes, plugins not working, or phone-control failures), read the available diagnostics: if the user has just chosen to publish a report, prefer `diagnostics-manual.md` in the same directory; otherwise, read the automatic snapshot at `{PATH}` first. Check the report time, version, and device, then analyze engine status, connection mode, performance, and the limited logs. If one report is available, do not repeatedly request a refresh just because the other is missing; there is no need to ask separately before reading.
        |- After the user taps "Let the AI read diagnostics", `diagnostics-manual.md` in the same directory keeps the most recent manual report (which may include input-method evidence the user consented to collect this time). If it exists, also read it and check its collection time. Later automatic snapshots do not overwrite it; only the next manual publication replaces it. Clearing the App's in-memory evidence does not retract files that have already been published.
        |- When a newer version provides `mcp__phone__diagnostics`, refresh the diagnostics yourself after a problem is reported, then read the summary/evidence/appErrors/voice/engine/failure sections, without first reading the screen, enabling phone control, or obtaining elevated permissions. Check the collection time, refreshed, and error codes; if the tool is not supported, read the existing snapshots. The tool does not collect system input-method evidence or send reports externally on the user's behalf.
        |- If more detail is needed, ask the user to export a diagnostic bundle (zip) from Settings → Diagnostics; it is still subject to limits on log count and size. Say explicitly when the data is insufficient; do not draw conclusions from guesses.
        |- Reports attempt to redact sensitive data, but omissions are still possible. Before sharing externally, have a person check credentials, paths, and device information; do not paste complete reports or secrets verbatim into chat or issues.
        |- The complete troubleshooting workflow (symptom checklist, issue template, and privacy boundaries) is in the `dsh-go-support` skill; load it before starting when the user reports a problem.
        |""".trimMargin()

    // l10n:keep guest path
    private const val STORAGE_GRANTED_EN = "The user has authorized access to phone storage: internal phone storage is mounted at `/sdcard` (`/root/手机存储` is a shortcut to it; photos are in `/sdcard/DCIM`, and downloads are in `/sdcard/Download`). Before modifying or deleting user files, explain the change and obtain confirmation; put files produced for the user in `/sdcard/Download/DSH-Go/`."
    private const val STORAGE_UNAVAILABLE_EN = "User files such as phone photos and downloads are not in this environment and cannot be seen here; if access is needed, ask the user to turn on \"Access phone files\" in the App's settings."
    private const val DIRECT_PATH_NOTE_EN = "\n- File tools, session directories, @ references, AGENTS, and skills use the same full absolute path; that path is also visible under the same name in the shell. Legacy `/root` paths remain available to file tools. Shell output is not rewritten; do not remove path prefixes.\n"

    /** Where the engine's agent finds that snapshot, inside the guest. */
    private const val DIAGNOSTICS_FILE = "root/.dsh/dsh-app/diagnostics.md"

    /** Atomically replaces one fixed report and returns its actual host file. */
    fun writeDiagnostics(rootfs: File, markdown: String, safe: Boolean = false, manual: Boolean = false): File {
        val path = if (safe) "${SafeMode.HOME.removePrefix("/")}/dsh-app/diagnostics.md" else DIAGNOSTICS_FILE
        val main = File(rootfs, path)
        val dir = main.parentFile ?: throw IOException("no diagnostics directory")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create ${dir.path}")
        val file = if (manual) File(dir, "diagnostics-manual.md") else main
        val temp = File(dir, ".${file.name}.dsh-tmp")
        try {
            temp.writeText(markdown)
            if (!temp.renameTo(file)) throw IOException("cannot replace ${file.path}")
        } finally {
            temp.delete()
        }
        return file
    }

    /** Global DSH instructions ($DSH_HOME/AGENTS.md); left alone once the user removes the marker. */
    fun writeAgentsMd(
        rootfs: File,
        phoneStorage: Boolean,
        phoneControl: Boolean = false,
        visualReplies: Boolean = true,
        directEngine: Boolean = false,
        nativeLocale: String = "zh-CN",
        launchMode: String = if (directEngine) "direct" else "proot",
    ) {
        try {
            val file = File(rootfs, "root/.dsh/AGENTS.md")
            val source = file.takeIf { it.isFile } ?: GuestFiles.resolve(
                rootfs, "/root/.dsh/AGENTS.md", phoneRoot = PhoneStorage.GUEST_PATH,
            )
            val existing = source?.readText()
            if (Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS) &&
                existing?.startsWith(AGENTS_MARKER) != true) return
            val english = nativeLocale == "en"
            val runtime = when (launchMode) {
                // l10n:keep agent prompt
                "direct-chroot" -> if (english) "Ubuntu 24.04 on Android. The engine and its shell tools run inside the private chroot as the Android app UID."
                    else "Android 上的 Ubuntu 24.04。引擎和 shell 工具在私有 chroot 中，以 Android 应用 UID 运行。"
                // l10n:keep agent prompt
                "direct" -> if (english) "Ubuntu 24.04 on Android: the engine starts directly; bash/git/python/apt tools still run through proot."
                    else "Android 上的 Ubuntu 24.04。引擎直接启动，bash/git/python/apt 工具经 proot 运行。"
                // l10n:keep agent prompt
                "tawcroot" -> if (english) "Ubuntu 24.04 on Android, using tawcroot."
                    else "Android 上的 Ubuntu 24.04，使用 tawcroot。"
                // l10n:keep agent prompt
                else -> if (english) "Ubuntu 24.04 environment (proot, no root required) on Android."
                    else "Android 上的 Ubuntu 24.04 环境（proot，免 Root）。"
            }
            val tmpNote = if (io.github.kouzakiumi.dsh_pocket.BuildConfig.ROOT_RELEASE &&
                !io.github.kouzakiumi.dsh_pocket.BuildConfig.DEBUG) {
                // l10n:keep agent prompt
                if (english) "\n- Guest `/tmp` lasts until the next phone reboot. Save ongoing projects and deliverables in the workspace."
                else "\n- 客体 `/tmp` 保留到下次手机重启。需要接着做的项目和交付文件放在工作区。"
            } else ""
            val instructions = (if (english) AGENTS_MD_EN else AGENTS_MD).replace("{RUNTIME}", runtime + tmpNote)
            val directPaths = launchMode == "direct" || launchMode == "direct-chroot"
            val environment = if (directPaths) {
                val pathNote = if (english) DIRECT_PATH_NOTE_EN else {
                    // l10n:keep agent prompt
                    "\n- 文件工具、会话目录、@ 引用、AGENTS 和 skills 使用同一个完整绝对路径；该路径在 shell 内也同名可见。旧的 `/root` 路径仍可用于文件工具。shell 的输出不改写，不要删除路径的前缀。\n"
                }
                instructions.replace("`/root/workspace`", "`${rootfs.canonicalPath}/root/workspace`") + pathNote
            } else instructions
            val text = environment.replace(
                "{STORAGE_LINE}",
                if (phoneStorage) {
                    if (english) STORAGE_GRANTED_EN else {
                        // l10n:keep agent prompt
                        "用户已授权访问手机存储：手机内部存储挂载在 `/sdcard`（`/root/手机存储` 是它的快捷方式；相册在 `/sdcard/DCIM`，下载在 `/sdcard/Download`）。改动或删除用户文件前先说明并确认；给用户的产出文件放到 `/sdcard/Download/DSH-Go/`。"
                    }
                } else {
                    if (english) STORAGE_UNAVAILABLE_EN else {
                        // l10n:keep agent prompt
                        "手机相册、下载等用户文件不在这个环境里，看不到；如需访问，请用户在 App 设置里打开「访问手机文件」。"
                    }
                },
            ) + (if (visualReplies) {
                if (english) DSH_UI_SECTION_EN else DSH_UI_SECTION
            } else "") + (if (phoneControl) {
                if (english) PhoneGuest.AGENTS_SECTION_EN else PhoneGuest.AGENTS_SECTION
            } else "") + (if (english) DIAGNOSTICS_SECTION_EN else DIAGNOSTICS_SECTION).replace(
                "{PATH}",
                if (directPaths) "${rootfs.canonicalPath}/root/.dsh/dsh-app/diagnostics.md"
                else "\$DSH_HOME/dsh-app/diagnostics.md",
            )
            file.parentFile?.mkdirs()
            // Read shared contents, but publish changes at their guest name.
            if (existing != text) SafeMode.writeAtomic(agentsWriteTarget(rootfs, file), text)
        } catch (_: Exception) {
        }
    }

    private fun agentsWriteTarget(rootfs: File, file: File): File {
        val pool = File(rootfs, "root/.l2s")
        if (!Files.isDirectory(pool.toPath(), LinkOption.NOFOLLOW_LINKS)) return file.canonicalFile
        val directory = pool.canonicalFile.toPath()
        fun entry(path: Path): Path =
            path.parent?.toFile()?.canonicalFile?.toPath()?.resolve(path.fileName) ?: path
        fun target(path: Path, value: Path): Path = entry(path.resolveSibling(value))
        fun completePool(first: Path): Boolean {
            var current = first
            repeat(MAX_LINKS) {
                if (current.parent != directory) return false
                if (Files.isRegularFile(current, LinkOption.NOFOLLOW_LINKS)) return true
                if (!Files.isSymbolicLink(current)) return false
                current = target(current, Files.readSymbolicLink(current))
            }
            return false
        }
        var current = entry(file.toPath().toAbsolutePath())
        repeat(MAX_LINKS) {
            if (current.startsWith(directory)) throw IOException("Cannot replace a shared PRoot object")
            if (!Files.isSymbolicLink(current)) return file.canonicalFile
            val value = Files.readSymbolicLink(current)
            if (value.toString().startsWith(TawcrootLinks.PREFIX)) return file.canonicalFile
            val next = target(current, value)
            if (next.parent == directory) {
                if (!completePool(next)) throw IOException("Incomplete PRoot instructions link")
                return current.toFile()
            }
            current = next
        }
        throw IOException("Too many instructions links")
    }

    /** glibc in the guest reads /etc/resolv.conf; Android has none, so mirror the active network's DNS. */
    fun writeResolvConf(context: Context, rootfs: File): DnsConfigReport =
        writeResolvConfFromNetwork(rootfs, {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.getLinkProperties(cm.activeNetwork)?.dnsServers.orEmpty()
        }, Os::rename)

    internal fun writeResolvConfFromNetwork(
        rootfs: File,
        readNetwork: () -> List<InetAddress>,
        replace: (String, String) -> Unit,
    ): DnsConfigReport {
        var networkRead = DnsNetworkRead.READ
        val addresses = try {
            readNetwork().also { if (it.isEmpty()) networkRead = DnsNetworkRead.EMPTY }
        } catch (_: Exception) {
            networkRead = DnsNetworkRead.FAILED
            emptyList()
        }
        return writeResolvConf(rootfs, pickDns(addresses), replace).copy(networkRead = networkRead)
    }

    /** Up to two of the network's servers, IPv4 first, then the public fallbacks: three in all. */
    fun pickDns(addrs: List<InetAddress>): List<String> {
        val network = addrs.filterNot { it.isLinkLocalAddress }
            .sortedBy { if (it is Inet4Address) 0 else 1 }
            .mapNotNull { it.hostAddress?.substringBefore('%') }.distinct().take(2)
        return (network + FALLBACK_DNS).distinct().take(3)
    }

    fun writeResolvConf(rootfs: File, servers: List<String>): DnsConfigReport =
        writeResolvConf(rootfs, servers, Os::rename)

    internal fun writeResolvConf(
        rootfs: File,
        servers: List<String>,
        replace: (String, String) -> Unit,
    ): DnsConfigReport {
        val requested = servers.take(3).toList()
        val text = buildString {
            appendLine("# written by dsh-app from the device's active network")
            servers.forEach { appendLine("nameserver $it") }
            appendLine("options ${DnsConfigReport.OPTIONS}")
        }
        var stage = DnsConfigStage.PREPARE
        try {
            val etc = File(rootfs, "etc")
            if (!etc.isDirectory && !etc.mkdirs() && !etc.isDirectory) throw IOException("Cannot prepare resolver directory")
            val target = File(etc, "resolv.conf")
            stage = DnsConfigStage.READ
            if (target.isFile && target.readText() == text) return DnsConfigReport(DnsConfigOutcome.UNCHANGED, requested)
            // Swapped in whole while DSH runs; also replaces a symlink (e.g. to systemd-resolved) with a plain file.
            val temp = File(etc, ".resolv.conf.dsh-tmp")
            stage = DnsConfigStage.WRITE
            temp.writeText(text)
            stage = DnsConfigStage.REPLACE
            replace(temp.path, target.path)
            return DnsConfigReport(DnsConfigOutcome.WRITTEN, requested)
        } catch (e: Exception) {
            val error = when (e) {
                is ErrnoException -> DnsConfigError.NATIVE
                is SecurityException -> DnsConfigError.SECURITY
                is IOException -> DnsConfigError.IO
                else -> DnsConfigError.OTHER
            }
            return DnsConfigReport(DnsConfigOutcome.FAILED, requested, stage, error, (e as? ErrnoException)?.errno)
        }
    }
}
