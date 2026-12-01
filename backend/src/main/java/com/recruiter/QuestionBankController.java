package com.recruiter;

import java.security.Principal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/hr")
class QuestionBankController {
    record FromBank(List<Long> bankIds) {}

    private final Db db;

    QuestionBankController(Db db) { this.db = db; }

    @GetMapping("/bank")
    List<Map<String, Object>> list(@RequestParam(required = false) String type,
                                   @RequestParam(required = false) String topic,
                                   @RequestParam(required = false) String search) {
        StringBuilder sql = new StringBuilder("select id, type, body, topic, marks, "
                + "array_to_string(accepted_answers, ' | ') as accepted from bank_questions where true");
        List<Object> params = new ArrayList<>();
        if (type != null && !type.isBlank()) { sql.append(" and type=?"); params.add(type); }
        if (topic != null && !topic.isBlank()) { sql.append(" and lower(topic)=lower(?)"); params.add(topic); }
        // strpos treats % and _ as ordinary characters.
        if (search != null && !search.isBlank()) { sql.append(" and strpos(lower(body), lower(?)) > 0"); params.add(search.trim()); }
        return db.list(sql.append(" order by id desc").toString(), params.toArray()).stream().map(q -> {
            Map<String, Object> out = new HashMap<>(q);
            out.put("options", db.list("select body, is_correct from bank_options where question_id=? order by position",
                    q.get("id")));
            return out;
        }).toList();
    }

    @GetMapping("/bank/topics")
    List<Object> topics() {
        return db.list("select distinct topic from bank_questions where topic is not null order by topic")
                .stream().map(r -> r.get("topic")).toList();
    }

    @PostMapping("/bank")
    @Transactional
    Map<String, Object> create(@RequestBody QuestionInput input, Principal who) {
        var q = input.validate();
        long id = db.insert("insert into bank_questions (type, body, topic, marks, accepted_answers) values (?,?,?,?,?)",
                q.type(), q.body(), q.topic(), q.marks(), q.accepted());
        saveOptions(id, q);
        db.audit(who.getName(), "BANK_QUESTION_CREATED", "bank:" + id);
        return Map.of("id", id);
    }

    @PutMapping("/bank/{id}")
    @Transactional
    void update(@PathVariable long id, @RequestBody QuestionInput input, Principal who) {
        var q = input.validate();
        if (db.exec("update bank_questions set type=?, body=?, topic=?, marks=?, accepted_answers=? where id=?",
                q.type(), q.body(), q.topic(), q.marks(), q.accepted(), id) == 0) {
            throw ApiException.notFound("Question not found.");
        }
        db.exec("delete from bank_options where question_id=?", id);
        saveOptions(id, q);
        db.audit(who.getName(), "BANK_QUESTION_UPDATED", "bank:" + id);
    }

    @DeleteMapping("/bank/{id}")
    @Transactional
    void delete(@PathVariable long id, Principal who) {
        if (db.exec("delete from bank_questions where id=?", id) == 0) throw ApiException.notFound("Question not found.");
        db.audit(who.getName(), "BANK_QUESTION_DELETED", "bank:" + id);
    }

    /** Copies the chosen questions into a draft exam, in the order given. Ones already there are skipped. */
    @PostMapping("/exams/{examId}/questions/from-bank")
    @Transactional
    Map<String, Object> addToExam(@PathVariable long examId, @RequestBody FromBank body, Principal who) {
        requireDraft(examId);
        if (body.bankIds() == null || body.bankIds().isEmpty()) throw ApiException.bad("Select questions from the bank.");
        int added = 0;
        for (Long bankId : body.bankIds()) {
            if (db.one("select id from bank_questions where id=?", bankId) == null) {
                throw ApiException.notFound("A selected question is no longer in the bank.");
            }
            if (db.one("select id from questions where exam_id=? and source_bank_id=?", examId, bankId) != null) continue;
            long questionId = db.insert("insert into questions (exam_id, type, body, marks, accepted_answers, "
                    + "source_bank_id, position) select ?, type, body, marks, accepted_answers, id, "
                    + "(select coalesce(max(position),0)+1 from questions where exam_id=?) "
                    + "from bank_questions where id=?", examId, examId, bankId);
            db.exec("insert into options (question_id, body, position, is_correct) "
                    + "select ?, body, position, is_correct from bank_options where question_id=?", questionId, bankId);
            added++;
        }
        db.audit(who.getName(), "BANK_QUESTIONS_ADDED", "exam:" + examId);
        return Map.of("added", added, "skipped", body.bankIds().size() - added);
    }

    /** Copies a question typed directly into an exam back into the bank, and links the two. */
    @PostMapping("/exams/{examId}/questions/{questionId}/to-bank")
    @Transactional
    Map<String, Object> saveToBank(@PathVariable long examId, @PathVariable long questionId, Principal who) {
        var q = db.one("select source_bank_id from questions where id=? and exam_id=? for update", questionId, examId);
        if (q == null) throw ApiException.notFound("Question not found.");
        if (q.get("source_bank_id") != null) throw ApiException.conflict("This question is already in the bank.");
        long bankId = db.insert("insert into bank_questions (type, body, marks, accepted_answers) "
                + "select type, body, marks, accepted_answers from questions where id=?", questionId);
        db.exec("insert into bank_options (question_id, body, position, is_correct) "
                + "select ?, body, position, is_correct from options where question_id=?", bankId, questionId);
        db.exec("update questions set source_bank_id=? where id=?", bankId, questionId);
        db.audit(who.getName(), "BANK_QUESTION_CREATED", "bank:" + bankId);
        return Map.of("id", bankId);
    }

    private void saveOptions(long bankId, QuestionInput.Valid q) {
        int position = 0;
        for (var o : q.options()) {
            db.exec("insert into bank_options (question_id, body, position, is_correct) values (?,?,?,?)",
                    bankId, o.body(), position++, o.correct());
        }
    }

    private void requireDraft(long examId) {
        // The row lock stops two adds to the same exam from taking the same position.
        var exam = db.one("select status from exams where id=? for update", examId);
        if (exam == null) throw ApiException.notFound("Exam not found.");
        if (!"DRAFT".equals(exam.get("status"))) throw ApiException.conflict("A published exam cannot be changed.");
    }
}
