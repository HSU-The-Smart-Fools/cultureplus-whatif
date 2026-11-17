package com.whatif.simulation.worker;

import com.whatif.aiclient.dto.AiDtos.JobRequest;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.util.Map;

/** Internal JSONB transport discriminator; never sent to Python or returned by P06. */
public final class SyncExecutionSnapshot {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final ObjectNode root;
    private SyncExecutionSnapshot(ObjectNode root){this.root=root;}
    public static String initial(String canonical,String contract){var r=(ObjectNode)JSON.readTree(canonical);r.putObject("_sync").put("version",1).put("state","NOT_SENT").put("output_contract",contract);return r.toString();}
    public static boolean matches(String json){try{return JSON.readTree(json).has("_sync");}catch(RuntimeException e){return false;}}
    static SyncExecutionSnapshot read(String json){var r=(ObjectNode)JSON.readTree(json);if(r.path("_sync").path("version").asInt()!=1)throw new IllegalArgumentException("Unknown sync snapshot");return new SyncExecutionSnapshot(r);}
    String state(){return root.path("_sync").path("state").asString();}
    String contract(){return root.path("_sync").path("output_contract").asString();}
    JobRequest request(){var r=root.deepCopy();r.remove("_sync");return new AiJson().readJobRequest(r.toString());}
    void state(String state){((ObjectNode)root.get("_sync")).put("state",state);}
    void checkpoint(Map<String,Object> prediction){state("RESULT_AVAILABLE");((ObjectNode)root.get("_sync")).set("prediction",JSON.valueToTree(prediction));}
    @SuppressWarnings("unchecked") Map<String,Object> prediction(){return JSON.convertValue(root.path("_sync").get("prediction"),Map.class);}
    public String toString(){return root.toString();}
}
