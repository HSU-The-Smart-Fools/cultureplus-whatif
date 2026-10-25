package com.whatif.wiring.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * 테스트 전용: Spring 기본 예외(헤더 누락·헤더 형식·@Valid 본문·쿼리 파라미터)를 낸다.
 * Idempotency-Key 제약은 CONTRACT 3장 Public 중복 실행 방지(Idempotency-Key 항목)·openapi P06 헤더(minLength 8, maxLength 100, ^[A-Za-z0-9_-]+$)와 같다.
 */
@RestController
class ValidationProbeController {
    static final String KEY_PATTERN = "^[A-Za-z0-9_-]+$";

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Schedule(@NotEmpty List<String> daysOfWeek, @NotBlank String startTime) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Body(@NotBlank String programName, @Valid Schedule operatingSchedule) { }

    /** Spring MVC 기본 메서드 검증 경로(HandlerMethodValidationException). */
    @PostMapping("/api/test/v/idem")
    String idem(@RequestHeader("Idempotency-Key") @Size(min = 8, max = 100) @Pattern(regexp = KEY_PATTERN) String key) {
        return key;
    }

    @PostMapping("/api/test/v/body")
    String body(@RequestBody @Valid Body b) { return b.programName(); }

    @GetMapping("/api/test/v/query")
    int query(@RequestParam("page_size") @Min(1) int pageSize) { return pageSize; }

    @GetMapping("/api/test/v/plain400")
    String plain400() { throw new ErrorResponseException(HttpStatus.BAD_REQUEST); }

    /** 클래스에 @Validated → AOP 메서드 검증 경로(ConstraintViolationException). */
    @Validated
    @RestController
    static class Aop {
        @PostMapping("/api/test/v/aop/idem")
        String idem(@RequestHeader("Idempotency-Key") @Size(min = 8, max = 100) @Pattern(regexp = KEY_PATTERN) String key) {
            return key;
        }
    }
}
