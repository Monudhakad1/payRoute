package com.payroute.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payroute.common.PublicIds;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.List;

/** Starts investigations. Each one gets a fresh trace id that ties together its audit and proposals. */
@Service
public class AgentService {

    public static class NotConfiguredException extends RuntimeException {
        public NotConfiguredException() {
            super("the incident agent has no model configured (set ANTHROPIC_API_KEY or sign in with `ant auth login`)");
        }
    }

    public record Result(String traceId, String model, IncidentInvestigator.Investigation investigation,
                         List<AgentProposals.Proposal> proposals, List<AuditLog.Entry> audit) {
    }

    private final ObjectProvider<AgentModel> model;
    private final IncidentData data;
    private final AgentProposals proposals;
    private final AuditLog audit;
    private final ObjectMapper json;

    public AgentService(ObjectProvider<AgentModel> model, IncidentData data, AgentProposals proposals, AuditLog audit,
                        ObjectMapper json) {
        this.model = model;
        this.data = data;
        this.proposals = proposals;
        this.audit = audit;
        this.json = json;
    }

    public Result investigate(String question) {
        return investigate(question, model.getIfAvailable());
    }

    /** With an explicit model: used by tests with a scripted model. */
    public Result investigate(String question, AgentModel withModel) {
        if (withModel == null) {
            throw new NotConfiguredException();
        }
        String traceId = PublicIds.newId("trc");
        var tools = new IncidentTools(data, proposals, json);
        var investigation = new IncidentInvestigator(withModel, tools, audit, json).investigate(traceId, question);
        return new Result(traceId, withModel.name(), investigation, proposals.forTrace(traceId),
                audit.forTrace(traceId));
    }
}
