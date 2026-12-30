package au.arion.blackbook;

import au.arion.blackbook.BlackbookDto.Alerts;
import au.arion.blackbook.BlackbookDto.Entry;
import au.arion.blackbook.BlackbookDto.NextStart;
import au.arion.blackbook.BlackbookRepository.EntryRow;
import au.arion.blackbook.BlackbookRepository.Prefs;

/** Blackbook rows to response bodies, and request switches to repository preferences. */
final class BlackbookMapper {
    private BlackbookMapper() {}

    static Entry entry(EntryRow e) {
        return new Entry(
                e.id(),
                e.type(),
                e.subjectId(),
                e.name(),
                e.note(),
                new Alerts(e.onEntry(), e.onScratch(), e.onFirming(), e.onJump(), e.onResult()),
                e.createdAt(),
                e.nextRaceId() == null
                        ? null
                        : new NextStart(
                                e.nextRaceId(),
                                e.nextVenue(),
                                e.nextRaceNumber(),
                                e.nextStart(),
                                e.nextRunnerId(),
                                e.nextNumber(),
                                e.nextHorse()));
    }

    /** The switches a request gave; null ones are left to the repository's defaults. */
    static Prefs prefs(Alerts a) {
        return a == null
                ? new Prefs(null, null, null, null, null)
                : new Prefs(a.entry(), a.scratch(), a.firming(), a.jump(), a.result());
    }
}
