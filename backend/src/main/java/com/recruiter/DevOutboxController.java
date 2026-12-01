package com.recruiter;

import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Shows the messages that would have been sent. Exposes OTPs, so it exists only in development. */
@RestController
@Profile("dev")
class DevOutboxController {
    private final Db db;

    DevOutboxController(Db db) { this.db = db; }

    @GetMapping("/api/dev/outbox")
    List<Map<String, Object>> outbox() {
        return db.list("select id, channel, recipient, body, sent_at from dev_outbox order by id desc limit 50");
    }
}
