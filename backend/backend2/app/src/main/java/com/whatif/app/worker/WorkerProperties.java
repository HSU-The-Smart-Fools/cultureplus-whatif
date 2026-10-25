package com.whatif.app.worker;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * whatif.worker.* (application.yml). 기본값은 CONTRACT 4장 DB worker 큐 항목의 로컬 시험 초기 설정이며, worker 자체는 기본 꺼짐이다.
 *
 * @param enabled           true일 때만 스케줄러가 등록된다(테스트·로컬에서 의도치 않게 AI를 호출하지 않도록 기본 false)
 * @param tick              tick 간격(fixed delay: 앞 tick이 끝난 뒤부터 잰다)
 * @param maxConcurrentJobs 한 tick에 claim·동시 처리하는 최대 작업 수
 * @param lease             lease 길이
 * @param pollInterval      정상 폴링 간격
 * @param retryInitial      첫 재시도 간격(이후 2배씩)
 * @param retryMax          재시도 간격 상한
 * @param i03ResendAllowed  I03 재전송 허용. AI의 I03 멱등 보장이 시험된 뒤에만 true (CONTRACT 4장 I03 멱등 항목)
 */
@ConfigurationProperties("whatif.worker")
public record WorkerProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("2s") Duration tick,
        @DefaultValue("4") int maxConcurrentJobs,
        @DefaultValue("30s") Duration lease,
        @DefaultValue("2s") Duration pollInterval,
        @DefaultValue("2s") Duration retryInitial,
        @DefaultValue("10s") Duration retryMax,
        @DefaultValue("false") boolean i03ResendAllowed) {
}
