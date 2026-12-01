package com.recruiter;

import java.sql.Array;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** All exam rules live here. The server clock and the database are the only authority. */
@Service
class ExamService {
    private final Db db;
    private final TransactionTemplate tx;
    private final EntryCheckService entry;
    private final SnapshotService snapshots;

    ExamService(Db db, TransactionTemplate tx, EntryCheckService entry, SnapshotService snapshots) {
        this.db = db;
        this.tx = tx;
        this.entry = entry;
        this.snapshots = snapshots;
    }

    /** Read only: opening the link never uses it up. */
    Map<String, Object> info(String token) {
        var inv = invitation(token);
        var session = session(inv);
        if (session != null && expired(session)) {
            submitIfExpired((Long) session.get("id"));
            session = session(inv);
        }
        String state;
        if (session != null) {
            state = "IN_PROGRESS".equals(session.get("status")) ? "IN_PROGRESS" : "SUBMITTED";
        } else {
            state = ((Instant) inv.get("expires_at")).isAfter(Instant.now()) ? "NOT_STARTED" : "EXPIRED";
        }
        return Map.of("state", state, "candidateName", inv.get("candidate_name"), "examTitle", inv.get("title"),
                "durationMinutes", inv.get("duration_minutes"), "allowBack", inv.get("allow_back"),
                "startBy", inv.get("expires_at"), "usesSnapshots", (Integer) inv.get("snapshot_count") > 0,
                "entry", entry.progress((Long) inv.get("id")));
    }

    // Entry checks are only open while the candidate can still start or resume.
    void entryConsent(String token) { entry.consent(enterable(token)); }

    void entrySendCode(String token, String channel) { entry.sendCode(enterable(token), channel); }

    void entryVerify(String token, String channel, String code) { entry.verifyCode(enterable(token), channel, code); }

    void entryPhoto(String token, String dataUrl) { entry.savePhoto(enterable(token), dataUrl); }

    Map<String, Object> start(String token) {
        String key = Secrets.token();
        tx.executeWithoutResult(s -> {
            var inv = invitation(token);
            // Serialises concurrent Start clicks on the same invitation.
            db.one("select id from invitations where id=? for update", inv.get("id"));
            if (session(inv) != null) {
                throw ApiException.conflict("This exam has already been started. Resume it instead.");
            }
            Instant now = Instant.now();
            if (!((Instant) inv.get("expires_at")).isAfter(now)) throw ApiException.conflict("This invitation has expired.");
            Instant deadline = now.plus(Duration.ofMinutes((Integer) inv.get("duration_minutes")));
            long sessionId = db.insert("insert into exam_sessions (candidate_id, exam_id, invitation_id, "
                    + "session_key_hash, started_at, deadline, status) values (?,?,?,?,?,?,'IN_PROGRESS')",
                    inv.get("candidate_id"), inv.get("exam_id"), inv.get("id"), Secrets.sha256(key), now, deadline);
            // Throws, and so rolls the session back, unless the entry checks are complete.
            entry.consume((Long) inv.get("id"), sessionId);
            snapshots.plan(sessionId, now, Duration.between(now, deadline), (Integer) inv.get("snapshot_count"));
            db.audit("candidate:" + inv.get("candidate_id"), "EXAM_STARTED", "exam:" + inv.get("exam_id"));
        });
        return Map.of("sessionKey", key);
    }

    /** Needs fresh entry checks. Issues a new key, which locks out the previous browser. Deadline unchanged. */
    Map<String, Object> resume(String token) {
        String key = Secrets.token();
        tx.executeWithoutResult(status -> {
            var inv = invitation(token);
            db.one("select id from invitations where id=? for update", inv.get("id"));
            var session = session(inv);
            requireResumable(session);
            entry.consume((Long) inv.get("id"), (Long) session.get("id"));
            db.exec("update exam_sessions set session_key_hash=?, invitation_id=? where id=?",
                    Secrets.sha256(key), inv.get("id"), session.get("id"));
            db.audit("candidate:" + inv.get("candidate_id"), "EXAM_RESUMED", "session:" + session.get("id"));
        });
        return Map.of("sessionKey", key);
    }

    Map<String, Object> current(String token, String key) {
        return withLiveSession(token, key, this::view);
    }

    Map<String, Object> saveAnswer(String token, String key, long questionId, Long optionId, String text) {
        return withLiveSession(token, key, s -> {
            var q = questionAt(s, (Integer) s.get("current_index"));
            if ((Long) q.get("id") != questionId) throw ApiException.conflict("That question is not open.");
            Long option = null;
            String response = null;
            if ("MCQ".equals(q.get("type"))) {
                if (optionId != null && db.one("select id from options where id=? and question_id=?",
                        optionId, questionId) == null) {
                    throw ApiException.bad("That option does not belong to this question.");
                }
                option = optionId;
            } else {
                if (text != null && text.length() > 500) throw ApiException.bad("The answer is too long.");
                response = text;
            }
            db.exec("insert into answers (session_id, question_id, option_id, text_response, saved_at) "
                    + "values (?,?,?,?,?) on conflict (session_id, question_id) do update set "
                    + "option_id=excluded.option_id, text_response=excluded.text_response, saved_at=excluded.saved_at",
                    s.get("id"), questionId, option, response, Instant.now());
            return Map.of("saved", true);
        });
    }

    /** fromIndex makes a repeated click harmless: only the first one moves. */
    Map<String, Object> move(String token, String key, int fromIndex, int step) {
        return withLiveSession(token, key, s -> {
            if (step != 1 && step != -1) throw ApiException.bad("Move one question at a time.");
            if (step == -1 && !(Boolean) s.get("allow_back")) {
                throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN,
                        "This exam does not allow going back.");
            }
            if ((Integer) s.get("current_index") != fromIndex) throw ApiException.conflict("The question has changed.");
            int target = fromIndex + step;
            if (target < 0 || target >= count(s)) throw ApiException.bad("There is no question there.");
            db.exec("update exam_sessions set current_index=? where id=?", target, s.get("id"));
            s.put("current_index", target);
            return view(s);
        });
    }

    Map<String, Object> submit(String token, String key) {
        return withLiveSession(token, key, s -> {
            finish((Long) s.get("id"), "SUBMITTED", Instant.now());
            return Map.of("submitted", true);
        });
    }

    Map<String, Object> tabHidden(String token, String key) {
        return withLiveSession(token, key, s -> {
            db.exec("insert into proctoring_events (session_id, type) values (?, 'TAB_HIDDEN')", s.get("id"));
            return db.one("select count(*) as count from proctoring_events where session_id=? and type='TAB_HIDDEN'",
                    s.get("id"));
        });
    }

    Map<String, Object> snapshotDue(String token, String key) {
        return withLiveSession(token, key, s -> Map.of("due", snapshots.due((Long) s.get("id"))));
    }

    Map<String, Object> snapshot(String token, String key, String dataUrl) {
        return withLiveSession(token, key, s -> {
            snapshots.capture((Long) s.get("id"), dataUrl);
            return Map.of("saved", true);
        });
    }

    /** Recorded for HR. A camera problem never ends the exam. */
    Map<String, Object> cameraProblem(String token, String key) {
        return withLiveSession(token, key, s -> {
            // At most one a minute, so retries cannot flood the review screen.
            db.exec("insert into proctoring_events (session_id, type) select ?, 'CAMERA_UNAVAILABLE' where not exists "
                    + "(select 1 from proctoring_events where session_id=? and type='CAMERA_UNAVAILABLE' "
                    + "and occurred_at > ?)", s.get("id"), s.get("id"), Instant.now().minusSeconds(60));
            return Map.of("recorded", true);
        });
    }

    @Scheduled(fixedDelayString = "${app.auto-submit-ms:10000}")
    void submitExpired() {
        db.list("select id from exam_sessions where status='IN_PROGRESS' and deadline <= ?", Instant.now())
                .forEach(r -> submitIfExpired((Long) r.get("id")));
    }

    private void submitIfExpired(long sessionId) {
        tx.executeWithoutResult(status -> {
            var s = db.one("select status, deadline from exam_sessions where id=? for update", sessionId);
            if (s != null && "IN_PROGRESS".equals(s.get("status")) && expired(s)) {
                finish(sessionId, "AUTO_SUBMITTED", (Instant) s.get("deadline"));
            }
        });
    }

    /**
     * Locks the session row, checks the browser's key and the deadline, then runs the action.
     * An expired session is submitted and committed before the caller gets the error.
     */
    private Map<String, Object> withLiveSession(String token, String key,
                                                Function<Map<String, Object>, Map<String, Object>> action) {
        Map<String, Object> result = tx.execute(status -> {
            var inv = invitation(token);
            var s = db.one("select s.*, e.allow_back from exam_sessions s join exams e on e.id=s.exam_id "
                    + "where s.candidate_id=? and s.exam_id=? for update of s", inv.get("candidate_id"), inv.get("exam_id"));
            if (s == null || key == null || !Secrets.sha256(key).equals(s.get("session_key_hash"))) {
                throw ApiException.unauthorized("This browser does not hold the active exam session.");
            }
            if (!"IN_PROGRESS".equals(s.get("status"))) throw ApiException.conflict("This exam has been submitted.");
            if (expired(s)) {
                finish((Long) s.get("id"), "AUTO_SUBMITTED", (Instant) s.get("deadline"));
                return null;
            }
            return action.apply(new HashMap<>(s));
        });
        if (result == null) throw ApiException.conflict("Time is up. Your saved answers have been submitted.");
        return result;
    }

    private void finish(long sessionId, String status, Instant at) {
        var rows = db.list("select q.type, q.marks, q.accepted_answers, a.text_response, o.is_correct "
                + "from exam_sessions s join questions q on q.exam_id=s.exam_id "
                + "left join answers a on a.session_id=s.id and a.question_id=q.id "
                + "left join options o on o.id=a.option_id where s.id=?", sessionId);
        int score = 0;
        int max = 0;
        for (var r : rows) {
            int marks = (Integer) r.get("marks");
            max += marks;
            boolean correct = "MCQ".equals(r.get("type"))
                    ? Boolean.TRUE.equals(r.get("is_correct"))
                    : matches((String) r.get("text_response"), r.get("accepted_answers"));
            if (correct) score += marks;
        }
        db.exec("update exam_sessions set status=?, submitted_at=?, score=?, max_score=? where id=?",
                status, at, score, max, sessionId);
        snapshots.recordMissed(sessionId, at);
        db.audit("system", status, "session:" + sessionId);
    }

    private static boolean matches(String response, Object accepted) {
        if (response == null || accepted == null) return false;
        try {
            String given = normalise(response);
            return List.of((String[]) ((Array) accepted).getArray()).stream()
                    .anyMatch(a -> normalise(a).equals(given));
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String normalise(String s) {
        return s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** What the candidate sees. Correct answers are never selected here. */
    private Map<String, Object> view(Map<String, Object> s) {
        int index = (Integer) s.get("current_index");
        var q = questionAt(s, index);
        Map<String, Object> out = new HashMap<>();
        out.put("index", index);
        out.put("total", count(s));
        out.put("allowBack", s.get("allow_back"));
        out.put("secondsLeft", Math.max(0, Duration.between(Instant.now(), (Instant) s.get("deadline")).toSeconds()));
        out.put("question", Map.of("id", q.get("id"), "type", q.get("type"), "body", q.get("body"),
                "marks", q.get("marks"),
                "options", db.list("select id, body from options where question_id=? order by position", q.get("id"))));
        var answer = db.one("select option_id, text_response from answers where session_id=? and question_id=?",
                s.get("id"), q.get("id"));
        out.put("answer", answer);
        return out;
    }

    private Map<String, Object> questionAt(Map<String, Object> s, int index) {
        return db.one("select id, type, body, marks from questions where exam_id=? order by position, id "
                + "limit 1 offset ?", s.get("exam_id"), index);
    }

    private long count(Map<String, Object> s) {
        return (Long) db.one("select count(*) as n from questions where exam_id=?", s.get("exam_id")).get("n");
    }

    private Map<String, Object> enterable(String token) {
        var inv = invitation(token);
        var session = session(inv);
        if (session != null) {
            requireResumable(session);
        } else if (!((Instant) inv.get("expires_at")).isAfter(Instant.now())) {
            throw ApiException.conflict("This invitation has expired.");
        }
        return inv;
    }

    private Map<String, Object> invitation(String token) {
        var inv = db.one("select i.id, i.candidate_id, i.exam_id, i.expires_at, c.name as candidate_name, c.email, "
                + "c.phone, e.title, e.duration_minutes, e.allow_back, e.snapshot_count from invitations i "
                + "join candidates c on c.id=i.candidate_id join exams e on e.id=i.exam_id "
                + "where i.token_hash=? and i.revoked_at is null and c.status='ACCEPTED'",
                Secrets.sha256(token == null ? "" : token));
        if (inv == null) throw ApiException.notFound("This exam link is not valid. Contact HR.");
        return inv;
    }

    private Map<String, Object> session(Map<String, Object> inv) {
        return db.one("select * from exam_sessions where candidate_id=? and exam_id=?",
                inv.get("candidate_id"), inv.get("exam_id"));
    }

    private void requireResumable(Map<String, Object> session) {
        if (session == null || !"IN_PROGRESS".equals(session.get("status")) || expired(session)) {
            throw ApiException.conflict("There is no exam in progress to resume.");
        }
    }

    private static boolean expired(Map<String, Object> s) {
        return !((Instant) s.get("deadline")).isAfter(Instant.now());
    }
}
