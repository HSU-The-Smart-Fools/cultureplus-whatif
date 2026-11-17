package com.whatif.simulation.worker;
import com.whatif.aiclient.model.PythonAiInsights;
import com.whatif.simulation.result.*;
import org.junit.jupiter.api.*;
import tools.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;
class PythonInsightsPublicContractTest {
    static ObjectNode sample(){var r=PythonSyncPublicContractTest.sample();r.put("contract_version",PythonAiInsights.PUBLIC_VERSION);
        var sc=r.at("/plan/scenario");r.set("ai_insights",PythonAiInsights.extract(PythonSyncPublicContractTest.JSON.createObjectNode(),sc.get("start_date").asString(),sc.get("end_date").asString()));return r;}
    @Test void dailyInputOutputIsExplicitlyNullableOnlyInV2(){var r=sample();var sc=(ObjectNode)r.at("/plan/scenario");sc.put("description","");var schedule=(ObjectNode)sc.get("operating_schedule");schedule.putNull("start_time");schedule.putNull("end_time");assertEquals(List.of(),PublicResultContract.check(r));schedule.put("end_time","20:00");assertFalse(PublicResultContract.check(r).isEmpty());schedule.putNull("end_time");r.remove("ai_insights");r.put("contract_version","1.4.0-python-sync-compat.1");assertFalse(PublicResultContract.check(r).isEmpty());}
    @Test void newVersionAddsInsightsWithoutChangingPrediction(){var old=PythonSyncPublicContractTest.sample();var n=sample();assertEquals(old.get("prediction"),n.get("prediction"));assertEquals(List.of(),PublicResultContract.check(n));assertEquals(List.of(),PublicResultContract.check(old));}
    @Test void newAndOldLocalEnvelopesRestoreStoredVersion(){var n=PythonSyncPublicContractTest.JSON.readTree(LocalPythonTestResult.wrap(sample().toString()));assertEquals(LocalPythonTestResult.INSIGHTS_VERSION,n.get("contract_version").asString());assertEquals(List.of(),PublicResultContract.check(n));var old=PythonSyncPublicContractTest.JSON.readTree(LocalPythonTestResult.wrap(PythonSyncPublicContractTest.sample().toString()));assertEquals(LocalPythonTestResult.VERSION,old.get("contract_version").asString());assertEquals(List.of(),PublicResultContract.check(old));}
    @TestFactory Stream<DynamicTest> newSchemaDoesNotWeakenOldContract(){return Stream.of("oldVersion","extra","prediction","interval","claim","identity","localVersion").map(k->DynamicTest.dynamicTest(k,()->{
        var n=sample();switch(k){case "oldVersion"->n.put("contract_version","1.4.0-python-sync-compat.1");case "extra"->n.put("raw_ai","secret");
            case "prediction"->((ObjectNode)n.at("/prediction/period_reported")).put("after",999);
            case "interval"->((ObjectNode)n.get("prediction")).put("prediction_interval",123);
            case "claim"->((ObjectNode)n.get("ai_insights")).put("independently_verified",true);
            case "identity"->((ObjectNode)n.get("ai_insights")).put("requested_start_date","2020-01-01");
            case "localVersion"->{n=(ObjectNode)PythonSyncPublicContractTest.JSON.readTree(LocalPythonTestResult.wrap(n.toString()));n.put("contract_version",LocalPythonTestResult.VERSION);}
        }assertFalse(PublicResultContract.check(n).isEmpty());
    }));}
}
