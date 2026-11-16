package com.whatif.simulation.admission;

import com.whatif.aiclient.dto.AiDtos.JobRequest;
import com.whatif.aiclient.dto.AiDtos.ValidateResponse;
import com.whatif.common.DataMode;
import com.whatif.common.Issue;
import com.whatif.common.error.ApiErrorCode;
import com.whatif.common.error.ApiException;
import com.whatif.common.hash.CanonicalHasher;
import com.whatif.facility.api.FacilitySnapshot;
import com.whatif.scenario.api.ValidationOutcome;
import com.whatif.scenario.model.NormalizedScenario;
import com.whatif.scenario.model.ScenarioInput;
import com.whatif.simulation.domain.plan.Plan;
import com.whatif.simulation.domain.plan.PlanState;
import com.whatif.simulation.domain.simulation.DispatchState;
import com.whatif.simulation.domain.simulation.SimulationStatus;
import com.whatif.simulation.persistence.PlanRepository;
import com.whatif.simulation.persistence.PlanRow;
import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationRow;
import com.whatif.simulation.validation.AiPrecheck;
import com.whatif.simulation.validation.ForecastOriginPolicy;
import com.whatif.simulation.validation.PreparedScenario;
import com.whatif.simulation.validation.ScenarioPreparer;
import com.whatif.simulation.worker.AiJson;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * P06 POST /api/v1/simulations (CONTRACT 2·3·4장).
 *
 * <p>순서(CONTRACT 3장 key 검사 순서 항목): Idempotency-Key 형식 → B1 정규화(형식 400) → 정규화 Public body 해시 → <b>기존 key 확인</b>
 * (같은 해시 = 최초 202 재사용, 다른 해시 = 409) → 시설·Plan·속성(404·409·422) → SEALED Plan 409 → 업무 오류·미지원 시설 422
 * → I02 재검증(502·504, 예측 불가 422) → <b>DB 트랜잭션</b>(key 재확인 → Plan 생성/DRAFT 봉인 → Simulation QUEUED + 최초 202 저장).
 * I02 호출 중에는 트랜잭션이 없다. 거절된 요청은 아무것도 저장하지 않으므로 key를 소비하지 않는다.
 *
 * <p>동시성: 같은 key는 uq_simulation_idempotency_key, 같은 Plan은 DRAFT 조건부 봉인(sealIfDraft)이 한 건만 통과시킨다.
 * 충돌한 트랜잭션은 롤백한 뒤(별도 문장, auto-commit) 저장된 해시·응답을 다시 읽어 202 재사용 / 409를 정한다.
 */
public final class SimulationAdmissionService {

    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_-]{8,100}$");
    static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final ScenarioPreparer preparer;
    private final AiPrecheck precheck;
    private final ForecastOriginPolicy policy;
    private final CanonicalHasher hasher;
    private final PlanRepository plans;
    private final SimulationRepository simulations;
    private final TransactionTemplate tx;
    private final AdmissionSettings settings;
    private final Clock clock;
    private final AiJson aiJson = new AiJson();
    private final JsonMapper json = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();

    public SimulationAdmissionService(ScenarioPreparer preparer, AiPrecheck precheck, ForecastOriginPolicy policy,
                                      CanonicalHasher hasher, PlanRepository plans, SimulationRepository simulations,
                                      TransactionTemplate tx, AdmissionSettings settings, Clock clock) {
        this.preparer = Objects.requireNonNull(preparer, "preparer");
        this.precheck = Objects.requireNonNull(precheck, "precheck");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.plans = Objects.requireNonNull(plans, "plans");
        this.simulations = Objects.requireNonNull(simulations, "simulations");
        this.tx = Objects.requireNonNull(tx, "tx");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public SimulationAccepted admit(String idempotencyKey, ScenarioInput input, String requestId) {
        if (idempotencyKey == null || !IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw new ApiException(ApiErrorCode.VALIDATION_ERROR, ApiErrorCode.VALIDATION_ERROR.name(),
                    IDEMPOTENCY_HEADER, Map.of());
        }
        ValidationOutcome outcome = preparer.normalize(input);
        Map<String, Object> publicBody = publicBody(outcome.normalized(), input);
        String hash = hasher.sha256Hex(publicBody);

        // CONTRACT 3장 key 검사 순서 항목: 이미 접수된 key는 Plan 소비·AI 재검증보다 먼저 본다.
        Optional<SimulationAccepted> earlier = replayOrConflict(idempotencyKey, hash);
        if (earlier.isPresent()) {
            return earlier.get();
        }

        PreparedScenario prepared = preparer.resolve(input, outcome);
        if (prepared.plan().map(p -> p.state() == PlanState.SEALED).orElse(false)) {
            throw planAlreadyUsed();
        }
        if (!prepared.businessIssues().isEmpty()) {
            throw rejected(ApiErrorCode.INVALID_SCENARIO, null, prepared.businessIssues());
        }
        if (!prepared.facility().supported()) {
            throw rejected(ApiErrorCode.UNSUPPORTED_FACILITY, "facility_id", List.of());
        }

        LocalDate forecastOrigin = policy.forecastOrigin();
        DataMode dataMode = policy.dataMode();
        ValidateResponse ai = precheck.validate(prepared, forecastOrigin, dataMode, requestId);
        rejectIfNotAccepted(ai);

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Admission admission = build(idempotencyKey, hash, requestId, publicBody, prepared, ai, forecastOrigin, dataMode, now);
        try {
            SimulationAccepted accepted = tx.execute(status -> store(admission));
            return Objects.requireNonNull(accepted, "admission transaction returned null");
        } catch (DuplicateKeyException e) {
            // 트랜잭션은 이미 롤백됨. 경쟁에서 이긴 요청이 저장한 해시·응답으로 판정한다.
            return replayOrConflict(idempotencyKey, hash).orElseThrow(() -> {
                if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("uq_simulation_plan_id")) {
                    return planAlreadyUsed();
                }
                return e;
            });
        }
    }

    /** 트랜잭션 안: key 재확인 → Plan 확정 → Simulation INSERT. 예외(ApiException 포함)가 나면 전체 롤백. */
    private SimulationAccepted store(Admission a) {
        Optional<SimulationAccepted> earlier = replayOrConflict(a.row().idempotencyKey(), a.row().publicRequestHash());
        if (earlier.isPresent()) {
            return earlier.get();
        }
        if (a.newPlan() != null) {
            plans.insert(a.newPlan());
        } else if (!plans.sealIfDraft(a.row().planId(), a.scenarioJson(), a.row().createdAt())) {
            // 다른 요청이 먼저 봉인했다(행 잠금을 기다린 뒤 0건). 같은 key의 동시 재전송이면 그 응답을 쓴다.
            return replayOrConflict(a.row().idempotencyKey(), a.row().publicRequestHash())
                    .orElseThrow(SimulationAdmissionService::planAlreadyUsed);
        }
        simulations.insert(a.row());
        return a.accepted();
    }

    /** 같은 key가 이미 있으면: 같은 해시 → 최초 202 응답, 다른 해시 → 409 IDEMPOTENCY_CONFLICT. 없으면 empty. */
    private Optional<SimulationAccepted> replayOrConflict(String idempotencyKey, String hash) {
        Optional<SimulationRow> existing = simulations.findByIdempotencyKey(idempotencyKey);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        if (!existing.get().publicRequestHash().equals(hash)) {
            throw new ApiException(ApiErrorCode.IDEMPOTENCY_CONFLICT);
        }
        return Optional.of(json.readValue(existing.get().acceptedResponseJson(), SimulationAccepted.class));
    }

    /**
     * 정규화된 전체 Public body(CONTRACT 3장 요청 해시 항목): B1 정규화 Scenario JSON 트리 + Plan 메타(plan_id·plan_version, 보낸 경우).
     * 서버가 정하는 값(forecast_origin·data_mode·시각)과 DB 상태는 넣지 않는다 → 재전송해도 해시가 같다.
     */
    private static Map<String, Object> publicBody(NormalizedScenario scenario, ScenarioInput input) {
        Map<String, Object> body = new LinkedHashMap<>(scenario.toJsonTree());
        if (input.planId() != null) {
            body.put("plan_id", input.planId());
            body.put("plan_version", input.planVersion());
        }
        return body;
    }

    /** I02 재검증 결과가 접수 불가면 422. 예측 불가 코드는 AI issue 중 422 계열 공개 코드, 없으면 INVALID_SCENARIO. */
    private static void rejectIfNotAccepted(ValidateResponse ai) {
        if (!ai.facilitySupported()) {
            throw rejected(ApiErrorCode.UNSUPPORTED_FACILITY, "facility_id", ai.issues());
        }
        if (!ai.predictable() || !ai.issues().isEmpty()) {
            ApiErrorCode code = ai.issues().stream()
                    .map(i -> publicCode(i.code()))
                    .filter(c -> c != null && c.httpStatus() == 422)
                    .findFirst().orElse(ApiErrorCode.INVALID_SCENARIO);
            throw rejected(code, null, ai.issues());
        }
    }

    private static ApiErrorCode publicCode(String code) {
        try {
            return code == null ? null : ApiErrorCode.valueOf(code);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static ApiException rejected(ApiErrorCode code, String field, List<Issue> issues) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Issue i : issues) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", i.code());
            m.put("message", i.message());
            m.put("field", i.field());
            list.add(m);
        }
        return new ApiException(code, code.name(), field, issues.isEmpty() ? Map.of() : Map.of("issues", list));
    }

    private static ApiException planAlreadyUsed() {
        return new ApiException(ApiErrorCode.PLAN_ALREADY_USED, ApiErrorCode.PLAN_ALREADY_USED.name(), "plan_id", Map.of());
    }

    // ---------------- 저장할 값 ----------------

    private record Admission(PlanRow newPlan, String scenarioJson, SimulationRow row, SimulationAccepted accepted) {
    }

    private Admission build(String idempotencyKey, String hash, String requestId, Map<String, Object> publicBody,
                            PreparedScenario prepared, ValidateResponse ai, LocalDate forecastOrigin, DataMode dataMode,
                            Instant now) {
        NormalizedScenario scenario = prepared.normalized();
        String simulationId = newId("SIM_");
        String scenarioJson = json.writeValueAsString(scenario.toJsonTree());

        PlanRow newPlan = null;
        String planId;
        if (prepared.plan().isPresent()) {
            planId = prepared.plan().get().planId();   // DRAFT → 트랜잭션에서 조건부 봉인
        } else {
            planId = newId("PLN_");                     // P04 없이: 새 SEALED Plan(원문·사전 NULL, 후보 [])
            newPlan = new PlanRow(planId, Plan.VERSION, PlanState.SEALED, null, "[]", null, scenarioJson, now, now);
        }

        SimulationAccepted accepted = new SimulationAccepted(simulationId, planId, SimulationStatus.QUEUED.name(),
                dataMode.name(), forecastOrigin.toString(), settings.pollAfterMs(),
                "/api/v1/simulations/" + simulationId + "/status", "/api/v1/simulations/" + simulationId + "/result",
                OffsetDateTime.ofInstant(now, ForecastOriginPolicy.SEOUL).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));

        JobRequest aiRequest = new JobRequest(simulationId, forecastOrigin, ai.dataSnapshotId(), ai.modelVersion(), dataMode,
                scenario, prepared.confirmedAttributes());

        SimulationRow row = new SimulationRow(simulationId, planId, idempotencyKey, hash, requestId,
                hasher.canonicalJson(publicBody), json.writeValueAsString(facility(prepared.facility())),
                json.writeValueAsString(accepted), precheck.synchronous()?com.whatif.simulation.worker.SyncExecutionSnapshot.initial(aiJson.writeJobRequest(aiRequest),precheck.synchronousContract()):aiJson.writeJobRequest(aiRequest),
                json.writeValueAsString(ai.fallbackModelVersions()),
                null, dataMode, forecastOrigin, ai.dataSnapshotId(), ai.modelVersion(),
                SimulationStatus.QUEUED, 0, null, null, null,
                now, now, now.plus(settings.deadline()),
                DispatchState.PENDING, 0, now, null, 0L);
        return new Admission(newPlan, scenarioJson, row, accepted);
    }

    /** openapi Facility 8개 키(결과 plan.facility의 원본). supported는 B1 내부 판정이라 넣지 않는다. */
    private static Map<String, Object> facility(FacilitySnapshot f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("facility_id", f.facilityId());
        m.put("name", f.name());
        m.put("facility_type", f.facilityType().name());
        m.put("region", f.region());
        m.put("address", f.address());
        m.put("lat", f.lat());
        m.put("lon", f.lon());
        m.put("indoor_outdoor", f.indoorOutdoor() == null ? null : f.indoorOutdoor().name());
        return m;
    }

    private static String newId(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
    }
}
