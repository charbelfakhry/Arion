package au.arion.feed;

import au.arion.analysis.SpeedFigure;
import au.arion.feed.Feed.Entrant;
import au.arion.feed.Feed.Event;
import au.arion.feed.Feed.FormRace;
import au.arion.feed.Feed.FormRunner;
import au.arion.feed.Feed.Meeting;
import au.arion.feed.Feed.PastRun;
import au.arion.feed.Feed.Placing;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes parsed feed data. One transaction per call, so a race is never half-written; every upsert
 * skips rows that have not changed, so polling costs no writes, triggers or events when nothing
 * moved.
 */
@Repository
public class FeedRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public FeedRepository(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    /** Venues, meetings and the race list. Status is left to the event poll, which owns it. */
    public void saveMeetings(List<Meeting> meetings) {
        tx.executeWithoutResult(
                s -> {
                    for (var m : meetings) {
                        if (!"T".equals(m.category()) && m.category() != null) continue;
                        Long venue =
                                jdbc.queryForObject(
                                        """
                                        INSERT INTO arion.venue(name, state, country) VALUES (?,?,?)
                                        ON CONFLICT (country, name) DO UPDATE SET state = coalesce(EXCLUDED.state, venue.state)
                                        RETURNING venue_id
                                        """,
                                        Long.class,
                                        m.venue(),
                                        m.state(),
                                        country(m.country()));
                        jdbc.update(
                                """
                                INSERT INTO arion.meeting(meeting_id, venue_id, meet_date, track_condition, weather)
                                VALUES (?,?,?,?,?)
                                ON CONFLICT (meeting_id) DO UPDATE
                                  SET track_condition = EXCLUDED.track_condition, weather = EXCLUDED.weather
                                  WHERE (meeting.track_condition, meeting.weather)
                                    IS DISTINCT FROM (EXCLUDED.track_condition, EXCLUDED.weather)
                                """,
                                m.id(),
                                venue,
                                m.date(),
                                m.trackCondition(),
                                m.weather());
                        jdbc.batchUpdate(
                                """
                                INSERT INTO arion.race(race_id, meeting_id, race_number, name, distance, start_time,
                                                       status, track_condition)
                                VALUES (?,?,?,?,?,?,?::arion.race_status,?)
                                ON CONFLICT (race_id) DO UPDATE
                                  SET name = EXCLUDED.name, distance = EXCLUDED.distance,
                                      start_time = EXCLUDED.start_time,
                                      track_condition = coalesce(EXCLUDED.track_condition, race.track_condition),
                                      version = race.version + 1
                                  WHERE (race.name, race.distance, race.start_time)
                                    IS DISTINCT FROM (EXCLUDED.name, EXCLUDED.distance, EXCLUDED.start_time)
                                """,
                                rows(
                                        m.races().stream()
                                                .filter(r -> validDistance(r.distance()))
                                                .toList(),
                                        r ->
                                                new Object[] {
                                                    r.id(),
                                                    m.id(),
                                                    r.number(),
                                                    r.name(),
                                                    r.distance(),
                                                    ts(r.start()),
                                                    r.status().db(),
                                                    r.trackCondition()
                                                }));
                    }
                });
    }

    /** Race state, field, prices, results and dividends for one race. */
    public void saveEvent(Event e) {
        tx.executeWithoutResult(
                s -> {
                    lock(e.id());
                    int found =
                            jdbc.update(
                                    """
                                    UPDATE arion.race SET status = ?::arion.race_status, start_time = ?, actual_start = ?,
                                           distance = ?, track_condition = coalesce(?, track_condition), rail = ?,
                                           prize_total = ?, positions_paid = ?, protest = ?, version = version + 1
                                    WHERE race_id = ?
                                      AND (status::text, start_time, actual_start, distance, track_condition, rail,
                                           prize_total, positions_paid, protest)
                                      IS DISTINCT FROM (?, ?, ?, ?, coalesce(?, track_condition), ?, ?, ?, ?)
                                    """,
                                    raceArgs(e));
                    if (found == 0 && !raceExists(e.id())) {
                        throw new FeedException("Race " + e.id() + " is not in a loaded meeting");
                    }
                    var known = saveField(e);
                    savePrices(e, known);
                    saveResult(e, known);
                    saveDividends(e);
                });
    }

    private Object[] raceArgs(Event e) {
        Integer paid =
                e.positionsPaid() != null && e.positionsPaid() <= 6 ? e.positionsPaid() : null;
        Object[] values = {
            e.status().db(),
            ts(e.advertisedStart()),
            ts(e.actualStart()),
            e.distance(),
            e.trackCondition(),
            e.rail(),
            e.prizeTotal(),
            paid,
            e.protest()
        };
        var args = new ArrayList<Object>(java.util.Arrays.asList(values));
        args.add(e.id());
        for (var v : values) args.add(v);
        return args.toArray();
    }

    /**
     * Serialises writers of one race (the poller, the daily load and the selection job can meet on
     * it); other races are unaffected. A race not yet loaded is simply not locked.
     */
    private void lock(UUID raceId) {
        jdbc.query("SELECT 1 FROM arion.race WHERE race_id = ? FOR UPDATE", rs -> {}, raceId);
    }

    private boolean raceExists(UUID id) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM arion.race WHERE race_id = ?)",
                        Boolean.class,
                        id));
    }

    /** Upserts the field and returns the entrant ids now stored for this race. */
    private Map<UUID, Long> saveField(Event e) {
        var existing = new HashMap<UUID, Long>();
        jdbc.query(
                "SELECT runner_id, horse_id FROM arion.runner WHERE race_id = ?",
                rs -> {
                    existing.put(rs.getObject(1, UUID.class), rs.getLong(2));
                },
                e.id());
        var jockeys = ids("jockey", e.entrants().stream().map(Entrant::jockey).toList());
        var trainers = ids("trainer", e.entrants().stream().map(Entrant::trainer).toList());
        var entrants = new ArrayList<Entrant>();
        for (var en : e.entrants()) {
            if (en.number() < 1 || en.number() > 40) continue;
            entrants.add(en);
            if (!existing.containsKey(en.id())) existing.put(en.id(), horseByName(en.name()));
        }
        jdbc.batchUpdate(
                """
                INSERT INTO arion.runner(runner_id, race_id, horse_id, jockey_id, trainer_id, number, barrier, weight,
                  claim, gear, scratched_at, settle_lengths, settle_label, jockey_starts, jockey_wins, jockey_places,
                  combo_starts, combo_wins, combo_places, last_starts)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT (runner_id) DO UPDATE SET
                  jockey_id = EXCLUDED.jockey_id, trainer_id = EXCLUDED.trainer_id, number = EXCLUDED.number,
                  barrier = EXCLUDED.barrier, weight = EXCLUDED.weight, claim = EXCLUDED.claim, gear = EXCLUDED.gear,
                  scratched_at = CASE WHEN EXCLUDED.scratched_at IS NULL THEN NULL
                                      ELSE coalesce(runner.scratched_at, EXCLUDED.scratched_at) END,
                  settle_lengths = EXCLUDED.settle_lengths, settle_label = EXCLUDED.settle_label,
                  jockey_starts = EXCLUDED.jockey_starts, jockey_wins = EXCLUDED.jockey_wins,
                  jockey_places = EXCLUDED.jockey_places, combo_starts = EXCLUDED.combo_starts,
                  combo_wins = EXCLUDED.combo_wins, combo_places = EXCLUDED.combo_places,
                  last_starts = EXCLUDED.last_starts
                WHERE (runner.jockey_id, runner.trainer_id, runner.number, runner.barrier, runner.weight, runner.claim,
                       runner.gear, runner.scratched_at IS NULL, runner.settle_lengths, runner.settle_label,
                       runner.jockey_starts, runner.jockey_wins, runner.jockey_places, runner.combo_starts,
                       runner.combo_wins, runner.combo_places, runner.last_starts)
                  IS DISTINCT FROM
                      (EXCLUDED.jockey_id, EXCLUDED.trainer_id, EXCLUDED.number, EXCLUDED.barrier, EXCLUDED.weight,
                       EXCLUDED.claim, EXCLUDED.gear, EXCLUDED.scratched_at IS NULL, EXCLUDED.settle_lengths,
                       EXCLUDED.settle_label, EXCLUDED.jockey_starts, EXCLUDED.jockey_wins, EXCLUDED.jockey_places,
                       EXCLUDED.combo_starts, EXCLUDED.combo_wins, EXCLUDED.combo_places, EXCLUDED.last_starts)
                """,
                rows(
                        entrants,
                        en ->
                                new Object[] {
                                    en.id(),
                                    e.id(),
                                    existing.get(en.id()),
                                    jockeys.get(norm(en.jockey())),
                                    trainers.get(norm(en.trainer())),
                                    en.number(),
                                    between(en.barrier(), 1, 40),
                                    between(en.weight(), 40, 80),
                                    between(en.claim(), 0, 6),
                                    en.gear(),
                                    en.scratched()
                                            ? ts(
                                                    en.scratchedAt() != null
                                                            ? en.scratchedAt()
                                                            : Instant.now())
                                            : null,
                                    between(en.settleLengths(), -10, 99),
                                    en.settleLabel(),
                                    en.jockeyForm() == null ? null : en.jockeyForm().starts(),
                                    en.jockeyForm() == null ? null : en.jockeyForm().wins(),
                                    en.jockeyForm() == null ? null : en.jockeyForm().places(),
                                    en.withJockey() == null ? null : en.withJockey().starts(),
                                    en.withJockey() == null ? null : en.withJockey().wins(),
                                    en.withJockey() == null ? null : en.withJockey().places(),
                                    en.lastStarts()
                                }));
        return existing;
    }

    /** Ids for jockey or trainer names, inserting new ones; keys are the normalised names. */
    private Map<String, Long> ids(String table, List<String> names) {
        var wanted = new LinkedHashSet<String>();
        for (var n : names) if (norm(n) != null) wanted.add(norm(n));
        var out = new HashMap<String, Long>();
        if (wanted.isEmpty()) return out;
        String[] array = wanted.toArray(String[]::new);
        // Fixed table names only; never caller input.
        String insert =
                table.equals("jockey")
                        ? "INSERT INTO arion.jockey(name) SELECT unnest(?::text[]) ON CONFLICT (name) DO NOTHING"
                        : "INSERT INTO arion.trainer(name) SELECT unnest(?::text[]) ON CONFLICT (name) DO NOTHING";
        String select =
                table.equals("jockey")
                        ? "SELECT name::text, jockey_id FROM arion.jockey WHERE name = ANY(?::arion.citext[])"
                        : "SELECT name::text, trainer_id FROM arion.trainer WHERE name = ANY(?::arion.citext[])";
        jdbc.update(insert, (Object) array);
        jdbc.query(
                select,
                rs -> {
                    out.put(rs.getString(1).toLowerCase(java.util.Locale.ROOT), rs.getLong(2));
                },
                (Object) array);
        var keyed = new HashMap<String, Long>();
        for (var n : wanted) keyed.put(n, out.get(n.toLowerCase(java.util.Locale.ROOT)));
        return keyed;
    }

    /**
     * A horse for a name seen on the feed before its form is loaded: the identified horse of that
     * name if there is one, else a provisional one. The form load corrects it by HorseID.
     */
    private long horseByName(String name) {
        return jdbc.queryForObject(
                """
                WITH found AS (
                  SELECT horse_id FROM arion.horse WHERE name = ?
                  ORDER BY (source_id IS NULL), updated_at DESC LIMIT 1),
                made AS (
                  INSERT INTO arion.horse(name) SELECT ? WHERE NOT EXISTS (SELECT 1 FROM found)
                  ON CONFLICT (name, coalesce(country, '')) WHERE source_id IS NULL
                  DO UPDATE SET name = EXCLUDED.name
                  RETURNING horse_id)
                SELECT horse_id FROM found UNION ALL SELECT horse_id FROM made
                """,
                Long.class,
                name,
                name);
    }

    private void savePrices(Event e, Map<UUID, Long> known) {
        var priced =
                e.entrants().stream()
                        .filter(en -> known.containsKey(en.id()))
                        .filter(en -> en.number() >= 1 && en.number() <= 40)
                        .toList();
        jdbc.batchUpdate(
                """
                INSERT INTO arion.runner_price(runner_id, race_id, win, place, open_win, high_win, low_win, nine_am)
                VALUES (?,?,?,?,?,?,?,?)
                ON CONFLICT (runner_id) DO UPDATE SET
                  win = EXCLUDED.win, place = EXCLUDED.place, open_win = EXCLUDED.open_win,
                  high_win = EXCLUDED.high_win, low_win = EXCLUDED.low_win, nine_am = EXCLUDED.nine_am
                WHERE (runner_price.win, runner_price.place, runner_price.open_win, runner_price.high_win,
                       runner_price.low_win, runner_price.nine_am)
                  IS DISTINCT FROM (EXCLUDED.win, EXCLUDED.place, EXCLUDED.open_win, EXCLUDED.high_win,
                       EXCLUDED.low_win, EXCLUDED.nine_am)
                """,
                rows(
                        priced,
                        en -> {
                            var f = en.flucs();
                            return new Object[] {
                                en.id(),
                                e.id(),
                                en.win(),
                                en.place(),
                                f == null ? null : price(f.open()),
                                f == null ? null : price(f.high()),
                                f == null ? null : price(f.low()),
                                f == null ? null : price(f.nineAm())
                            };
                        }));
    }

    /** A new result revision only when the status or placings differ from the latest one. */
    private void saveResult(Event e, Map<UUID, Long> known) {
        var places = e.results().stream().filter(p -> known.containsKey(p.entrant())).toList();
        if (places.isEmpty()) return;
        String status =
                e.protest() != null && !e.protest().isBlank() && e.status() != Feed.Status.FINAL
                        ? "protest"
                        : e.status() == Feed.Status.FINAL ? "final" : "interim";
        var latest =
                jdbc.query(
                        """
                        SELECT r.revision, r.status::text,
                               string_agg(p.runner_id || ':' || p.position, ',' ORDER BY p.position, p.runner_id)
                        FROM arion.result r LEFT JOIN arion.result_place p USING (race_id, revision)
                        WHERE r.race_id = ? GROUP BY r.revision, r.status ORDER BY r.revision DESC LIMIT 1
                        """,
                        (rs, i) -> new Object[] {rs.getInt(1), rs.getString(2), rs.getString(3)},
                        e.id());
        String signature = signature(places);
        if (!latest.isEmpty()
                && status.equals(latest.get(0)[1])
                && signature.equals(latest.get(0)[2])) return;
        int revision = latest.isEmpty() ? 1 : (int) latest.get(0)[0] + 1;
        jdbc.update(
                "INSERT INTO arion.result(race_id, revision, status, note) VALUES (?,?,?::arion.result_status,?)",
                e.id(),
                revision,
                status,
                e.protest());
        jdbc.batchUpdate(
                "INSERT INTO arion.result_place(race_id, revision, runner_id, position, margin) VALUES (?,?,?,?,?)",
                rows(
                        places,
                        p ->
                                new Object[] {
                                    e.id(),
                                    revision,
                                    p.entrant(),
                                    p.position(),
                                    p.margin() == null || p.margin().signum() < 0
                                            ? null
                                            : p.margin()
                                }));
    }

    static String signature(List<Placing> places) {
        return places.stream()
                .sorted(
                        java.util.Comparator.comparingInt(Placing::position)
                                .thenComparing(p -> p.entrant().toString()))
                .map(p -> p.entrant() + ":" + p.position())
                .reduce((a, b) -> a + "," + b)
                .orElse("");
    }

    private void saveDividends(Event e) {
        if (e.dividends().isEmpty()) return;
        jdbc.batchUpdate(
                """
                INSERT INTO arion.dividend(race_id, product, tote, positions, dividend) VALUES (?,?,?,?,?)
                ON CONFLICT (race_id, product, tote, positions) DO UPDATE SET dividend = EXCLUDED.dividend
                WHERE dividend.dividend IS DISTINCT FROM EXCLUDED.dividend
                """,
                rows(
                        e.dividends().stream()
                                .filter(d -> d.amount() != null && d.amount().signum() >= 0)
                                .filter(d -> d.product() != null && d.positions() != null)
                                .toList(),
                        d ->
                                new Object[] {
                                    e.id(),
                                    d.product(),
                                    d.tote() == null ? "" : d.tote(),
                                    d.positions(),
                                    d.amount()
                                }));
    }

    /**
     * The form guide for a race: the class, each horse's identity and details, its past runs before
     * {@code raceDate} with speed figures, and its records.
     */
    public void saveForm(UUID raceId, LocalDate raceDate, FormRace form) {
        tx.executeWithoutResult(
                s -> {
                    lock(raceId);
                    var runners = new HashMap<Integer, Object[]>();
                    jdbc.query(
                            "SELECT number, runner_id, horse_id FROM arion.runner WHERE race_id = ?",
                            rs -> {
                                runners.put(
                                        rs.getInt(1),
                                        new Object[] {rs.getObject(2, UUID.class), rs.getLong(3)});
                            },
                            raceId);
                    var runs = new ArrayList<Object[]>();
                    var stats = new ArrayList<Object[]>();
                    var touched = new ArrayList<UUID>();
                    for (var fr : form.runners()) {
                        var row = runners.get(fr.number());
                        if (row == null) continue;
                        UUID runner = (UUID) row[0];
                        long horse = identify(runner, (long) row[1], fr);
                        jdbc.update(
                                """
                                UPDATE arion.runner SET early_speed = ?, rating = ?, handicap_rating = ?
                                WHERE runner_id = ? AND (early_speed, rating, handicap_rating) IS DISTINCT FROM (?, ?, ?)
                                """,
                                between(fr.earlySpeed(), 0, 10),
                                smallint(fr.rating()),
                                smallint(fr.handicapRating()),
                                runner,
                                between(fr.earlySpeed(), 0, 10),
                                smallint(fr.rating()),
                                smallint(fr.handicapRating()));
                        for (var run : fr.runs()) {
                            if (!run.date().isBefore(raceDate) || !validDistance(run.distance()))
                                continue;
                            runs.add(pastRunRow(horse, run));
                        }
                        touched.add(runner);
                        for (var st : fr.stats()) {
                            if (st.starts() < 0 || st.wins() < 0 || st.wins() > st.starts())
                                continue;
                            stats.add(
                                    new Object[] {
                                        runner,
                                        st.type(),
                                        st.starts(),
                                        st.wins(),
                                        Math.max(0, st.seconds()),
                                        Math.max(0, st.thirds())
                                    });
                        }
                    }
                    jdbc.batchUpdate(
                            """
                            INSERT INTO arion.past_run(horse_id, run_date, track, race_no, distance, race_class,
                              track_condition, finish, starters, margin, time_ran, winner_time, sectional_600, in_run,
                              starting_price, weight, barrier, jockey, trial, speed_figure)
                            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                            ON CONFLICT (horse_id, run_date, track, race_no) DO UPDATE SET
                              distance = EXCLUDED.distance, race_class = EXCLUDED.race_class,
                              track_condition = EXCLUDED.track_condition, finish = EXCLUDED.finish,
                              starters = EXCLUDED.starters, margin = EXCLUDED.margin, time_ran = EXCLUDED.time_ran,
                              winner_time = EXCLUDED.winner_time, sectional_600 = EXCLUDED.sectional_600,
                              in_run = EXCLUDED.in_run, starting_price = EXCLUDED.starting_price,
                              weight = EXCLUDED.weight, barrier = EXCLUDED.barrier, jockey = EXCLUDED.jockey,
                              trial = EXCLUDED.trial, speed_figure = EXCLUDED.speed_figure
                            WHERE (past_run.finish, past_run.margin, past_run.time_ran, past_run.winner_time,
                                   past_run.speed_figure, past_run.track_condition, past_run.weight)
                              IS DISTINCT FROM (EXCLUDED.finish, EXCLUDED.margin, EXCLUDED.time_ran,
                                   EXCLUDED.winner_time, EXCLUDED.speed_figure, EXCLUDED.track_condition,
                                   EXCLUDED.weight)
                            """,
                            dedupe(runs));
                    if (!touched.isEmpty()) {
                        jdbc.update(
                                "DELETE FROM arion.runner_stat WHERE runner_id = ANY(?)",
                                (Object) touched.toArray(UUID[]::new));
                    }
                    jdbc.batchUpdate(
                            "INSERT INTO arion.runner_stat(runner_id, stat_type, starts, wins, seconds, thirds) VALUES (?,?,?,?,?,?) ON CONFLICT DO NOTHING",
                            stats);
                    jdbc.update(
                            "UPDATE arion.race SET race_class = coalesce(?, race_class), form_loaded_at = clock_timestamp() WHERE race_id = ?",
                            form.raceClass(),
                            raceId);
                });
    }

    /**
     * Settles the runner's horse by its form-guide id: reuses the horse already known by that id,
     * else adopts the provisional horse, else creates one. Returns the horse id now on the runner.
     */
    private long identify(UUID runner, long current, FormRunner fr) {
        if (fr.horseId() == null || fr.horseId().isBlank()) return current;
        var known =
                jdbc.query(
                        "SELECT horse_id FROM arion.horse WHERE source_id = ?",
                        (rs, i) -> rs.getLong(1),
                        fr.horseId());
        long horse;
        if (!known.isEmpty()) {
            horse = known.get(0);
        } else {
            int adopted =
                    jdbc.update(
                            "UPDATE arion.horse SET source_id = ? WHERE horse_id = ? AND source_id IS NULL",
                            fr.horseId(),
                            current);
            horse =
                    adopted == 1
                            ? current
                            : jdbc.queryForObject(
                                    """
                                    INSERT INTO arion.horse(source_id, name) VALUES (?,?)
                                    ON CONFLICT (source_id) DO UPDATE SET source_id = EXCLUDED.source_id
                                    RETURNING horse_id
                                    """,
                                    Long.class,
                                    fr.horseId(),
                                    fr.name());
        }
        jdbc.update(
                """
                UPDATE arion.horse SET name = coalesce(?, name), country = ?, sex = ?, foaled = ?, sire = ?, dam = ?
                WHERE horse_id = ? AND (name::text, country, sex, foaled, sire, dam)
                  IS DISTINCT FROM (coalesce(?, name::text), ?, ?, ?, ?, ?)
                """,
                fr.name(),
                fr.country(),
                fr.sex(),
                fr.foaled(),
                fr.sire(),
                fr.dam(),
                horse,
                fr.name(),
                fr.country(),
                fr.sex(),
                fr.foaled(),
                fr.sire(),
                fr.dam());
        if (horse != current) {
            jdbc.update("UPDATE arion.runner SET horse_id = ? WHERE runner_id = ?", horse, runner);
        }
        return horse;
    }

    static Object[] pastRunRow(long horse, PastRun r) {
        Double figure =
                SpeedFigure.of(
                        r.distance(),
                        d(r.timeRan()),
                        d(r.winnerTime()),
                        r.finish(),
                        d(r.margin()),
                        r.condition(),
                        d(r.weight()),
                        SpeedFigure.Calibration.DEFAULT);
        return new Object[] {
            horse,
            r.date(),
            r.track(),
            r.raceNo(),
            r.distance(),
            r.raceClass(),
            r.condition(),
            r.finish() == null || r.finish() < 0 ? null : r.finish(),
            r.starters() == null || r.starters() < 0 ? null : r.starters(),
            r.margin() == null || r.margin().signum() < 0 ? null : r.margin(),
            positive(r.timeRan()),
            positive(r.winnerTime()),
            r.sectional600(),
            r.inRun(),
            r.startingPrice(),
            between(r.weight(), 40, 80),
            r.barrier(),
            r.jockey(),
            r.trial(),
            figure
        };
    }

    /** The form can list the same start twice; the batch must not hit one key twice. */
    static List<Object[]> dedupe(List<Object[]> runs) {
        var seen = new java.util.LinkedHashMap<List<Object>, Object[]>();
        for (var r : runs) seen.put(List.of(r[0], r[1], r[2], r[3]), r);
        return new ArrayList<>(seen.values());
    }

    static String norm(String name) {
        if (name == null) return null;
        String n = name.strip().replaceAll("\\s+", " ");
        return n.isEmpty() ? null : n;
    }

    private static String country(String c) {
        return c == null || !c.matches("[A-Z]{2,3}") ? "AUS" : c;
    }

    private static boolean validDistance(int d) {
        return d >= 300 && d <= 7500;
    }

    private static Integer between(Integer v, int lo, int hi) {
        return v == null || v < lo || v > hi ? null : v;
    }

    private static BigDecimal between(BigDecimal v, int lo, int hi) {
        return v == null
                        || v.compareTo(BigDecimal.valueOf(lo)) < 0
                        || v.compareTo(BigDecimal.valueOf(hi)) > 0
                ? null
                : v;
    }

    private static Integer smallint(Integer v) {
        return between(v, -32768, 32767);
    }

    private static BigDecimal positive(BigDecimal v) {
        return v == null || v.signum() <= 0 ? null : v;
    }

    private static BigDecimal price(BigDecimal v) {
        return v == null || v.compareTo(BigDecimal.ONE) <= 0 ? null : v;
    }

    private static Double d(BigDecimal v) {
        return v == null ? null : v.doubleValue();
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    static <T> List<Object[]> rows(Collection<T> items, Function<T, Object[]> row) {
        return items.stream().map(row).filter(Objects::nonNull).toList();
    }
}
