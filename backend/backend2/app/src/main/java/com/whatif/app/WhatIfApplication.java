package com.whatif.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * B2 담당(backend/backend2/app). 한 Spring 앱의 실행 진입점.
 * com.whatif 전체를 스캔해 B1Beans(com.whatif.wiring)와 B2 simulation Bean을 함께 등록한다.
 */
@SpringBootApplication(scanBasePackages = "com.whatif")
public class WhatIfApplication {

    public static void main(String[] args) {
        SpringApplication.run(WhatIfApplication.class, args);
    }
}
