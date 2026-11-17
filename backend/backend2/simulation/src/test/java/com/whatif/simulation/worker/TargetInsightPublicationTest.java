package com.whatif.simulation.worker;
import com.whatif.simulation.result.LgInsightPublication;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
class TargetInsightPublicationTest {
 @Test void optionalInputAbsentStillProtectsTargetBasedL1WithoutChangingStored(){
  var r=JsonMapper.builder().build().createObjectNode();var ai=r.putObject("ai_insights");var b=ai.putObject("blocks");b.putObject("best_windows").put("objective","target");b.putObject("duration_options").put("what","목표층 인원");ai.putObject("availability").put("best_windows","PROVIDED_ALLOWLISTED_FIELDS_ONLY").put("duration_options","PROVIDED_ALLOWLISTED_FIELDS_ONLY");
  var hidden=new LgInsightPublication(false).apply(r);assertFalse(hidden.at("/ai_insights/blocks").has("best_windows"));assertFalse(hidden.at("/ai_insights/blocks").has("duration_options"));assertTrue(r.at("/ai_insights/blocks").has("best_windows"));assertSame(r,new LgInsightPublication(true).apply(r));
 }
}
