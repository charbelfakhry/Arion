package au.arion.racing;

import au.arion.accounts.Account;
import au.arion.billing.Entitlements;
import au.arion.racing.RacingDto.Card;
import au.arion.racing.RacingDto.DaySelections;
import au.arion.racing.RacingDto.Meeting;
import au.arion.racing.RacingDto.RaceResult;
import au.arion.racing.RacingDto.SpeedMap;
import au.arion.selection.SelectionRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.ShallowEtagHeaderFilter;
import org.springframework.web.server.ResponseStatusException;

/**
 * Race-day reads: repository rows, shaped by {@link RacingMapper} into {@link RacingDto} bodies.
 * Responses are private (cards carry the client's blackbook marks) and briefly cacheable; an ETag
 * lets a polling app revalidate with a 304 instead of downloading the card again. Live changes
 * between reads come over the event stream.
 */
@RestController
@RequestMapping("/api/v1")
class RaceController {
    static final ZoneId RACING = ZoneId.of("Australia/Sydney");

    private final RaceRepository races;
    private final SelectionRepository inputs;
    private final Entitlements entitlements;

    RaceController(RaceRepository races, SelectionRepository inputs, Entitlements entitlements) {
        this.races = races;
        this.inputs = inputs;
        this.entitlements = entitlements;
    }

    @GetMapping("/meetings")
    ResponseEntity<List<Meeting>> meetings(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate date) {
        return ok(RacingMapper.meetings(races.meetings(day(date))), 30);
    }

    @GetMapping("/races/{id}")
    ResponseEntity<Card> race(@PathVariable UUID id, @AuthenticationPrincipal Account me) {
        var card = races.card(id, me.id()).orElseThrow(RaceController::notFound);
        return ok(RacingMapper.card(card, entitlements.premium(me.id())), 5);
    }

    @GetMapping("/races/{id}/speedmap")
    ResponseEntity<SpeedMap> speedMap(@PathVariable UUID id) {
        var race = inputs.load(id).orElseThrow(RaceController::notFound);
        return ok(RacingMapper.speedMap(race), 60);
    }

    @GetMapping("/selections")
    ResponseEntity<DaySelections> selections(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate date,
            @AuthenticationPrincipal Account me) {
        LocalDate day = day(date);
        boolean premium = entitlements.premium(me.id());
        return ok(RacingMapper.daySelections(day, races.selections(day), premium), 30);
    }

    @GetMapping("/results")
    ResponseEntity<List<RaceResult>> results(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate date) {
        return ok(RacingMapper.results(races.results(day(date))), 30);
    }

    /** Weak ETags on the read models only; never on the event stream, which must not buffer. */
    @Bean
    static FilterRegistrationBean<ShallowEtagHeaderFilter> readEtags() {
        var bean = new FilterRegistrationBean<>(new ShallowEtagHeaderFilter());
        bean.addUrlPatterns(
                "/api/v1/meetings", "/api/v1/races/*", "/api/v1/selections", "/api/v1/results");
        return bean;
    }

    static LocalDate day(LocalDate requested) {
        return requested != null ? requested : LocalDate.now(RACING);
    }

    private static <T> ResponseEntity<T> ok(T body, int maxAgeSeconds) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(maxAgeSeconds, TimeUnit.SECONDS).cachePrivate())
                .body(body);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "no such race");
    }
}
