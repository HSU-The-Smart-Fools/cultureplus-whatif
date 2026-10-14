package com.whatif.wiring.web;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 테스트 전용 진입점(@SpringBootConfiguration 포함). 실제 실행 진입점(app)은 B2 몫이라 만들지 않는다.
 * 이 패키지(com.whatif.wiring.web)만 스캔하므로 B1Beans는 올라오지 않는다.
 */
@SpringBootApplication
class WebTestApp {
}
