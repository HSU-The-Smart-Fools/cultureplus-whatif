package cultureplus.simulation.domain;

/**
 * 허용되지 않은 상태 전이. HTTP 오류 코드 매핑(예: PLAN_ALREADY_USED)은 이 계층에서 하지 않는다.
 */
public class IllegalStateTransitionException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    private final String from;
    private final String to;

    public IllegalStateTransitionException(Object from, Object to, String reason) {
        super("illegal transition " + from + " -> " + to + ": " + reason);
        this.from = String.valueOf(from);
        this.to = String.valueOf(to);
    }

    public String from() {
        return from;
    }

    public String to() {
        return to;
    }
}
