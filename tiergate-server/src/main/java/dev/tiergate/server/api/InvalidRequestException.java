package dev.tiergate.server.api;

import java.util.List;

/** A request failed validation. Carries field problems that never include field values. */
final class InvalidRequestException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient List<TaskRequest.FieldProblem> problems;

    InvalidRequestException(List<TaskRequest.FieldProblem> problems) {
        super("invalid request: " + problems.size() + " problem(s)");
        this.problems = List.copyOf(problems);
    }

    List<TaskRequest.FieldProblem> problems() {
        return problems;
    }
}
