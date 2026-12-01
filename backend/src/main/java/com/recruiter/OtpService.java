package com.recruiter;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class OtpService {
    static final int MAX_ATTEMPTS = 5;
    private static final Duration LIFETIME = Duration.ofMinutes(10);
    private static final Duration COOLDOWN = Duration.ofSeconds(30);

    private final Db db;
    private final MessageSender sender;
    private final TransactionTemplate tx;

    /** Development only. Empty everywhere else. */
    private final String fixedCode;

    OtpService(Db db, MessageSender sender, TransactionTemplate tx, Environment environment,
               @Value("${app.fixed-otp:}") String fixedCode) {
        this.fixedCode = checkFixedCode(fixedCode, environment);
        this.db = db;
        this.sender = sender;
        this.tx = tx;
    }

    /** Stops the application if a fixed code is configured anywhere it must not be. */
    static String checkFixedCode(String code, Environment environment) {
        if (code == null || code.isEmpty()) return "";
        // The test profile is allowed so the behaviour can be tested.
        if (!environment.acceptsProfiles(Profiles.of("dev", "test"))) {
            throw new IllegalStateException("app.fixed-otp is for development only. Remove it.");
        }
        if (!code.matches("\\d{6}")) throw new IllegalStateException("app.fixed-otp must be exactly 6 digits.");
        LoggerFactory.getLogger(OtpService.class)
                .warn("A FIXED TEST OTP IS ENABLED. Anyone using this server can pass code checks. Never expose it.");
        return code;
    }

    void issue(long candidateId, String purpose, String channel, String recipient) {
        var last = db.one("select created_at from otp_verifications where candidate_id=? and purpose=? "
                + "order by id desc limit 1", candidateId, purpose);
        if (last != null && ((Instant) last.get("created_at")).isAfter(Instant.now().minus(COOLDOWN))) {
            throw new ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,
                    "Wait 30 seconds before asking for another code.");
        }
        // Cap codes per hour so resending cannot be used to get unlimited guesses.
        var recent = db.one("select count(*) as n from otp_verifications where candidate_id=? and purpose=? "
                + "and created_at > ?", candidateId, purpose, Instant.now().minus(Duration.ofHours(1)));
        if ((Long) recent.get("n") >= 5) {
            throw new ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,
                    "Too many codes requested. Try again later.");
        }
        String code = Secrets.otp();
        db.exec("update otp_verifications set consumed_at=now() where candidate_id=? and purpose=? "
                + "and consumed_at is null", candidateId, purpose);
        db.exec("insert into otp_verifications (candidate_id, purpose, code_hash, expires_at) values (?,?,?,?)",
                candidateId, purpose, Secrets.sha256(code), Instant.now().plus(LIFETIME));
        sender.send(channel, recipient, "Your verification code is " + code);
    }

    /** Commits the attempt count even when the code is wrong. */
    void verify(long candidateId, String purpose, String code) {
        boolean ok = Boolean.TRUE.equals(tx.execute(status -> {
            Map<String, Object> row = db.one("select id, code_hash, expires_at, attempts from otp_verifications "
                    + "where candidate_id=? and purpose=? and consumed_at is null order by id desc limit 1 for update",
                    candidateId, purpose);
            if (row == null || ((Instant) row.get("expires_at")).isBefore(Instant.now())
                    || (Integer) row.get("attempts") >= MAX_ATTEMPTS) {
                return false;
            }
            db.exec("update otp_verifications set attempts=attempts+1 where id=?", row.get("id"));
            if (code == null) return false;
            // The fixed code replaces only the match. Issue, expiry, attempt limit and single use still apply.
            boolean fixed = !fixedCode.isEmpty() && fixedCode.equals(code.trim());
            if (!fixed && !Secrets.sha256(code.trim()).equals(row.get("code_hash"))) return false;
            db.exec("update otp_verifications set consumed_at=now() where id=?", row.get("id"));
            return true;
        }));
        if (!ok) throw ApiException.bad("That code is wrong or has expired. Ask for a new one if needed.");
    }
}
