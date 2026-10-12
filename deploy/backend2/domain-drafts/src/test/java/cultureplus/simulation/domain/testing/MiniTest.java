package cultureplus.simulation.domain.testing;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * JUnit 도입 전 임시 테스트 도구 (Java 표준 라이브러리만 사용).
 * B1 Gradle 골격이 들어오면 JUnit 5 테스트로 옮기고 이 클래스는 삭제한다.
 */
public final class MiniTest {

    @FunctionalInterface
    public interface Body {
        void run() throws Exception;
    }

    public record Case(String name, Body body) {
    }

    private MiniTest() {
    }

    public static Case test(String name, Body body) {
        return new Case(name, body);
    }

    /** 모든 케이스를 실행하고 실패 수를 반환한다. */
    public static int runAll(String suite, List<Case> cases) {
        System.out.println("## " + suite);
        int failed = 0;
        for (Case c : cases) {
            try {
                c.body().run();
                System.out.println("PASS | " + c.name());
            } catch (Throwable t) {
                failed++;
                System.out.println("FAIL | " + c.name() + " | " + t);
            }
        }
        return failed;
    }

    public static void assertEquals(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }

    public static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    public static <T extends Throwable> T assertThrows(Class<T> type, Body body) {
        try {
            body.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) {
                return type.cast(t);
            }
            throw new AssertionError("expected " + type.getSimpleName() + " but got " + t, t);
        }
        throw new AssertionError("expected " + type.getSimpleName() + " but nothing was thrown");
    }

    public static List<Case> cases(Case... cases) {
        return new ArrayList<>(List.of(cases));
    }
}
