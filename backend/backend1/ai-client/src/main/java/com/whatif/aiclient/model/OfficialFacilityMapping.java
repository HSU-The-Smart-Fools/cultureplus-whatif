package com.whatif.aiclient.model;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reserved identifiers are mappings, not proof of model/data availability or public catalog coverage. */
public final class OfficialFacilityMapping {
    public static final Map<String, String> KEYS = Map.of(
            "FAC_SEMA_SEOSOMUN_MAIN", "SeMA_서소문본관", "FAC_SEMA_BUKSEOUL", "SeMA_북서울미술관",
            "FAC_SEMA_NAMSEOUL", "SeMA_남서울미술관", "FAC_SEMA_ARCHIVE", "SeMA_미술아카이브",
            "FAC_SEMA_NJP_MEMORIAL", "SeMA_백남준기념관", "FAC_SEMA_PHOTO", "SeMA_사진미술관",
            "FAC_NMK", "NMK_국립중앙박물관");
    private OfficialFacilityMapping() { }

    /** Display names copied from prototype engine.py FACILITIES, not inferred geocoding. */
    public static final Map<String, String> NAMES = Map.of(
            "FAC_SEMA_SEOSOMUN_MAIN", "서울시립미술관 서소문본관", "FAC_SEMA_BUKSEOUL", "서울시립 북서울미술관",
            "FAC_SEMA_NAMSEOUL", "서울시립 남서울미술관", "FAC_SEMA_ARCHIVE", "서울시립 미술아카이브",
            "FAC_SEMA_NJP_MEMORIAL", "백남준기념관(백남준을 기억하는 집)", "FAC_SEMA_PHOTO", "서울시립 사진미술관",
            "FAC_NMK", "국립중앙박물관");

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
                            && !closedDates.contains(d) && !(d.getMonthValue() == 1 && d.getDayOfMonth() == 1))
                    .map(LocalDate::toString).toList();
        }
    }
}
