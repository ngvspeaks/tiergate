package dev.tiergate.server.api;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.exc.MismatchedInputException;

/**
 * Turns errors into RFC 9457 problem responses. No response or log line ever contains a
 * request value: problems name the field and the rule, never what was sent.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(InvalidRequestException.class)
    ResponseEntity<ProblemDetail> invalid(InvalidRequestException e) {
        return badRequest("The request has invalid fields.", e.problems());
    }

    /** Malformed JSON or a wrong-typed field. Jackson's own message can quote the input, so it is dropped. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException e,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        MismatchedInputException mismatch = causeOfType(e, MismatchedInputException.class);
        if (mismatch != null && !mismatch.getPath().isEmpty()) {
            String field = mismatch.getPath().stream()
                    .map(r -> r.getPropertyName() != null ? r.getPropertyName() : "[" + r.getIndex() + "]")
                    .collect(Collectors.joining("."));
            return ResponseEntity.badRequest().body(problem("The request has invalid fields.",
                    List.of(new TaskRequest.FieldProblem(field, expected(mismatch)))));
        }
        return ResponseEntity.badRequest().body(problem("The request body is not valid JSON.", List.of()));
    }

    /** A wrong-typed query parameter, such as {@code limit=abc}. Spring's default detail echoes the value. */
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException e, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        String field = Objects.requireNonNullElse(e.getPropertyName(), "parameter");
        String type = e.getRequiredType() != null ? e.getRequiredType().getSimpleName() : "another type";
        return ResponseEntity.badRequest().body(problem("The request has invalid parameters.",
                List.of(new TaskRequest.FieldProblem(field, "must be " + type))));
    }

    /** Anything unexpected: a generic 500. Only the exception class is logged, never its message. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception e) {
        log.error("unhandled {}", e.getClass().getName());
        return ResponseEntity.internalServerError()
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error."));
    }

    private static String expected(MismatchedInputException e) {
        Class<?> target = e.getTargetType();
        if (target != null && target.isEnum()) {
            return "must be one of " + Arrays.stream(target.getEnumConstants()).map(Object::toString)
                    .collect(Collectors.joining(", "));
        }
        if (e instanceof InvalidFormatException || target != null) {
            return "must be " + (target == null ? "another type" : target.getSimpleName());
        }
        return "has the wrong type";
    }

    private static <T extends Throwable> T causeOfType(Throwable e, Class<T> type) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return type.cast(t);
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }

    private static ResponseEntity<ProblemDetail> badRequest(String detail, List<TaskRequest.FieldProblem> errors) {
        return ResponseEntity.badRequest().body(problem(detail, errors));
    }

    private static ProblemDetail problem(String detail, List<TaskRequest.FieldProblem> errors) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        if (!errors.isEmpty()) {
            problem.setProperty("errors", errors.stream()
                    .map(p -> Map.of("field", p.field(), "message", p.message())).toList());
        }
        return problem;
    }
}
