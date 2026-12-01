package com.recruiter;

import java.security.Principal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/hr")
class HrController {
    record Decision(String status) {}
    record NewExam(String title, Integer durationMinutes, Boolean allowBack, Integer snapshotCount) {}
    record Invite(Long examId, List<Long> candidateIds, Instant expiresAt) {}
    record Review(String decision) {}

    private final Db db;
    private final CandidateStore store;
    private final MessageSender sender;
    private final ExamService examService;
    private final String publicUrl;

    HrController(Db db, CandidateStore store, MessageSender sender, ExamService examService,
                 @Value("${app.public-url}") String publicUrl) {
        this.db = db;
        this.store = store;
        this.sender = sender;
        this.examService = examService;
        this.publicUrl = publicUrl;
    }

    @GetMapping("/dashboard")
    Map<String, Object> dashboard() {
        return db.one("select count(*) filter (where status='PENDING') as pending, "
                + "count(*) filter (where status='ACCEPTED') as accepted, "
                + "count(*) filter (where status='REJECTED') as rejected, "
                + "(select count(*) from exam_sessions where status='IN_PROGRESS') as in_progress, "
                + "(select count(*) from exam_sessions where status<>'IN_PROGRESS') as submitted from candidates");
    }

    /** Only candidates who passed both registration OTPs are shown. */
    @GetMapping("/candidates")
    List<Map<String, Object>> candidates(@RequestParam(required = false) String status,
                                         @RequestParam(required = false) String branch) {
        StringBuilder sql = new StringBuilder("select id, name, phone, email, branch, details, status, created_at, "
                + "photo_file is not null as has_photo from candidates where status<>'UNVERIFIED'");
        List<Object> params = new ArrayList<>();
        if (status != null && !status.isBlank()) { sql.append(" and status=?"); params.add(status); }
        if (branch != null && !branch.isBlank()) { sql.append(" and lower(branch)=lower(?)"); params.add(branch); }
        return db.list(sql.append(" order by created_at desc").toString(), params.toArray());
    }

    @GetMapping("/branches")
    List<Object> branches() {
        return db.list("select distinct branch from candidates where status<>'UNVERIFIED' order by branch")
                .stream().map(r -> r.get("branch")).toList();
    }

    @GetMapping("/candidates/{id}/photo")
    ResponseEntity<byte[]> photo(@PathVariable long id, Principal who) {
        return image(db.one("select photo_file from candidates where id=?", id), "candidate:" + id, who);
    }

    private ResponseEntity<byte[]> image(Map<String, Object> row, String subject, Principal who) {
        if (row == null || row.get("photo_file") == null) throw ApiException.notFound("Photo not found.");
        byte[] bytes = store.readPhoto((String) row.get("photo_file"));
        db.audit(who.getName(), "PHOTO_VIEWED", subject);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore()).body(bytes);
    }

    @PostMapping("/candidates/{id}/decision")
    void decide(@PathVariable long id, @RequestBody Decision d, Principal who) {
        if (!"ACCEPTED".equals(d.status()) && !"REJECTED".equals(d.status())) throw ApiException.bad("Unknown decision.");
        if (db.exec("update candidates set status=? where id=? and status<>'UNVERIFIED'", d.status(), id) == 0) {
            throw ApiException.notFound("Candidate not found.");
        }
        if ("REJECTED".equals(d.status())) {
            db.exec("update invitations set revoked_at=now() where candidate_id=? and revoked_at is null", id);
        }
        db.audit(who.getName(), d.status(), "candidate:" + id);
    }

    @DeleteMapping("/candidates/{id}")
    @Transactional
    void delete(@PathVariable long id, Principal who) {
        store.delete(id);
        db.audit(who.getName(), "CANDIDATE_DELETED", "candidate:" + id);
    }

    @GetMapping("/exams")
    List<Map<String, Object>> exams() {
        return db.list("select e.*, (select count(*) from questions q where q.exam_id=e.id) as question_count "
                + "from exams e order by id desc");
    }

    @PostMapping("/exams")
    Map<String, Object> createExam(@RequestBody NewExam e, Principal who) {
        if (e.title() == null || e.title().isBlank()) throw ApiException.bad("Enter an exam title.");
        int minutes = e.durationMinutes() == null ? 60 : e.durationMinutes();
        if (minutes < 1 || minutes > 600) throw ApiException.bad("Duration must be 1 to 600 minutes.");
        int snapshots = e.snapshotCount() == null ? 5 : e.snapshotCount();
        if (snapshots < 0 || snapshots > 30) throw ApiException.bad("Snapshots must be 0 to 30.");
        long id = db.insert("insert into exams (title, duration_minutes, allow_back, snapshot_count) values (?,?,?,?)",
                e.title().trim(), minutes, Boolean.TRUE.equals(e.allowBack()), snapshots);
        db.audit(who.getName(), "EXAM_CREATED", "exam:" + id);
        return Map.of("id", id);
    }

    @GetMapping("/exams/{id}/questions")
    List<Map<String, Object>> questions(@PathVariable long id) {
        return db.list("select id, type, body, marks, position, source_bank_id, array_to_string(accepted_answers, ' | ') as accepted "
                + "from questions where exam_id=? order by position", id).stream().map(q -> {
            Map<String, Object> out = new HashMap<>(q);
            out.put("options", db.list("select id, body, is_correct from options where question_id=? order by position",
                    q.get("id")));
            return out;
        }).toList();
    }

    @PostMapping("/exams/{id}/questions")
    @Transactional
    void addQuestion(@PathVariable long id, @RequestBody QuestionInput input) {
        requireDraft(id);
        var q = input.validate();
        long questionId = db.insert("insert into questions (exam_id, type, body, marks, accepted_answers, position) "
                + "values (?,?,?,?,?, (select coalesce(max(position),0)+1 from questions where exam_id=?))",
                id, q.type(), q.body(), q.marks(), q.accepted(), id);
        int position = 0;
        for (var o : q.options()) {
            db.exec("insert into options (question_id, body, position, is_correct) values (?,?,?,?)",
                    questionId, o.body(), position++, o.correct());
        }
    }

    @DeleteMapping("/exams/{id}/questions/{questionId}")
    void deleteQuestion(@PathVariable long id, @PathVariable long questionId) {
        requireDraft(id);
        db.exec("delete from questions where id=? and exam_id=?", questionId, id);
    }

    @PostMapping("/exams/{id}/publish")
    void publish(@PathVariable long id, Principal who) {
        requireDraft(id);
        if (db.one("select id from questions where exam_id=? limit 1", id) == null) {
            throw ApiException.bad("Add at least one question before publishing.");
        }
        db.exec("update exams set status='PUBLISHED' where id=?", id);
        db.audit(who.getName(), "EXAM_PUBLISHED", "exam:" + id);
    }

    @GetMapping("/invitations")
    List<Map<String, Object>> invitations() {
        return db.list("select i.id, i.candidate_id, i.exam_id, c.name, c.email, e.title, i.expires_at, s.status as session_status "
                + "from invitations i join candidates c on c.id=i.candidate_id join exams e on e.id=i.exam_id "
                + "left join exam_sessions s on s.candidate_id=i.candidate_id and s.exam_id=i.exam_id "
                + "where i.revoked_at is null order by i.id desc");
    }

    /** Sends a personal link to each candidate. Sending again revokes the old link and keeps any session. */
    @PostMapping("/invitations")
    @Transactional
    Map<String, Object> invite(@RequestBody Invite invite, Principal who) {
        if (invite.candidateIds() == null || invite.candidateIds().isEmpty()) throw ApiException.bad("Select candidates.");
        if (invite.expiresAt() == null || !invite.expiresAt().isAfter(Instant.now())) {
            throw ApiException.bad("Choose an invitation deadline in the future.");
        }
        var exam = db.one("select title from exams where id=? and status='PUBLISHED'", invite.examId());
        if (exam == null) throw ApiException.bad("Choose a published exam.");
        for (Long candidateId : invite.candidateIds()) {
            var c = db.one("select email from candidates where id=? and status='ACCEPTED'", candidateId);
            if (c == null) throw ApiException.bad("Only accepted candidates can be invited.");
            db.exec("update invitations set revoked_at=now() where candidate_id=? and exam_id=? and revoked_at is null",
                    candidateId, invite.examId());
            String token = Secrets.token();
            db.exec("insert into invitations (candidate_id, exam_id, token_hash, expires_at) values (?,?,?,?)",
                    candidateId, invite.examId(), Secrets.sha256(token), invite.expiresAt());
            // The token sits after # so it is never sent in a request line or server log.
            sender.send("EMAIL", (String) c.get("email"), "Your link for " + exam.get("title") + ": "
                    + publicUrl + "/exam#" + token + " (start before " + invite.expiresAt() + ")");
            db.audit(who.getName(), "INVITED", "candidate:" + candidateId);
        }
        return Map.of("sent", invite.candidateIds().size());
    }

    @GetMapping("/results")
    List<Map<String, Object>> results() {
        examService.submitExpired();
        return db.list("select s.id, c.name, c.email, c.branch, e.title, s.status, s.started_at, s.submitted_at, "
                + "s.score, s.max_score, s.review_decision, "
                + "(select count(*) from proctoring_events p where p.session_id=s.id and p.type='TAB_HIDDEN') as tab_switches, "
                + "(select count(*) from proctoring_events p where p.session_id=s.id and p.type<>'TAB_HIDDEN') as other_flags "
                + "from exam_sessions s join candidates c on c.id=s.candidate_id join exams e on e.id=s.exam_id "
                + "order by s.id desc");
    }

    /** Everything HR needs to compare by eye. Image bytes are fetched separately and each view is logged. */
    @GetMapping("/results/{sessionId}/review")
    Map<String, Object> sessionReview(@PathVariable long sessionId) {
        var session = db.one("select s.id, s.candidate_id, c.name, c.photo_file is not null as has_photo, s.status, "
                + "s.review_decision, s.reviewed_by, s.reviewed_at from exam_sessions s "
                + "join candidates c on c.id=s.candidate_id where s.id=?", sessionId);
        if (session == null) throw ApiException.notFound("Session not found.");
        Map<String, Object> out = new HashMap<>();
        out.put("session", session);
        out.put("entries", db.list("select id, used_at, photo_taken_at, photo_file is not null as has_photo "
                + "from entry_checks where session_id=? order by used_at", sessionId));
        // Planned times that have not passed yet are left out.
        out.put("snapshots", db.list("select id, planned_at, captured_at, photo_file is not null as has_photo "
                + "from snapshots where session_id=? and captured_at is not null order by captured_at", sessionId));
        out.put("events", db.list("select id, type, occurred_at, review_decision from proctoring_events "
                + "where session_id=? order by occurred_at, id", sessionId));
        return out;
    }

    @PostMapping("/results/{sessionId}/review")
    void reviewSession(@PathVariable long sessionId, @RequestBody Review r, Principal who) {
        if (!"CLEARED".equals(r.decision()) && !"CONCERN".equals(r.decision())) {
            throw ApiException.bad("Unknown decision.");
        }
        if (db.exec("update exam_sessions set review_decision=?, reviewed_by=?, reviewed_at=now() "
                + "where id=? and status<>'IN_PROGRESS'", r.decision(), who.getName(), sessionId) == 0) {
            throw ApiException.conflict("Review a session after it is submitted.");
        }
        db.audit(who.getName(), "SESSION_" + r.decision(), "session:" + sessionId);
    }

    @GetMapping("/entry-photos/{id}")
    ResponseEntity<byte[]> entryPhoto(@PathVariable long id, Principal who) {
        return image(db.one("select photo_file from entry_checks where id=?", id), "entry:" + id, who);
    }

    @GetMapping("/snapshots/{id}/photo")
    ResponseEntity<byte[]> snapshotPhoto(@PathVariable long id, Principal who) {
        return image(db.one("select photo_file from snapshots where id=?", id), "snapshot:" + id, who);
    }

    @PostMapping("/events/{id}/review")
    void review(@PathVariable long id, @RequestBody Review r, Principal who) {
        if (!"DISMISSED".equals(r.decision()) && !"CONCERN".equals(r.decision())) throw ApiException.bad("Unknown decision.");
        db.exec("update proctoring_events set review_decision=? where id=?", r.decision(), id);
        db.audit(who.getName(), "EVENT_" + r.decision(), "event:" + id);
    }

    private void requireDraft(long examId) {
        var exam = db.one("select status from exams where id=?", examId);
        if (exam == null) throw ApiException.notFound("Exam not found.");
        if (!"DRAFT".equals(exam.get("status"))) throw ApiException.conflict("A published exam cannot be changed.");
    }
}
