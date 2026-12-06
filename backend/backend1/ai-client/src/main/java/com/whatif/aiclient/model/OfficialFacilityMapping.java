package com.whatif.aiclient.model;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reserved identifiers are mappings, not proof of model/data availability or public catalog coverage. */
public final class OfficialFacilityMapping {
    /** 채택안(2026-11-27): FAC_SAC·FAC_SEJONG 추가 (Python whatif/adopted/catalog.py KEYS 와 같은 값). 시연에 내보일 시설은 배포 매니페스트가 정한다. */
    public static final Map<String, String> KEYS = Map.of(
            "FAC_SEMA_SEOSOMUN_MAIN", "SeMA_서소문본관", "FAC_SEMA_BUKSEOUL", "SeMA_북서울미술관",
            "FAC_SEMA_NAMSEOUL", "SeMA_남서울미술관", "FAC_SEMA_ARCHIVE", "SeMA_미술아카이브",
            "FAC_SEMA_NJP_MEMORIAL", "SeMA_백남준기념관", "FAC_SEMA_PHOTO", "SeMA_사진미술관",
            "FAC_NMK", "NMK_국립중앙박물관", "FAC_SAC", "SAC_예술의전당", "FAC_SEJONG", "SEJONG_세종문화회관");
    private OfficialFacilityMapping() { }

    /** Display names copied from prototype engine.py FACILITIES (+ 채택안 시설: whatif/adopted/catalog.py parse_facility). */
    public static final Map<String, String> NAMES = Map.of(
            "FAC_SEMA_SEOSOMUN_MAIN", "서울시립미술관 서소문본관", "FAC_SEMA_BUKSEOUL", "서울시립 북서울미술관",
            "FAC_SEMA_NAMSEOUL", "서울시립 남서울미술관", "FAC_SEMA_ARCHIVE", "서울시립 미술아카이브",
            "FAC_SEMA_NJP_MEMORIAL", "백남준기념관(백남준을 기억하는 집)", "FAC_SEMA_PHOTO", "서울시립 사진미술관",
            "FAC_NMK", "국립중앙박물관", "FAC_SAC", "예술의전당", "FAC_SEJONG", "세종문화회관");

    /** 시설별 홀(공간) — Python assets/evidence/adopted_meta.json facilities.*.venues[].venue 와 같은 이름. 예술의전당·세종은 선택 필수. */
    public static final Map<String, List<String>> VENUES = Map.of(
            "FAC_SAC", List.of("콘서트홀", "IBK기업은행챔버홀", "리사이틀홀", "인춘아트홀", "오페라극장", "자유소극장", "CJ토월극장", "한가람미술관", "서예박물관"),
            "FAC_SEJONG", List.of("세종대극장", "세종M씨어터", "세종S씨어터", "세종체임버홀"),
            "FAC_NMK", List.of("전시실(특별전·기획전)", "극장 용"));
    public static final Set<String> VENUE_REQUIRED = Set.of("FAC_SAC", "FAC_SEJONG");
    /** 채택안 세부 유형 → 행사 종류(event_type). Python whatif/adopted/features.py GENRES 와 같은 이름(학습 테마 13개). */
    public static final Map<String, String> GENRES = Map.ofEntries(
            Map.entry("클래식", "PERFORMANCE"), Map.entry("독주·독창회", "PERFORMANCE"), Map.entry("국악", "PERFORMANCE"),
            Map.entry("대중음악·콘서트", "PERFORMANCE"), Map.entry("연극", "PERFORMANCE"), Map.entry("뮤지컬·오페라", "PERFORMANCE"),
            Map.entry("무용·발레", "PERFORMANCE"), Map.entry("기타 공연", "PERFORMANCE"),
            Map.entry("단체전·기획전", "EXHIBITION"), Map.entry("개인전(회화)", "EXHIBITION"), Map.entry("개인전(공예·디자인)", "EXHIBITION"),
            Map.entry("개인전(서예·서각)", "EXHIBITION"), Map.entry("개인전(미디어아트)", "EXHIBITION"), Map.entry("개인전(기타)", "EXHIBITION"),
            Map.entry("아트페어·미술제", "EXHIBITION"), Map.entry("교육·체험", "EDUCATION"));
    /** 1월 1일 정기 휴관: 공연장 2곳(신년 공연)을 뺀 기존 시설 전부(기존 규칙 유지). */
    static final Set<String> NO_JAN1_CLOSURE = Set.of("FAC_SAC", "FAC_SEJONG");

    /** Trusted deployment metadata; never build this from the AI response being validated. */
    public record Support(String facilityId, String snapshotId, String modelVersion,
                          LocalDate firstDate, LocalDate lastDate, Set<DayOfWeek> closedWeekdays,
                          Set<LocalDate> closedDates, boolean periodIntervalValidated) {
        public Support {
            if (!KEYS.containsKey(facilityId) || snapshotId == null || snapshotId.isBlank()
                    || modelVersion == null || modelVersion.isBlank() || firstDate == null
                    || lastDate == null || lastDate.isBefore(firstDate))
                throw new IllegalArgumentException("Invalid approved facility metadata");
            closedWeekdays = Set.copyOf(closedWeekdays);
            closedDates = Set.copyOf(closedDates);
        }
        public List<String> operatingDays(LocalDate start, LocalDate end,
                                         com.whatif.scenario.model.NormalizedScenario.Schedule schedule) {
            return start.datesUntil(end.plusDays(1))
                    .filter(d -> schedule.daysOfWeek().contains(d.getDayOfWeek()))
                    .filter(d -> !schedule.closedDates().contains(d) && !closedWeekdays.contains(d.getDayOfWeek())
                            && !closedDates.contains(d) && !(d.getMonthValue() == 1 && d.getDayOfMonth() == 1 && !NO_JAN1_CLOSURE.contains(facilityId)))
                    .map(LocalDate::toString).toList();
        }
    }
}
