package au.arion.feed;

import static au.arion.feed.FeedValues.between;
import static au.arion.feed.FeedValues.dedupe;
import static au.arion.feed.FeedValues.pastRunRow;
import static au.arion.feed.FeedValues.smallint;
import static au.arion.feed.FeedValues.validDistance;

import au.arion.feed.Feed.FormRace;
import au.arion.feed.Feed.FormRunner;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes the form guide: horse identity, past runs with speed figures, and records. Past runs are
 * only ever those before the race day, so a selection never sees the future. Like {@link
 * FeedRepository}, it writes nothing when nothing changed.
 */
@Repository
public class FormRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public FormRepository(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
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
     * Serialises writers of one race (the poller, the daily load, the form load and the selection
     * job can meet on it); other races are unaffected. A race not yet loaded is simply not locked.
     */
    private void lock(UUID raceId) {
        jdbc.query("SELECT 1 FROM arion.race WHERE race_id = ? FOR UPDATE", rs -> {}, raceId);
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
}
