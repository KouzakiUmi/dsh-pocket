import '../../companion/companion_notice_channel.dart';

/// Kinds of apps people most often want her to watch: messages, SMS,
/// calendar, mail, parcels. They lead the list but are never preselected.
const recommendedCompanionNoticePackages = [
  'com.tencent.mm',
  'com.tencent.mobileqq',
  'com.tencent.tim',
  'com.google.android.apps.messaging',
  'com.android.mms',
  'com.samsung.android.messaging',
  'com.google.android.calendar',
  'com.android.calendar',
  'com.google.android.gm',
  'com.tencent.androidqqmail',
  'com.netease.mail',
  'com.microsoft.office.outlook',
  'com.cainiao.wireless',
  'com.sf.activity',
];

/// Recent apps, recommended kinds first, then the busiest; apps she still
/// reads but that have been quiet for seven days stay at the end, so they
/// can be turned off.
List<CompanionNoticeApp> orderedCompanionNoticeApps(CompanionNoticeStatus status, List<CompanionNoticeApp> apps) {
  int rank(String pkg) {
    final i = recommendedCompanionNoticePackages.indexOf(pkg);
    return i < 0 ? recommendedCompanionNoticePackages.length : i;
  }

  final recent = [...apps]
    ..sort((a, b) {
      final byKind = rank(a.pkg).compareTo(rank(b.pkg));
      return byKind != 0 ? byKind : b.count.compareTo(a.count);
    });
  final listed = {for (final app in recent) app.pkg};
  return [
    ...recent,
    for (final MapEntry(key: pkg, value: level) in status.levels.entries)
      if (level != CompanionNoticeLevel.off && !listed.contains(pkg)) (pkg: pkg, name: pkg, count: 0, icon: null),
  ];
}
