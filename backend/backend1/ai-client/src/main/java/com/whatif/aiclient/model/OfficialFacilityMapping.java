package com.whatif.aiclient.model;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reserved identifiers are mappings, not proof of model/data availability or public catalog coverage. */
public final class OfficialFacilityMapping {
    public static final Map<String, String> KEYS = Map.of(
            "FAC_NMK", "NMK_국립중앙박물관", "FAC_SAC", "SAC_예술의전당");   // 11/26: 국립중앙박물관(전시)·예술의전당 공연장(공연)만
    private OfficialFacilityMapping() { }

    /** Display names sent to Python (service.py parse_facility · adopted.parse_adopted_facility). */
    public static final Map<String, String> NAMES = Map.of(
            "FAC_NMK", "국립중앙박물관", "FAC_SAC", "예술의전당");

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
