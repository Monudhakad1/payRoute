package com.payroute.agent;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Incident agent API. Investigating only reads; approving a proposal is the one write, and it
 * runs existing deterministic code. Approve and reject require an operator name.
 */
@RestController
@RequestMapping("/v1/agent")
public class AgentController {

    public record InvestigateRequest(@NotBlank @Size(max = 2000) String question) {
    }

    public record ApproveRequest(@NotBlank @Size(max = 60) String operator) {
    }

    public record RejectRequest(@NotBlank @Size(max = 60) String operator, @NotBlank @Size(max = 500) String reason) {
    }

    private final AgentService agent;
    private final AgentProposals proposals;
    private final AuditLog audit;

    public AgentController(AgentService agent, AgentProposals proposals, AuditLog audit) {
        this.agent = agent;
        this.proposals = proposals;
        this.audit = audit;
    }

    @PostMapping("/investigations")
    AgentService.Result investigate(@Valid @RequestBody InvestigateRequest request) {
        return agent.investigate(request.question());
    }

    @GetMapping("/investigations/{traceId}/audit")
    List<AuditLog.Entry> audit(@PathVariable String traceId) {
        return audit.forTrace(traceId);
    }

    @GetMapping("/proposals")
    List<AgentProposals.Proposal> proposals(@RequestParam(defaultValue = "25") int limit) {
        return proposals.recent(limit);
    }

    @PostMapping("/proposals/{id}/approve")
    AgentProposals.Proposal approve(@PathVariable long id, @Valid @RequestBody ApproveRequest request) {
        return proposals.approve(id, request.operator());
    }

    @PostMapping("/proposals/{id}/reject")
    AgentProposals.Proposal reject(@PathVariable long id, @Valid @RequestBody RejectRequest request) {
        return proposals.reject(id, request.operator(), request.reason());
    }

    @ExceptionHandler(AgentProposals.NotPendingException.class)
    ResponseEntity<Map<String, String>> notPending(AgentProposals.NotPendingException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "not_pending", "message", e.getMessage()));
    }

    @ExceptionHandler(AgentProposals.NotFoundException.class)
    ResponseEntity<Map<String, String>> notFound(AgentProposals.NotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "not_found", "message", e.getMessage()));
    }

    @ExceptionHandler(AgentService.NotConfiguredException.class)
    ResponseEntity<Map<String, String>> notConfigured(AgentService.NotConfiguredException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", "agent_not_configured", "message", e.getMessage()));
    }
}
