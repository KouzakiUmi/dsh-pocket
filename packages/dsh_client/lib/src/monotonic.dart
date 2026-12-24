/// The process-local monotonic clock used by transport receipts. Consumers use
/// receipt age rather than a remote or UTC timestamp.
final _monotonic = Stopwatch()..start();

int monotonicMs() => _monotonic.elapsedMilliseconds;
