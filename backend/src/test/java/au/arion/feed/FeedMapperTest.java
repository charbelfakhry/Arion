package au.arion.feed;

import static org.junit.jupiter.api.Assertions.*;

import au.arion.feed.Feed.Status;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class FeedMapperTest {
    static final ObjectMapper MAPPER = JsonMapper.builder().build();

    static String fixture(String name) {
        try (InputStream in = FeedMapperTest.class.getResourceAsStream("/ladbrokes/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static JsonNode json(String name) {
        return MAPPER.readTree(fixture(name));
    }

    @Test
    void meetingsCarryRacesWithStartTimes() {
        var meetings = LadbrokesMapper.meetings(json("meetings.json"));
        assertEquals(2, meetings.size());
        var first = meetings.get(0);
        assertEquals("Canberra", first.venue());
        assertEquals(LocalDate.of(2026, 12, 30), first.date());
        assertEquals("AUS", first.country());
        assertFalse(first.races().isEmpty());
        assertEquals(1, first.races().get(0).number());
        assertTrue(first.races().get(0).distance() >= 800);
    }

    @Test
    void openEventMapsPricesSpeedMapAndForm() {
        var e = LadbrokesMapper.event(json("event_open.json"));
        assertEquals(Status.OPEN, e.status());
        assertEquals(2000, e.distance());
        assertNotNull(e.advertisedStart());
        var active = e.entrants().stream().filter(x -> !x.scratched()).toList();
        assertFalse(active.isEmpty());
        var r = active.get(0);
        assertNotNull(r.win(), "open runners have a fixed win price");
        assertTrue(r.win().compareTo(BigDecimal.ONE) > 0);
        assertNotNull(r.jockey());
        assertNotNull(r.weight());
        assertTrue(e.results().isEmpty());
        // Numbers are unique within the primary market.
        assertEquals(
                e.entrants().size(),
                e.entrants().stream().mapToInt(Feed.Entrant::number).distinct().count());
    }

    @Test
    void finalEventMapsResultsDividendsProtestAndScratchings() {
        var e = LadbrokesMapper.event(json("event_final.json"));
        assertEquals(Status.FINAL, e.status());
        assertEquals(1, e.results().get(0).position());
        assertNotNull(e.protest());
        assertFalse(e.dividends().isEmpty());
        var scratched =
                e.entrants().stream().filter(Feed.Entrant::scratched).findFirst().orElseThrow();
        assertNull(scratched.win(), "a zero price is no price");
        assertNotNull(scratched.scratchedAt());
        assertNull(scratched.settleLabel(), "invalid speed-map entries are dropped");
    }

    @Test
    void placeholderRidersAreNoJockey() {
        var unbooked =
                MAPPER.readTree(
                        """
                        {"entrant_id": "00000000-0000-0000-0000-0000000000c1", "name": "Gerace",
                         "runner_number": 15, "jockey": "Unknown", "trainer_name": " TBA ",
                         "jockey_past_performances": {"last_50_starts": {"number_of_starts": 50,
                           "number_of_wins": 9}}}
                        """);
        var e = LadbrokesMapper.entrant(unbooked);
        assertNull(e.jockey());
        assertNull(e.trainer());
        assertNull(e.jockeyForm());
        assertEquals(
                "Jean Van Overmeire",
                LadbrokesMapper.person(MAPPER.readTree("{\"j\": \"Jean Van Overmeire\"}"), "j"));
    }

    @Test
    void statusMapping() {
        assertEquals(Status.FINAL, LadbrokesMapper.status("Paying"));
        assertEquals(Status.CLOSED, LadbrokesMapper.status("Closed"));
        assertEquals(Status.ABANDONED, LadbrokesMapper.status("Abandoned"));
        assertEquals(Status.OPEN, LadbrokesMapper.status(null));
    }

    @Test
    void formPageExtractsRaceAcrossChunks() {
        var race = FormGuideMapper.page(fixture("form_page.html"), MAPPER);
        var direct = FormGuideMapper.race(json("form_race.json"));
        assertEquals(direct, race);
        assertEquals("BM65", race.raceClass());
        var r = race.runners().get(0);
        assertEquals("2227813", r.horseId());
        assertEquals(6, r.earlySpeed());
        var run = r.runs().get(0);
        assertEquals(LocalDate.of(2026, 12, 11), run.date());
        assertEquals(new BigDecimal("95.79"), run.timeRan());
        assertEquals(new BigDecimal("95.69"), run.winnerTime());
        assertEquals(1600, run.distance());
        assertEquals(2, run.finish());
        assertTrue(r.stats().stream().anyMatch(s -> s.type().equals("first_up")));
        // A record with no starts carries no information and is dropped.
        assertTrue(r.stats().stream().noneMatch(s -> s.type().equals("distance")));
        assertTrue(
                race.runners().get(1).stats().stream()
                        .anyMatch(s -> s.type().equals("distance") && s.starts() == 2));
    }

    @Test
    void timeAndDateParsing() {
        assertEquals(new BigDecimal("122.52"), FormGuideMapper.seconds("2:02.52"));
        assertEquals(new BigDecimal("36.06"), FormGuideMapper.seconds("36.06"));
        assertNull(FormGuideMapper.seconds("0"));
        assertNull(FormGuideMapper.seconds(""));
        assertNull(FormGuideMapper.date("2026-12-01"));
        assertTrue(FormGuideMapper.isTrialClass("Btrial"));
    }

    @Test
    void pageWithoutRaceIsRejected() {
        assertThrows(
                FeedException.class, () -> FormGuideMapper.page("<html>nothing</html>", MAPPER));
    }

    @Test
    void balancedExtractionIgnoresBracesInStrings() {
        String s = "x \"race\":{\"a\":\"}{\",\"b\":{\"c\":1}} trailing";
        assertEquals(
                "{\"a\":\"}{\",\"b\":{\"c\":1}}",
                FormGuideMapper.balancedObjectAfter(s, "\"race\":"));
    }
}
