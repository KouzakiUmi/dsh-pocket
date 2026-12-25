import '../l10n/l10n.dart';
import '../update/update_config.dart' show projectRepo, publicApkRepo;

/// Build-time app metadata.
///
/// There is no package_info plugin in the dependency set, so the version is a
/// constant kept in sync with `pubspec.yaml` (checked by tooling tests). Release builds can
/// override it with `--dart-define=DSH_APP_VERSION=1.2.0+7`.
abstract final class AppInfo {
  static const version = String.fromEnvironment('DSH_APP_VERSION', defaultValue: '2.3.21+1');

  /// "1.0.0 (1)" for display.
  static String get displayVersion {
    final parts = version.split('+');
    return parts.length == 2 ? '${parts[0]} (${parts[1]})' : version;
  }

  /// The app's name as the phone shows it: launcher, Recents, notifications, system
  /// settings, the licence page. Matches `android:label` in AndroidManifest.xml.
  static const name = 'DSH Pocket';

  /// The in-app wordmark: the drawer's lockup, the welcome page and the brand mark's
  /// spoken label.
  static const wordmark = name;

  /// Required wording: the app is built on DSH but is not an official DeepSeek product.
  /// Shown on the About and licence pages.
  static String get disclaimer => appL10n.stateAppDisclaimer;

  /// The line under the brand mark (welcome page, 关于 dsh-go).
  static String get slogan => appL10n.appSlogan;

  /// Project source and download links for this distribution.
  static const officialRepo = projectRepo;
  static const officialRepoHost = 'github.com/$officialRepo';
  static const officialRepoUrl = 'https://github.com/$officialRepo';
  static const officialWebsiteHost = 'github.com/$publicApkRepo/releases/latest';
  static const officialWebsiteUrl = 'https://$officialWebsiteHost';

  /// Maintainer of this distribution.
  static const author = 'KouzakiUmi';
  static const authorGithubUrl = 'https://github.com/$author';

  static const authorBilibiliHost = 'space.bilibili.com/3044708';
  static const authorBilibiliUrl = 'https://$authorBilibiliHost';

  /// DSH Go and its original author, separate from this fork's distribution.
  static const upstreamAuthor = 'ccch1mneyyy';
  static const upstreamRepo = '$upstreamAuthor/dsh-go';

  static List<(String, String, String, String)> upstreamLinks(L10n l10n) => [
    ('repo', l10n.hubAboutUpstreamRepo, 'github.com/$upstreamRepo', 'https://github.com/$upstreamRepo'),
    ('website', l10n.hubAboutPersonalSite, 'chimneys.ai', 'https://chimneys.ai'),
    ('github', l10n.hubAboutGithub, '@$upstreamAuthor', 'https://github.com/$upstreamAuthor'),
    ('bilibili', l10n.hubAboutBilibili, 'ccchimneyyy', 'https://b23.tv/9WBns6Y'),
    ('x', l10n.hubAboutX, '@cccch1mneyyyy', 'https://x.com/cccch1mneyyyy'),
  ];

  static const deepseekPlatform = 'https://platform.deepseek.com/api_keys';
  static const remoteConsole = 'https://dsh.r2049.cn/app';

  /// DSH Remote's upstream, credited under the DSH Remote card as its GitHub
  /// handle and name.
  static const remoteProject = 'liguobao/ds-harness-remote';
  static const remoteProjectUrl = 'https://github.com/$remoteProject';
}
