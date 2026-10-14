package com.whatif.wiring.web;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;

/** docs/contract/examples를 복사하지 않고 직접 읽는다(build.gradle의 contract.examples). */
final class Examples {
    static final JsonMapper JSON = JsonMapper.builder().build();

    static JsonNode read(String file) {
        return JSON.readTree(Path.of(System.getProperty("contract.examples"), file).toFile());
    }

    static JsonNode parse(String body) { return JSON.readTree(body); }

    private Examples() { }
}
