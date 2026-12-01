package com.recruiter;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Service;

/** Random snapshots. The server picks the times and accepts at most one photo for each. */
@Service
class SnapshotService {
    /** How long after its planned time a snapshot can still be taken. */
    static final Duration WINDOW = Duration.ofSeconds(90);
    /** A snapshot planned this close to submission is not counted as missed. */
    private static final Duration GRACE = Duration.ofSeconds(30);

    private final Db db;
    private final CandidateStore store;

    SnapshotService(Db db, CandidateStore store) {
        this.db = db;
        this.store = store;
    }

    /** One random time in each equal slice of the exam, so they cannot all bunch together. */
    void plan(long sessionId, Instant start, Duration length, int count) {
        if (count == 0) return;
        long from = length.toMillis() / 20;
        long slice = (length.toMillis() * 9 / 10) / count;
        for (int i = 0; i < count; i++) {
            long offset = from + i * slice + ThreadLocalRandom.current().nextLong(Math.max(1, slice));
            db.exec("insert into snapshots (session_id, planned_at) values (?,?)", sessionId, start.plusMillis(offset));
        }
    }

    boolean due(long sessionId) {
        return openSlot(sessionId) != null;
    }

    void capture(long sessionId, String dataUrl) {
        Long slot = openSlot(sessionId);
        if (slot == null) throw ApiException.conflict("No snapshot is due.");
        String file = store.savePhoto(store.decodePhoto(dataUrl));
        db.exec("update snapshots set photo_file=?, captured_at=? where id=?", file, Instant.now(), slot);
    }

    /** Records one event for each planned snapshot that passed without a photo. */
    void recordMissed(long sessionId, Instant finishedAt) {
        db.exec("insert into proctoring_events (session_id, type, occurred_at) "
                + "select session_id, 'SNAPSHOT_MISSED', planned_at from snapshots "
                + "where session_id=? and captured_at is null and planned_at <= ?", sessionId, finishedAt.minus(GRACE));
    }

    private Long openSlot(long sessionId) {
        Instant now = Instant.now();
        var row = db.one("select id from snapshots where session_id=? and captured_at is null "
                + "and planned_at <= ? and planned_at > ? order by planned_at limit 1",
                sessionId, now, now.minus(WINDOW));
        return row == null ? null : (Long) row.get("id");
    }
}
