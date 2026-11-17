package com.whatif.aiclient.model;

import java.util.Map;

/** Metric semantics, not a conversion between Culture+ and official attendance. */
public final class PredictionSemantics {
    public static final String OFFICIAL = "OFFICIAL_ATTENDANCE";
    public static final String WINDOWS = "REQUEST_RELATIVE_7_DAY_OPERATING_DAYS";
    private PredictionSemantics() { }
    public static boolean official(Map<String, Object> prediction) {
        return prediction != null && prediction.get("target_definition") instanceof Map<?, ?> target
                && OFFICIAL.equals(target.get("target"));
    }
    public static String publicVersion(Map<String, Object> prediction) {
        if(prediction!=null && prediction.get("target_definition") instanceof Map<?,?> target) {
            if(OFFICIAL.equals(target.get("target")) && WINDOWS.equals(target.get("aggregation_unit")))return "1.4.0";
            if("FACILITY_INFLOW".equals(target.get("target")) && "CULTUREPLUS_WEEK".equals(target.get("aggregation_unit")))return "1.3.0";
        }
        throw new IllegalArgumentException("Unsupported prediction metric/aggregation");
    }
}
