package com.whatif.simulation.persistence;

import java.time.Instant;

/**
 * simulation_result 테이블 한 행 (V202610150138__b2_create_simulation_result.sql). Simulation 하나에 하나(PK = FK).
 *
 * @param simulationId      simulation_id
 * @param publicResultJson  public_result_jsonb (object). P08이 반환하는 SimulationResult
 * @param aiResultJson      ai_result_jsonb (object). I05 AIJobResult 원본
 * @param savedAt           saved_at
 */
public record SimulationResultRow(
        String simulationId,
        String publicResultJson,
        String aiResultJson,
        Instant savedAt) {
}
