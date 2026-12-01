package com.recruiter;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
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

    OtpService(Db db, MessageSender sender, TransactionTemplate tx) {
        this.db = db;
        this.sender = sender;
        this.tx = tx;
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
            if (code == null || !Secrets.sha256(code.trim()).equals(row.get("code_hash"))) return false;
            db.exec("update otp_verifications set consumed_at=now() where id=?", row.get("id"));
            return true;
        }));
        if (!ok) throw ApiException.bad("That code is wrong or has expired. Ask for a new one if needed.");
    }
}
