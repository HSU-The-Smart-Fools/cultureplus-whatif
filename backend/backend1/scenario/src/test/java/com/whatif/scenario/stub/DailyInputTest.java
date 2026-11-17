package com.whatif.scenario.stub;
import com.whatif.scenario.model.ScenarioInput;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;
class DailyInputTest {
 static ScenarioInput input(String description,String start,String end){return new ScenarioInput("전시","EXHIBITION",description,"FAC_SEMA_BUKSEOUL","2026-12-07","2026-12-20",new ScenarioInput.Schedule(List.of("SAT","SUN"),start,end,List.of()),null,null,null,List.of(),null,null);}
 @TestFactory Stream<DynamicTest> dailyOptionalDescription(){return Stream.of("missing","blank","whitespace").map(k->DynamicTest.dynamicTest(k,()->{var x=new BasicScenarioValidator(true).validate(input(k.equals("missing")?null:k.equals("blank")?"":"  ",null,null));assertTrue(x.isBusinessValid());assertEquals("",x.normalized().description());assertNull(x.normalized().operatingSchedule().startTime());assertTrue(((Map<?,?>)x.normalized().toJsonTree().get("operating_schedule")).containsKey("start_time"));}));}
 @Test void legacyStillRequiresDescriptionAndTimes(){assertTrue(new BasicScenarioValidator().validate(input(null,null,null)).hasFormatErrors());}
 @TestFactory Stream<DynamicTest> refusesPartialOrInvalidTime(){return Stream.of("half","format","order").map(k->DynamicTest.dynamicTest(k,()->{var x=new BasicScenarioValidator(true).validate(input("",k.equals("format")?"bad":"20:00",k.equals("half")?null:"14:00"));assertFalse(x.isBusinessValid());}));}
 @Test void validLegacyTimeIsPreserved(){var x=new BasicScenarioValidator(true).validate(input("  내용 ","14:00","20:00"));assertTrue(x.isBusinessValid());assertEquals("내용",x.normalized().description());assertEquals("14:00",((Map<?,?>)x.normalized().toJsonTree().get("operating_schedule")).get("start_time"));}
}
