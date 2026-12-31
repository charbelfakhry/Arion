package au.arion.feed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import au.arion.TestDatabase;
import au.arion.feed.Feed.Entrant;
import au.arion.feed.Feed.Event;
import au.arion.feed.Feed.Meeting;
import au.arion.feed.Feed.RaceRef;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = TestDatabase.URL_ENV, matches = ".+")
class FeedRepositoryTest {
    static final LocalDate DAY = LocalDate.of(2026, 12, 30);
    TestDatabase db;
    FeedRepository store;
    FormRepository forms;
    Event open;

    @BeforeEach
    void setUp() {
        db = TestDatabase.fresh();
        store = new FeedRepository(db.app, db.tx);
        forms = new FormRepository(db.app, db.tx);
        store.saveMeetings(LadbrokesMapper.meetings(FeedMapperTest.json("meetings.json")));
        open = LadbrokesMapper.event(FeedMapperTest.json("event_open.json"));
    }

    long events(String kind) {
        return db.count(
                "SELECT count(*) FROM arion.domain_event WHERE kind = ?::arion.event_kind", kind);
    }

    @Test
    void meetingsLoadRacesOnce() {
        assertThat(db.count("SELECT count(*) FROM arion.race")).isEqualTo(15);
        store.saveMeetings(LadbrokesMapper.meetings(FeedMapperTest.json("meetings.json")));
        assertThat(db.count("SELECT count(*) FROM arion.race")).isEqualTo(15);
        assertThat(db.count("SELECT max(version) FROM arion.race")).isEqualTo(1);
    }

    @Test
    void anUnchangedPollWritesNothing() {
        store.saveEvent(open);
        int runners = open.entrants().size();
        assertThat(db.count("SELECT count(*) FROM arion.runner WHERE race_id = ?", open.id()))
                .isEqualTo(runners);
        assertThat(events("runner_accepted")).isEqualTo(runners);
        long ticks = db.count("SELECT count(*) FROM arion.price_tick");
        long flucs = db.count("SELECT count(*) FROM arion.price_fluc");
        long version = db.count("SELECT version FROM arion.race WHERE race_id = ?", open.id());
        assertThat(ticks).isPositive();
        // The bookmaker's history, at the times it reports, raising no events of its own.
        long reported =
                open.entrants().stream()
                        .filter(e -> e.number() >= 1 && e.number() <= 40 && e.flucs() != null)
                        .mapToLong(e -> e.flucs().changes().size())
                        .sum();
        assertThat(flucs).isPositive().isEqualTo(reported);

        store.saveEvent(open);
        assertThat(db.count("SELECT count(*) FROM arion.domain_event")).isEqualTo(runners);
        assertThat(db.count("SELECT count(*) FROM arion.price_tick")).isEqualTo(ticks);
        assertThat(db.count("SELECT count(*) FROM arion.price_fluc")).isEqualTo(flucs);
        assertThat(db.count("SELECT version FROM arion.race WHERE race_id = ?", open.id()))
                .isEqualTo(version);
    }

    @Test
    void aPriceMoveIsOneEventAndOneTick() {
        store.saveEvent(open);
        long ticks = db.count("SELECT count(*) FROM arion.price_tick");
        var moved = new ArrayList<>(open.entrants());
        var first = moved.stream().filter(e -> e.win() != null).findFirst().orElseThrow();
        moved.set(moved.indexOf(first), withWin(first, first.win().add(new BigDecimal("1.50"))));
        store.saveEvent(withEntrants(open, moved));
        assertThat(events("price_moved")).isEqualTo(1);
        assertThat(db.count("SELECT count(*) FROM arion.price_tick")).isEqualTo(ticks + 1);
    }

    @Test
    void formIdentifiesHorsesAndKeepsOnlyEarlierRuns() {
        store.saveEvent(open);
        long horses = db.count("SELECT count(*) FROM arion.horse");
        var form =
                FormGuideMapper.page(
                        FeedMapperTest.fixture("form_page.html"), FeedMapperTest.MAPPER);
        forms.saveForm(open.id(), DAY, form);

        assertThat(db.count("SELECT count(*) FROM arion.horse")).isEqualTo(horses);
        assertThat(db.count("SELECT count(*) FROM arion.horse WHERE source_id IS NOT NULL"))
                .isEqualTo(form.runners().size());
        assertThat(db.count("SELECT count(*) FROM arion.past_run")).isPositive();
        assertThat(db.count("SELECT count(*) FROM arion.past_run WHERE run_date >= ?", DAY))
                .isZero();
        assertThat(db.count("SELECT count(*) FROM arion.past_run WHERE speed_figure IS NOT NULL"))
                .isPositive();
        assertThat(db.count("SELECT count(*) FROM arion.runner_stat")).isPositive();
        assertThat(
                        db.count(
                                "SELECT count(*) FROM arion.race WHERE race_id = ? AND form_loaded_at IS NOT NULL",
                                open.id()))
                .isEqualTo(1);
        assertThat(
                        db.count(
                                "SELECT count(*) FROM arion.runner WHERE race_id = ? AND early_speed IS NOT NULL",
                                open.id()))
                .isPositive();

        // Reloading is idempotent, and the identified horse is reused by the next race's field.
        forms.saveForm(open.id(), DAY, form);
        assertThat(db.count("SELECT count(*) FROM arion.horse")).isEqualTo(horses);
        // A form page from after a run can never leak that run into an earlier race.
        forms.saveForm(open.id(), LocalDate.of(2026, 1, 1), form);
        assertThat(db.count("SELECT count(*) FROM arion.past_run WHERE run_date >= ?", DAY))
                .isZero();
    }

    @Test
    void finalEventPostsOneResultRevision() {
        var fin = LadbrokesMapper.event(FeedMapperTest.json("event_final.json"));
        assertThatThrownBy(() -> store.saveEvent(fin)).isInstanceOf(FeedException.class);
        store.saveMeetings(
                List.of(
                        new Meeting(
                                fin.meetingId(),
                                "Yarra Valley",
                                DAY,
                                "VIC",
                                "AUS",
                                "T",
                                null,
                                null,
                                List.of(
                                        new RaceRef(
                                                fin.id(),
                                                fin.number(),
                                                fin.name(),
                                                fin.advertisedStart(),
                                                fin.distance(),
                                                Feed.Status.OPEN,
                                                null)))));
        store.saveEvent(fin);
        store.saveEvent(fin);
        assertThat(db.count("SELECT count(*) FROM arion.result WHERE race_id = ?", fin.id()))
                .isEqualTo(1);
        assertThat(db.count("SELECT count(*) FROM arion.result_place WHERE race_id = ?", fin.id()))
                .isEqualTo(fin.results().size());
        assertThat(db.count("SELECT count(*) FROM arion.dividend WHERE race_id = ?", fin.id()))
                .isPositive();
        assertThat(events("result_posted")).isEqualTo(1);
        assertThat(events("race_status")).isEqualTo(1);
        long scratched = fin.entrants().stream().filter(Entrant::scratched).count();
        assertThat(events("runner_scratched")).isZero(); // scratched before we first saw them
        assertThat(
                        db.count(
                                "SELECT count(*) FROM arion.runner WHERE race_id = ? AND scratched_at IS NOT NULL",
                                fin.id()))
                .isEqualTo(scratched);
    }

    static Entrant withWin(Entrant e, BigDecimal win) {
        return new Entrant(
                e.id(),
                e.name(),
                e.number(),
                e.barrier(),
                e.scratched(),
                e.scratchedAt(),
                win,
                e.place(),
                e.jockey(),
                e.trainer(),
                e.trainerLocation(),
                e.weight(),
                e.claim(),
                e.gear(),
                e.lastStarts(),
                e.settleLengths(),
                e.settleLabel(),
                e.flucs(),
                e.jockeyForm(),
                e.withJockey());
    }

    static Event withEntrants(Event e, List<Entrant> entrants) {
        return new Event(
                e.id(),
                e.meetingId(),
                e.meetingName(),
                e.number(),
                e.name(),
                e.status(),
                e.advertisedStart(),
                e.actualStart(),
                e.distance(),
                e.trackCondition(),
                e.rail(),
                e.prizeTotal(),
                e.positionsPaid(),
                e.protest(),
                entrants,
                e.results(),
                e.dividends());
    }
}
