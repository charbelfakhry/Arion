import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/race_bits.dart';
import '../common/widgets.dart';
import '../state/providers.dart';
import '../domain/racing.dart';
import '../style/tokens.dart';

/// Add a runner's horse, jockey or trainer to the blackbook.
Future<void> showFollowSheet(
  BuildContext context, {
  required String raceId,
  required Runner runner,
}) => showModalBottomSheet<void>(
  context: context,
  backgroundColor: Palette.surface,
  showDragHandle: true,
  constraints: const BoxConstraints(maxWidth: 560),
  builder: (_) => _FollowSheet(raceId: raceId, runner: runner),
);

class _FollowSheet extends StatelessWidget {
  const _FollowSheet({required this.raceId, required this.runner});
  final String raceId;
  final Runner runner;

  @override
  Widget build(BuildContext context) {
    final r = runner;
    return SafeArea(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(Space.xl, 0, Space.xl, Space.xl),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Saddlecloth(r.number),
                const SizedBox(width: Space.m),
                Expanded(child: Text(r.horse, style: Typo.title)),
              ],
            ),
            const SizedBox(height: Space.s),
            Text(
              'Follow in your blackbook to be alerted when they are '
              'entered, scratched, firm or race.',
              style: Typo.bodyMuted,
            ),
            const SizedBox(height: Space.l),
            _FollowLine(
              raceId: raceId,
              type: SubjectType.horse,
              id: r.horseId,
              name: r.horse,
              following: r.followed.contains(SubjectType.horse),
            ),
            if (r.jockeyId != null)
              _FollowLine(
                raceId: raceId,
                type: SubjectType.jockey,
                id: r.jockeyId!,
                name: r.jockey ?? 'Jockey',
                following: r.followed.contains(SubjectType.jockey),
              ),
            if (r.trainerId != null)
              _FollowLine(
                raceId: raceId,
                type: SubjectType.trainer,
                id: r.trainerId!,
                name: r.trainer ?? 'Trainer',
                following: r.followed.contains(SubjectType.trainer),
              ),
          ],
        ),
      ),
    );
  }
}

class _FollowLine extends ConsumerStatefulWidget {
  const _FollowLine({
    required this.raceId,
    required this.type,
    required this.id,
    required this.name,
    required this.following,
  });
  final String raceId;
  final SubjectType type;
  final int id;
  final String name;
  final bool following;

  @override
  ConsumerState<_FollowLine> createState() => _FollowLineState();
}

class _FollowLineState extends ConsumerState<_FollowLine> {
  bool _busy = false;
  late bool _following = widget.following;

  Future<void> _follow() async {
    setState(() => _busy = true);
    try {
      await ref
          .read(blackbookActionsProvider)
          .follow(widget.type, widget.id, raceId: widget.raceId);
      if (!mounted) return;
      setState(() => _following = true);
    } on Object catch (e) {
      if (mounted) showError(context, e);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: Space.xs),
    child: Row(
      children: [
        SizedBox(
          width: 72,
          child: Text(widget.type.label.toUpperCase(), style: Typo.label),
        ),
        Expanded(child: Text(widget.name, style: Typo.body)),
        if (_following)
          const Tag('Following', tone: Palette.amber)
        else
          OutlinedButton.icon(
            onPressed: _busy ? null : _follow,
            icon: const Icon(Icons.bookmark_add_outlined, size: 18),
            label: const Text('Follow'),
          ),
      ],
    ),
  );
}
