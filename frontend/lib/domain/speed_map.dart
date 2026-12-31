/// Where the engine expects each runner to settle, and the pace that makes.
library;

enum Pace {
  slow('Slow'),
  moderate('Moderate'),
  genuine('Genuine');

  const Pace(this.label);
  final String label;
}

/// Where a runner is expected to settle, as the engine estimates it.
class Settling {
  const Settling({
    required this.runnerId,
    required this.number,
    required this.horse,
    this.barrier,
    this.lengths,
    this.source,
    this.order,
  });
  final String runnerId;
  final int number;
  final String horse;
  final int? barrier;

  /// Lengths behind the leader; null when there is no estimate.
  final double? lengths;
  final String? source;
  final int? order;

  bool get placed => lengths != null && order != null;
}

class SpeedMap {
  const SpeedMap({
    required this.raceId,
    required this.distance,
    required this.pace,
    required this.runners,
  });
  final String raceId;
  final int distance;
  final Pace pace;
  final List<Settling> runners;
}
