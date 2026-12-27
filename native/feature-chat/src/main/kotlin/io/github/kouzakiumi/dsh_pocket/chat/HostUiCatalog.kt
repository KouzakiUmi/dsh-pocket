package io.github.kouzakiumi.dsh_pocket.chat

// ui_config_schema.dart and ui_config_icons.dart with AppIcons roles resolved to the bundled DshGlyphs.
// Closed vocabulary. Custom controls never provide a font, glyph or arbitrary navigation target.
internal val hostUiPages = setOf(
    "session-detail", "artifacts", "files", "terminal", "export", "jobs", "plan-goal", "skills", "subagents",
    "reference", "schedules", "permission", "agent-presets", "models", "subagent-settings", "agent-loop",
    "shell-settings", "web-search", "plugins", "plugin-inventory", "cordis", "agent-team", "cot-translation",
    "voice-input", "forum", "community", "ds-bot", "share-profile", "search", "notifications", "workspaces",
    "general", "account", "remote", "phone", "system-actions", "engine", "diagnostics", "web", "new-chat",
    "settings",
)

internal val hostUiGlyphs = mapOf(
    "bolt" to 0xe06b, "star" to 0xe057, "sparkle" to 0xe09e, "heart" to 0xe05b, "flag" to 0xe0a5,
    "bookmark" to 0xe059, "pin" to 0xe045, "bell" to 0xe05d, "clock" to 0xe018, "alarm" to 0xe0a8,
    "calendar" to 0xe0df, "todo" to 0xe02a, "note" to 0xe03f, "document" to 0xe04c, "folder" to 0xe089,
    "search" to 0xe03a, "code" to 0xe09b, "terminal" to 0xe04d, "globe" to 0xe07c, "chart" to 0xe0bd,
    "lightbulb" to 0xe0b5, "book" to 0xe0a2, "puzzle" to 0xe0a0, "robot" to 0xe0c4, "chat" to 0xe0ca,
    "mail" to 0xe0db, "translate" to 0xe0ad, "image" to 0xe01d, "camera" to 0xe01a, "mic" to 0xe016,
    "link" to 0xe03d, "summary" to 0xe06d, "wrench" to 0xe0b4, "bug" to 0xe0dc, "travel" to 0xe0de,
    "school" to 0xe0dd, "home" to 0xe08e, "play" to 0xe0e5, "refresh" to 0xe024, "archive" to 0xe043,
    "team" to 0xe0c9, "wallet" to 0xe0bc, "palette" to 0xe0ce,
)

fun hostUiIcon(name: String?): Int? = hostUiGlyphs[name]

// 147aa2cb0 app/lib/plugins/seams/slot_catalog.dart, including the retained remote-host slots.
// Unknown slots are kept for a future host. Known replacement slots never accept an override.
internal val protectedHostSlots = setOf(
    "conversation.approval.detail", "conversation.chat.flow", "conversation.chat.message.images",
    "conversation.chat.reasoning.body", "conversation.chat.user.images", "conversation.composer.bar",
    "conversation.header", "conversation.hero.agentPreset", "conversation.hero.workspace",
    "conversation.hero.workspace.directoryFlow", "conversation.input.activity", "conversation.input.attachments",
    "conversation.input.model", "conversation.input.model.label", "conversation.input.permission",
    "conversation.input.plan", "conversation.session", "conversation.session.header",
    "conversation.session.header.corner", "conversation.session.header.lineage",
    "conversation.trajectory.images", "main.conversation", "plugins.bundle.activation", "rightbar",
    "rightbar.session", "root", "settings.close", "settings.header", "settings.launcher",
    "settings.models.sign-in", "settings.trigger", "shell.bottom", "shell.leading", "sidebar",
    "sidebar.brand.mark", "sidebar.brand.name", "sidebar.chat.conversation", "sidebar.right.pane.tab.title",
    "sidebar.settings", "sidebar.toggle.badge", "sidebar.workspaces", "sidebar.workspaces.directoryFlow",
    "workspace.toast",
)

internal val knownHostSlots = setOf(
    "settings.plugins.tab", "app-cast.overlay", "connectors.actions", "connectors.custom", "contextMenu.content",
    "contextMenu.icon", "conversation.chat.aside", "conversation.chat.assistant-actions",
    "conversation.chat.commandview", "conversation.chat.markdown.fence", "conversation.chat.node",
    "conversation.chat.selection-actions", "conversation.chat.text-interaction", "conversation.chat.turnTail",
    "conversation.chat.user-actions", "conversation.chat.user.before", "conversation.composer",
    "conversation.composer.dock", "conversation.header.leading", "conversation.hero.brand.mark",
    "conversation.hero.frame", "conversation.hero.options", "conversation.input.dock", "conversation.input.left",
    "conversation.input.model.options", "conversation.input.model.pane", "conversation.input.overlay",
    "conversation.input.placeholder", "conversation.input.right", "conversation.plan-review.actions",
    "conversation.session.header.actions", "conversation.session.header.utilities",
    "conversation.session.header.views.actions", "conversation.session.panel.activity.icon",
    "conversation.session.panel.activity.item.actions", "conversation.session.panel.activity.item.content",
    "conversation.session.panel.activity.item.details", "conversation.session.panel.activity.item.status",
    "conversation.session.panel.environment.row", "conversation.session.panel.section",
    "conversation.session.panel.section.actions", "conversation.user.text.node", "conversation.view",
    "deliverables.file.actions", "deliverables.review.file.actions", "devtools.bottom.tab",
    "forge.change-request.card.actions", "forge.changes.file.menu", "forge.changes.toolbar",
    "forge.diff.comment.actions", "forge.diff.line.annotation", "forge.review.conversation", "main",
    "plugins.add.actions", "plugins.bundle.config", "plugins.detail.actions", "plugins.detail.badge",
    "plugins.detail.section", "plugins.item", "plugins.item.control", "plugins.row.config", "plugins.tab",
    "settings.action", "settings.general.group", "settings.general.group.data.item",
    "settings.general.group.display.item", "settings.general.group.interaction.item",
    "settings.general.group.notifications.item", "settings.general.group.updates.item", "settings.general.item",
    "settings.launcher.notifications", "settings.models.footer", "settings.models.provider-card",
    "settings.notice", "settings.onboarding", "settings.remoteConnection.content",
    "settings.remoteConnection.extensions", "settings.section", "settings.section.icon", "shell.overlay",
    "shell.quota-notice", "sidebar.footer.action", "sidebar.panellist", "sidebar.panellist.actions",
    "sidebar.panellist.trailing", "sidebar.right.pane.tab", "sidebar.right.tab.document",
    "sidebar.right.tab.document.action", "sidebar.right.tab.document.actions",
    "sidebar.right.tab.document.office.native", "sidebar.right.tab.document.office.native.action",
    "sidebar.right.tab.document.office.pdf", "sidebar.right.tab.document.office.spreadsheet",
    "sidebar.right.tab.document.unpreviewable", "sidebar.right.tab.files.actions", "sidebar.right.tab.guide",
    "sidebar.right.tab.guide.actions", "sidebar.right.tab.guide.entry", "sidebar.right.tab.menu.item",
    "sidebar.session.action", "sidebar.session.row.hover", "sidebar.session.row.leading",
    "sidebar.session.row.trailing", "sidebar.workspaces.session.menu.item",
    "sidebar.workspaces.session.row.action", "sidechat.conversation", "tool.call.images", "tool.call.toolview",
    "tool.view.cordis", "workspace.picker.directoryFlow", "dsh-go.panel",
)
