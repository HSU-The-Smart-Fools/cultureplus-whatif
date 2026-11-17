package com.whatif.aiclient.http;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.dto.AiDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

/**
 * FastAPI 내부 API(I01~I05, H01) HTTP 구현. 실패는 모두 AiClientException(매핑은 AiErrorMapper).
 * - 헤더: X-Internal-Api-Key(설정), X-Request-Id(호출자가 준 requestId. H01은 인터페이스에 없어 보내지 않는다).
 * - 응답은 계약 스키마(OpenApiResponseValidator) 통과 후에만 DTO로 바꾼다. I04 200 UNSUPPORTED는 예외가 아니라 JobStatus.
 * - 자동 재시도·리다이렉트 없음: 호출 1번 = 서버 요청 1번. 재시도는 B2 worker가 retryable로 판단한다.
 * - 로그: 작업·메서드·경로·상태·소요 시간·requestId만. 헤더와 본문은 남기지 않는다.
 * - timeout: 연결은 connectTimeout, 요청 전송부터 본문 끝까지는 readTimeout(I01은 structureReadTimeout).
 */
public final class HttpInternalAiClient implements InternalAiClient {
    private static final Logger log = LoggerFactory.getLogger(HttpInternalAiClient.class);

    private final AiClientSettings settings;
    private final OpenApiResponseValidator validator;
    private final HttpClient http;
    private final String base;
    private final boolean bai11;

    public HttpInternalAiClient(AiClientSettings settings) {
        this(settings, OpenApiResponseValidator.fromClasspath());
    }

    public HttpInternalAiClient(AiClientSettings settings, OpenApiResponseValidator validator) {
        this(settings, validator, false);
    }

    /** BAI-1.1 adapter; never retries HTTP automatically. Worker resend gate remains separate. */
    public static HttpInternalAiClient bai11(AiClientSettings settings) {
        return new HttpInternalAiClient(settings, OpenApiResponseValidator.bai11(), true);
    }

    private HttpInternalAiClient(AiClientSettings settings, OpenApiResponseValidator validator, boolean bai11) {
        this.bai11 = bai11;
        this.settings = Objects.requireNonNull(settings);
        this.validator = Objects.requireNonNull(validator);
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(settings.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        String b = settings.baseUrl().toString();
        this.base = b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    @Override public AiDtos.AttributeCandidates structure(AiDtos.StructureRequest request, String requestId) {
        return call(AiOperation.I01, null, Objects.requireNonNull(request), requestId, AiDtos.AttributeCandidates.class);
    }

    @Override public AiDtos.ValidateResponse validate(AiDtos.ValidateRequest request, String requestId) {
        if (bai11) validateRequest(AiOperation.I02, "AIValidateRequest", Objects.requireNonNull(request));
        AiDtos.ValidateResponse response = call(AiOperation.I02, null, Objects.requireNonNull(request), requestId, AiDtos.ValidateResponse.class);
        if (bai11) Bai11ClientPolicy.precheck(request, response);
        return response;
    }

    @Override public AiDtos.JobAccepted createJob(AiDtos.JobRequest request, String requestId) {
        Objects.requireNonNull(request);
        if (bai11) {
            Bai11ClientPolicy.job(request);
            validateRequest(AiOperation.I03, "AIJobRequest", request);
        }
        AiDtos.JobAccepted accepted = call(AiOperation.I03, null, request, requestId, AiDtos.JobAccepted.class);
        if (bai11) Bai11ClientPolicy.accepted(request, accepted);
        return accepted;
    }

    @Override public AiDtos.JobStatus getJobStatus(String aiJobId, String requestId) {
        return call(AiOperation.I04, Objects.requireNonNull(aiJobId), null, requestId, AiDtos.JobStatus.class);
    }

    @Override public AiDtos.JobResult getJobResult(String aiJobId, String requestId) {
        return call(AiOperation.I05, Objects.requireNonNull(aiJobId), null, requestId, AiDtos.JobResult.class);
    }

    @Override public AiDtos.Health health() {
        return call(AiOperation.H01, null, null, null, AiDtos.Health.class);
    }

    private void validateRequest(AiOperation op, String schema, Object request) {
        if (!validator.validate(schema, AiJson.MAPPER.valueToTree(request)).isEmpty())
            throw AiErrorMapper.invalid(op, "outgoing request does not match " + schema, null);
    }

    private <T> T call(AiOperation op, String aiJobId, Object body, String requestId, Class<T> type) {
        if (op != AiOperation.H01) Objects.requireNonNull(requestId, "requestId");
        String path = aiJobId == null ? op.path : op.path.replace("{ai_job_id}", encode(aiJobId));
        Duration read = op.readTimeout(settings);
        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(read)
                .header("Accept", "application/json")
                .header("X-Internal-Api-Key", settings.apiKey());
        if (requestId != null) rb.header("X-Request-Id", requestId);
        if (body != null) {
            rb.header("Content-Type", "application/json")
                    .method(op.method, HttpRequest.BodyPublishers.ofByteArray(AiJson.MAPPER.writeValueAsBytes(body)));
        } else {
            rb.method(op.method, HttpRequest.BodyPublishers.noBody());
        }

        long started = System.nanoTime();
        HttpResponse<String> response;
        try {
            response = send(op, rb.build(), read);
        } catch (AiClientException e) {
            log.warn("AI {} {} {} -> {} ({}) {}ms requestId={}", op, op.method, path, e.code(), causeName(e),
                    elapsed(started), requestId);
            throw e;
        }
        int status = response.statusCode();
        if (status == op.successStatus) {
            log.debug("AI {} {} {} -> {} {}ms requestId={}", op, op.method, path, status, elapsed(started), requestId);
            return parse(op, response.body(), type);
        }
        AiClientException e = statusError(op, status, response.body());
        log.warn("AI {} {} {} -> {} {} aiCode={} {}ms requestId={}", op, op.method, path, status, e.code(), e.aiCode(),
                elapsed(started), requestId);
        throw e;
    }

    private HttpResponse<String> send(AiOperation op, HttpRequest request, Duration read) {
        CompletableFuture<HttpResponse<String>> f =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            // request.timeout은 응답 헤더까지만 본다. 본문이 멈춘 경우까지 막으려고 전체 상한을 한 번 더 건다.
            return f.get(settings.connectTimeout().plus(read).toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            f.cancel(true);
            throw AiErrorMapper.timeout(op, e, bai11);
        } catch (InterruptedException e) {
            f.cancel(true);
            Thread.currentThread().interrupt();
            throw AiErrorMapper.unavailable(op, "interrupted", e);
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof HttpConnectTimeoutException) throw AiErrorMapper.unavailable(op, "connect timeout", c, bai11);
            if (c instanceof HttpTimeoutException) throw AiErrorMapper.timeout(op, c, bai11);
            if (c instanceof IOException) throw AiErrorMapper.unavailable(op, "connection failed", c, bai11);
            throw AiErrorMapper.unavailable(op, "request failed", c);
        }
    }

    private <T> T parse(AiOperation op, String body, Class<T> type) {
        JsonNode tree = readTree(op, body);
        List<String> violations = validator.validate(op.responseSchema, tree);
        if (!violations.isEmpty()) {
            throw AiErrorMapper.invalid(op, op.responseSchema + " " + violations.subList(0, Math.min(5, violations.size())), null);
        }
        try {
            return AiJson.MAPPER.treeToValue(tree, type);
        } catch (JacksonException | IllegalArgumentException e) {
            throw AiErrorMapper.invalid(op, "cannot map to " + type.getSimpleName(), e);
        }
    }

    private AiClientException statusError(AiOperation op, int status, String body) {
        if (status >= 200 && status < 300) return AiErrorMapper.status(op, status, null, false, bai11);
        JsonNode tree;
        try {
            tree = readTree(op, body);
        } catch (AiClientException notJson) {
            return AiErrorMapper.status(op, status, null, false, bai11);
        }
        boolean apiError = validator.validate("ApiError", tree).isEmpty();
        String aiCode = apiError ? tree.get("error").get("code").stringValue() : null;
        return AiErrorMapper.status(op, status, aiCode, apiError, bai11);
    }

    private static JsonNode readTree(AiOperation op, String body) {
        if (body == null || body.isBlank()) throw AiErrorMapper.invalid(op, "empty body", null);
        try {
            JsonNode tree = AiJson.MAPPER.readTree(body);
            if (tree == null || tree.isMissingNode()) throw AiErrorMapper.invalid(op, "empty body", null);
            return tree;
        } catch (JacksonException e) {
            // 원인 메시지에는 본문 일부가 들어갈 수 있어 cause로 붙이지 않는다
            throw AiErrorMapper.invalid(op, "malformed JSON (" + e.getClass().getSimpleName() + ")", null);
        }
    }

    private static String encode(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String causeName(Throwable e) {
        return e.getCause() == null ? "-" : e.getCause().getClass().getSimpleName();
    }

    private static long elapsed(long started) { return (System.nanoTime() - started) / 1_000_000; }

    @Override
    public String toString() { return "HttpInternalAiClient[" + settings + "]"; }
}
