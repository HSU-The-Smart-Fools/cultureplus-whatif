package com.whatif.app.web;
import com.whatif.scenario.stub.BasicScenarioValidator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class InputPolicyControllerTest {
    @org.junit.jupiter.api.Test void demoHorizonDoesNotChangeMaximumProgramDuration(){
        var env=new org.springframework.mock.env.MockEnvironment().withProperty("whatif.planning.first-date","2026-11-19").withProperty("whatif.planning.last-date","2027-11-18");
        var policy=new InputPolicyController(new BasicScenarioValidator(true),null,env).policy();
        var window=(java.util.Map<?,?>)policy.get("forecast_window");org.junit.jupiter.api.Assertions.assertEquals("2027-11-18",window.get("last_date"));org.junit.jupiter.api.Assertions.assertEquals(182,window.get("max_program_days"));org.junit.jupiter.api.Assertions.assertEquals(false,window.get("accuracy_verified"));
    }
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
