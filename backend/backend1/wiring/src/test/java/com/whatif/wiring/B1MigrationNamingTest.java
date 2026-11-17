package com.whatif.wiring;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** README 4장 Flyway 이름 규칙: V{yyyyMMddHHmm}__b1_{설명}.sql, 버전 중복 금지, 버전 순서 = 파일 추가 순서. */
class B1MigrationNamingTest {
    private static final Pattern NAME = Pattern.compile("^V(\\d{12})__b1_([a-z0-9_]+)\\.sql$");

    /** 파일을 추가한 순서. 새 마이그레이션을 추가하면 끝에 붙인다. */
    private static final List<String> ADDED_ORDER = List.of("facility", "coverage_2025");

    @Test
    void namesVersionsAndOrder() throws java.net.URISyntaxException {
        URL dir = getClass().getClassLoader().getResource("db/migration/b1");
        assertNotNull(dir, "db/migration/b1 not on classpath");
        String[] files = new File(dir.toURI()).list();
        assertNotNull(files);
        Arrays.sort(files);

        Set<String> versions = new HashSet<>();
        List<Long> versionOrder = new ArrayList<>();
        List<String> descByVersion = new ArrayList<>();
        for (String f : files) {
            Matcher m = NAME.matcher(f);
            assertTrue(m.matches(), "규칙 위반 파일 이름: " + f);
            assertTrue(versions.add(m.group(1)), "버전 중복: " + f);
            versionOrder.add(Long.parseLong(m.group(1)));
            descByVersion.add(m.group(2));
        }
        // 12자리 고정이라 이름순 = 버전순이지만, 숫자로도 확인한다.
        List<Long> sorted = new ArrayList<>(versionOrder);
        sorted.sort(null);
        assertEquals(sorted, versionOrder);
        assertEquals(ADDED_ORDER, descByVersion, "버전 순서가 파일 추가 순서와 다르다");
    }
}
