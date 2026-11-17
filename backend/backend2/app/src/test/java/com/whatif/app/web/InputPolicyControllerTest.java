package com.whatif.app.web;
import com.whatif.scenario.stub.BasicScenarioValidator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class InputPolicyControllerTest {
    @ParameterizedTest @ValueSource(booleans={false,true})
    void exposesActualValidatorCapability(boolean daily) throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(new InputPolicyController(new BasicScenarioValidator(daily))).build();
        mvc.perform(get("/api/v1/planner/input-policy")).andExpect(status().isOk())
                .andExpect(jsonPath("$.contract_version").value("input-policy.1"))
                .andExpect(jsonPath("$.mode").value(daily?"DAILY_PYTHON_DEMO":"STANDARD"))
                .andExpect(jsonPath("$.description_required").value(!daily))
                .andExpect(jsonPath("$.description_max_length").value(daily?1000:5000))
                .andExpect(jsonPath("$.operating_time_required").value(!daily));
    }
}
