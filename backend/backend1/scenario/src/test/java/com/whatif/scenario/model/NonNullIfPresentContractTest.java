package com.whatif.scenario.model;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** ScenarioInput.NON_NULL_IF_PRESENT == openapi ScenarioInput 계열에서 "required 아님 + nullable 아님"인 필드 경로. */
class NonNullIfPresentContractTest {

    @Test
    @SuppressWarnings("unchecked")
    void constantMatchesOpenapi() throws Exception {
        Map<String, Object> schemas;
        try (Reader r = Files.newBufferedReader(Path.of(System.getProperty("contract.openapi")))) {
            Map<String, Object> root = new Yaml().load(r);
            schemas = (Map<String, Object>) ((Map<String, Object>) root.get("components")).get("schemas");
        }
        TreeSet<String> fromOpenapi = new TreeSet<>();
        collect(schemas, "ScenarioInput", "", fromOpenapi);
        assertEquals(fromOpenapi, new TreeSet<>(ScenarioInput.NON_NULL_IF_PRESENT));
    }

    @SuppressWarnings("unchecked")
    private static void collect(Map<String, Object> schemas, String name, String prefix, TreeSet<String> out) {
        Map<String, Object> schema = (Map<String, Object>) schemas.get(name);
        List<String> required = (List<String>) schema.getOrDefault("required", List.of());
        Map<String, Map<String, Object>> props = (Map<String, Map<String, Object>>) schema.get("properties");
        for (Map.Entry<String, Map<String, Object>> p : props.entrySet()) {
            String path = prefix + p.getKey();
            Map<String, Object> prop = p.getValue();
            if (!required.contains(p.getKey()) && !Boolean.TRUE.equals(prop.get("nullable"))) out.add(path);
            Object ref = prop.get("$ref");
            if (ref instanceof String s) collect(schemas, s.substring(s.lastIndexOf('/') + 1), path + ".", out);
        }
    }
}
