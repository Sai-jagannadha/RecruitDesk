package com.recruiter;

import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/public/exam")
class CandidateExamController {
    private static final String INVITE = "X-Invite-Token";
    private static final String SESSION = "X-Session-Key";

    record Channel(String channel) {}
    record Code(String channel, String code) {}
    record Photo(String photo) {}
    record Answer(long questionId, Long optionId, String text) {}
    record Move(int fromIndex, int step) {}

    private final ExamService exams;

    CandidateExamController(ExamService exams) { this.exams = exams; }

    @GetMapping
    Map<String, Object> info(@RequestHeader(INVITE) String token) { return exams.info(token); }

    @PostMapping("/start")
    Map<String, Object> start(@RequestHeader(INVITE) String token) { return exams.start(token); }

    @PostMapping("/resume")
    Map<String, Object> resume(@RequestHeader(INVITE) String token) { return exams.resume(token); }

    @PostMapping("/entry/consent")
    void consent(@RequestHeader(INVITE) String token) { exams.entryConsent(token); }

    @PostMapping("/entry/code")
    void sendCode(@RequestHeader(INVITE) String token, @RequestBody Channel body) {
        exams.entrySendCode(token, body.channel());
    }

    @PostMapping("/entry/verify")
    void verify(@RequestHeader(INVITE) String token, @RequestBody Code body) {
        exams.entryVerify(token, body.channel(), body.code());
    }

    @PostMapping("/entry/photo")
    void entryPhoto(@RequestHeader(INVITE) String token, @RequestBody Photo body) {
        exams.entryPhoto(token, body.photo());
    }

    @GetMapping("/snapshot-due")
    Map<String, Object> snapshotDue(@RequestHeader(INVITE) String token, @RequestHeader(SESSION) String key) {
        return exams.snapshotDue(token, key);
    }

    @PostMapping("/snapshot")
    Map<String, Object> snapshot(@RequestHeader(INVITE) String token, @RequestHeader(SESSION) String key,
                                 @RequestBody Photo body) {
        return exams.snapshot(token, key, body.photo());
    }

    @PostMapping("/camera-problem")
    Map<String, Object> cameraProblem(@RequestHeader(INVITE) String token, @RequestHeader(SESSION) String key) {
        return exams.cameraProblem(token, key);
    }

    @GetMapping("/question")
    Map<String, Object> question(@RequestHeader(INVITE) String token, @RequestHeader(SESSION) String key) {
        return exams.current(token, key);
    }

    @PutMapping("/answer")
    Map<String, Object> answer(@RequestHeader(INVITE) String token, @RequestHeader(SESSION) String key,
                               @RequestBody Answer a) {
        return exams.saveAnswer(token, key, a.questionId(), a.optionId(), a.text());
    }

    @PostMapping("/move")
    Map<String, Object> move(@RequestHeader(INVITE) String token, @RequestHeader(SESSION) String key,
                             @RequestBody Move m) {
        return exams.move(token, key, m.fromIndex(), m.step());
    }

    @PostMapping("/submit")
    Map<String, Object> submit(@RequestHeader(INVITE) String token, @RequestHeader(SESSION) String key) {
        return exams.submit(token, key);
    }

    @PostMapping("/tab-hidden")
    Map<String, Object> tabHidden(@RequestHeader(INVITE) String token, @RequestHeader(SESSION) String key) {
        return exams.tabHidden(token, key);
    }
}
