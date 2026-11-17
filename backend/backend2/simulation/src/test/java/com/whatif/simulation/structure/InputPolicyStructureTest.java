package com.whatif.simulation.structure;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import com.whatif.aiclient.dto.AiDtos.StructureRequest;

class InputPolicyStructureTest {
    @Test void dailyBoundaryAlsoAppliesToP04() {
        assertEquals(1000,StructureService.normalize(new StructureRequest("이름","EXHIBITION","가".repeat(1000)),true).description().length());
        assertThrows(RuntimeException.class,()->StructureService.normalize(new StructureRequest("이름","EXHIBITION","가".repeat(1001)),true));
        assertEquals("",StructureService.normalize(new StructureRequest("이름","EXHIBITION",null),true).description());
        assertEquals("",StructureService.normalize(new StructureRequest("이름","EXHIBITION",""),true).description());
    }
    @Test void standardBoundaryAndRequiredDescriptionUnchanged() {
        assertEquals(5000,StructureService.normalize(new StructureRequest("이름","EXHIBITION","가".repeat(5000))).description().length());
        assertThrows(RuntimeException.class,()->StructureService.normalize(new StructureRequest("이름","EXHIBITION",null)));
        assertThrows(RuntimeException.class,()->StructureService.normalize(new StructureRequest("이름","EXHIBITION","")));
    }
    @Test void ordinaryPythonSyncAlsoUsesModelLengthWithoutOptionalFields() {
        assertEquals(1000,StructureService.normalize(new StructureRequest("이름","EXHIBITION","가".repeat(1000)),false,1000).description().length());
        assertThrows(RuntimeException.class,()->StructureService.normalize(new StructureRequest("이름","EXHIBITION","가".repeat(1001)),false,1000));
        assertThrows(RuntimeException.class,()->StructureService.normalize(new StructureRequest("이름","EXHIBITION",""),false,1000));
    }
}
