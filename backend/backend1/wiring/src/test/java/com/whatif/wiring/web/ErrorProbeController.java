package com.whatif.wiring.web;

import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 테스트 전용: 오류를 일부러 낸다. */
@RestController
class ErrorProbeController {
    record Body(String name, int count) { }

    @GetMapping("/api/test/throw/{code}")
    String throwCode(@PathVariable("code") String code) { throw new ApiException(ApiErrorCode.valueOf(code)); }

    @GetMapping("/api/test/issues")
    String issues() {
        throw new ApiException(ApiErrorCode.INVALID_SCENARIO, "INVALID_SCENARIO", null,
                Map.of("issues", List.of(Map.of("code", "NO_OPERATING_DAY"))));
    }

    @PostMapping("/api/test/body")
    Body body(@RequestBody Body b) { return b; }

    @GetMapping("/api/test/param")
    int param(@RequestParam("n") int n) { return n; }

    @GetMapping("/api/test/boom")
    String boom() { throw new IllegalStateException("secret-xyz-internal"); }

    @GetMapping("/api/test/ok")
    String ok() { return "ok"; }
}
