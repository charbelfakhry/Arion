package au.arion.feed;

import static org.assertj.core.api.Assertions.assertThat;

import au.arion.feed.Feed.Placing;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FeedValuesTest {

    @Test
    void outOfRangeFiguresBecomeNullRatherThanFailingTheRace() {
        assertThat(FeedValues.between(41, 1, 40)).isNull();
        assertThat(FeedValues.between(40, 1, 40)).isEqualTo(40);
        assertThat(FeedValues.between(new BigDecimal("38.5"), 40, 80)).isNull();
        assertThat(FeedValues.smallint(40_000)).isNull();
        assertThat(FeedValues.price(BigDecimal.ONE)).isNull();
        assertThat(FeedValues.price(new BigDecimal("1.01"))).isEqualByComparingTo("1.01");
        assertThat(FeedValues.positive(BigDecimal.ZERO)).isNull();
        assertThat(FeedValues.validDistance(299)).isFalse();
        assertThat(FeedValues.validDistance(1200)).isTrue();
    }

    @Test
    void namesAndCountriesAreNormalised() {
        assertThat(FeedValues.norm("  J   McDonald ")).isEqualTo("J McDonald");
        assertThat(FeedValues.norm("   ")).isNull();
        assertThat(FeedValues.country("NZ")).isEqualTo("NZ");
        assertThat(FeedValues.country("New Zealand")).isEqualTo("AUS");
    }

    @Test
    void aResultSignatureIgnoresTheOrderPlacingsArrivedIn() {
        var a = new Placing(UUID.fromString("00000000-0000-0000-0000-00000000000a"), 1, null);
        var b = new Placing(UUID.fromString("00000000-0000-0000-0000-00000000000b"), 2, null);
        assertThat(FeedValues.signature(List.of(b, a)))
                .isEqualTo(FeedValues.signature(List.of(a, b)))
                .isEqualTo(a.entrant() + ":1," + b.entrant() + ":2");
        assertThat(FeedValues.signature(List.of())).isEmpty();
    }

    @Test
    void aStartListedTwiceIsWrittenOnceWithItsLastValues() {
        var runs = new ArrayList<Object[]>();
        runs.add(new Object[] {1L, "2026-01-01", "Randwick", 3, "first"});
        runs.add(new Object[] {1L, "2026-01-01", "Randwick", 4, "other race"});
        runs.add(new Object[] {1L, "2026-01-01", "Randwick", 3, "last"});
        var kept = FeedValues.dedupe(runs);
        assertThat(kept).hasSize(2);
        assertThat(kept.get(0)[4]).isEqualTo("last");
    }
}
