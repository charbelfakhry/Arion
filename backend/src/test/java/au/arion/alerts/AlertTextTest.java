package au.arion.alerts;

import static org.assertj.core.api.Assertions.assertThat;

import au.arion.alerts.AlertText.Follow;
import au.arion.alerts.AlertText.Trigger;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AlertTextTest {
    static final UUID RACE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    static final UUID RUNNER = UUID.fromString("00000000-0000-0000-0000-0000000000c1");

    static Follow follow(String subject) {
        return new Follow(
                7,
                subject,
                RACE,
                RUNNER,
                4,
                "Quiet Thunder",
                "J Kerr",
                "C Waller",
                6,
                "Randwick",
                Instant.parse("2026-12-30T04:35:00Z"),
                new BigDecimal("4.2"),
                new BigDecimal("5.5"));
    }

    @Test
    void wordsEachTrigger() {
        assertThat(AlertText.body(Trigger.ENTRY, follow("horse"), null))
                .isEqualTo("Quiet Thunder (#4) is entered in Randwick R6, starting 3:35 pm AEDT.");
        assertThat(AlertText.body(Trigger.ENTRY, follow("trainer"), null))
                .isEqualTo(
                        "Quiet Thunder (#4) is entered in Randwick R6, starting 3:35 pm AEDT,"
                                + " ridden by J Kerr.");
        assertThat(AlertText.body(Trigger.SCRATCH, follow("horse"), null))
                .isEqualTo("Quiet Thunder (#4) has been scratched from Randwick R6.");
        assertThat(AlertText.body(Trigger.FIRMING, follow("horse"), null))
                .isEqualTo("Quiet Thunder (#4) has firmed from $5.50 to $4.20 in Randwick R6.");
        assertThat(AlertText.body(Trigger.JUMP, follow("horse"), null))
                .isEqualTo("Randwick R6 has jumped with Quiet Thunder (#4) at $4.20.");
        assertThat(AlertText.body(Trigger.RESULT, follow("horse"), 2))
                .isEqualTo("Quiet Thunder (#4) finished 2nd in Randwick R6.");
        assertThat(AlertText.body(Trigger.RESULT, follow("horse"), null))
                .isEqualTo("Quiet Thunder (#4) finished unplaced in Randwick R6.");
    }

    @Test
    void titlesNameWhatIsFollowed() {
        assertThat(AlertText.title(follow("horse"))).isEqualTo("Quiet Thunder");
        assertThat(AlertText.title(follow("jockey"))).isEqualTo("J Kerr (jockey)");
        assertThat(AlertText.title(follow("trainer"))).isEqualTo("C Waller (trainer)");
    }

    @Test
    void dedupeKeysMakeReplaysIdempotentButNewPlacingsNew() {
        var f = follow("horse");
        assertThat(AlertText.dedupe(Trigger.ENTRY, f, null)).isEqualTo("entry:" + RUNNER);
        assertThat(AlertText.dedupe(Trigger.RESULT, f, 1))
                .isEqualTo("result:" + RACE + ":" + RUNNER + ":1")
                .isNotEqualTo(AlertText.dedupe(Trigger.RESULT, f, 2));
    }

    @Test
    void firmingIsAShorteningToEightyFivePercentOfTheOpen() {
        var open = new BigDecimal("10.00");
        assertThat(AlertText.firmed(new BigDecimal("9.00"), new BigDecimal("8.50"), open)).isTrue();
        assertThat(AlertText.firmed(new BigDecimal("9.00"), new BigDecimal("8.60"), open))
                .isFalse();
        assertThat(AlertText.firmed(new BigDecimal("7.00"), new BigDecimal("8.00"), open))
                .as("drifting back out")
                .isFalse();
        assertThat(AlertText.firmed(null, new BigDecimal("8.00"), null)).isFalse();
    }

    @Test
    void ordinalsAndSelections() {
        assertThat(AlertText.ordinal(1)).isEqualTo("1st");
        assertThat(AlertText.ordinal(3)).isEqualTo("3rd");
        assertThat(AlertText.ordinal(11)).isEqualTo("11th");
        assertThat(AlertText.ordinal(22)).isEqualTo("22nd");
        assertThat(
                        AlertText.selectionBody(
                                "each_way", "Quiet Thunder", 4, new BigDecimal("8"), "high"))
                .isEqualTo("Each-way pick: Quiet Thunder (#4) at $8.00, high confidence.");
    }
}
