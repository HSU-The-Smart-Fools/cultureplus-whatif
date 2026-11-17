package com.whatif.simulation.worker;

import com.whatif.simulation.persistence.SimulationRepository;
import com.whatif.simulation.persistence.SimulationRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * DB 큐 worker (CONTRACT 4장 DB worker 큐·복구 항목). tick마다 실행 가능한 작업을 최대 maxConcurrentJobs건 claim하고
 * 고정 크기 스레드 풀에서 병렬 처리한 뒤, 모두 끝나야 tick이 반환된다(작업이 무한히 쌓이지 않음).
 *
 * <p>같은 인스턴스에서 tick이 겹치면 뒤 tick은 바로 건너뛴다. 스케줄러(app의 fixed-delay)와 별개로 테스트·운영 점검에서
 * {@link #runOnce()}를 직접 불러 한 tick을 결정적으로 실행할 수 있다.
 *
 * <p>재기동 복구는 별도 단계가 없다: 죽은 worker의 lease가 끝나면 claim 대상이 되고, ai_job_id가 있으면 I04부터,
 * 없으면 I03부터(재전송 허용 조건 아래) 이어 간다.
 */
public final class SimulationWorker implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SimulationWorker.class);

    private final SimulationRepository simulations;
    private final SimulationJobProcessor processor;
    private final SynchronousJobProcessor synchronous;
    private final WorkerSettings settings;
    private final ExecutorService executor;
    private final AtomicBoolean ticking = new AtomicBoolean(false);

    public SimulationWorker(WorkerDependencies deps, WorkerSettings settings, Clock clock) {
        this(deps,settings,clock,false);
    }

    /** Enables creation only. Persisted result reads never depend on this switch. */
    public SimulationWorker(WorkerDependencies deps, WorkerSettings settings, Clock clock, boolean publicV14Enabled) {
        this(deps,settings,clock,publicV14Enabled,null);
    }

    public SimulationWorker(WorkerDependencies deps,WorkerSettings settings,Clock clock,boolean publicV14Enabled,SyncExecutionStore syncStore) {
        this.simulations = deps.simulations();
        this.settings = settings;
        this.processor = new SimulationJobProcessor(deps, new AiJson(), settings, clock, publicV14Enabled);
        this.synchronous=syncStore!=null&&deps.ai() instanceof com.whatif.aiclient.api.SynchronousAiClient?new SynchronousJobProcessor(deps,syncStore,settings,publicV14Enabled):null;
        this.executor = Executors.newFixedThreadPool(settings.maxConcurrentJobs(), new WorkerThreads());
    }

    /** tick 한 번: claim → 병렬 처리 → 모두 끝나면 결과 반환. 실패해도 예외를 던지지 않는다(다음 tick에 다시). */
    public TickResult runOnce() {
        if (!ticking.compareAndSet(false, true)) {
            log.debug("previous worker tick still running; skipping");
            return TickResult.skippedTick();
        }
        try {
            List<SimulationRow> claimed;
            try {
                claimed = simulations.claim(settings.maxConcurrentJobs(), settings.lease());
            } catch (RuntimeException e) {
                log.warn("worker claim failed; will retry on the next tick", e);
                return TickResult.failedClaim();
            }
            List<Future<TickResult.JobResult>> running = new ArrayList<>(claimed.size());
            for (SimulationRow row : claimed) {
                running.add(executor.submit(() -> new TickResult.JobResult(row.simulationId(),
                        SyncExecutionSnapshot.matches(row.aiRequestJson())
                                ? synchronous==null?processor.rejectSync(row):synchronous.process(row)
                                : processor.process(row))));
            }
            List<TickResult.JobResult> results = new ArrayList<>(running.size());
            for (int i = 0; i < running.size(); i++) {
                results.add(await(running.get(i), claimed.get(i).simulationId()));
            }
            if (!results.isEmpty()) {
                log.debug("worker tick processed {}", results);
            }
            return new TickResult(false, false, results);
        } finally {
            ticking.set(false);
        }
    }

    private static TickResult.JobResult await(Future<TickResult.JobResult> f, String simulationId) {
        try {
            return f.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new TickResult.JobResult(simulationId, JobOutcome.ERROR);
        } catch (ExecutionException e) {
            log.error("worker job {} failed unexpectedly", simulationId, e.getCause());
            return new TickResult.JobResult(simulationId, JobOutcome.ERROR);
        }
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static final class WorkerThreads implements ThreadFactory {
        private final AtomicInteger seq = new AtomicInteger();

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "whatif-worker-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        }
    }
}
