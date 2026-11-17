package com.whatif.aiclient.http;

import java.nio.file.*;
import java.time.Duration;
import java.util.Map;
import java.util.function.*;

/** Explicit opt-in and secret injection. Never include secret values in exception messages. */
public final class OpenAiInterviewSettings {
    private OpenAiInterviewSettings(){}
    public static OpenAiInterviewGateway create(Function<String,String> setting,Consumer<Map<String,Object>> audit){
        String key=setting.apply("api-key");String file=setting.apply("api-key-file");
        if(file!=null&&!file.isBlank()){
            try{if(Files.size(Path.of(file))>1024)throw new IllegalArgumentException();key=Files.readString(Path.of(file)).trim();}
            catch(Exception failed){key="";try{audit.accept(Map.of("outcome","LLM_NOT_CONFIGURED","reason","SECRET_UNAVAILABLE"));}catch(RuntimeException ignored){}}
        }
        String model=setting.apply("model");String calls=setting.apply("max-calls");String millis=setting.apply("timeout-ms");
        var gateway=new OpenAiInterviewGateway(key,model==null||model.isBlank()?"gpt-6-luna":model,
                Duration.ofMillis(millis==null||millis.isBlank()?60000:Long.parseLong(millis)),calls==null||calls.isBlank()?3:Integer.parseInt(calls),audit);
        String ceiling=setting.apply("max-cost-usd");if(ceiling!=null&&!ceiling.isBlank())gateway.withCostCeiling(new java.math.BigDecimal(ceiling));
        String proxy=setting.apply("proxy-port");return proxy==null||proxy.isBlank()?gateway:gateway.withLoopbackProxy(Integer.parseInt(proxy));
    }
}
