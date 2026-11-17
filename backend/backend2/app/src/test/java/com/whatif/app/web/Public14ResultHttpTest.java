package com.whatif.app.web;

import com.whatif.common.DataMode;
import com.whatif.simulation.domain.simulation.*;
import com.whatif.simulation.persistence.*;
import com.whatif.simulation.result.SimulationResultQueryService;
import com.whatif.wiring.web.ApiExceptionHandler;
import com.whatif.wiring.web.RequestIdFilter;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** HTTP adapter tests with a recorded store: no running app, database or AI connection. */
class Public14ResultHttpTest {
    static final JsonMapper JSON=JsonMapper.builder().build();
    static final Instant T=Instant.parse("2026-11-15T00:00:00Z");
    private String sample(boolean official) throws Exception {
        return Files.readString(official?Path.of(System.getProperty("public14.example")):
                Path.of(System.getProperty("contract.examples"),"11_simulation_result_response.json"));
    }
    @SuppressWarnings("unchecked") MockMvc endpoint(String saved,SimulationStatus status,String error) {
        var p=JSON.readTree(saved);String id=p.get("simulation_id").asString();
        var row=new SimulationRow(id,p.get("plan").get("plan_id").asString(),"test_idempotency","hash","test_request","{}","{}","{}","{}","[]","job",
                DataMode.valueOf(p.get("data_mode").asString()),LocalDate.parse(p.get("forecast_origin").asString()),p.get("data_snapshot_id").asString(),p.get("model_version").asString(),
                status,status.hasResult()?100:50,status.isTerminal()?null:SimulationStep.PREDICT,status==SimulationStatus.FAILED?SimulationStep.PREDICT:null,
                error,T,T,T.plusSeconds(180),status.isTerminal()?DispatchState.DONE:DispatchState.POLLING,0,T,null,1);
        var simulations=(SimulationRepository)Proxy.newProxyInstance(SimulationRepository.class.getClassLoader(),new Class<?>[]{SimulationRepository.class},
                (proxy,method,args)->{if(method.getName().equals("findById"))return Optional.of(row);throw new AssertionError("Read-only endpoint attempted write");});
        var results=(SimulationResultRepository)Proxy.newProxyInstance(SimulationResultRepository.class.getClassLoader(),new Class<?>[]{SimulationResultRepository.class},
                (proxy,method,args)->{if(method.getName().equals("findBySimulationId"))return Optional.of(new SimulationResultRow(id,saved,"{}",T));throw new AssertionError("Read-only endpoint attempted write");});
        return MockMvcBuilders.standaloneSetup(new SimulationResultController(new SimulationResultQueryService(simulations,results)))
                .setControllerAdvice(new ApiExceptionHandler()).addFilters(new RequestIdFilter()).build();
    }
    @Test void legacy13HttpResponseIsUnchangedAndRepeatable() throws Exception {
        String saved=sample(false);var client=endpoint(saved,SimulationStatus.COMPLETED,null);String id=JSON.readTree(saved).get("simulation_id").asString();
        for(int i=0;i<2;i++) {
            var response=client.perform(get("/api/v1/simulations/"+id+"/result")).andReturn().getResponse();
            assertEquals(200,response.getStatus());assertEquals(JSON.readTree(saved),JSON.readTree(response.getContentAsString()));
        }
    }
    @Test void stored14HttpResultRestoresItsOwnVersionWithoutPublicationFlag() throws Exception {
        String saved=sample(true);var client=endpoint(saved,SimulationStatus.COMPLETED,null);
        for(int i=0;i<2;i++) {
            var response=client.perform(get("/api/v1/simulations/sim_test_official/result")).andReturn().getResponse();
            assertEquals(200,response.getStatus());var result=JSON.readTree(response.getContentAsString());assertTrue(result.isObject());
            assertEquals("1.4.0",result.get("contract_version").asString());assertEquals(JSON.readTree(saved),result);
        }
    }
    @Test void unknownStoredVersionIsExplicitlyBlocked() throws Exception {
        var result=(ObjectNode)JSON.readTree(sample(true));result.put("contract_version","1.5.0");
        var response=endpoint(JSON.writeValueAsString(result),SimulationStatus.COMPLETED,null).perform(get("/api/v1/simulations/sim_test_official/result")).andReturn().getResponse();
        assertEquals(500,response.getStatus());assertEquals("INTERNAL_ERROR",JSON.readTree(response.getContentAsString()).get("error").get("code").asString());
    }
    @Test void mismatchedStoredVersionAndMetricAreNotReinterpreted() throws Exception {
        var result=(ObjectNode)JSON.readTree(sample(true));result.put("contract_version","1.3.0");
        assertEquals(500,endpoint(JSON.writeValueAsString(result),SimulationStatus.COMPLETED,null)
                .perform(get("/api/v1/simulations/sim_test_official/result")).andReturn().getResponse().getStatus());
    }
    @Test void unsupportedConditionsKeepExisting422Behavior() throws Exception {
        var response=endpoint(sample(true),SimulationStatus.UNSUPPORTED,"{\"code\":\"OUT_OF_SUPPORTED_RANGE\"}")
                .perform(get("/api/v1/simulations/sim_test_official/result")).andReturn().getResponse();
        assertEquals(422,response.getStatus());
    }
    @Test void queuedResultStillReturns409() throws Exception {
        assertEquals(409,endpoint(sample(true),SimulationStatus.RUNNING,null)
                .perform(get("/api/v1/simulations/sim_test_official/result")).andReturn().getResponse().getStatus());
    }
}
