package com.whatif.scenario.stub;
import com.whatif.scenario.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class AiOptionsInputTest {
 static ScenarioInput input(AiOptions options){return new ScenarioInput("전시","EXHIBITION","설명","FAC_SEMA_BUKSEOUL","2026-12-07","2026-12-20",new ScenarioInput.Schedule(List.of("SAT","SUN"),"14:00","20:00",List.of()),null,null,null,List.of(),null,null,options);}
 @ParameterizedTest @ValueSource(ints={4,8,24}) void acceptsBounds(int n){var r=new BasicScenarioValidator(true).validate(input(new AiOptions(true,n,30000L)));assertTrue(r.isBusinessValid());assertEquals(n,r.normalized().aiOptions().nPersonas());assertTrue(r.normalized().toJsonTree().containsKey("ai_options"));}
 @ParameterizedTest @ValueSource(ints={0,3,25,100}) void rejectsInvalidCounts(int n){assertTrue(new BasicScenarioValidator(true).validate(input(new AiOptions(true,n,null))).hasFormatErrors());}
 @Test void defaultEightAndOffAreExplicit(){var v=new BasicScenarioValidator(true);assertEquals(8,v.validate(input(new AiOptions(true,null,null))).normalized().aiOptions().nPersonas());assertNull(v.validate(input(new AiOptions(false,null,null))).normalized().aiOptions().nPersonas());assertTrue(v.validate(input(new AiOptions(false,8,null))).hasFormatErrors());}
 @Test void defaultFixtureAndBaiRemainStrict(){assertTrue(new BasicScenarioValidator().validate(input(new AiOptions(true,8,null))).hasFormatErrors());assertTrue(new BasicScenarioValidator().validate(input(null)).isBusinessValid());}
 @Test void goalBounds(){var v=new BasicScenarioValidator(true);for(long n:List.of(0L,-1L,1000000001L))assertTrue(v.validate(input(new AiOptions(false,null,n))).hasFormatErrors());assertTrue(v.validate(input(new AiOptions(false,null,1L))).isBusinessValid());}
}
