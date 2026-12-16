// Pocket 默认静态交接，首页就绪即淡出，不播放音效或触感。
// 只有用户自选的媒体会播放一轮，轻点随时跳过。系统减少动画时直接交接。

abstract final class LaunchMotion {
  /// The whole layer fading away once the app is usable.
  static const leave = Duration(milliseconds: 300);

  /// A custom launch screen fading in over the system's picture.
  static const customIn = Duration(milliseconds: 360);

  /// The system's launch icon square on AOSP (launch/LaunchGeometry.kt): where a preview
  /// without a measured splash puts it.
  static const iconSize = 160.0;
}
