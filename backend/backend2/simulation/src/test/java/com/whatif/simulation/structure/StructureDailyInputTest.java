package com.whatif.simulation.structure;
import com.whatif.aiclient.dto.AiDtos.StructureRequest;
import org.junit.jupiter.api.*;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;
class StructureDailyInputTest {
 @TestFactory Stream<DynamicTest> emptyDescriptionIsNotInvented(){return Stream.of("missing","blank","whitespace").map(k->DynamicTest.dynamicTest(k,()->{var r=StructureService.normalize(new StructureRequest("이름","EXHIBITION",k.equals("missing")?null:k.equals("blank")?"":" "),true);assertEquals("",r.description());assertEquals("이름",r.programName());}));}
 @Test void ordinaryStructureContractStaysStrict(){assertThrows(RuntimeException.class,()->StructureService.normalize(new StructureRequest("이름","EXHIBITION","")));}
}
