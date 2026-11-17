package com.whatif.simulation.worker;

import com.whatif.simulation.result.*;
import org.junit.jupiter.api.*;
import tools.jackson.databind.node.ObjectNode;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;

class LocalPythonTestResultTest {
    @Test void preservesCompatibilityAndUnknownApproval(){
        var inner=PythonSyncPublicContractTest.sample();
        var out=PythonSyncPublicContractTest.JSON.readTree(LocalPythonTestResult.wrap(inner.toString()));
        assertTrue(PublicResultContract.check(out).isEmpty());assertEquals(PythonSyncPublicContractTest.JSON.readTree(inner.toString()),out.get("compatibility_result"));
        assertTrue(out.at("/verification/as_of_verified").isNull());assertFalse(out.at("/verification/manifest_approved").asBoolean());
    }
    @TestFactory Stream<DynamicTest> rejectsApprovalClaimsAndMasquerading(){
        return Stream.of("approval","asof","accuracy","production","scope","version","inner").map(name->DynamicTest.dynamicTest(name,()->{
            var out=(ObjectNode)PythonSyncPublicContractTest.JSON.readTree(LocalPythonTestResult.wrap(PythonSyncPublicContractTest.sample().toString()));
            var v=(ObjectNode)out.get("verification");switch(name){
                case "approval"->v.put("manifest_approved",true);case "asof"->v.put("as_of_verified",true);
                case "accuracy"->v.put("model_accuracy_verified",true);case "production"->v.put("production_approved",true);
                case "scope"->out.put("execution_scope","PRODUCTION");case "version"->out.put("contract_version","1.4.0");
                case "inner"->((ObjectNode)out.at("/compatibility_result/prediction/consistency")).put("after_period_matches_weekly_sum",true);
            }assertFalse(PublicResultContract.check(out).isEmpty());
        }));
    }
}
