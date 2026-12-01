package com.recruiter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Owns reference photos and candidate deletion. Photos live outside any publicly served folder. */
@Component
class CandidateStore {
    private static final int MAX_PHOTO_BYTES = 2_000_000;
    private static final String PREFIX = "data:image/jpeg;base64,";

    private final Db db;
    private final Path dir;
    private final int retentionDays;

    CandidateStore(Db db, @Value("${app.photo-dir}") String dir, @Value("${app.retention-days}") int retentionDays) {
        this.db = db;
        this.dir = Path.of(dir);
        this.retentionDays = retentionDays;
    }

    byte[] decodePhoto(String dataUrl) {
        if (dataUrl == null || !dataUrl.startsWith(PREFIX)) throw ApiException.bad("Take a photo with your camera.");
        if (dataUrl.length() > MAX_PHOTO_BYTES * 2) throw ApiException.bad("The photo is too large.");
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(dataUrl.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) {
            throw ApiException.bad("The photo is not a valid image.");
        }
        if (bytes.length < 4 || bytes.length > MAX_PHOTO_BYTES
                || (bytes[0] & 0xff) != 0xff || (bytes[1] & 0xff) != 0xd8) {
            throw ApiException.bad("The photo is not a valid JPEG image.");
        }
        return bytes;
    }

    String savePhoto(byte[] bytes) {
        try {
            Files.createDirectories(dir);
            String name = UUID.randomUUID() + ".jpg";
            Files.write(dir.resolve(name), bytes);
            return name;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    byte[] readPhoto(String name) {
        try {
            return Files.readAllBytes(dir.resolve(name));
        } catch (IOException e) {
            throw ApiException.notFound("Photo not found.");
        }
    }

    void deletePhoto(String name) {
        if (name == null) return;
        try {
            Files.deleteIfExists(dir.resolve(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Removes the candidate, every dependent record, and the photo. */
    void delete(long candidateId) {
        if (db.one("select id from candidates where id=?", candidateId) == null) {
            throw ApiException.notFound("Candidate not found.");
        }
        db.list("select photo_file from candidates where id=? "
                + "union all select photo_file from entry_checks where candidate_id=? "
                + "union all select n.photo_file from snapshots n join exam_sessions s on s.id=n.session_id "
                + "where s.candidate_id=?", candidateId, candidateId, candidateId)
                .forEach(r -> deletePhoto((String) r.get("photo_file")));
        db.exec("delete from exam_sessions where candidate_id=?", candidateId);
        db.exec("delete from candidates where id=?", candidateId);
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    void purge() {
        // Registrations that never passed both OTP checks are dropped after a day.
        db.list("select id from candidates where status='UNVERIFIED' and created_at < ?",
                Instant.now().minus(Duration.ofDays(1))).forEach(r -> delete((Long) r.get("id")));
        // Entry attempts that expired without starting or resuming never reach HR review, so drop them.
        db.list("select id, photo_file from entry_checks where used_at is null and consent_at < ?",
                Instant.now().minus(EntryCheckService.VALID_FOR)).forEach(r -> {
            deletePhoto((String) r.get("photo_file"));
            db.exec("delete from entry_checks where id=?", r.get("id"));
        });
        if (retentionDays > 0) {
            Instant cutoff = Instant.now().minus(Duration.ofDays(retentionDays));
            expire("candidates", "created_at", cutoff);
            expire("entry_checks", "photo_taken_at", cutoff);
            expire("snapshots", "captured_at", cutoff);
        }
    }

    /** Each photo ages from when it was taken. The record stays; only the image goes. */
    private void expire(String table, String takenAt, Instant cutoff) {
        db.list("select id, photo_file from " + table + " where photo_file is not null and " + takenAt + " < ?", cutoff)
                .forEach(r -> {
                    deletePhoto((String) r.get("photo_file"));
                    db.exec("update " + table + " set photo_file=null where id=?", r.get("id"));
                    db.audit("system", "PHOTO_EXPIRED", table + ":" + r.get("id"));
                });
    }
}
