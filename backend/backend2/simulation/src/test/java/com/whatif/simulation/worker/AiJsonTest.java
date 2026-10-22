package com.whatif.simulation.worker;

import com.whatif.aiclient.dto.AiDtos.JobRequest;
import com.whatif.common.DataMode;
import com.whatif.common.error.ApiErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AiJsonTest {

    private final AiJson json = new AiJson();
    private final JsonMapper plain = JsonMapper.builder().build();

    static String example(String name) throws IOException {
        return Files.readString(Path.of(System.getProperty("contract.examples"), name), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("examples/14 I03 요청을 JobRequest로 읽고 다시 쓰면 같은 JSON(손실 없음)")
    void exampleJobRequestRoundTrip() throws IOException {
        String original = example("14_internal_job_request.json");
        JobRequest request = json.readJobRequest(original);

        assertEquals("SIM_DEMO_001", request.simulationId());
        assertEquals(LocalDate.parse("2026-10-14"), request.forecastOrigin());
        assertEquals(DataMode.MOCK, request.dataMode());
        assertEquals(List.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), request.simulationRequest().operatingSchedule().daysOfWeek());
        assertEquals(LocalTime.of(14, 0), request.simulationRequest().operatingSchedule().startTime());
        assertNull(request.simulationRequest().fee().childFeeKrw());

        assertEquals(plain.readTree(original), plain.readTree(json.writeJobRequest(request)));
    }

    @Test
    @DisplayName("Attribute 객체가 있는 요청도 손실 없이 왕복(examples/05 attribute 형식)")
    void attributeRoundTrip() throws IOException {
        ObjectNode tree = (ObjectNode) plain.readTree(example("14_internal_job_request.json"));
        tree.set("confirmed_attributes", plain.readTree("[{\"attr_id\": \"ATTR_DEMO_001\", \"type\": \"GENRE\","
                + " \"value\": \"미디어아트\", \"evidence_text\": \"미디어아트\", \"source_field\": \"description\","
                + " \"status\": \"CONFIRMED\"}]"));
        String withAttribute = plain.writeValueAsString(tree);
        JobRequest request = json.readJobRequest(withAttribute);
        assertEquals("ATTR_DEMO_001", request.confirmedAttributes().get(0).attrId());
        assertEquals(plain.readTree(withAttribute), plain.readTree(json.writeJobRequest(request)));
    }

    @Test
    @DisplayName("저장된 요청이 계약 형식이 아니면 거절: 모르는 키, 정의 외 요일 코드")
    void rejectsInvalidStoredRequest() throws IOException {
        String original = example("14_internal_job_request.json");
        assertThrows(IllegalArgumentException.class,
                () -> json.readJobRequest(original.replace("\"data_mode\": \"MOCK\",", "\"data_mode\": \"MOCK\", \"extra\": 1,")));
        assertThrows(IllegalArgumentException.class, () -> json.readJobRequest(original.replace("\"SAT\"", "\"SATURDAY\"")));
    }

    @Test
    @DisplayName("error_jsonb는 ApiError.error 형식, message는 코드 이름, request_id 보존")
    void errorJson() {
        String error = json.errorJson(ApiErrorCode.AI_UNAVAILABLE, "REQ_1");
        assertEquals(plain.readTree("{\"code\":\"AI_UNAVAILABLE\",\"message\":\"AI_UNAVAILABLE\",\"field\":null,"
                + "\"details\":{},\"request_id\":\"REQ_1\"}"), plain.readTree(error));
        assertEquals("AI_UNAVAILABLE", json.errorCode(error));
        assertNull(json.errorCode(null));
    }

    @Test
    @DisplayName("AI 오류 코드는 계약 코드와 정확히 같을 때만 공개 코드로 인정")
    void publicCode() {
        assertEquals(ApiErrorCode.AI_TIMEOUT, AiJson.publicCode("AI_TIMEOUT"));
        assertNull(AiJson.publicCode("ai_timeout"));
        assertNull(AiJson.publicCode("MODEL_CRASHED"));
        assertNull(AiJson.publicCode(42));
        assertNull(AiJson.publicCode(null));
    }
}
