package localintegration;

import org.junit.jupiter.api.*;
import java.util.*;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;

class LocalPythonIsolationTest {
    static Map<String,String> valid(){return new HashMap<>(Map.of("LOCAL_AI_INTEGRATION_ACK","UNVERIFIED_LOCAL_ONLY","LOCAL_AI_DB_NAME","cp_b_real_test_123456abcdef","LOCAL_AI_DB_TOKEN","a".repeat(64),"LOCAL_AI_MODEL_SHA","b".repeat(64),"LOCAL_AI_DATA_SHA","c".repeat(64)));}
    @Test void explicitSettingsAreAcceptedButStillRequireRuntimeIsolation(){assertDoesNotThrow(()->LocalPythonIntegrationApplication.validateSettings(valid(),"true"));}
    @Test void defaultAndWrongDatabaseAreRejected(){
        assertThrows(IllegalStateException.class,()->LocalPythonIntegrationApplication.validateSettings(valid(),null));
        var env=valid();env.put("LOCAL_AI_DB_NAME","whatif");assertThrows(IllegalStateException.class,()->LocalPythonIntegrationApplication.validateSettings(env,"true"));
    }
    @TestFactory Stream<DynamicTest> rejectsInheritedProductionOverrides(){return Stream.of("SPRING_PROFILES_ACTIVE","SPRING_APPLICATION_JSON","SPRING_CONFIG_LOCATION","SPRING_CONFIG_IMPORT","JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS").map(key->DynamicTest.dynamicTest(key,()->{
        var env=valid();env.put(key,"production");assertThrows(IllegalStateException.class,()->LocalPythonIntegrationApplication.validateSettings(env,"true"));
    }));}
}
