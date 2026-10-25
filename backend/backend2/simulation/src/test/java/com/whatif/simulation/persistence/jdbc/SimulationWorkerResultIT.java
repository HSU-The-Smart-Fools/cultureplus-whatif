package com.whatif.simulation.persistence.jdbc;

import com.whatif.aiclient.api.AiClientException;
import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.ExpectedRun;
import com.whatif.aiclient.dto.AiDtos.JobResult;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.aiclient.stub.FixtureInternalAiClient;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.RetryBackoff;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.domain.simulation.SimulationStep;
import com.whatif.simulation.persistence.SimulationResultRow;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.worker.AiJson;
import com.whatif.simulation.worker.JobOutcome;
import com.whatif.simulation.worker.SimulationWorker;
import com.whatif.simulation.worker.TickResult;
import com.whatif.simulation.worker.WorkerDependencies;
import com.whatif.simulation.worker.WorkerSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * I05 결과 조회·검증(B1 AiResultValidator)·Public 결과 조합·원자적 저장 통합 테스트.
 * 실제 PostgreSQL + B2 테스트 전용 ScriptedAiClient(마지막 시험은 실제 B1 FixtureInternalAiClient).
 */
class SimulationWorkerResultIT extends JdbcQueueTestSupport {

    private static final JsonMapper PLAIN = JsonMapper.builder().build();
    private final AiJson json = new AiJson();
    private final ScriptedAiClient ai = new ScriptedAiClient();
    private final List<SimulationWorker> workers = new ArrayList<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    private HookedRepositories.Simulations hookedSimulations;
    private HookedRepositories.Results hookedResults;
    private final AtomicInteger validatorCalls = new AtomicInteger();
    private final List<ExpectedRun> validatorExpected = new CopyOnWriteArrayList<>();
    private volatile AiResultValidator validatorBehaviour = new EnvelopeAiResultValidator();   // 실제 B1 검증기

    @BeforeEach
    void setUpHooks() {
        hookedSimulations = new HookedRepositories.Simulations(new JdbcSimulationRepository(db.jdbc));
        hookedResults = new HookedRepositories.Results(new JdbcSimulationResultRepository(db.jdbc));
        ai.onStatus = id -> ScriptedAiClient.status(id, "COMPLETED", 100, ScriptedAiClient.step("DISPATCH", "COMPLETED"),
                ScriptedAiClient.step("PREDICT", "COMPLETED"), ScriptedAiClient.step("SAVE_RESULT", "COMPLETED"));
        ai.onResult = id -> aiResult(id.substring(4), "17_internal_job_result.json");
    }

    @AfterEach
    void closeWorkers() throws InterruptedException {
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        workers.forEach(SimulationWorker::close);
    }

    private SimulationWorker worker() {
        return worker(ai);
    }

    private SimulationWorker worker(com.whatif.aiclient.api.InternalAiClient client) {
        return worker(client, Clock.systemUTC());
    }

    private SimulationWorker worker(com.whatif.aiclient.api.InternalAiClient client, Clock clock) {
        AiResultValidator counting = (expected, result) -> {
            validatorCalls.incrementAndGet();
            validatorExpected.add(expected);
            return validatorBehaviour.check(expected, result);
        };
        SimulationWorker w = new SimulationWorker(
                new WorkerDependencies(hookedSimulations, new JdbcPlanRepository(db.jdbc), hookedResults, client, counting, db.tx),
                new WorkerSettings(4, LEASE, Duration.ofSeconds(2), RetryBackoff.contractDefault(), false), clock);
        workers.add(w);
        return w;
    }

    /** B1 AiErrorMapper의 I05 409 RESULT_NOT_READY 전달값(CONTRACT 8장 O-10 잠정 규칙). */
    private static AiClientException resultNotReady() {
        return new AiClientException(ApiErrorCode.AI_UNAVAILABLE, "RESULT_NOT_READY", true, "I05 HTTP 409 RESULT_NOT_READY", null);
    }

    // ---------- 픽스처: examples/11·14·17·26과 같은 접수 정보 ----------

    private static String example(String name) {
        try {
            return Files.readString(Path.of(System.getProperty("contract.examples"), name), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private JobResult aiResult(String id, String exampleName) {
        return json.readJobResult(example(exampleName).replace("JOB_DEMO_001", "JOB_" + id).replace("SIM_DEMO_001", id));
    }

    private static JsonNode expectedPublic(String id, String status) {
        JsonNode node = PLAIN.readTree(example("11_simulation_result_response.json")
                .replace("SIM_DEMO_001", id).replace("PLN_DEMO_001", "PLN_" + id));
        ((tools.jackson.databind.node.ObjectNode) node).put("status", status);
        return node;
    }

    /** P06 접수 정보를 examples와 같게 맞춘다(시설 snapshot, 확정 scenario, I03 요청, 버전, 허용 대체 모델). */
    private void alignSubmission(String id) {
        JsonNode ex11 = PLAIN.readTree(example("11_simulation_result_response.json"));
        db.jdbc.getJdbcTemplate().update("UPDATE plan SET scenario_jsonb = CAST(? AS jsonb) WHERE plan_id = ?",
                PLAIN.writeValueAsString(ex11.get("plan").get("scenario")), "PLN_" + id);
        db.jdbc.getJdbcTemplate().update("""
                UPDATE simulation SET facility_snapshot_jsonb = CAST(? AS jsonb), ai_request_jsonb = CAST(? AS jsonb),
                       fallback_model_versions_jsonb = '["mock_fallback_1.3"]', data_snapshot_id = 'mock_20261014_v1',
                       model_version = 'mock_fixture_1.3', data_mode = 'MOCK', forecast_origin = DATE '2026-10-14'
                 WHERE simulation_id = ?""",
                PLAIN.writeValueAsString(ex11.get("plan").get("facility")),
                example("14_internal_job_request.json").replace("\"SIM_DEMO_001\"", "\"" + id + "\""), id);
    }

    /** I04 직전 상태: RUNNING·PREDICT·40·POLLING·ai_job_id. */
    private void insertPollingJob(String id) {
        insertRunnable(id, SimulationStatus.RUNNING, 40, SimulationStep.PREDICT, null, null, DispatchState.POLLING, "JOB_" + id);
        alignSubmission(id);
    }

    private SimulationRow row(String id) {
        return simulations.findById(id).orElseThrow();
    }

    private String errorCode(String id) {
        return json.errorCode(row(id).errorJson());
    }

    private void assertNoResult(String id) {
        assertTrue(results.findBySimulationId(id).isEmpty(), "no result row for " + id);
    }

    // ---------------- 정상 완료 ----------------

    @Test
    @DisplayName("I04 COMPLETED → I05 → 검증기 호출 → Public 결과 = examples/11, 결과 행 + COMPLETED·100·DONE이 함께 커밋")
    void completedFlow() {
        insertPollingJob("R1");
        SimulationRow before = row("R1");

        assertEquals(JobOutcome.COMPLETED, worker().runOnce().outcomeOf("R1"));
        assertEquals(1, ai.results("JOB_R1"));
        assertEquals(List.of("REQ_R1", "REQ_R1"), ai.requestIds, "I04 and I05 with the original request_id");

        assertEquals(1, validatorCalls.get());
        ExpectedRun ex = validatorExpected.get(0);
        assertEquals("R1", ex.simulationId());
        assertEquals("JOB_R1", ex.aiJobId());
        assertEquals(List.of("mock_fallback_1.3"), ex.fallbackModelVersions());
        assertEquals("FAC_DEMO_001", ex.scenario().facilityId());

        SimulationRow after = row("R1");
        assertEquals(SimulationStatus.COMPLETED, after.status());
        assertEquals(100, after.progress());
        assertNull(after.currentStep());
        assertNull(after.failedStep());
        assertNull(after.errorJson());
        assertEquals(DispatchState.DONE, after.dispatchState());
        assertNull(after.leaseUntil());
        assertEquals("JOB_R1", after.aiJobId());
        assertTrue(after.version() > before.version());
        assertEquals(0, after.attempts());

        SimulationResultRow saved = results.findBySimulationId("R1").orElseThrow();
        assertEquals(expectedPublic("R1", "COMPLETED"), PLAIN.readTree(saved.publicResultJson()));
        assertEquals(PLAIN.readTree(example("17_internal_job_result.json").replace("JOB_DEMO_001", "JOB_R1")
                .replace("SIM_DEMO_001", "R1")), PLAIN.readTree(saved.aiResultJson()), "ai_result_jsonb = I05 original");
        assertEquals(after.updatedAt(), saved.savedAt());
    }

    @Test
    @DisplayName("I05 FALLBACK(허용 모델·사유 있음) → FALLBACK·100, Public status FALLBACK과 실행 모델·사유는 AI 결과 그대로")
    void fallbackFlow() {
        insertPollingJob("R1");
        ai.onResult = id -> aiResult("R1", "26_internal_job_result_fallback.json");

        assertEquals(JobOutcome.FALLBACK, worker().runOnce().outcomeOf("R1"));
        assertEquals(SimulationStatus.FALLBACK, row("R1").status());
        assertEquals(100, row("R1").progress());
        JsonNode pub = PLAIN.readTree(results.findBySimulationId("R1").orElseThrow().publicResultJson());
        assertEquals("FALLBACK", pub.get("status").asString());
        assertEquals("mock_fallback_1.3", pub.get("executed_model_version").asString());
        assertEquals("PRIMARY_MODEL_UNAVAILABLE", pub.get("fallback_reason_code").asString());
        assertEquals(27, pub.size());
    }

    @Test
    @DisplayName("재기동 후 복구: 이전 worker가 SAVE_RESULT 대기 중 죽었어도 같은 ai_job_id로 I04 → I05 → 완료")
    void recoveryAfterRestart() {
        insertRunnable("R1", SimulationStatus.RUNNING, 99, SimulationStep.SAVE_RESULT, null, null, DispatchState.POLLING, "JOB_R1");
        alignSubmission("R1");
        assertEquals(JobOutcome.COMPLETED, worker().runOnce().outcomeOf("R1"));
        assertEquals(0, ai.creates("R1"), "no new AI job");
        assertEquals(1, ai.results("JOB_R1"));
        assertEquals(SimulationStatus.COMPLETED, row("R1").status());
    }

    @Test
    @DisplayName("실제 B1 FixtureInternalAiClient + EnvelopeAiResultValidator로 접수부터 완료까지")
    void fixtureClientEndToEnd() {
        insertQueued("R1");
        alignSubmission("R1");
        Map<String, Object> prediction = aiResult("R1", "17_internal_job_result.json").prediction();
        SimulationWorker w = worker(new FixtureInternalAiClient(() -> prediction));

        assertEquals(JobOutcome.DISPATCHED, w.runOnce().outcomeOf("R1"));
        setNextAttemptAt("R1", "-1 second");
        assertEquals(JobOutcome.COMPLETED, w.runOnce().outcomeOf("R1"));
        assertEquals(SimulationStatus.COMPLETED, row("R1").status());
        assertEquals(expectedPublic("R1", "COMPLETED"),
                PLAIN.readTree(results.findBySimulationId("R1").orElseThrow().publicResultJson()));
    }

    // ---------------- 대기·재시도 ----------------

    @Test
    @DisplayName("I05 409 RESULT_NOT_READY(B1: code=AI_UNAVAILABLE, aiCode=RESULT_NOT_READY, retryable=true): "
            + "RUNNING·SAVE_RESULT·99로 정상 대기(attempts 그대로), 다음 폴링에서 완료")
    void resultNotReadyThenCompleted() {
        insertPollingJob("R1");
        ai.onResult = id -> {
            throw resultNotReady();
        };
        assertEquals(JobOutcome.WAITING_FOR_RESULT, worker().runOnce().outcomeOf("R1"));
        assertEquals(SimulationStatus.RUNNING, row("R1").status());
        assertEquals(99, row("R1").progress());
        assertEquals(SimulationStep.SAVE_RESULT, row("R1").currentStep());
        assertEquals(0, row("R1").attempts());
        assertNull(row("R1").errorJson(), "RESULT_NOT_READY is not published");
        assertNoResult("R1");

        ai.onResult = id -> aiResult("R1", "17_internal_job_result.json");
        setNextAttemptAt("R1", "-1 second");
        assertEquals(JobOutcome.COMPLETED, worker().runOnce().outcomeOf("R1"));
    }

    @Test
    @DisplayName("[O-10] I05 409 RESULT_NOT_READY 반복: 매번 schedulePoll(재시도 예약 아님), attempts 0 유지, 횟수 제한 없음. "
            + "deadline이 지나면 FAILED+AI_TIMEOUT(SAVE_RESULT). 앱 시계는 고정(Clock.fixed), deadline은 DB 시계")
    void resultNotReadyPollsUntilDeadline() {
        insertPollingJob("R1");
        ai.onResult = id -> {
            throw resultNotReady();
        };
        // 앱 시계를 접수 시각(deadline보다 앞)으로 고정: claim 직후 앱 시계 사전 확인이 아니라 폴링 예약의 DB deadline 판정을 거친다.
        Clock fixed = Clock.fixed(row("R1").createdAt(), java.time.ZoneOffset.UTC);
        SimulationWorker w = worker(ai, fixed);

        for (int poll = 1; poll <= 5; poll++) {
            assertEquals(JobOutcome.WAITING_FOR_RESULT, w.runOnce().outcomeOf("R1"), "poll " + poll);
            SimulationRow now = row("R1");
            assertEquals(SimulationStatus.RUNNING, now.status());
            assertEquals(SimulationStep.SAVE_RESULT, now.currentStep());
            assertEquals(99, now.progress());
            assertEquals(DispatchState.POLLING, now.dispatchState());
            assertEquals(0, now.attempts(), "polling, not a retry");
            assertNull(now.leaseUntil());
            assertEquals(poll, hookedSimulations.schedulePolls.get());
            assertEquals(0, hookedSimulations.scheduleRetries.get());
            assertEquals(poll, ai.results("JOB_R1"));
            setNextAttemptAt("R1", "-1 second");
        }
        assertNoResult("R1");

        setDeadline("R1", "-1 second");
        assertEquals(JobOutcome.DEADLINE_FAILED, w.runOnce().outcomeOf("R1"));
        assertEquals(6, ai.results("JOB_R1"), "I05 was called; the deadline was found when scheduling the next poll");
        assertEquals(6, hookedSimulations.schedulePolls.get());
        assertEquals(0, hookedSimulations.scheduleRetries.get());
        SimulationRow failed = row("R1");
        assertEquals(SimulationStatus.FAILED, failed.status());
        assertEquals("AI_TIMEOUT", errorCode("R1"));
        assertEquals(SimulationStep.SAVE_RESULT, failed.failedStep());
        assertEquals(99, failed.progress());
        assertEquals(0, failed.attempts());
        assertEquals(DispatchState.DONE, failed.dispatchState());
        assertNoResult("R1");
    }

    @Test
    @DisplayName("[O-10] I05 409 RESULT_NOT_READY 외 코드(B1: code=AI_RESPONSE_INVALID, retryable=false): 대기·재시도 없이 "
            + "FAILED+AI_RESPONSE_INVALID(SAVE_RESULT)")
    void otherI05ConflictFails() {
        insertPollingJob("R1");
        ai.onResult = id -> {
            throw new AiClientException(ApiErrorCode.AI_RESPONSE_INVALID, "IDEMPOTENCY_CONFLICT", false,
                    "I05 HTTP 409 IDEMPOTENCY_CONFLICT", null);
        };
        assertEquals(JobOutcome.FAILED, worker().runOnce().outcomeOf("R1"));
        SimulationRow failed = row("R1");
        assertEquals(SimulationStatus.FAILED, failed.status());
        assertEquals("AI_RESPONSE_INVALID", errorCode("R1"));
        assertEquals(SimulationStep.SAVE_RESULT, failed.failedStep());
        assertEquals(99, failed.progress());
        assertEquals(0, failed.attempts());
        assertEquals(0, hookedSimulations.schedulePolls.get());
        assertEquals(0, hookedSimulations.scheduleRetries.get());
        assertEquals(1, ai.results("JOB_R1"));
        assertNoResult("R1");
    }

    @Test
    @DisplayName("I05 일시 장애(retryable): 재시도 예약(attempts 1), 결과 없음, 공개 완료 없음")
    void transientI05FailureRetries() {
        insertPollingJob("R1");
        ai.onResult = id -> {
            throw new AiClientException(ApiErrorCode.AI_UNAVAILABLE, null, true, "connection reset", null);
        };
        assertEquals(JobOutcome.RETRY_SCHEDULED, worker().runOnce().outcomeOf("R1"));
        assertEquals(1, row("R1").attempts());
        assertEquals(SimulationStatus.RUNNING, row("R1").status());
        assertNoResult("R1");
    }

    // ---------------- 검증 실패 ----------------

    @Test
    @DisplayName("검증 실패(다른 simulation_id): 결과를 고치거나 저장하지 않고 FAILED+AI_RESPONSE_INVALID(SAVE_RESULT, progress 99 보존)")
    void invalidResultRejected() {
        insertPollingJob("R1");
        ai.onResult = id -> aiResult("OTHER", "17_internal_job_result.json");
        assertEquals(JobOutcome.FAILED, worker().runOnce().outcomeOf("R1"));
        assertEquals("AI_RESPONSE_INVALID", errorCode("R1"));
        assertEquals(SimulationStep.SAVE_RESULT, row("R1").failedStep());
        assertEquals(99, row("R1").progress());
        assertNoResult("R1");
    }

    @Test
    @DisplayName("허용되지 않은 FALLBACK(I02 대체 모델 목록이 빔): FAILED+AI_RESPONSE_INVALID, 결과 없음")
    void fallbackNotAllowedRejected() {
        insertPollingJob("R1");
        db.jdbc.getJdbcTemplate().update("UPDATE simulation SET fallback_model_versions_jsonb = '[]' WHERE simulation_id = 'R1'");
        ai.onResult = id -> aiResult("R1", "26_internal_job_result_fallback.json");
        assertEquals(JobOutcome.FAILED, worker().runOnce().outcomeOf("R1"));
        assertEquals("AI_RESPONSE_INVALID", errorCode("R1"));
        assertNoResult("R1");
    }

    @Test
    @DisplayName("검증기가 잘못된 입력에서 ClassCastException·NPE를 던져도 AI_RESPONSE_INVALID로 한 번에 종료(무한 재시도 없음)")
    void validatorExceptionsClassifiedAsInvalid() {
        insertPollingJob("R1");
        JobResult good = aiResult("R1", "17_internal_job_result.json");
        Map<String, Object> broken = new HashMap<>(good.prediction());
        broken.put("weekly_predictions", "not-a-list");   // EnvelopeAiResultValidator가 List로 캐스팅
        ai.onResult = id -> new JobResult(good.aiJobId(), good.simulationId(), good.status(), good.dataMode(),
                good.forecastOrigin(), broken);
        assertEquals(JobOutcome.FAILED, worker().runOnce().outcomeOf("R1"));
        assertEquals("AI_RESPONSE_INVALID", errorCode("R1"));
        assertEquals(0, row("R1").attempts());
        assertEquals(1, ai.results("JOB_R1"));

        insertPollingJob("R2");
        ai.onResult = id -> aiResult("R2", "17_internal_job_result.json");
        validatorBehaviour = (e, r) -> {
            throw new NullPointerException("validator bug");
        };
        assertEquals(JobOutcome.FAILED, worker().runOnce().outcomeOf("R2"));
        assertEquals("AI_RESPONSE_INVALID", errorCode("R2"));
        assertNoResult("R1");
        assertNoResult("R2");
    }

    @Test
    @DisplayName("검증기는 통과했지만 prediction이 계약 구조가 아님(추가 키): FAILED+AI_RESPONSE_INVALID, 결과 없음")
    void contractShapeCheckedBeforeSaving() {
        insertPollingJob("R1");
        JobResult good = aiResult("R1", "17_internal_job_result.json");
        Map<String, Object> extra = new HashMap<>(good.prediction());
        extra.put("debug_info", "internal");
        ai.onResult = id -> new JobResult(good.aiJobId(), good.simulationId(), good.status(), good.dataMode(),
                good.forecastOrigin(), extra);
        assertEquals(JobOutcome.FAILED, worker().runOnce().outcomeOf("R1"));
        assertEquals("AI_RESPONSE_INVALID", errorCode("R1"));
        assertNoResult("R1");
    }

    // ---------------- 원자성·롤백 ----------------

    @Test
    @DisplayName("결과 INSERT가 DB 오류로 실패: 전체 롤백(결과 없음·완료 아님), AI 오류로 분류하지 않고 재시도 → 같은 Job 재조회로 완료")
    void insertFailureRollsBackAndRetries() {
        insertPollingJob("R1");
        AtomicBoolean failOnce = new AtomicBoolean(true);
        hookedResults.beforeInsert = () -> {
            if (failOnce.getAndSet(false)) {
                throw new DataAccessResourceFailureException("simulated connection loss");
            }
        };
        assertEquals(JobOutcome.RESULT_SAVE_RETRY, worker().runOnce().outcomeOf("R1"));
        SimulationRow afterFailure = row("R1");
        assertEquals(SimulationStatus.RUNNING, afterFailure.status());
        assertEquals(SimulationStep.SAVE_RESULT, afterFailure.currentStep());
        assertEquals(99, afterFailure.progress());
        assertNull(afterFailure.errorJson(), "DB failure is not an AI error");
        assertEquals(1, afterFailure.attempts());
        assertNoResult("R1");

        setNextAttemptAt("R1", "-1 second");
        assertEquals(JobOutcome.COMPLETED, worker().runOnce().outcomeOf("R1"));
        assertEquals(2, ai.results("JOB_R1"), "same job fetched again");
        assertEquals(0, ai.creates("R1"), "no new AI job");
        assertTrue(results.findBySimulationId("R1").isPresent());
    }

    @Test
    @DisplayName("결과 INSERT 뒤 완료 UPDATE가 0건(그 사이 다른 세션이 version 변경): INSERT까지 롤백, OWNERSHIP_LOST")
    void zeroRowUpdateRollsBackInsert() {
        insertPollingJob("R1");
        hookedResults.afterInsert = () -> {
            // 별도 물리 연결(auto-commit)에서 version을 바꾼다. 결과 INSERT의 FK 잠금(KEY SHARE)과 충돌하지 않는다.
            try (Connection c = db.dataSource.getConnection(); Statement st = c.createStatement()) {
                st.executeUpdate("UPDATE simulation SET version = version + 1 WHERE simulation_id = 'R1'");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        assertEquals(JobOutcome.OWNERSHIP_LOST, worker().runOnce().outcomeOf("R1"));
        assertNoResult("R1");
        assertEquals(SimulationStatus.RUNNING, row("R1").status());
    }

    @Test
    @DisplayName("커밋 전에는 다른 세션에 결과 행·완료 상태가 보이지 않고, 커밋 후 둘 다 함께 보인다")
    void resultAndCompletionVisibleOnlyAfterCommit() throws Exception {
        insertPollingJob("R1");
        CountDownLatch afterInsert = new CountDownLatch(1);
        CountDownLatch afterComplete = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        hookedResults.afterInsert = () -> {
            afterInsert.countDown();
            await(release);
        };
        CountDownLatch release2 = new CountDownLatch(1);
        hookedSimulations.afterComplete = () -> {
            afterComplete.countDown();
            await(release2);
        };
        Future<TickResult> tick = pool.submit(worker()::runOnce);

        assertTrue(afterInsert.await(20, TimeUnit.SECONDS));
        assertEquals(0, db.count("simulation_result"), "inserted but uncommitted result must be invisible");
        assertEquals(SimulationStatus.RUNNING, row("R1").status());
        release.countDown();

        assertTrue(afterComplete.await(20, TimeUnit.SECONDS));
        assertEquals(0, db.count("simulation_result"), "still uncommitted");
        assertEquals(SimulationStatus.RUNNING, row("R1").status(), "completion not visible before commit");
        release2.countDown();

        assertEquals(JobOutcome.COMPLETED, tick.get(30, TimeUnit.SECONDS).outcomeOf("R1"));
        assertEquals(1, db.count("simulation_result"));
        assertEquals(SimulationStatus.COMPLETED, row("R1").status());
    }

    // ---------------- 소유권·deadline·종료 ----------------

    @Test
    @DisplayName("I05 호출 중 lease를 잃은 늦은 worker의 결과는 저장되지 않는다(INSERT 롤백)")
    void lateWorkerResultDiscarded() throws Exception {
        insertPollingJob("R1");
        CountDownLatch inI05 = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.onResult = id -> {
            inI05.countDown();
            await(release);
            return aiResult("R1", "17_internal_job_result.json");
        };
        Future<TickResult> late = pool.submit(worker()::runOnce);
        assertTrue(inI05.await(20, TimeUnit.SECONDS));
        expireLease("R1");
        SimulationRow byB = simulations.claim(1, LEASE).get(0);
        release.countDown();

        assertEquals(JobOutcome.OWNERSHIP_LOST, late.get(30, TimeUnit.SECONDS).outcomeOf("R1"));
        assertNoResult("R1");
        assertEquals(byB.version(), row("R1").version());
        assertEquals(SimulationStatus.RUNNING, row("R1").status());
    }

    @Test
    @DisplayName("다른 worker가 먼저 완료했으면 늦은 worker의 결과 INSERT는 PK 중복 → 분석 후 손을 뗌, 먼저 저장된 결과 유지")
    void duplicateAfterOtherWorkerCompleted() throws Exception {
        insertPollingJob("R1");
        CountDownLatch inI05 = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.onResult = id -> {
            inI05.countDown();
            await(release);
            return aiResult("R1", "17_internal_job_result.json");
        };
        Future<TickResult> late = pool.submit(worker()::runOnce);
        assertTrue(inI05.await(20, TimeUnit.SECONDS));

        expireLease("R1");
        SimulationRow byB = simulations.claim(1, LEASE).get(0);
        db.tx.executeWithoutResult(s -> {   // worker B가 먼저 결과를 저장하고 완료
            results.insert(new SimulationResultRow("R1", "{\"by\":\"B\"}", "{\"by\":\"B\"}", Instant.now()));
            assertTrue(simulations.completeOwned("R1", byB.version(), SimulationStatus.COMPLETED, Instant.now()).applied());
        });
        release.countDown();

        assertEquals(JobOutcome.OWNERSHIP_LOST, late.get(30, TimeUnit.SECONDS).outcomeOf("R1"));
        assertJsonEquals("{\"by\":\"B\"}", results.findBySimulationId("R1").orElseThrow().publicResultJson());
        assertEquals(SimulationStatus.COMPLETED, row("R1").status());
    }

    @Test
    @DisplayName("비종료인데 결과 행이 이미 있으면(불변식 위반) 성공으로 처리하지 않고 아무것도 덮어쓰지 않는다")
    void duplicateWithBrokenInvariantNotTreatedAsSuccess() {
        insertPollingJob("R1");
        results.insert(new SimulationResultRow("R1", "{\"stale\":true}", "{\"stale\":true}", Instant.now()));
        assertEquals(JobOutcome.ERROR, worker().runOnce().outcomeOf("R1"));
        assertEquals(SimulationStatus.RUNNING, row("R1").status());
        assertJsonEquals("{\"stale\":true}", results.findBySimulationId("R1").orElseThrow().publicResultJson());
    }

    @Test
    @DisplayName("I05 중에 deadline이 지나면 완료하지 않고(INSERT 롤백) FAILED+AI_TIMEOUT, 실패 단계 SAVE_RESULT")
    void deadlinePassedDuringI05() throws Exception {
        insertPollingJob("R1");
        CountDownLatch inI05 = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.onResult = id -> {
            inI05.countDown();
            await(release);
            return aiResult("R1", "17_internal_job_result.json");
        };
        Future<TickResult> tick = pool.submit(worker()::runOnce);
        assertTrue(inI05.await(20, TimeUnit.SECONDS));
        setDeadline("R1", "-1 minute");
        release.countDown();

        assertEquals(JobOutcome.DEADLINE_FAILED, tick.get(30, TimeUnit.SECONDS).outcomeOf("R1"));
        assertEquals(SimulationStatus.FAILED, row("R1").status());
        assertEquals("AI_TIMEOUT", errorCode("R1"));
        assertEquals(SimulationStep.SAVE_RESULT, row("R1").failedStep());
        assertEquals(99, row("R1").progress());
        assertNoResult("R1");
    }

    @Test
    @DisplayName("완료 후 불변: 다시 claim·AI 호출 없음, 완료 전환 재시도 NOT_OWNED, 저장된 결과 그대로")
    void completedIsTerminal() {
        insertPollingJob("R1");
        assertEquals(JobOutcome.COMPLETED, worker().runOnce().outcomeOf("R1"));
        setNextAttemptAt("R1", "-1 second");   // 예정 시각과 무관하게 종료 작업은 claim되지 않아야 한다
        SimulationRow done = row("R1");
        String savedJson = results.findBySimulationId("R1").orElseThrow().publicResultJson();
        int calls = ai.totalCalls();

        assertTrue(worker().runOnce().jobs().isEmpty());
        assertEquals(calls, ai.totalCalls());
        assertFalse(simulations.completeOwned("R1", done.version(), SimulationStatus.FALLBACK, Instant.now()).applied());
        assertEquals(done, row("R1"));
        assertEquals(savedJson, results.findBySimulationId("R1").orElseThrow().publicResultJson());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("test latch timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
