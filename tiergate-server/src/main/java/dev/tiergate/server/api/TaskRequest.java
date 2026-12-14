package dev.tiergate.server.api;

import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Task;
import dev.tiergate.model.TaskType;
import dev.tiergate.validate.ValidatorRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Body of {@code POST /v1/tasks}.
 *
 * @param id          optional caller id, {@code [A-Za-z0-9._:-]{1,64}}; generated if absent
 * @param type        optional, defaults to {@code FREE_TEXT}; used for reporting only
 * @param prompt      required; never echoed or logged
 * @param sensitivity required: {@code PUBLIC} or {@code SENSITIVE}
 * @param validatorId required; one of {@code GET /v1/validators}
 */
public record TaskRequest(String id, TaskType type, String prompt, Sensitivity sensitivity, String validatorId) {

    /** Large enough for long documents; small enough to bound memory per request. */
    static final int MAX_PROMPT_CHARS = 200_000;

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9._:-]{1,64}");

    /** A problem with one field. Never contains the field's value. */
    public record FieldProblem(String field, String message) {
    }

    /** Every problem with this request, in field order; empty if it is valid. */
    List<FieldProblem> problems(ValidatorRegistry validators) {
        List<FieldProblem> problems = new ArrayList<>();
        if (id != null && !ID.matcher(id).matches()) {
            problems.add(new FieldProblem("id", "must match [A-Za-z0-9._:-]{1,64}"));
        }
        if (prompt == null || prompt.isBlank()) {
            problems.add(new FieldProblem("prompt", "is required"));
        } else if (prompt.length() > MAX_PROMPT_CHARS) {
            problems.add(new FieldProblem("prompt", "is longer than " + MAX_PROMPT_CHARS + " characters"));
        }
        if (sensitivity == null) {
            problems.add(new FieldProblem("sensitivity", "is required: PUBLIC or SENSITIVE"));
        }
        if (validatorId == null || validatorId.isBlank()) {
            problems.add(new FieldProblem("validatorId", "is required; see GET /v1/validators"));
        } else if (!validators.contains(validatorId)) {
            problems.add(new FieldProblem("validatorId", "is not a configured validator; see GET /v1/validators"));
        }
        return problems;
    }

    /** Call only after {@link #problems} is empty. */
    Task toTask() {
        return new Task(id != null ? id : UUID.randomUUID().toString(),
                type != null ? type : TaskType.FREE_TEXT, prompt, sensitivity, validatorId);
    }

    /** Omits the prompt: Spring MVC logs request objects with toString() at DEBUG level. */
    @Override
    public String toString() {
        return "TaskRequest[id=%s, type=%s, sensitivity=%s, validatorId=%s, promptChars=%d]"
                .formatted(id, type, sensitivity, validatorId, prompt == null ? 0 : prompt.length());
    }
}
