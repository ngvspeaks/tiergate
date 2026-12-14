package dev.tiergate.server.api;

import dev.tiergate.ledger.Ledger;
import dev.tiergate.ledger.LedgerEntry;
import dev.tiergate.router.Router;
import dev.tiergate.router.RoutingResult;
import dev.tiergate.validate.ValidatorRegistry;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes tasks. Thin by design: policy, escalation, validation and costing are all in the core.
 */
@RestController
@RequestMapping("/v1")
class TaskController {

    private final Router router;
    private final Ledger ledger;
    private final ValidatorRegistry validators;

    TaskController(Router router, Ledger ledger, ValidatorRegistry validators) {
        this.router = router;
        this.ledger = ledger;
        this.validators = validators;
    }

    /** 200 with the answer if a tier's answer passed validation; 422 with every attempt if none did. */
    @PostMapping("/tasks")
    ResponseEntity<TaskResponse> route(@RequestBody TaskRequest request) {
        List<TaskRequest.FieldProblem> problems = request.problems(validators);
        if (!problems.isEmpty()) {
            throw new InvalidRequestException(problems);
        }
        RoutingResult result = router.route(request.toTask());
        List<LedgerEntry> entries = ledger.record(result);
        HttpStatus status = result instanceof RoutingResult.Routed ? HttpStatus.OK : HttpStatus.UNPROCESSABLE_CONTENT;
        return ResponseEntity.status(status).body(TaskResponse.of(result, entries));
    }

    @GetMapping("/validators")
    Map<String, List<String>> validators() {
        return Map.of("validators", List.copyOf(validators.ids()));
    }
}
