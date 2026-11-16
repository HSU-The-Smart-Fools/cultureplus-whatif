package com.whatif.simulation.result;

import com.whatif.aiclient.model.PythonSyncCompatibility;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;

/** Stored technical-test envelope; never an approved REAL deployment or canonical Public 1.4. */
public final class LocalPythonTestResult {
    public static final String VERSION="1.4.0-python-sync-compat.local-test.1";
    public static final String INSIGHTS_VERSION="1.4.0-python-sync-compat.local-test.2";
    public static boolean isLocal(String version){return VERSION.equals(version)||INSIGHTS_VERSION.equals(version);}
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private LocalPythonTestResult(){}
    public static String wrap(String compatibilityJson){
        var inner=JSON.readTree(compatibilityJson);
        if(!PythonSyncPublicContract.check(inner).isEmpty())throw new IllegalArgumentException("Invalid compatibility result");
        var out=JSON.createObjectNode();out.put("contract_version",com.whatif.aiclient.model.PythonAiInsights.PUBLIC_VERSION.equals(inner.path("contract_version").asString())?INSIGHTS_VERSION:VERSION);
        out.put("execution_scope","LOCAL_INTEGRATION_TEST_ONLY");
        var v=out.putObject("verification");v.put("manifest_approved",false);v.putNull("as_of_verified");
        v.put("model_accuracy_verified",false);v.put("production_approved",false);
        out.set("compatibility_result",inner);return out.toString();
    }
    public static List<String> check(JsonNode out){
        try{
            PythonSyncCompatibility.keys(out,"contract_version","execution_scope","verification","compatibility_result");
            if(!isLocal(out.get("contract_version").asString())||!"LOCAL_INTEGRATION_TEST_ONLY".equals(out.get("execution_scope").asString()))throw new IllegalArgumentException();
            var v=out.get("verification");PythonSyncCompatibility.keys(v,"manifest_approved","as_of_verified","model_accuracy_verified","production_approved");
            for(String key:List.of("manifest_approved","model_accuracy_verified","production_approved"))
                if(!v.get(key).isBoolean()||v.get(key).asBoolean())throw new IllegalArgumentException();
            if(!v.get("as_of_verified").isNull())throw new IllegalArgumentException();
            boolean insights=INSIGHTS_VERSION.equals(out.get("contract_version").asString());
            if(!(insights?com.whatif.aiclient.model.PythonAiInsights.PUBLIC_VERSION:PythonSyncCompatibility.VERSION).equals(out.path("compatibility_result").path("contract_version").asString()))throw new IllegalArgumentException();
            return PythonSyncPublicContract.check(out.get("compatibility_result"));
        }catch(RuntimeException ex){return List.of("Invalid unverified local Python test result");}
    }
}
