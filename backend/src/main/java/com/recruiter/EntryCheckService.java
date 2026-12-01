package com.recruiter;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * What a candidate must complete before starting or resuming: consent, email OTP, phone OTP and a live photo.
 * The photo is not matched automatically and there is no liveness check. HR compares photos afterwards.
 */
@Service
class EntryCheckService {
    static final Duration VALID_FOR = Duration.ofMinutes(30);

    private final Db db;
    private final OtpService otp;
    private final CandidateStore store;

    EntryCheckService(Db db, OtpService otp, CandidateStore store) {
        this.db = db;
        this.otp = otp;
        this.store = store;
    }

    Map<String, Object> progress(long invitationId) {
        var c = open(invitationId);
        return Map.of("consented", c != null,
                "emailVerified", c != null && fresh(c.get("email_verified_at")),
                "phoneVerified", c != null && fresh(c.get("phone_verified_at")),
                "photoTaken", c != null && fresh(c.get("photo_taken_at")));
    }

    void consent(Map<String, Object> invitation) {
        long invitationId = (Long) invitation.get("id");
        if (open(invitationId) != null) return;
        // Drop an attempt that went stale before it was used, including its photo.
        db.list("select photo_file from entry_checks where invitation_id=? and used_at is null", invitationId)
                .forEach(r -> store.deletePhoto((String) r.get("photo_file")));
        db.exec("delete from entry_checks where invitation_id=? and used_at is null", invitationId);
        db.exec("insert into entry_checks (invitation_id, candidate_id, consent_at) values (?,?,?)",
                invitationId, invitation.get("candidate_id"), Instant.now());
        db.exec("insert into consents (candidate_id, notice_version) values (?,?)",
                invitation.get("candidate_id"), RegistrationController.NOTICE_VERSION);
    }

    void sendCode(Map<String, Object> invitation, String channel) {
        require((Long) invitation.get("id"));
        boolean email = isEmail(channel);
        otp.issue((Long) invitation.get("candidate_id"), email ? "ENTRY_EMAIL" : "ENTRY_PHONE", channel,
                (String) invitation.get(email ? "email" : "phone"));
    }

    void verifyCode(Map<String, Object> invitation, String channel, String code) {
        var check = require((Long) invitation.get("id"));
        boolean email = isEmail(channel);
        otp.verify((Long) invitation.get("candidate_id"), email ? "ENTRY_EMAIL" : "ENTRY_PHONE", code);
        db.exec("update entry_checks set " + (email ? "email_verified_at" : "phone_verified_at") + "=? where id=?",
                Instant.now(), check.get("id"));
    }

    void savePhoto(Map<String, Object> invitation, String dataUrl) {
        var check = require((Long) invitation.get("id"));
        if (!fresh(check.get("email_verified_at")) || !fresh(check.get("phone_verified_at"))) {
            throw ApiException.conflict("Verify your email and phone first.");
        }
        String file = store.savePhoto(store.decodePhoto(dataUrl));
        if (db.exec("update entry_checks set photo_file=?, photo_taken_at=? where id=? and used_at is null",
                file, Instant.now(), check.get("id")) == 0) {
            store.deletePhoto(file);
            throw ApiException.conflict("These entry checks have already been used.");
        }
        store.deletePhoto((String) check.get("photo_file"));
    }

    /** Uses up a complete, recent set of checks. Call inside the transaction that starts or resumes. */
    void consume(long invitationId, long sessionId) {
        var c = open(invitationId);
        if (c == null || !fresh(c.get("email_verified_at")) || !fresh(c.get("phone_verified_at"))
                || !fresh(c.get("photo_taken_at"))) {
            throw ApiException.conflict("Complete the email code, phone code and photo first.");
        }
        db.exec("update entry_checks set used_at=?, session_id=? where id=?", Instant.now(), sessionId, c.get("id"));
    }

    private Map<String, Object> open(long invitationId) {
        return db.one("select * from entry_checks where invitation_id=? and used_at is null and consent_at > ? "
                + "order by id desc limit 1", invitationId, Instant.now().minus(VALID_FOR));
    }

    private Map<String, Object> require(long invitationId) {
        var c = open(invitationId);
        if (c == null) throw ApiException.conflict("Agree to the exam monitoring notice first.");
        return c;
    }

    private static boolean fresh(Object at) {
        return at != null && ((Instant) at).isAfter(Instant.now().minus(VALID_FOR));
    }

    private static boolean isEmail(String channel) {
        if ("EMAIL".equals(channel)) return true;
        if ("SMS".equals(channel)) return false;
        throw ApiException.bad("Unknown verification channel.");
    }
}
