package com.whatif.simulation.worker;

import java.util.List;

/**
 * tick 한 번의 결과.
 *
 * @param skipped     이전 tick이 아직 실행 중이라 이번 tick을 건너뜀
 * @param claimFailed claim 쿼리가 실패함(DB 장애 등). 다음 tick에 다시 시도한다
 * @param jobs        claim한 작업별 결과(claim 순서)
 */
public record TickResult(boolean skipped, boolean claimFailed, List<JobResult> jobs) {

    public record JobResult(String simulationId, JobOutcome outcome) {
    }

    public TickResult {
        jobs = List.copyOf(jobs);
    }

    static TickResult skippedTick() {
        return new TickResult(true, false, List.of());
    }

    static TickResult failedClaim() {
        return new TickResult(false, true, List.of());
    }

    public JobOutcome outcomeOf(String simulationId) {
        return jobs.stream().filter(j -> j.simulationId().equals(simulationId)).map(JobResult::outcome)
                .findFirst().orElse(null);
    }
}
