"""Fail CI if an Android runner silently discovered no tests in a required module."""
import sys
from pathlib import Path
from xml.etree import ElementTree

NATIVE = Path(__file__).resolve().parents[1] / "native"
SUITES = {
    "unit": ("test-results/testDebugUnitTest", {
        # The Flutter plugin fixture still runs in the standalone Gradle root.
        ".": ("NativeSessionPluginTest",),
        "core-protocol": (
            "SessionOwnerTest", "SessionAutoResumeTest", "SessionWhitelistTest", "SessionSyncTest", "NativeTurnTrackerTest",
            "SessionTransportTest", "SessionTransportAuthTest",
            "SessionTransportHistoryTest", "SessionTransportPingTest", "CarrierSessionTest",
            "HttpWsCarrierTest", "LegacyDartCarrierBridgeTest", "DirectoryPickerTest", "DeviceHubTest",
            "WorkspaceFileHttpTest", "WorkspaceFileClientTest", "WorkspaceFileUploadTest",
            "ProviderApiTest",
            "SshForwardedLoginTest",
            "SessionInteractionTest", "SessionCommandsTest", "HostOutcomeTest", "SessionDirectoryTest", "SessionRowsTest", "WorkspaceImportTest", "NativeChatProgressTest", "NativeChatSessionTest", "LocalEngineLoginTest", "AgentOperationsTest", "AgentSocketChannelTest", "WorkspaceFeedTest",
        ),
        "core-platform": (
            "ApkInstallerFailureTest", "L10nRulesTest", "GeneratedL10nTest", "FlutterPrefsCodecTest", "MemorySecretStoreTest", "ChatViewPrefsTest",
            "BackgroundWorkPolicyTest", "NetworkAccessRunTest", "ChatNotificationPolicyTest", "NativeShareRulesTest",
        ),
        "core-design": ("ThemePackParserTest", "PaletteAndFontsTest", "DshSwitchTest"),
        "core-noise": ("NoiseIkTest",),
        "core-qr": ("QrInputTest",),
        "feature-ssh": ("SshBookTest", "ManagedDshTest", "SshForwardTest", "SshLocalFixtureTest", "ExecHostBridgeTest"),
        "feature-computer": ("GatewayFixtureTest", "ComputerStoreTest", "ComputerConnectionTest", "ComputerAgentCarrierTest"),
        "feature-phone": ("PhoneStatusTest", "PhoneSkillModelsTest", "PhoneOperatorModelsTest"),
        "feature-relay": ("WorkspaceBackupTest", "RelayAccountTest", "RelayProtocolTest", "RelayWebTest", "RelayTransportTest", "RelayCarrierTest"),
        "feature-chat": ("AgentQuotaSnapshotStoreTest", "ChatMarkdownParserTest", "VisualReplyTest", "ChatComposerModelTest", "ChatRequestStateTest", "SessionDetailTest", "ChatReplyActionsTest", "GenerateHeaderTest", "NativeChatReaderTest", "NativeChatSearchTest", "NativeChatScrollStateTest", "WorkspaceImportLogicTest", "SessionOutputTextTest", "ChatTimelineModelTest", "ChatScreenStateTest", "ChatReplyFeedbackTest", "ReasoningTranslationTest", "ChatHomeShellModelTest", "AgentSessionSnapshotStoreTest", "AgentChatDefaultsStoreTest", "ChatModelSheetLogicTest", "ChatModelCatalogTest", "PickerDismissalTest", "ChatImageRulesTest", "HostUiConfigTest", "ChatChromeAndRiskLogicTest", "ChatMarkdownHighlightTest"),
        "feature-hive": ("HiveCanvasLayoutTest", "HiveRoomModelTest", "HiveNetworkTest", "HiveMeshTest", "HiveWatchClientTest", "HiveBridgeTest", "HiveSeatControlsTest", "HiveSeatClientTest"),
        "feature-shell": (
            "AgentCommandsTest", "BotInteractionsTest", "BotFeedTest", "BotDetailsTest", "BotAlertsTest", "BotFilesTest", "ChatHostModelTest", "HostActionCardsTest", "AutomaticDiagnosticsTest", "DiagnosticSessionSenderTest", "ComposerReferencesTest", "ReplyVersionsTest", "ChatQueueTest", "ChatViewStateTest", "WorkspaceActionsTest", "EngineReportTest", "PhoneTraceReportTest", "NativeOnboardingTest", "SystemAccessTest", "VisitDaysTest", "NativeShellBackgroundTest", "HostUiSourceTest",
            "ShellNotificationAdapterTest", "ShellNotificationPublisherTest", "ShellNotificationAccessTest",
            "ShellInboxTest", "NativeSettingsSearchIndexTest", "ShellShortcutPolicyTest", "ShellShortcutsTest", "ManagedEngineTest", "ShellMotionFramesTest", "HostModelExtrasTest", "HostModelWindowsTest", "LocalThemeLibraryTest", "ThemeStudioDraftTest", "WebHomeTransferTest", "ChatConnectionTest", "PocketReleaseTest", "AboutKeepsakesTest", "ChatQueueInlineLogicTest", "OptimisticSwitchTest",
        ),
        "feature-settings": ("AgentChannelCacheTest", "DevicesLogicTest", "SessionTimelineActionsTest", "SessionTimelineLogicTest", "ConversationPluginsLogicTest", "SessionProgressDockLogicTest", "SessionArtifactsLogicTest", "CordisTest", "SessionProgressLogicTest", "JobsLogicTest", "QuickPanelPreferencesTest", "SessionLibraryLogicTest", "PluginSettingsLogicTest", "PluginSettingsStartupTest", "LocalPluginArchiveTest", "PluginInventoryTest", "PluginRemovalTest", "McpSettingsLogicTest", "ScheduleSettingsLogicTest", "HeaderScheduleTest", "ExecHostOptionTest", "PullRequestTest", "SkillSettingsLogicTest", "AgentSettingsLogicTest", "ModelRoutesTest", "WorkspaceReaderTest", "ProviderSettingsLogicTest", "EngineSettingsLogicTest", "MediaGenerationTest", "VoiceSettingsTest", "VoiceCallLogicTest", "VoiceScribeSettingsLogicTest", "VoiceCaptionModelTest", "VoiceEngineModelTest", "PluginBridgeTest", "PluginIslandTest", "MarketEngagementTest", "PluginExtensionsTest", "PluginControlsTest", "ForumSettingsLogicTest", "WallpaperMediaTest", "WallpaperBackdropStateTest", "ShareCodecTest", "ShareHostedTest", "ShareStoredSessionTest", "ShareSelectionTest", "ShareProfileTest", "ShareGistTest", "WebHomeTest", "ReplayTimelineTest", "AccountSettingsLogicTest", "PermissionSettingsLogicTest", "PresetSettingsLogicTest"),
        "feature-agent": ("ChildPromptTest", "AgentCustomTest", "AgentTimelineTest", "AgentControllerTest", "AgentControlsTest", "AgentActivityTest", "AgentInitialSessionTest", "AgentLoginTest", "AgentAccountQuotaTest", "AgentKeysTest"),
        "feature-terminal": ("AnsiScreenTest", "TerminalAttachmentTest", "TerminalControllerTest", "TerminalKeysTest"),
        "smoke": ("NativeMainActivityTest",),
    }),
    "device": ("outputs/androidTest-results/connected", {
        "core-design": ("DshThemeAndComponentsTest",),
        "feature-ssh": ("SshSettingsTest",),
        "feature-computer": ("ComputerSettingsTest",),
        "feature-relay": ("RelaySettingsTest", "WorkspaceBackupPageTest"),
        "feature-phone": ("PhoneSettingsTest",),
        "feature-chat": (
            "ChatMarkdownTest", "ChatComposerTest", "ChatRequestCardTest", "SessionDetailScreenTest", "ChatTimelineTest", "AutoResumeBannerTest", "ChatScreenTest", "ReasoningTranslationUiTest",
            "NativeComposerPaletteTest", "ChatHomeShellTest", "ChatModelSheetTest", "PersonalModelFooterTest", "ChatImageInputTest", "WorkspaceManagerTest", "WorkspaceImportPaneTest", "WorkspaceFolderPickerTest",
        ),
        "core-platform": (
            "FlutterSharedPrefsStoreInstrumentedTest", "FlutterSecureSecretStoreInstrumentedTest",
            "SecretStoreRecoveryTest", "ChatViewPrefsInstrumentedTest", "NativeShareIntakeInstrumentedTest",
        ),
        "feature-hive": ("HiveCanvasTest", "HiveRoomScreenTest", "HiveRouteTest", "HiveSeatScreenTest"),
        "feature-settings": ("DevicesPageTest", "SessionTimelineTest", "PluginControlsComposeTest", "MarketEngagementComposeTest", "VoiceCallPageTest", "VoiceScribeSettingsTest", "ShareScreenTest", "WebHomePageTest", "PullRequestPanelTest", "ConversationPluginsTest", "SessionProgressDockTest", "SessionArtifactsTest", "CordisScreenTest", "SessionProgressPageTest", "JobsPageTest", "SessionLibraryTest", "PluginSettingsTest", "PluginRemovalComposeTest", "McpSettingsTest", "ScheduleSettingsTest", "SkillSettingsTest", "AgentSettingsTest", "ChannelSettingsTest", "WorkspaceBrowserTest", "ProviderSettingsTest", "EngineSettingsTest", "VoiceSpeechEditorTest", "ForumSettingsTest", "AccountSettingsTest", "PermissionSettingsTest", "PresetSettingsTest", "WallpaperSettingsTest"),
        "feature-shell": ("SettingsMenuNavigationTest", "BotCardsTest", "HostActionCardTest", "AutomaticDiagnosticRowsTest", "BotDetailsPageTest", "SetupPagesTest", "SystemAccessPageTest", "NotificationSettingsTest", "AppearanceSettingsTest", "ChatWorkspaceReceiptTest", "RemoteHostsTest", "PocketUpdateSheetTest", "AboutPageTest", "RelayWebPageTest", "ThemeStudioSheetTest",),
        "feature-agent": ("ChildPromptScreenTest", "AgentCustomPageTest", "AgentKeyPageTest", "AgentAccountQuotaScreenTest", "AgentScreenTest", "AgentActivityScreenTest", "AgentListPageTest", "AgentThemeTest"),
        "feature-terminal": ("TerminalScreenTest", "TerminalInteractionTest"),
        "smoke": ("NativeShellDeviceTest", "NativeChatDeviceTest", "NativeNotificationStartupTest"),
    }),
}


def suite_modules(suite, group=None):
    modules = SUITES[suite][1]
    if group is None:
        return modules
    if suite == "device" and group == "conversations":
        return {name: modules[name] for name in ("core-platform", "feature-chat", "feature-agent", "feature-settings", "feature-shell")}
    if suite == "device" and group in ("chat", "settings", "platform"):
        def runner(name):
            # Agent adds several minutes to the longest shard. Run it with
            # the smaller platform modules, once, on the same Android image.
            if name == "feature-chat":
                return "chat"
            if name in ("feature-settings", "feature-shell"):
                return "settings"
            return "platform"
        return {name: cases for name, cases in modules.items() if name != "smoke" and runner(name) == group}
    if suite != "device" or group not in ("smoke", "compose"):
        sys.exit("Unknown test group")
    return {name: cases for name, cases in modules.items() if (name == "smoke") == (group == "smoke")}


def verify(suite, group=None):
    directory = SUITES[suite][0]
    modules = suite_modules(suite, group)
    missing = []
    for module, required in modules.items():
        reports = NATIVE / module / "build" / directory
        passed = set()
        for report in reports.rglob("*.xml"):
            for case in ElementTree.parse(report).iter("testcase"):
                if all(case.find(tag) is None for tag in ("skipped", "failure", "error")):
                    passed.add(case.get("classname", "").rsplit(".", 1)[-1])
        missing.extend(f"{module}/{name}" for name in required if name not in passed)
    if missing:
        sys.exit("Missing successful test results for " + ", ".join(missing))


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "tasks":
        print(" ".join(f":{name}:connectedDebugAndroidTest" for name in suite_modules("device", sys.argv[2])))
    else:
        verify(*sys.argv[1:])
