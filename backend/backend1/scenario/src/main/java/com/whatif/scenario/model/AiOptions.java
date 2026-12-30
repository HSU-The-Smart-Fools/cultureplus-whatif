package com.whatif.scenario.model;
/** Explicit opt-in Python extensions. Never inferred from description or result content. */
public record AiOptions(Boolean interview, Integer nPersonas, Long goalVisitors, String venue, String genre) {
    /** 채택안(2026-11-27) 이전 호출부 호환: 홀(venue)·세부 유형(genre) 없음. */
    public AiOptions(Boolean interview, Integer nPersonas, Long goalVisitors) { this(interview, nPersonas, goalVisitors, null, null); }
    public AiOptions(Boolean interview, Integer nPersonas, Long goalVisitors, String venue) { this(interview, nPersonas, goalVisitors, venue, null); }
}
