/// The race-day vocabulary every other racing model uses: statuses,
/// selection kinds, outcomes, blackbook subjects and dividends.
library;

enum RaceStatus {
  open('Open'),
  closed('Closed'),
  interim('Interim'),
  finalised('Final'),
  abandoned('Abandoned');

  const RaceStatus(this.label);
  final String label;

  String get wire => this == finalised ? 'final' : name;

  bool get isOpen => this == open;
  bool get hasResult => this == interim || this == finalised;
}

enum SelectionKind {
  top('Top pick'),
  value('Value'),
  eachWay('Each way');

  const SelectionKind(this.label);
  final String label;

  String get wire => this == eachWay ? 'each_way' : name;
}

enum Confidence {
  high('High'),
  medium('Medium'),
  low('Low');

  const Confidence(this.label);
  final String label;
}

enum Outcome {
  won('Won'),
  placed('Placed'),
  lost('Lost'),
  voided('Void');

  const Outcome(this.label);
  final String label;

  String get wire => this == voided ? 'void' : name;
}

enum SubjectType {
  horse('Horse', 'Horses'),
  jockey('Jockey', 'Jockeys'),
  trainer('Trainer', 'Trainers');

  const SubjectType(this.label, this.plural);
  final String label;
  final String plural;
}

class Dividend {
  const Dividend({
    required this.product,
    required this.tote,
    required this.positions,
    required this.dividend,
  });
  final String product;
  final String tote;
  final String positions;
  final double dividend;

  bool get isWin => product.toLowerCase() == 'win';
  bool get isPlace => product.toLowerCase() == 'place';
}
