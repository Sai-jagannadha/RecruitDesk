package com.recruiter;

import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/public/registrations")
class RegistrationController {
    static final String NOTICE_VERSION = "2026-12-draft-2";
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9]{10,15}$");

    record Registration(String name, String phone, String email, String branch, String details,
                        boolean consent, String photo) {}
    record Code(String channel, String code) {}
    record Resend(String channel) {}

    private final Db db;
    private final OtpService otp;
    private final CandidateStore store;

    RegistrationController(Db db, OtpService otp, CandidateStore store) {
        this.db = db;
        this.otp = otp;
        this.store = store;
    }

    @PostMapping
    Map<String, Object> register(@RequestBody Registration r) {
        if (!r.consent()) throw ApiException.bad("You must agree to the photo and data notice first.");
        String name = required(r.name(), "name", 100);
        String branch = required(r.branch(), "branch", 60);
        String email = required(r.email(), "email", 200).toLowerCase();
        String phone = required(r.phone(), "phone", 20).replaceAll("[\\s-]", "");
        if (!EMAIL.matcher(email).matches()) throw ApiException.bad("Enter a valid email address.");
        if (!PHONE.matcher(phone).matches()) throw ApiException.bad("Enter a phone number with 10 to 15 digits.");
        if (r.details() != null && r.details().length() > 1000) throw ApiException.bad("Other details are too long.");
        byte[] photo = store.decodePhoto(r.photo());

        // An unfinished registration may be replaced, so a refresh during the OTP step cannot strand anyone.
        // It never passed verification and HR has not seen it. A verified one is never replaced.
        var existing = db.one("select id, status from candidates where email=?", email);
        if (existing != null) {
            if (!"UNVERIFIED".equals(existing.get("status"))) throw duplicate();
            store.delete((Long) existing.get("id"));
        }
        String token = Secrets.token();
        String file = store.savePhoto(photo);
        long id;
        try {
            id = db.insert("insert into candidates (name, phone, email, branch, details, photo_file, status, "
                    + "registration_token_hash) values (?,?,?,?,?,?,'UNVERIFIED',?)",
                    name, phone, email, branch, r.details(), file, Secrets.sha256(token));
        } catch (DuplicateKeyException e) {
            store.deletePhoto(file);
            throw duplicate();
        }
        db.exec("insert into consents (candidate_id, notice_version) values (?,?)", id, NOTICE_VERSION);
        otp.issue(id, "REG_EMAIL", "EMAIL", email);
        otp.issue(id, "REG_PHONE", "SMS", phone);
        db.audit("candidate:" + id, "REGISTERED", "candidate:" + id);
        return Map.of("registrationToken", token);
    }

    @PostMapping("/verify")
    Map<String, Object> verify(@RequestHeader("X-Registration-Token") String token, @RequestBody Code body) {
        var c = candidate(token);
        long id = (Long) c.get("id");
        boolean email = isEmail(body.channel());
        otp.verify(id, email ? "REG_EMAIL" : "REG_PHONE", body.code());
        db.exec("update candidates set " + (email ? "email_verified_at" : "phone_verified_at") + "=now() where id=?", id);
        db.exec("update candidates set status='PENDING' where id=? and status='UNVERIFIED' "
                + "and email_verified_at is not null and phone_verified_at is not null", id);
        var now = candidate(token);
        return Map.of("emailVerified", now.get("email_verified_at") != null,
                "phoneVerified", now.get("phone_verified_at") != null,
                "complete", !"UNVERIFIED".equals(now.get("status")));
    }

    @PostMapping("/resend")
    void resend(@RequestHeader("X-Registration-Token") String token, @RequestBody Resend body) {
        var c = candidate(token);
        boolean email = isEmail(body.channel());
        otp.issue((Long) c.get("id"), email ? "REG_EMAIL" : "REG_PHONE", email ? "EMAIL" : "SMS",
                (String) c.get(email ? "email" : "phone"));
    }

    private Map<String, Object> candidate(String token) {
        var c = db.one("select * from candidates where registration_token_hash=?", Secrets.sha256(token));
        if (c == null) throw ApiException.notFound("Registration not found. Please register again.");
        return c;
    }

    private static boolean isEmail(String channel) {
        if ("EMAIL".equals(channel)) return true;
        if ("SMS".equals(channel)) return false;
        throw ApiException.bad("Unknown verification channel.");
    }

    private static ApiException duplicate() {
        return ApiException.conflict("This email is already registered. Contact HR if you need help.");
    }

    private static String required(String value, String field, int max) {
        if (value == null || value.isBlank()) throw ApiException.bad("Enter your " + field + ".");
        if (value.length() > max) throw ApiException.bad("Your " + field + " is too long.");
        return value.trim();
    }
}
