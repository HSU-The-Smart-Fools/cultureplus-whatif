package com.whatif.scenario.stub;
import com.whatif.scenario.model.ScenarioInput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;

class InputPolicyCompatibilityTest {
    private ScenarioInput input(String description, String start, String end) {
        return new ScenarioInput("입력 계약 시험", "EXHIBITION", description, "FAC_DEMO_001",
                "2026-11-16", "2026-11-29", new ScenarioInput.Schedule(List.of("SAT","SUN"),start,end,List.of()),
                null,null,null,List.of(),null,null);
    }
    @ParameterizedTest @NullAndEmptySource void dailyMissingDescriptionAndTimes(String description) {
        var result = new BasicScenarioValidator(true).validate(input(description,null,null));
        assertTrue(result.isBusinessValid()); assertEquals("",result.normalized().description());
        assertNull(result.normalized().operatingSchedule().startTime());
    }
    @Test void dailyDescriptionBoundary() {
        var validator = new BasicScenarioValidator(true);
        assertTrue(validator.validate(input("가".repeat(1000),null,null)).isBusinessValid());
        var invalid=validator.validate(input("가".repeat(1001),null,null));
        assertTrue(invalid.hasFormatErrors());
        assertEquals(1000,validator.inputPolicy().descriptionMaxLength());
    }
    @Test void standardStillRequiresDescriptionAndBothTimes() {
        var validator = new BasicScenarioValidator();
        assertTrue(validator.validate(input("내용","14:00","20:00")).isBusinessValid());
        assertTrue(validator.validate(input("내용",null,null)).hasFormatErrors());
        assertTrue(validator.validate(input(null,"14:00","20:00")).hasFormatErrors());
        assertTrue(validator.validate(input("","14:00","20:00")).hasFormatErrors());
        assertTrue(validator.validate(input("가".repeat(5000),"14:00","20:00")).isBusinessValid());
        assertTrue(validator.validate(input("가".repeat(5001),"14:00","20:00")).hasFormatErrors());
        assertEquals(5000,validator.inputPolicy().descriptionMaxLength());
    }
    @Test void approvedPythonSyncKeepsRequiredFieldsAndUses1000Limit() {
        var v=new BasicScenarioValidator(com.whatif.scenario.api.ScenarioInputPolicy.standardPythonSync());
        assertTrue(v.validate(input("가".repeat(1000),"14:00","20:00")).isBusinessValid());
        assertTrue(v.validate(input("가".repeat(1001),"14:00","20:00")).hasFormatErrors());
        assertTrue(v.validate(input("내용",null,null)).hasFormatErrors());
        assertTrue(v.validate(input(null,"14:00","20:00")).hasFormatErrors());
    }
}
