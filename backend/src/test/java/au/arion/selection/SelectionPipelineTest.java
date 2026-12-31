package au.arion.selection;

import static org.assertj.core.api.Assertions.assertThat;

import au.arion.TestDatabase;
import au.arion.feed.Feed;
import au.arion.feed.FeedRepository;
import au.arion.feed.FormGuideMapper;
import au.arion.feed.FormRepository;
import au.arion.feed.LadbrokesMapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = TestDatabase.URL_ENV, matches = ".+")
class SelectionPipelineTest {
    static final ObjectMapper MAPPER = JsonMapper.builder().build();
    TestDatabase db;
    FeedRepository feed;
    FormRepository form;
    SelectionRepository store;
    SelectionPipeline pipeline;
    Feed.Event open;

    static String fixture(String name) {
        try (InputStream in =
                SelectionPipelineTest.class.getResourceAsStream("/ladbrokes/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void setUp() {
        db = TestDatabase.fresh();
        feed = new FeedRepository(db.app, db.tx);
        form = new FormRepository(db.app, db.tx);
        store = new SelectionRepository(db.app, db.tx, MAPPER);
        pipeline =
                new SelectionPipeline(
                        store, new ModelClient(MAPPER, new ModelSettings("", "", 0.6)));
        feed.saveMeetings(LadbrokesMapper.meetings(MAPPER.readTree(fixture("meetings.json"))));
        open = LadbrokesMapper.event(MAPPER.readTree(fixture("event_open.json")));
        feed.saveEvent(open);
        form.saveForm(
                open.id(),
                LocalDate.of(2026, 12, 30),
                FormGuideMapper.page(fixture("form_page.html"), MAPPER));
    }

    @Test
    void loadSeesTheFieldFormAndPrices() {
        var race = store.load(open.id()).orElseThrow();
        assertThat(race.distance()).isEqualTo(2000);
        assertThat(race.track()).isEqualTo("Canberra");
        assertThat(race.runners()).hasSize(open.entrants().size());
        assertThat(race.active()).allSatisfy(r -> assertThat(r.winPrice()).isNotNull());
        assertThat(race.runners().stream().mapToLong(r -> r.runs().size()).sum()).isPositive();
        assertThat(race.runners())
                .allSatisfy(
                        r ->
                                assertThat(r.runs())
                                        .allSatisfy(
                                                x -> assertThat(x.date()).isBefore(race.date())));
        assertThat(race.runners().stream().filter(r -> !r.stats().isEmpty())).isNotEmpty();
    }

    @Test
    void selectionIsPublishedOnceWithEveryRuleExplained() {
        long run = pipeline.select(open.id(), Instant.now(), true);
        assertThat(run).isPositive();
        assertThat(db.count("SELECT count(*) FROM arion.rule_outcome WHERE run_id = ?", run))
                .isEqualTo(8);
        assertThat(
                        db.count(
                                "SELECT count(*) FROM arion.rule_outcome WHERE run_id = ? AND btrim(reason) = ''",
                                run))
                .isZero();
        assertThat(db.count("SELECT count(*) FROM arion.runner_assessment WHERE run_id = ?", run))
                .isEqualTo(open.entrants().stream().filter(e -> !e.scratched()).count());
        assertThat(
                        db.count(
                                "SELECT round(sum(final_prob) * 100) FROM arion.runner_assessment WHERE run_id = ?",
                                run))
                .isEqualTo(100);
        assertThat(
                        db.count(
                                "SELECT count(*) FROM arion.selection WHERE race_id = ? AND kind = 'top'",
                                open.id()))
                .isEqualTo(1);
        long published =
                db.count("SELECT count(*) FROM arion.selection WHERE race_id = ?", open.id());
        assertThat(
                        db.count(
                                "SELECT count(*) FROM arion.domain_event WHERE kind = 'selection_published'"))
                .isEqualTo(published);
        assertThat(
                        db.count(
                                "SELECT count(*) FROM arion.selection_run WHERE race_id = ? AND model_mode = 'off'",
                                open.id()))
                .isEqualTo(1);
        // Assessed races leave the selection window.
        assertThat(store.due(open.advertisedStart().minusSeconds(1800), 60, 2))
                .doesNotContain(open.id());
    }

    @Test
    void backfillAssessesWithoutPublishing() {
        pipeline.select(open.id(), Instant.now(), false);
        assertThat(db.count("SELECT count(*) FROM arion.runner_assessment")).isPositive();
        assertThat(db.count("SELECT count(*) FROM arion.selection")).isZero();
    }

    @Test
    void settlementPaysTheTopPick() {
        assertThat(store.due(open.advertisedStart().minusSeconds(1800), 60, 2)).contains(open.id());
        pipeline.select(open.id(), Instant.now(), true);
        UUID top =
                db.app.queryForObject(
                        "SELECT runner_id FROM arion.selection WHERE race_id = ? AND kind = 'top'",
                        UUID.class,
                        open.id());
        BigDecimal price =
                db.app.queryForObject(
                        "SELECT price FROM arion.selection WHERE race_id = ? AND kind = 'top'",
                        BigDecimal.class,
                        open.id());
        var others =
                open.entrants().stream()
                        .filter(e -> !e.scratched() && !e.id().equals(top))
                        .toList();
        var results =
                List.of(
                        new Feed.Placing(top, 1, BigDecimal.ZERO),
                        new Feed.Placing(others.get(0).id(), 2, BigDecimal.ONE),
                        new Feed.Placing(others.get(1).id(), 3, new BigDecimal("2.5")));
        var fin =
                new Feed.Event(
                        open.id(),
                        open.meetingId(),
                        open.meetingName(),
                        open.number(),
                        open.name(),
                        Feed.Status.FINAL,
                        open.advertisedStart(),
                        open.advertisedStart(),
                        open.distance(),
                        open.trackCondition(),
                        open.rail(),
                        open.prizeTotal(),
                        3,
                        null,
                        open.entrants(),
                        results,
                        List.of());
        assertThat(store.settle(open.id())).isZero();
        feed.saveEvent(fin);
        long published =
                db.count("SELECT count(*) FROM arion.selection WHERE race_id = ?", open.id());
        assertThat(store.settle(open.id())).isEqualTo((int) published);
        assertThat(store.settle(open.id())).isZero();
        var units =
                db.app.queryForObject(
                        "SELECT s.units FROM arion.selection_settlement s JOIN arion.selection x USING (selection_id) WHERE x.kind = 'top'",
                        BigDecimal.class);
        assertThat(units).isEqualByComparingTo(price.subtract(BigDecimal.ONE));
    }

    @Test
    void inRunSettlingPosition() {
        assertThat(SelectionRepository.settled("3-3-5")).isEqualTo(3);
        assertThat(SelectionRepository.settled("17-17-11")).isEqualTo(17);
        assertThat(SelectionRepository.settled("")).isNull();
        assertThat(SelectionRepository.settled(null)).isNull();
    }
}
