package au.arion.blackbook;

import au.arion.accounts.Account;
import au.arion.blackbook.BlackbookDto.Change;
import au.arion.blackbook.BlackbookDto.Entry;
import au.arion.blackbook.BlackbookDto.Follow;
import au.arion.blackbook.BlackbookDto.Hit;
import au.arion.blackbook.BlackbookRepository.AlreadyFollowed;
import au.arion.blackbook.BlackbookRepository.Created;
import au.arion.blackbook.BlackbookRepository.Full;
import au.arion.blackbook.BlackbookRepository.Subject;
import au.arion.blackbook.BlackbookRepository.UnknownSubject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** {@code /api/v1/blackbook}: the client's followed horses, jockeys and trainers. */
@RestController
@Validated
@RequestMapping("/api/v1/blackbook")
class BlackbookController {
    private final BlackbookRepository blackbook;

    BlackbookController(BlackbookRepository blackbook) {
        this.blackbook = blackbook;
    }

    @GetMapping
    ResponseEntity<List<Entry>> list(@AuthenticationPrincipal Account me) {
        return noStore(
                HttpStatus.OK,
                blackbook.list(me.id()).stream().map(BlackbookMapper::entry).toList());
    }

    @GetMapping("/search")
    ResponseEntity<List<? extends Hit>> search(
            @AuthenticationPrincipal Account me,
            @RequestParam @Pattern(regexp = BlackbookDto.TYPES) String type,
            @RequestParam @NotBlank @Size(min = 2, max = 60) String q) {
        return noStore(HttpStatus.OK, blackbook.search(me.id(), Subject.of(type), q));
    }

    @PostMapping
    ResponseEntity<Entry> follow(
            @AuthenticationPrincipal Account me, @Valid @RequestBody Follow body) {
        var outcome =
                blackbook.add(
                        me.id(),
                        Subject.of(body.type()),
                        body.subjectId(),
                        body.note(),
                        BlackbookMapper.prefs(body.alerts()));
        if (outcome instanceof Created c) return noStore(HttpStatus.CREATED, entry(me, c.id()));
        if (outcome instanceof AlreadyFollowed) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "already in your blackbook");
        }
        if (outcome instanceof Full) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "blackbook is full (" + BlackbookRepository.MAX_ENTRIES + " entries)");
        }
        if (outcome instanceof UnknownSubject) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no such " + body.type());
        }
        throw new IllegalStateException("unhandled outcome " + outcome);
    }

    @PatchMapping("/{id}")
    ResponseEntity<Entry> change(
            @AuthenticationPrincipal Account me,
            @PathVariable long id,
            @Valid @RequestBody Change body) {
        if (!blackbook.update(me.id(), id, body.note(), BlackbookMapper.prefs(body.alerts()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no such entry");
        }
        return noStore(HttpStatus.OK, entry(me, id));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> unfollow(@AuthenticationPrincipal Account me, @PathVariable long id) {
        if (!blackbook.remove(me.id(), id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.noContent().build();
    }

    private Entry entry(Account me, long id) {
        return blackbook
                .entry(me.id(), id)
                .map(BlackbookMapper::entry)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static <T> ResponseEntity<T> noStore(HttpStatus status, T body) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store").body(body);
    }
}
