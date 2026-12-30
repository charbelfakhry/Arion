import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/format.dart' as fmt;
import '../common/widgets.dart';
import '../domain/client.dart';
import '../state/providers.dart';
import '../domain/racing.dart';
import '../navigation.dart';
import '../style/tokens.dart';

class BlackbookScreen extends ConsumerWidget {
  const BlackbookScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final book = ref.watch(blackbookProvider);
    return CustomScrollView(
      slivers: [
        SliverToBoxAdapter(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(
              Space.l,
              Space.xl,
              Space.l,
              Space.l,
            ),
            child: PageWidth(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text('Blackbook', style: Typo.display),
                  const SizedBox(height: Space.xs),
                  Text(
                    'Follow horses, jockeys and trainers. Arion alerts you '
                    'when they are entered, scratched, firm or race.',
                    style: Typo.bodyMuted,
                  ),
                  const SizedBox(height: Space.l),
                  const _Search(),
                ],
              ),
            ),
          ),
        ),
        ...book.when(
          skipLoadingOnRefresh: true,
          loading: () => [const SliverToBoxAdapter(child: LoadingNotice())],
          error: (e, _) => [
            SliverToBoxAdapter(
              child: ErrorNotice(
                error: e,
                onRetry: () => ref.invalidate(blackbookProvider),
              ),
            ),
          ],
          data: (entries) => entries.isEmpty
              ? [
                  const SliverToBoxAdapter(
                    child: EmptyNotice(
                      icon: Icons.bookmarks_outlined,
                      title: 'Your blackbook is empty',
                      body: 'Search above, or tap a runner on any race card.',
                    ),
                  ),
                ]
              : [
                  SliverPadding(
                    padding: const EdgeInsets.fromLTRB(
                      Space.l,
                      Space.s,
                      Space.l,
                      Space.xxl,
                    ),
                    sliver: SliverList.builder(
                      itemCount: entries.length,
                      itemBuilder: (_, i) => PageWidth(
                        child: Padding(
                          padding: const EdgeInsets.only(bottom: Space.s),
                          child: EntryTile(
                            key: ValueKey(entries[i].id),
                            entry: entries[i],
                          ),
                        ),
                      ),
                    ),
                  ),
                ],
        ),
      ],
    );
  }
}

class _Search extends ConsumerStatefulWidget {
  const _Search();

  @override
  ConsumerState<_Search> createState() => _SearchState();
}

class _SearchState extends ConsumerState<_Search> {
  final _text = TextEditingController();
  SubjectType _type = SubjectType.horse;
  String _query = '';
  Timer? _debounce;

  @override
  void dispose() {
    _debounce?.cancel();
    _text.dispose();
    super.dispose();
  }

  void _changed(String q) {
    _debounce?.cancel();
    _debounce = Timer(Motion.debounce, () {
      if (mounted) setState(() => _query = q.trim());
    });
  }

  @override
  Widget build(BuildContext context) {
    final searching = _query.length >= 2;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        SegmentedButton<SubjectType>(
          segments: [
            for (final t in SubjectType.values)
              ButtonSegment(value: t, label: Text(t.plural)),
          ],
          selected: {_type},
          showSelectedIcon: false,
          onSelectionChanged: (s) => setState(() => _type = s.first),
          style: SegmentedButton.styleFrom(
            backgroundColor: Palette.surface,
            selectedBackgroundColor: Palette.turfDeep,
            selectedForegroundColor: Palette.turf,
            foregroundColor: Palette.muted,
            side: const BorderSide(color: Palette.line),
          ),
        ),
        const SizedBox(height: Space.m),
        TextField(
          controller: _text,
          onChanged: _changed,
          maxLength: 60,
          decoration: InputDecoration(
            prefixIcon: const Icon(Icons.search, color: Palette.muted),
            hintText: 'Search ${_type.plural.toLowerCase()} by name',
            counterText: '',
          ),
        ),
        if (searching) _Hits(query: (type: _type, q: _query)),
      ],
    );
  }
}

class _Hits extends ConsumerWidget {
  const _Hits({required this.query});
  final SearchQuery query;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final hits = ref.watch(searchProvider(query));
    return Padding(
      padding: const EdgeInsets.only(top: Space.s),
      child: Panel(
        padding: const EdgeInsets.symmetric(vertical: Space.xs),
        child: AsyncBody(
          value: hits,
          onRetry: () => ref.invalidate(searchProvider(query)),
          data: (list) => list.isEmpty
              ? Padding(
                  padding: const EdgeInsets.all(Space.l),
                  child: Text(
                    'No ${query.type.plural.toLowerCase()} start with '
                    '“${query.q}”.',
                    style: Typo.bodyMuted,
                  ),
                )
              : Column(
                  children: [
                    for (final h in list)
                      _HitLine(key: ValueKey(h.id), type: query.type, hit: h),
                  ],
                ),
        ),
      ),
    );
  }
}

class _HitLine extends ConsumerStatefulWidget {
  const _HitLine({super.key, required this.type, required this.hit});
  final SubjectType type;
  final SearchHit hit;

  @override
  ConsumerState<_HitLine> createState() => _HitLineState();
}

class _HitLineState extends ConsumerState<_HitLine> {
  bool _busy = false;

  Future<void> _follow() async {
    setState(() => _busy = true);
    try {
      await ref
          .read(blackbookProvider.notifier)
          .follow(widget.type, widget.hit.id);
    } on Object catch (e) {
      if (mounted) showError(context, e);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final h = widget.hit;
    return ListTile(
      title: Text(h.name, style: Typo.body),
      subtitle: h.detail == null ? null : Text(h.detail!, style: Typo.small),
      trailing: h.followed
          ? const Tag('Following', tone: Palette.amber)
          : TextButton.icon(
              onPressed: _busy ? null : _follow,
              icon: const Icon(Icons.bookmark_add_outlined, size: 18),
              label: const Text('Follow'),
            ),
    );
  }
}

class EntryTile extends ConsumerStatefulWidget {
  const EntryTile({super.key, required this.entry});
  final BlackbookEntry entry;

  @override
  ConsumerState<EntryTile> createState() => _EntryTileState();
}

class _EntryTileState extends ConsumerState<EntryTile> {
  bool _open = false;
  late final _note = TextEditingController(text: widget.entry.note ?? '');

  @override
  void dispose() {
    _note.dispose();
    super.dispose();
  }

  Future<void> _run(Future<void> Function(Blackbook) action) async {
    try {
      await action(ref.read(blackbookProvider.notifier));
    } on Object catch (e) {
      if (mounted) showError(context, e);
    }
  }

  @override
  Widget build(BuildContext context) {
    final e = widget.entry;
    final next = e.next;
    return Panel(
      padding: EdgeInsets.zero,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          ListTile(
            onTap: () => setState(() => _open = !_open),
            leading: Icon(_icon(e.type), color: Palette.amber),
            title: Text(e.name, style: Typo.heading),
            subtitle: Text(
              next == null
                  ? (e.note?.isNotEmpty ?? false)
                        ? e.note!
                        : e.type.label
                  : 'Next: ${next.venue} R${next.raceNumber}, '
                        '${fmt.clock(next.start)}',
              style: Typo.small.copyWith(
                color: next == null ? Palette.muted : Palette.turf,
              ),
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
            ),
            trailing: Icon(
              _open ? Icons.expand_less : Icons.expand_more,
              color: Palette.muted,
            ),
          ),
          if (_open)
            Padding(
              padding: const EdgeInsets.fromLTRB(Space.l, 0, Space.l, Space.l),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  if (next != null)
                    Align(
                      alignment: Alignment.centerLeft,
                      child: TextButton.icon(
                        onPressed: () => openRace(context, next.raceId),
                        icon: const Icon(Icons.arrow_forward, size: 18),
                        label: Text(
                          'Open ${next.venue} R${next.raceNumber} '
                          '(#${next.number} ${next.horse})',
                        ),
                      ),
                    ),
                  TextField(
                    controller: _note,
                    maxLength: 500,
                    minLines: 1,
                    maxLines: 4,
                    decoration: const InputDecoration(labelText: 'Note'),
                    onSubmitted: (v) => _run((b) => b.save(e.id, note: v)),
                  ),
                  Align(
                    alignment: Alignment.centerRight,
                    child: TextButton(
                      onPressed: () =>
                          _run((b) => b.save(e.id, note: _note.text)),
                      child: const Text('Save note'),
                    ),
                  ),
                  const SectionLabel('Alert me when'),
                  for (final key in AlertPrefs.labels.keys)
                    SwitchListTile(
                      contentPadding: EdgeInsets.zero,
                      dense: true,
                      title: Text(AlertPrefs.labels[key]!, style: Typo.body),
                      value: e.alerts[key],
                      onChanged: (on) => _run(
                        (b) =>
                            b.save(e.id, alerts: e.alerts.withValue(key, on)),
                      ),
                    ),
                  const SizedBox(height: Space.s),
                  OutlinedButton.icon(
                    style: OutlinedButton.styleFrom(
                      foregroundColor: Palette.coral,
                    ),
                    onPressed: () => _run((b) => b.unfollow(e.id)),
                    icon: const Icon(Icons.bookmark_remove_outlined, size: 18),
                    label: Text('Remove ${e.name}'),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }

  static IconData _icon(SubjectType t) => switch (t) {
    SubjectType.horse => Icons.pets,
    SubjectType.jockey => Icons.sports_motorsports_outlined,
    SubjectType.trainer => Icons.badge_outlined,
  };
}
