package com.whatif.wiring;

import com.whatif.aiclient.api.AiResultValidator;
import com.whatif.aiclient.api.InternalAiClient;
import com.whatif.aiclient.http.AiClientSettings;
import com.whatif.aiclient.http.HttpInternalAiClient;
import com.whatif.aiclient.stub.EnvelopeAiResultValidator;
import com.whatif.aiclient.stub.FixtureInternalAiClient;
import com.whatif.common.hash.CanonicalHasher;
import com.whatif.common.hash.Sha256CanonicalHasher;
import com.whatif.facility.api.FacilityCatalogGateway;
import com.whatif.facility.catalog.FacilityCatalog;
import com.whatif.facility.stub.InMemoryFacilityCatalog;
import com.whatif.facility.stub.InMemoryFacilityCatalogGateway;
import com.whatif.scenario.api.ScenarioValidator;
import com.whatif.scenario.stub.BasicScenarioValidator;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.nio.file.Path;
import com.whatif.common.DataMode;
import com.whatif.facility.catalog.RealFacilityCatalog;
import com.whatif.wiring.real.RealAiManifest;
import com.whatif.wiring.real.ManifestAiClient;
import com.whatif.aiclient.http.PythonSimulateClient;
import com.whatif.aiclient.http.SyncFailure;
import com.whatif.aiclient.dto.AiDtos;
import com.whatif.common.Issue;
import com.whatif.common.error.ApiErrorCode;
import java.util.List;

/**
 * B1 담당(backend/backend1/wiring). B1 인터페이스 5개의 Bean 조립. B2 코드는 인터페이스 타입으로만 주입받는다.
 * B2 app이 com.whatif 패키지를 스캔하면 자동으로 등록된다(@SpringBootApplication(scanBasePackages = "com.whatif")).
 * MOCK은 기존 fixture/http 흐름을 유지한다. REAL은 BAI-1.1.0과 로컬 Manifest를 검증한 뒤 Catalog/AI/결과검증기를 함께 선택한다.
 * 기동 시 AI 네트워크 호출은 하지 않는다. Spring Boot 4의 Jackson 3(tools.jackson.*)을 사용한다.
 */
@Configuration(proxyBeanMethods = false)
public class B1Beans {

    /** B1 내부(P02·P03용). B2는 쓰지 않는다. */
    @Bean FacilityCatalog facilityCatalog(RuntimeSelection selection) {
        return selection.real() ? new RealFacilityCatalog(selection.manifest().facilities()) : new InMemoryFacilityCatalog();
    }

    @Bean FacilityCatalogGateway facilityCatalogGateway(FacilityCatalog catalog) { return new InMemoryFacilityCatalogGateway(catalog); }

    @Bean ScenarioValidator scenarioValidator(RuntimeSelection selection) {
        return new BasicScenarioValidator(selection.client().equals("python-sync")
                ? com.whatif.scenario.api.ScenarioInputPolicy.standardPythonSync()
                : com.whatif.scenario.api.ScenarioInputPolicy.standard());
    }

    @Bean CanonicalHasher canonicalHasher() { return new Sha256CanonicalHasher(); }

    @Bean AiResultValidator aiResultValidator(RuntimeSelection selection) {
        return selection.real() ? new EnvelopeAiResultValidator(selection.manifest().supports()) : new EnvelopeAiResultValidator();
    }

    /**
     * whatif.ai.client(WHATIF_AI_CLIENT): fixture(기본) | http. 모르는 값이면 기동 실패.
     * http는 whatif.ai.base-url·internal-api-key(AI_BASE_URL·AI_INTERNAL_API_KEY)가 필요하고 키가 비어 있으면 기동 실패.
     */
    record RuntimeSelection(String client, boolean real, RealAiManifest manifest, AiClientSettings settings) { }

    @Bean RuntimeSelection runtimeSelection(Environment env) {
        String client = env.getProperty("whatif.ai.client", "fixture").trim();
        if (!List.of("fixture","http","python-sync").contains(client))
            throw new IllegalStateException("whatif.ai.client must be fixture, http or python-sync");
        DataMode mode;
        try { mode = DataMode.valueOf(env.getProperty("whatif.data-mode", "MOCK").trim()); }
        catch (IllegalArgumentException e) { throw new IllegalStateException("Invalid whatif.data-mode"); }
        String contract = env.getProperty("whatif.ai.contract", "legacy-1.3").trim();
        String manifestPath = env.getProperty("whatif.ai.manifest", "").trim();
        if (mode == DataMode.MOCK) {
            if(client.equals("python-sync"))throw new IllegalStateException("python-sync requires REAL");
            if (!contract.equals("legacy-1.3") || !manifestPath.isEmpty())
                throw new IllegalStateException("MOCK must not select a REAL contract or manifest");
            return new RuntimeSelection(client, false, null, client.equals("http") ? aiClientSettings(env) : null);
        }
        boolean sync=client.equals("python-sync");
        if ((!sync&&!client.equals("http")) || !(sync?contract.equals("PYTHON-SIMULATE-1.0-COMPAT"):contract.equals("BAI-1.1.0")) || manifestPath.isEmpty())
            throw new IllegalStateException("REAL requires http, BAI-1.1.0 and a local manifest");
        if(contract.equals("PYTHON-SIMULATE-1.0-COMPAT")&&!env.getProperty("whatif.ai.sync-compatibility-reviewed",Boolean.class,false))
            throw new IllegalStateException("Python rounded compatibility requires explicit review acknowledgement");
        if (env.getProperty("whatif.worker.i03-resend-allowed", Boolean.class, false))
            throw new IllegalStateException("Phase2 REAL requires i03-resend-allowed=false");
        AiClientSettings settings = aiClientSettings(env);
        URI url = settings.baseUrl();
        String host = url.getHost();
        if (host == null || url.getUserInfo() != null || url.getQuery() != null || url.getFragment() != null)
            throw new IllegalStateException("REAL AI URL must have a host and no credentials/query/fragment");
        boolean loopback = host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1") || host.equals("[::1]") || host.equals("::1");
        if(sync&&!loopback)throw new IllegalStateException("Unauthenticated Python sync requires a dedicated loopback endpoint");
        if (!loopback && !url.getScheme().equals("https"))
            throw new IllegalStateException("Non-loopback REAL AI URL requires HTTPS");
        Duration lease = duration(env, "whatif.worker.lease", Duration.ofSeconds(30));
        if (!sync && settings.connectTimeout().plus(settings.readTimeout()).compareTo(lease) >= 0)
            throw new IllegalStateException("REAL HTTP request budget must be shorter than Worker lease");
        RealAiManifest manifest = RealAiManifest.load(Path.of(manifestPath));
        return new RuntimeSelection(client, true, manifest, settings);
    }

    @Bean InternalAiClient internalAiClient(RuntimeSelection selection,Environment environment,org.springframework.beans.factory.ObjectProvider<com.whatif.aiclient.http.InterviewCallLedger> ledgers) {
        if(selection.client().equals("python-sync")){
            boolean compat=environment.getProperty("whatif.ai.contract","").equals("PYTHON-SIMULATE-1.0-COMPAT");
            RealAiManifest manifest=selection.manifest();var validator=new EnvelopeAiResultValidator(manifest.supports());
            var client=new PythonSimulateClient(selection.settings(),request->{
                String rejection=manifest.rejection(request.simulationRequest(),request.forecastOrigin());
                if(request.dataMode()!=DataMode.REAL || !request.confirmedAttributes().isEmpty())rejection="OUT_OF_SUPPORTED_RANGE";
                var inputs=new java.util.ArrayList<AiDtos.InputApplication>();
                for(String field:List.of("facility_id","start_date","end_date","event_type","operating_schedule","program_name","description","fee","target_audience","indoor_outdoor","confirmed_attributes"))
                    inputs.add(new AiDtos.InputApplication(field,field.equals("operating_schedule")?"PARTIALLY_APPLIED":List.of("facility_id","start_date","end_date","event_type").contains(field)?"APPLIED":"STORED",field.equals("operating_schedule")?"DAILY_GRAIN_ONLY":"LOCAL_MANIFEST_PRECHECK_ONLY"));
                // Same as ManifestAiClient (A안): a period/as-of rejection is not a facility rejection.
                boolean facilitySupported=rejection==null||(request.simulationRequest()!=null&&manifest.capabilities().containsKey(request.simulationRequest().facilityId()));
                return new AiDtos.ValidateResponse(facilitySupported,rejection==null,manifest.snapshotId(),manifest.modelVersion(),List.of(),inputs,List.of(),
                        rejection==null?List.of():List.of(new Issue(rejection,"시설 또는 입력 조건이 로컬 Manifest 지원 범위 밖입니다.","simulation_request")),DataMode.REAL);
            },(expected,prediction)->{
                if(!manifest.modelVersion().equals(expected.modelVersion())||!manifest.snapshotId().equals(expected.dataSnapshotId()))throw new SyncFailure(ApiErrorCode.AI_RESPONSE_INVALID,false);
                if(compat)com.whatif.aiclient.model.PythonSyncCompatibility.validate(expected,prediction,manifest.supports());
                else if(!manifest.matchesFeatureRuns(prediction.get("scenario_runs"))||!manifest.matchesSourceCutoffs(prediction.get("source_cutoffs"))
                        || !validator.checkSynchronous(expected,prediction).ok())throw new SyncFailure(ApiErrorCode.AI_RESPONSE_INVALID,false);
            },compat,environment.getProperty("whatif.ai.python-insights-enabled",Boolean.class,false));
            String interviewBase=environment.getProperty("whatif.ai.interview-base-url","").trim();
            if(environment.getProperty("whatif.ai.openai-interview-enabled",Boolean.class,false)){
                if(!interviewBase.isEmpty())throw new IllegalArgumentException("Select one interview provider");
                client.withInterviews(com.whatif.aiclient.http.OpenAiInterviewSettings.create(
                        name->environment.getProperty("whatif.ai.openai-interview."+name),
                        record->org.slf4j.LoggerFactory.getLogger("cultureplus.interview.usage").info("Interview usage {}",record)).withLedger(ledgers.getObject()));
            }
            if(!interviewBase.isEmpty())client.withInterviews(new com.whatif.aiclient.http.PythonInterviewGateway(URI.create(interviewBase),selection.settings().baseUrl(),Duration.ofSeconds(20)));
            return client;
        }
        if (selection.real())
            return new ManifestAiClient(HttpInternalAiClient.bai11(selection.settings()), selection.manifest());
        if (selection.client().equals("fixture")) {
            Map<String, Object> prediction = loadMockPrediction();
            return new FixtureInternalAiClient(() -> prediction);
        }
        return new HttpInternalAiClient(selection.settings());
    }

    static AiClientSettings aiClientSettings(Environment env) {
        String baseUrl = env.getProperty("whatif.ai.base-url");
        if (baseUrl == null || baseUrl.isBlank()) throw new IllegalStateException("whatif.ai.base-url(AI_BASE_URL)이 비어 있습니다");
        return new AiClientSettings(URI.create(baseUrl.trim()), env.getProperty("whatif.ai.internal-api-key"),
                duration(env, "whatif.ai.connect-timeout", AiClientSettings.DEFAULT_CONNECT),
                duration(env, "whatif.ai.read-timeout", AiClientSettings.DEFAULT_READ),
                duration(env, "whatif.ai.structure-read-timeout", AiClientSettings.DEFAULT_STRUCTURE_READ));
    }

    private static Duration duration(Environment env, String key, Duration fallback) {
        String v = env.getProperty(key);
        return v == null || v.isBlank() ? fallback : DurationStyle.detectAndParse(v.trim());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadMockPrediction() {
        try (InputStream in = new ClassPathResource("fixtures/mock/17_internal_job_result.json").getInputStream()) {
            Map<String, Object> root = JsonMapper.builder().build().readValue(in, Map.class);
            return (Map<String, Object>) root.get("prediction");
        } catch (Exception e) {
            throw new IllegalStateException("MOCK fixture 로드 실패", e);
        }
    }
}
