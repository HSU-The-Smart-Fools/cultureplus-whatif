package cultureplus.simulation.domain;

import cultureplus.simulation.domain.plan.PlanTest;
import cultureplus.simulation.domain.simulation.SimulationStateTest;
import cultureplus.simulation.domain.testing.MiniTest;
import cultureplus.simulation.domain.testing.MiniTest.Case;

import java.util.List;

/**
 * 도메인 상태 전이 테스트 진입점. 실패가 하나라도 있으면 종료 코드 1.
 */
public final class DomainTestMain {

    private DomainTestMain() {
    }

    public static void main(String[] args) {
        List<Case> plan = PlanTest.cases();
        List<Case> simulation = SimulationStateTest.cases();
        int failed = MiniTest.runAll("Plan", plan) + MiniTest.runAll("SimulationState", simulation);
        int total = plan.size() + simulation.size();

        System.out.println();
        System.out.printf("Summary: %d passed, %d failed, %d total%n", total - failed, failed, total);
        if (failed > 0 || total == 0) {
            System.out.println("RESULT: FAILURE");
            System.exit(1);
        }
        System.out.println("RESULT: SUCCESS");
    }
}
