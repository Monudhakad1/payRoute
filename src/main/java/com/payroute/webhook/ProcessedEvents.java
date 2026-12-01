package com.payroute.webhook;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;

/** Consumer-side deduplication: the first insert of (consumer, event id) wins. */
@Component
class ProcessedEvents {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    ProcessedEvents(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** @return true if this is the first time this consumer sees the event */
    boolean markFirstSeen(String consumer, String eventId) {
        try {
            jdbc.update("INSERT INTO processed_events (consumer, event_id, processed_at) VALUES (?, ?, ?)",
                    consumer, eventId, Timestamp.from(clock.instant()));
            return true;
        } catch (DuplicateKeyException duplicate) {
            return false;
        }
    }
}
