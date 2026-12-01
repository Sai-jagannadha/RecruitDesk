package com.recruiter;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ExamFlowTest {
    @Autowired MockMvc mvc;
    @Autowired Db db;
    @Autowired ExamService exams;
    @Autowired CandidateStore store;
    private final ObjectMapper json = new ObjectMapper();

    record Reply(int status, JsonNode body) {}

    @BeforeEach
    void clean() {
        // Safety: never wipe anything but the test database.
        assertEquals("recruiter_test", db.one("select current_database() as d").get("d"));
        db.exec("truncate candidates, exams, bank_questions, audit_logs, dev_outbox restart identity cascade");
    }

    private Reply call(MockHttpServletRequestBuilder req, Object body) throws Exception {
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        var res = mvc.perform(req).andReturn().getResponse();
        String text = res.getContentAsString();
        return new Reply(res.getStatus(), text.startsWith("{") || text.startsWith("[") ? json.readTree(text) : null);
    }

    private Reply hr(MockHttpServletRequestBuilder req, Object body) throws Exception {
        return call(req.with(user("hr@test.local").roles("HR")).with(csrf()), body);
    }

    private Reply exam(MockHttpServletRequestBuilder req, String token, String key, Object body) throws Exception {
        req.header("X-Invite-Token", token);
        if (key != null) req.header("X-Session-Key", key);
        return call(req, body);
    }

    private String lastMessage(String channel, String pattern) {
        String text = (String) db.one("select body from dev_outbox where channel=? order by id desc limit 1", channel)
                .get("body");
        var m = Pattern.compile(pattern).matcher(text);
        assertTrue(m.find(), text);
        return m.group(1);
    }

    private static Map<String, Object> registration() {
        String photo = "data:image/jpeg;base64,"
                + Base64.getEncoder().encodeToString(new byte[] {(byte) 0xff, (byte) 0xd8, 1, 2});
        return Map.of("name", "Test Student", "phone", "9000000000", "email", "student@test.local",
                "branch", "Mech", "consent", true, "photo", photo);
    }

    private long register() throws Exception {
        Reply r = call(post("/api/public/registrations"), registration());
        assertEquals(200, r.status());
        String token = r.body().get("registrationToken").asText();
        assertEquals(0, hr(get("/api/hr/candidates"), null).body().size(), "unverified stays hidden from HR");
        for (String channel : List.of("EMAIL", "SMS")) {
            assertEquals(200, call(post("/api/public/registrations/verify").header("X-Registration-Token", token),
                    Map.of("channel", channel, "code", lastMessage(channel, "(\\d{6})"))).status());
        }
        return hr(get("/api/hr/candidates"), null).body().get(0).get("id").asLong();
    }

    private long publishedExam(boolean allowBack) throws Exception {
        long id = hr(post("/api/hr/exams"), Map.of("title", "Aptitude", "durationMinutes", 60, "allowBack", allowBack))
                .body().get("id").asLong();
        assertEquals(200, hr(post("/api/hr/exams/" + id + "/questions"), Map.of("type", "MCQ", "body", "2+2?",
                "marks", 2, "options", List.of(Map.of("body", "4", "correct", true),
                        Map.of("body", "5", "correct", false)))).status());
        assertEquals(200, hr(post("/api/hr/exams/" + id + "/questions"), Map.of("type", "BLANK",
                "body", "Capital of India?", "acceptedAnswers", List.of("New Delhi"))).status());
        assertEquals(200, hr(post("/api/hr/exams/" + id + "/publish"), null).status());
        return id;
    }

    private String invite(long candidate, long examId) throws Exception {
        assertEquals(200, hr(post("/api/hr/invitations"), Map.of("examId", examId, "candidateIds", List.of(candidate),
                "expiresAt", Instant.now().plusSeconds(86400).toString())).status());
        return lastMessage("EMAIL", "/exam#([\\w-]+)");
    }

    private String invited(boolean allowBack) throws Exception {
        long candidate = register();
        assertEquals(200, hr(post("/api/hr/candidates/" + candidate + "/decision"),
                Map.of("status", "ACCEPTED")).status());
        return invite(candidate, publishedExam(allowBack));
    }

    private static String photo() {
        return (String) registration().get("photo");
    }

    private void entryStep(String token, String path, Object body) throws Exception {
        assertEquals(200, exam(post("/api/public/exam/entry/" + path), token, null, body).status(), path);
    }

    /** Consent, both codes and a photo. skip leaves one of EMAIL, SMS or PHOTO undone. */
    private void passEntry(String token, String skip) throws Exception {
        // Tests run faster than the resend cooldown allows.
        db.exec("delete from otp_verifications where purpose like 'ENTRY%'");
        entryStep(token, "consent", null);
        for (String channel : List.of("EMAIL", "SMS")) {
            if (channel.equals(skip)) continue;
            entryStep(token, "code", Map.of("channel", channel));
            entryStep(token, "verify", Map.of("channel", channel, "code", lastMessage(channel, "code is (\\d{6})")));
        }
        if (skip == null || skip.equals("NOTHING")) entryStep(token, "photo", Map.of("photo", photo()));
    }

    private String start(String token) throws Exception {
        passEntry(token, null);
        Reply r = exam(post("/api/public/exam/start"), token, null, null);
        assertEquals(200, r.status());
        return r.body().get("sessionKey").asText();
    }

    private JsonNode question(String token, String key) throws Exception {
        return exam(get("/api/public/exam/question"), token, key, null).body();
    }

    private void answerFirstCorrectly(String token, String key) throws Exception {
        JsonNode q = question(token, key).get("question");
        assertEquals(200, exam(put("/api/public/exam/answer"), token, key, Map.of("questionId", q.get("id").asLong(),
                "optionId", q.get("options").get(0).get("id").asLong())).status());
    }

    private void expire() {
        db.exec("update exam_sessions set deadline=?", Instant.now().minusSeconds(1));
    }

    @Test
    void openingTheLinkDoesNotUseItUp() throws Exception {
        String token = invited(false);
        for (int i = 0; i < 3; i++) {
            assertEquals("NOT_STARTED", exam(get("/api/public/exam"), token, null, null).body().get("state").asText());
        }
        assertEquals(0L, db.one("select count(*) as n from exam_sessions").get("n"));
        start(token);
    }

    @Test
    void secondSessionIsBlocked() throws Exception {
        String token = invited(false);
        start(token);
        assertEquals(409, exam(post("/api/public/exam/start"), token, null, null).status());
        assertEquals(401, exam(get("/api/public/exam/question"), token, "someone-else", null).status());
    }

    @Test
    void correctAnswersNeverReachTheCandidate() throws Exception {
        String token = invited(false);
        String text = question(token, start(token)).toString();
        assertFalse(text.contains("correct"), text);
        assertFalse(text.contains("accepted"), text);
    }

    @Test
    void goingBackFollowsTheExamSetting() throws Exception {
        String token = invited(false);
        String key = start(token);
        long first = question(token, key).get("question").get("id").asLong();
        assertEquals(200, exam(post("/api/public/exam/move"), token, key, Map.of("fromIndex", 0, "step", 1)).status());
        assertEquals(403, exam(post("/api/public/exam/move"), token, key, Map.of("fromIndex", 1, "step", -1)).status());
        assertEquals(409, exam(put("/api/public/exam/answer"), token, key,
                Map.of("questionId", first, "text", "late change")).status());
        assertEquals(409, exam(post("/api/public/exam/move"), token, key, Map.of("fromIndex", 0, "step", 1)).status(),
                "a repeated Next click must not skip");
    }

    @Test
    void goingBackWorksWhenAllowed() throws Exception {
        String token = invited(true);
        String key = start(token);
        exam(post("/api/public/exam/move"), token, key, Map.of("fromIndex", 0, "step", 1));
        assertEquals(0, exam(post("/api/public/exam/move"), token, key, Map.of("fromIndex", 1, "step", -1))
                .body().get("index").asInt());
    }

    @Test
    void lateAnswerIsRejectedAndSavedOnesAreSubmitted() throws Exception {
        String token = invited(false);
        String key = start(token);
        answerFirstCorrectly(token, key);
        JsonNode q = question(token, key).get("question");
        expire();
        assertEquals(409, exam(put("/api/public/exam/answer"), token, key, Map.of("questionId", q.get("id").asLong(),
                "optionId", q.get("options").get(1).get("id").asLong())).status());
        var s = db.one("select status, score, max_score from exam_sessions");
        assertEquals("AUTO_SUBMITTED", s.get("status"));
        assertEquals(2, s.get("score"), "the late wrong answer must not replace the saved one");
        assertEquals(3, s.get("max_score"));
    }

    @Test
    void expiredSessionAutoSubmitsWithoutTheBrowser() throws Exception {
        String token = invited(false);
        answerFirstCorrectly(token, start(token));
        expire();
        exams.submitExpired();
        var s = db.one("select status, score from exam_sessions");
        assertEquals("AUTO_SUBMITTED", s.get("status"));
        assertEquals(2, s.get("score"));
    }

    @Test
    void manualSubmitScoresBothQuestionTypes() throws Exception {
        String token = invited(false);
        String key = start(token);
        answerFirstCorrectly(token, key);
        long second = exam(post("/api/public/exam/move"), token, key, Map.of("fromIndex", 0, "step", 1))
                .body().get("question").get("id").asLong();
        exam(put("/api/public/exam/answer"), token, key, Map.of("questionId", second, "text", "  new   delhi "));
        assertEquals(200, exam(post("/api/public/exam/submit"), token, key, null).status());
        assertEquals(3, db.one("select score from exam_sessions").get("score"));
        assertEquals(409, exam(get("/api/public/exam/question"), token, key, null).status());
    }

    @Test
    void resumeAndReissueKeepTheDeadline() throws Exception {
        String token = invited(false);
        String oldKey = start(token);
        Object deadline = db.one("select deadline from exam_sessions").get("deadline");
        long candidate = (Long) db.one("select id from candidates").get("id");
        long examId = (Long) db.one("select id from exams").get("id");

        String newToken = invite(candidate, examId);
        assertEquals(404, exam(get("/api/public/exam"), token, null, null).status(), "old link is revoked");
        assertEquals(409, exam(post("/api/public/exam/start"), newToken, null, null).status(), "no restart");
        assertEquals(409, exam(post("/api/public/exam/resume"), newToken, null, null).status(), "needs new checks");
        passEntry(newToken, null);
        Reply resumed = exam(post("/api/public/exam/resume"), newToken, null, null);
        assertEquals(200, resumed.status());
        assertEquals(401, exam(get("/api/public/exam/question"), newToken, oldKey, null).status());
        assertNotNull(question(newToken, resumed.body().get("sessionKey").asText()).get("question"));
        assertEquals(deadline, db.one("select deadline from exam_sessions").get("deadline"));
    }

    @Test
    void anUnfinishedRegistrationCanBeStartedAgainButAVerifiedOneCannot() throws Exception {
        assertEquals(200, call(post("/api/public/registrations"), registration()).status());
        register();
        assertEquals(1, hr(get("/api/hr/candidates"), null).body().size());
        assertEquals(1L, db.one("select count(*) as n from candidates").get("n"));
        assertEquals(409, call(post("/api/public/registrations"), registration()).status());
    }

    @Test
    void startNeedsEveryEntryCheck() throws Exception {
        String token = invited(false);
        assertEquals(409, exam(post("/api/public/exam/start"), token, null, null).status(), "nothing done");
        for (String skip : List.of("EMAIL", "SMS", "PHOTO")) {
            db.exec("delete from entry_checks");
            passEntry(token, skip);
            assertEquals(409, exam(post("/api/public/exam/start"), token, null, null).status(), "without " + skip);
        }
        assertEquals(0L, db.one("select count(*) as n from exam_sessions").get("n"));
    }

    @Test
    void staleEntryChecksDoNotCount() throws Exception {
        String token = invited(false);
        passEntry(token, null);
        Instant old = Instant.now().minus(EntryCheckService.VALID_FOR).minusSeconds(5);
        db.exec("update entry_checks set photo_taken_at=?", old);
        assertEquals(409, exam(post("/api/public/exam/start"), token, null, null).status());
    }

    @Test
    void entryPhotoNeedsBothCodesFirst() throws Exception {
        String token = invited(false);
        passEntry(token, "SMS");
        assertEquals(409, exam(post("/api/public/exam/entry/photo"), token, null, Map.of("photo", photo())).status());
    }

    private Reply upload(String token, String key) throws Exception {
        return exam(post("/api/public/exam/snapshot"), token, key, Map.of("photo", photo()));
    }

    @Test
    void snapshotsAreAcceptedOnlyWhenDue() throws Exception {
        String token = invited(false);
        String key = start(token);
        assertEquals(5L, db.one("select count(*) as n from snapshots where planned_at between "
                + "(select started_at from exam_sessions) and (select deadline from exam_sessions)").get("n"));
        db.exec("update snapshots set planned_at=?", Instant.now().plusSeconds(600));
        assertEquals(409, upload(token, key).status(), "nothing due yet");
        db.exec("update snapshots set planned_at=? where id=(select min(id) from snapshots)", Instant.now().minusSeconds(5));
        assertTrue(exam(get("/api/public/exam/snapshot-due"), token, key, null).body().get("due").asBoolean());
        assertEquals(401, upload(token, "wrong-key").status());
        assertEquals(200, upload(token, key).status());
        assertEquals(409, upload(token, key).status(), "one photo for each planned time");
        db.exec("update snapshots set planned_at=? where captured_at is null",
                Instant.now().minus(SnapshotService.WINDOW).minusSeconds(5));
        assertEquals(409, upload(token, key).status(), "too late to fill");
        expire();
        assertEquals(409, upload(token, key).status(), "after the deadline");
    }

    @Test
    void emptySnapshotsAreFlaggedAtAutoSubmit() throws Exception {
        String token = invited(false);
        start(token);
        db.exec("update snapshots set planned_at=?", Instant.now().minusSeconds(300));
        db.exec("update snapshots set planned_at=? where id=(select min(id) from snapshots)", Instant.now().minusSeconds(5));
        db.exec("update exam_sessions set deadline=?", Instant.now().minusSeconds(1));
        exams.submitExpired();
        assertEquals(4L, db.one("select count(*) as n from proctoring_events where type='SNAPSHOT_MISSED'").get("n"),
                "the one planned just before the end is not counted");
    }

    @Test
    void cameraProblemsAreRecordedAndTheExamContinues() throws Exception {
        String token = invited(false);
        String key = start(token);
        for (int i = 0; i < 3; i++) {
            assertEquals(200, exam(post("/api/public/exam/camera-problem"), token, key, null).status());
        }
        assertEquals(1L, db.one("select count(*) as n from proctoring_events").get("n"));
        assertEquals("IN_PROGRESS", db.one("select status from exam_sessions").get("status"));
    }

    @Test
    void hrReviewsASessionAndDeleteRemovesEveryPhoto() throws Exception {
        String token = invited(false);
        String key = start(token);
        db.exec("update snapshots set planned_at=? where id=(select min(id) from snapshots)", Instant.now().minusSeconds(5));
        assertEquals(200, upload(token, key).status());
        long session = (Long) db.one("select id from exam_sessions").get("id");
        long candidate = (Long) db.one("select id from candidates").get("id");
        assertEquals(409, hr(post("/api/hr/results/" + session + "/review"), Map.of("decision", "CLEARED")).status(),
                "not while the exam is running");
        exam(post("/api/public/exam/submit"), token, key, null);
        JsonNode review = hr(get("/api/hr/results/" + session + "/review"), null).body();
        assertEquals(1, review.get("entries").size());
        assertEquals(1, review.get("snapshots").size());
        assertEquals(200, hr(post("/api/hr/results/" + session + "/review"), Map.of("decision", "CLEARED")).status());

        long entryId = review.get("entries").get(0).get("id").asLong();
        long snapshotId = review.get("snapshots").get(0).get("id").asLong();
        for (String path : List.of("/api/hr/entry-photos/" + entryId, "/api/hr/snapshots/" + snapshotId + "/photo",
                "/api/hr/results/" + session + "/review")) {
            assertEquals(401, call(get(path), null).status(), path);
        }
        assertEquals(200, hr(get("/api/hr/entry-photos/" + entryId), null).status());
        assertEquals(200, hr(get("/api/hr/snapshots/" + snapshotId + "/photo"), null).status());

        var files = db.list("select photo_file from candidates union all select photo_file from entry_checks "
                + "union all select photo_file from snapshots where photo_file is not null").stream()
                .map(r -> java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "recruiter-test-photos",
                        (String) r.get("photo_file"))).toList();
        assertEquals(3, files.size());
        files.forEach(f -> assertTrue(java.nio.file.Files.exists(f)));
        assertEquals(200, hr(delete("/api/hr/candidates/" + candidate), null).status());
        files.forEach(f -> assertFalse(java.nio.file.Files.exists(f), f.toString()));
    }

    @Test
    void abandonedEntryPhotosArePurgedButUsedOnesStay() throws Exception {
        String token = invited(false);
        start(token);
        passEntry(token, null); // a second set that is never used
        db.exec("update entry_checks set consent_at=?",
                Instant.now().minus(EntryCheckService.VALID_FOR).minusSeconds(5));
        String abandoned = (String) db.one("select photo_file from entry_checks where used_at is null").get("photo_file");
        store.purge();
        assertEquals(1L, db.one("select count(*) as n from entry_checks").get("n"));
        assertFalse(java.nio.file.Files.exists(
                java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "recruiter-test-photos", abandoned)));
    }

    private static Map<String, Object> bankMcq(String body, String right, String wrong) {
        return Map.of("type", "MCQ", "body", body, "marks", 2, "topic", "Maths",
                "options", List.of(Map.of("body", right, "correct", true), Map.of("body", wrong, "correct", false)));
    }

    private long toBank(Map<String, Object> question) throws Exception {
        Reply r = hr(post("/api/hr/bank"), question);
        assertEquals(200, r.status());
        return r.body().get("id").asLong();
    }

    private long draftExam() throws Exception {
        return hr(post("/api/hr/exams"), Map.of("title", "From bank", "durationMinutes", 60))
                .body().get("id").asLong();
    }

    private Reply addFromBank(long examId, Long... ids) throws Exception {
        return hr(post("/api/hr/exams/" + examId + "/questions/from-bank"), Map.of("bankIds", List.of(ids)));
    }

    @Test
    void bankCopiesAreScoredAndUnaffectedByLaterBankChanges() throws Exception {
        long mcq = toBank(bankMcq("2+2?", "4", "5"));
        long blank = toBank(Map.of("type", "BLANK", "body", "Capital of India?", "acceptedAnswers", List.of("New Delhi")));
        long examId = draftExam();
        assertEquals(2, addFromBank(examId, mcq, blank).body().get("added").asInt());
        assertEquals(200, hr(put("/api/hr/bank/" + mcq), bankMcq("Changed?", "x", "y")).status());
        assertEquals(200, hr(delete("/api/hr/bank/" + blank), null).status());
        JsonNode after = hr(get("/api/hr/exams/" + examId + "/questions"), null).body();
        assertEquals(2, after.size());
        assertEquals("2+2?", after.get(0).get("body").asText());
        assertEquals("4", after.get(0).get("options").get(0).get("body").asText());
        assertEquals("New Delhi", after.get(1).get("accepted").asText());

        assertEquals(200, hr(post("/api/hr/exams/" + examId + "/publish"), null).status());
        long candidate = register();
        hr(post("/api/hr/candidates/" + candidate + "/decision"), Map.of("status", "ACCEPTED"));
        String token = invite(candidate, examId);
        String key = start(token);
        String seen = question(token, key).toString();
        assertFalse(seen.contains("correct") || seen.contains("accepted"), seen);
        answerFirstCorrectly(token, key);
        long second = exam(post("/api/public/exam/move"), token, key, Map.of("fromIndex", 0, "step", 1))
                .body().get("question").get("id").asLong();
        exam(put("/api/public/exam/answer"), token, key, Map.of("questionId", second, "text", "new delhi"));
        exam(post("/api/public/exam/submit"), token, key, null);
        var result = db.one("select score, max_score from exam_sessions");
        assertEquals(3, result.get("score"));
        assertEquals(3, result.get("max_score"));
    }

    @Test
    void aBankQuestionIsAddedOnceAndNeverToAPublishedExam() throws Exception {
        long id = toBank(bankMcq("2+2?", "4", "5"));
        long examId = draftExam();
        assertEquals(1, addFromBank(examId, id, id).body().get("added").asInt());
        assertEquals(1, addFromBank(examId, id).body().get("skipped").asInt());
        assertEquals(404, addFromBank(examId, 999999L).status());
        assertEquals(409, addFromBank(publishedExam(false), id).status());
    }

    @Test
    void anExamQuestionCanBeSavedToTheBankOnce() throws Exception {
        long examId = publishedExam(false);
        long questionId = (Long) db.one("select min(id) as id from questions").get("id");
        String path = "/api/hr/exams/" + examId + "/questions/" + questionId + "/to-bank";
        assertEquals(200, hr(post(path), null).status());
        assertEquals(409, hr(post(path), null).status());
        assertEquals(2, hr(get("/api/hr/bank"), null).body().get(0).get("options").size());
    }

    @Test
    void theBankValidatesFiltersAndNeedsLogin() throws Exception {
        assertEquals(400, hr(post("/api/hr/bank"), Map.of("type", "MCQ", "body", "One option?",
                "options", List.of(Map.of("body", "a", "correct", true)))).status());
        assertEquals(400, hr(post("/api/hr/bank"), Map.of("type", "BLANK", "body", "No answer?")).status());
        toBank(bankMcq("What is 50% of 10?", "5", "6"));
        toBank(Map.of("type", "BLANK", "body", "Capital of India?", "topic", "General",
                "acceptedAnswers", List.of("New Delhi")));
        assertEquals(1, hr(get("/api/hr/bank?type=BLANK"), null).body().size());
        assertEquals(1, hr(get("/api/hr/bank?topic=maths"), null).body().size());
        assertEquals(1, hr(get("/api/hr/bank").param("search", "%"), null).body().size(), "% is plain text");
        assertEquals(401, call(get("/api/hr/bank"), null).status());
        assertEquals(401, call(post("/api/hr/bank").with(csrf()), bankMcq("q", "a", "b")).status());
    }

    @Test
    void wrongCodesRunOutOfAttempts() throws Exception {
        String token = call(post("/api/public/registrations"), registration()).body().get("registrationToken").asText();
        String real = lastMessage("EMAIL", "(\\d{6})");
        String wrong = real.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < OtpService.MAX_ATTEMPTS; i++) {
            assertEquals(400, call(post("/api/public/registrations/verify").header("X-Registration-Token", token),
                    Map.of("channel", "EMAIL", "code", wrong)).status());
        }
        assertEquals(400, call(post("/api/public/registrations/verify").header("X-Registration-Token", token),
                Map.of("channel", "EMAIL", "code", real)).status());
    }

    @Test
    void hrEndpointsNeedLoginAndConsentIsRequired() throws Exception {
        assertEquals(401, call(get("/api/hr/candidates"), null).status());
        assertEquals(401, call(get("/api/hr/candidates/1/photo"), null).status());
        var noConsent = new java.util.HashMap<>(registration());
        noConsent.put("consent", false);
        assertEquals(400, call(post("/api/public/registrations"), noConsent).status());
    }

    @Test
    void realHrLoginWorks() throws Exception {
        assertEquals(200, call(post("/api/hr/login").with(csrf()),
                Map.of("email", "hr@test.local", "password", "test-only-password")).status());
        assertEquals(401, call(post("/api/hr/login").with(csrf()),
                Map.of("email", "hr@test.local", "password", "nope")).status());
    }
}
