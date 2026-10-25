package com.whatif.simulation.validation;

import com.whatif.common.DataMode;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

/**
 * 서버가 정하는 data_mode와 forecast_origin (CONTRACT 1장 Public 요청 키 항목·4장 forecast_origin 항목: Public 요청으로 받지 않는다).
 *
 * <ul>
 *   <li>forecast_origin = 서울(Asia/Seoul) 날짜.</li>
 *   <li>MOCK 통합시험에 한해 서버 설정 demo_forecast_origin(예: 2026-10-14)을 쓸 수 있다. REAL에서는 설정 자체를 거절한다.</li>
 * </ul>
 */
public final class ForecastOriginPolicy {

    public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final DataMode dataMode;
    private final LocalDate demoForecastOrigin;
    private final Clock clock;

    /**
     * @param demoForecastOrigin MOCK 시험용 고정 기준일. 없으면 null
     * @throws IllegalArgumentException REAL인데 고정 기준일이 설정됨
     */
    public ForecastOriginPolicy(DataMode dataMode, LocalDate demoForecastOrigin, Clock clock) {
        this.dataMode = Objects.requireNonNull(dataMode, "dataMode");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (demoForecastOrigin != null && dataMode != DataMode.MOCK) {
            throw new IllegalArgumentException("demo forecast origin is allowed only in MOCK data mode");
        }
        this.demoForecastOrigin = demoForecastOrigin;
    }

    public DataMode dataMode() {
        return dataMode;
    }

    /** 이번 요청의 forecast_origin. */
    public LocalDate forecastOrigin() {
        return demoForecastOrigin != null ? demoForecastOrigin : LocalDate.now(clock.withZone(SEOUL));
    }
}
