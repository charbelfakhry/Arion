package au.arion.events;

import java.util.List;

/**
 * Receives committed domain events in id order, on the single stream thread. Implementations must
 * not block on the network: hand slow work to a bounded queue.
 */
public interface EventSink {
    void accept(List<DomainEvent> batch);
}
