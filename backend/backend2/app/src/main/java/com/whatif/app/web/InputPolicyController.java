package com.whatif.app.web;

import com.whatif.scenario.api.ScenarioValidator;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;

/** Does not modify P01-P08. Reflects the validator selected by this running application. */
@RestController
public final class InputPolicyController {
    private final ScenarioValidator validator;
    private final com.whatif.aiclient.api.InternalAiClient ai;
    public InputPolicyController(ScenarioValidator validator){this(validator,null);}
    @org.springframework.beans.factory.annotation.Autowired
    public InputPolicyController(ScenarioValidator validator,com.whatif.aiclient.api.InternalAiClient ai) { this.validator = validator;this.ai=ai; }

    @GetMapping("/api/v1/planner/input-policy")
    public Map<String,Object> policy() {
        var policy = validator.inputPolicy();
        return Map.of("contract_version", "input-policy.1", "mode", policy.mode(),
                "description_required", policy.descriptionRequired(),
                "description_max_length", policy.descriptionMaxLength(),
                "operating_time_required", policy.operatingTimeRequired(),
                "ai_options_supported", !policy.mode().equals("STANDARD")&&ai instanceof com.whatif.aiclient.api.SynchronousAiClient sync&&sync.outputContract().endsWith(".2"),
                "interview_llm_configured", ai instanceof com.whatif.aiclient.api.SynchronousAiClient sync&&sync.interviewConfigured());
    }
}
