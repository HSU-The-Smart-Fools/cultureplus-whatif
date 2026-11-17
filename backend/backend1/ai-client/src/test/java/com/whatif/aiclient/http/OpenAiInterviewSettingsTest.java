package com.whatif.aiclient.http;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class OpenAiInterviewSettingsTest {
    @TempDir Path temporary;
    @Test void unreadableSecretDisablesOnlyOptionalInterview(){var values=Map.of("api-key-file",temporary.resolve("missing-secret").toString(),"api-key","DO_NOT_FALLBACK_TO_AMBIENT_KEY");var audit=new ArrayList<Map<String,Object>>();var gateway=OpenAiInterviewSettings.create(values::get,r->audit.add(new LinkedHashMap<>(r)));assertFalse(gateway.configured());assertFalse(audit.toString().contains("DO_NOT_FALLBACK"));assertFalse(audit.toString().contains("missing-secret"));}
    @Test void secretValueNeverEntersConfigurationAudit()throws Exception{Path key=temporary.resolve("private");Files.writeString(key,"synthetic-key-not-a-real-credential");var values=Map.of("api-key-file",key.toString());var audit=new ArrayList<Map<String,Object>>();assertTrue(OpenAiInterviewSettings.create(values::get,r->audit.add(new LinkedHashMap<>(r))).configured());assertTrue(audit.isEmpty());}
}
