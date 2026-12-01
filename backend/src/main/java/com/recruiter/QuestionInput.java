package com.recruiter;

import java.util.List;

/** A question as HR types it. Exams and the question bank share these rules. */
record QuestionInput(String type, String body, Integer marks, List<Option> options, List<String> acceptedAnswers,
                     String topic) {
    record Option(String body, boolean correct) {}

    /** The same question, trimmed and checked. accepted is null for multiple choice; options is empty for blanks. */
    record Valid(String type, String body, int marks, List<Option> options, String[] accepted, String topic) {}

    Valid validate() {
        if (body == null || body.isBlank()) throw ApiException.bad("Enter the question.");
        int points = marks == null ? 1 : marks;
        if (points < 1) throw ApiException.bad("Marks must be at least 1.");
        String label = topic == null || topic.isBlank() ? null : topic.trim();
        if (label != null && label.length() > 60) throw ApiException.bad("The topic is too long.");
        if ("MCQ".equals(type)) {
            if (options == null || options.size() < 2
                    || options.stream().anyMatch(o -> o == null || o.body() == null || o.body().isBlank())
                    || options.stream().filter(Option::correct).count() != 1) {
                throw ApiException.bad("Give at least two filled options and mark exactly one correct.");
            }
            return new Valid(type, body.trim(), points,
                    options.stream().map(o -> new Option(o.body().trim(), o.correct())).toList(), null, label);
        }
        if ("BLANK".equals(type)) {
            String[] accepted = acceptedAnswers == null ? new String[0] : acceptedAnswers.stream()
                    .filter(a -> a != null && !a.isBlank()).map(String::trim).toArray(String[]::new);
            if (accepted.length == 0) throw ApiException.bad("Give at least one accepted answer.");
            return new Valid(type, body.trim(), points, List.of(), accepted, label);
        }
        throw ApiException.bad("Unknown question type.");
    }
}
