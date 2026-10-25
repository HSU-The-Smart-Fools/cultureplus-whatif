package com.whatif.aiclient.http;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

/**
 * HttpInternalAiClient 설정. 값은 wiring facility.yml(whatif.ai.*)에서, URL·키는 환경변수(AI_BASE_URL, AI_INTERNAL_API_KEY)로만 받는다.
 * CONTRACT 4장 접수와 비동기 실행(DB 큐 항목) 로컬 초기값: connect 2s, read 5s, I01(P04)만 read 30s.
 * toString에 키를 넣지 않는다.
 */
public record AiClientSettings(URI baseUrl, String apiKey, Duration connectTimeout, Duration readTimeout,
                               Duration structureReadTimeout) {
    public static final Duration DEFAULT_CONNECT = Duration.ofSeconds(2);
    public static final Duration DEFAULT_READ = Duration.ofSeconds(5);
    public static final Duration DEFAULT_STRUCTURE_READ = Duration.ofSeconds(30);

    public AiClientSettings {
        Objects.requireNonNull(baseUrl, "whatif.ai.base-url");
        if (!"http".equals(baseUrl.getScheme()) && !"https".equals(baseUrl.getScheme()) || baseUrl.getHost() == null) {
            throw new IllegalArgumentException("whatif.ai.base-url은 http(s)://host[:port] 형식이어야 합니다");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("whatif.ai.internal-api-key(AI_INTERNAL_API_KEY)가 비어 있습니다");
        }
        positive(connectTimeout, "connect-timeout");
        positive(readTimeout, "read-timeout");
        positive(structureReadTimeout, "structure-read-timeout");
    }

    public static AiClientSettings of(URI baseUrl, String apiKey) {
        return new AiClientSettings(baseUrl, apiKey, DEFAULT_CONNECT, DEFAULT_READ, DEFAULT_STRUCTURE_READ);
    }

    private static void positive(Duration d, String name) {
        if (d == null || d.isNegative() || d.isZero()) throw new IllegalArgumentException("whatif.ai." + name + "는 0보다 커야 합니다");
    }

    @Override
    public String toString() {
        return "AiClientSettings[baseUrl=" + baseUrl + ", apiKey=***, connectTimeout=" + connectTimeout
                + ", readTimeout=" + readTimeout + ", structureReadTimeout=" + structureReadTimeout + "]";
    }
}
