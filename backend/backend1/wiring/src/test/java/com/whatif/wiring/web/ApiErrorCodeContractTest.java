package com.whatif.wiring.web;

import com.whatif.common.error.ApiErrorCode;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** openapi ErrorDetail.code 설명의 공개 코드 목록(코드·HTTP)이 ApiErrorCode와 같다. 한쪽만 고치면 실패한다. */
class ApiErrorCodeContractTest {

    @Test
    void openapiErrorDetailCodesEqualApiErrorCode() throws Exception {
        Path openapi = Path.of(System.getProperty("contract.examples")).resolveSibling("openapi_v1.3.yaml");
        String yaml = Files.readString(openapi);
        int at = yaml.indexOf("\n    ErrorDetail:");
        assertTrue(at >= 0, "ErrorDetail 없음");
        Matcher line = Pattern.compile("description: '(Public 공개 코드\\(HTTP\\):[^']*)'").matcher(yaml);
        assertTrue(line.find(at), "ErrorDetail.code 설명 없음");
        String desc = line.group(1);
        // 목록은 "의미·사용 API는" 앞까지다(그 뒤 INVALID_DATE_RANGE 등은 업무·내부 코드).
        String list = desc.substring(0, desc.indexOf(". 의미"));

        Map<String, Integer> contract = new TreeMap<>();
        Matcher m = Pattern.compile("([A-Z][A-Z_]+)\\((\\d{3})\\)").matcher(list);
        while (m.find()) contract.put(m.group(1), Integer.parseInt(m.group(2)));

        Map<String, Integer> code = new TreeMap<>();
        for (ApiErrorCode c : ApiErrorCode.values()) code.put(c.name(), c.httpStatus());

        assertEquals(contract, code);
    }
}
