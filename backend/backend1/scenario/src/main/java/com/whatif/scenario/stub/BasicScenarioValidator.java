package com.whatif.scenario.stub;

import com.whatif.common.IndoorOutdoor;
import com.whatif.common.Issue;
import com.whatif.scenario.api.ScenarioValidator;
import com.whatif.scenario.api.ValidationOutcome;
import com.whatif.scenario.model.NormalizedScenario;
import com.whatif.scenario.model.NormalizedScenario.EventType;
import com.whatif.scenario.model.NormalizedScenario.Fee;
import com.whatif.scenario.model.NormalizedScenario.FeeBasis;
import com.whatif.scenario.model.NormalizedScenario.FeeType;
import com.whatif.scenario.model.NormalizedScenario.Schedule;
import com.whatif.scenario.model.NormalizedScenario.TargetAudience;
import com.whatif.scenario.model.ScenarioInput;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 1차 구현(stub 대체 가능 수준). CONTRACT.md 1장의 정규화·검증 규칙 대부분을 구현했다.
 * 명시적 null·모르는 키 400은 역직렬화 단계에서 막는다(ScenarioInput의 @JsonSetter, wiring JacksonStrictConfig).
 * 여기서 null은 "생략"으로 본다. 날짜 범위 제한(2025 등)은 두지 않는다(기획 프로그램의 미래 날짜).
 * 계약에 아직 없는 업무 코드(INVALID_DATE_RANGE 등)는 CONTRACT.md에 추가해야 한다.
 */
public final class BasicScenarioValidator implements ScenarioValidator {
    private static final Pattern DATE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Pattern TIME = Pattern.compile("^(?:[01]\\d|2[0-3]):[0-5]\\d$");
    private static final List<String> DOW = List.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN");
    private static final List<String> AGE_ORDER = List.of("UNDER_10", "10S", "20S", "30S", "40S", "50S", "60S", "70_PLUS");
    private static final Set<String> GENDERS = Set.of("F", "M", "ALL", "UNSPECIFIED");

    private final boolean optionalDailyInput;
    private final com.whatif.scenario.api.ScenarioInputPolicy policy;
    public BasicScenarioValidator(){this(false);}
    public BasicScenarioValidator(boolean optionalDailyInput){
        this(optionalDailyInput ? com.whatif.scenario.api.ScenarioInputPolicy.dailyPythonDemo()
                : com.whatif.scenario.api.ScenarioInputPolicy.standard());
    }
    public BasicScenarioValidator(com.whatif.scenario.api.ScenarioInputPolicy policy){
        this.policy=java.util.Objects.requireNonNull(policy);
        this.optionalDailyInput=!policy.descriptionRequired();
    }

    @Override public com.whatif.scenario.api.ScenarioInputPolicy inputPolicy() {
        return policy;
    }

    @Override
    public ValidationOutcome validate(ScenarioInput in) {
        List<Issue> fmt = new ArrayList<>(), biz = new ArrayList<>(), warn = new ArrayList<>();
        String name = trim(in.programName()), desc = trim(in.description());
        len(fmt, "program_name", name, 1, 100);
        if(optionalDailyInput && desc==null)desc="";
        len(fmt, "description", desc, optionalDailyInput?0:1, inputPolicy().descriptionMaxLength());
        len(fmt, "facility_id", trim(in.facilityId()), 1, 100);
        var options=in.aiOptions();
        if(options!=null){
            if(inputPolicy().mode().equals("STANDARD"))fmt.add(err("ai_options","이 실행 경로는 Python 확장 입력을 지원하지 않습니다."));
            boolean enabled=Boolean.TRUE.equals(options.interview());
            if(options.nPersonas()!=null&&(!enabled||options.nPersonas()<4||options.nPersonas()>24))fmt.add(err("ai_options.n_personas","인터뷰 사용 시 4~24명"));
            if(options.goalVisitors()!=null&&(options.goalVisitors()<1||options.goalVisitors()>1_000_000_000L))fmt.add(err("ai_options.goal_visitors","1~1,000,000,000명"));
            if(options.venue()!=null&&(options.venue().isBlank()||options.venue().length()>100))fmt.add(err("ai_options.venue","홀 이름 1~100자"));
            if(options.genre()!=null&&(options.genre().isBlank()||options.genre().length()>40))fmt.add(err("ai_options.genre","기획안 유형 1~40자"));
            options=new com.whatif.scenario.model.AiOptions(enabled,enabled?(options.nPersonas()==null?8:options.nPersonas()):null,options.goalVisitors(),
                    options.venue()==null?null:options.venue().trim(),options.genre()==null?null:options.genre().trim());   // 채택안: 세부 유형(허용 목록은 PythonSimulateMapper)   // 채택안: 홀 선택(시설별 허용 목록은 ai-client PythonSimulateMapper 가 확인)
        }
        EventType type = enumOf(fmt, "event_type", in.eventType(), EventType.class);
        LocalDate start = date(fmt, "start_date", in.startDate()), end = date(fmt, "end_date", in.endDate());
        if ((in.planId() == null) != (in.planVersion() == null)) fmt.add(err("plan_id", "plan_id와 plan_version은 함께 보내거나 함께 생략"));
        if (in.planVersion() != null && in.planVersion() < 1) fmt.add(err("plan_version", "1 이상"));

        ScenarioInput.Schedule s = in.operatingSchedule();
        List<DayOfWeek> days = new ArrayList<>();
        LocalTime st = null, et = null;
        List<LocalDate> closedRaw = new ArrayList<>();
        if (s == null) fmt.add(err("operating_schedule", "필수"));
        else {
            if (s.daysOfWeek() == null || s.daysOfWeek().isEmpty()) fmt.add(err("operating_schedule.days_of_week", "1개 이상"));
            else {
                if (new HashSet<>(s.daysOfWeek()).size() != s.daysOfWeek().size()) fmt.add(err("operating_schedule.days_of_week", "중복 금지"));
                EnumSet<DayOfWeek> set = EnumSet.noneOf(DayOfWeek.class);
                for (String d : s.daysOfWeek()) {
                    int i = d == null ? -1 : DOW.indexOf(d);   // List.of는 null 조회 시 NPE
                    if (i < 0) fmt.add(err("operating_schedule.days_of_week", "허용되지 않은 요일: " + d));
                    else set.add(DayOfWeek.of(i + 1));
                }
                days.addAll(set); // EnumSet 순서 = MON~SUN 정렬
            }
            if(!optionalDailyInput || s.startTime()!=null || s.endTime()!=null){
                st = time(fmt, "operating_schedule.start_time", s.startTime());
                et = time(fmt, "operating_schedule.end_time", s.endTime());
            }
            if (s.closedDates() != null) {
                if (new HashSet<>(s.closedDates()).size() != s.closedDates().size()) fmt.add(err("operating_schedule.closed_dates", "중복 금지"));
                for (String c : s.closedDates()) {
                    LocalDate d = date(fmt, "operating_schedule.closed_dates", c);
                    if (d != null) closedRaw.add(d);
                }
            }
        }

        Fee fee = null;
        if (in.fee() != null) {
            ScenarioInput.FeeInput f = in.fee();
            FeeType ft = enumOf(fmt, "fee.fee_type", f.feeType(), FeeType.class);
            FeeBasis fb = f.feeBasis() == null ? FeeBasis.UNKNOWN : enumOf(fmt, "fee.fee_basis", f.feeBasis(), FeeBasis.class);
            if (f.adultFeeKrw() != null && f.adultFeeKrw() < 0) fmt.add(err("fee.adult_fee_krw", "0 이상"));
            if (f.childFeeKrw() != null && f.childFeeKrw() < 0) fmt.add(err("fee.child_fee_krw", "0 이상"));
            if (ft != null && fb != null) fee = new Fee(ft, f.adultFeeKrw(), f.childFeeKrw(), fb);
        }
        IndoorOutdoor io = in.indoorOutdoor() == null ? null : enumOf(fmt, "indoor_outdoor", in.indoorOutdoor(), IndoorOutdoor.class);
        TargetAudience ta = null;
        if (in.targetAudience() != null) {
            List<String> ages = in.targetAudience().ageGroups();
            if (ages == null) fmt.add(err("target_audience.age_groups", "필수"));
            else {
                if (new HashSet<>(ages).size() != ages.size()) fmt.add(err("target_audience.age_groups", "중복 금지"));
                for (String a : ages) if (a == null || !AGE_ORDER.contains(a)) fmt.add(err("target_audience.age_groups", "허용되지 않은 값: " + a));
                String g = in.targetAudience().gender();
                if (g != null && !GENDERS.contains(g)) fmt.add(err("target_audience.gender", "허용되지 않은 값: " + g));
                List<String> sorted = new ArrayList<>(ages);
                sorted.sort((x, y) -> Integer.compare(x == null ? -1 : AGE_ORDER.indexOf(x), y == null ? -1 : AGE_ORDER.indexOf(y)));
                ta = new TargetAudience(sorted, g);
            }
        }
        List<String> attrs = in.confirmedAttributes() == null ? List.of() : in.confirmedAttributes();
        if (new HashSet<>(attrs).size() != attrs.size()) fmt.add(err("confirmed_attributes", "중복 금지"));
        for (String a : attrs) if (a == null || a.isEmpty() || a.length() > 100) fmt.add(err("confirmed_attributes", "원소는 1~100자"));

        if (!fmt.isEmpty()) return new ValidationOutcome(null, fmt, List.of(), List.of(), List.of());

        // ---- 업무 규칙 (형식 통과 후)
        if (start.isAfter(end)) biz.add(Issue.of("INVALID_DATE_RANGE", "시작일이 종료일보다 늦습니다.", "start_date"));
        if (st!=null && et!=null && !st.isBefore(et)) biz.add(Issue.of("INVALID_TIME_RANGE", "시작 시각은 종료 시각보다 빨라야 합니다(자정 넘김 미지원).", "operating_schedule.start_time"));
        TreeSet<LocalDate> closed = new TreeSet<>();
        for (LocalDate d : closedRaw) {
            if (d.isBefore(start) || d.isAfter(end)) biz.add(Issue.of("CLOSED_DATE_OUT_OF_PERIOD", "휴무일 " + d + "이 운영 기간 밖입니다.", "operating_schedule.closed_dates"));
            else if (!days.contains(d.getDayOfWeek())) warn.add(Issue.of("CLOSED_DATE_NOT_OPERATING_DAY", "휴무일 " + d + "은 운영 요일이 아니라 영향이 없습니다.", "operating_schedule.closed_dates"));
            else closed.add(d);
        }
        if (fee != null) {
            long a = fee.adultFeeKrw() == null ? -1 : fee.adultFeeKrw(), c = fee.childFeeKrw() == null ? -1 : fee.childFeeKrw();
            switch (fee.feeType()) {
                case FREE -> { if (a > 0 || c > 0) biz.add(Issue.of("FREE_WITH_AMOUNT", "무료인데 금액이 있습니다.", "fee")); }
                case UNDECIDED -> { if (a >= 0 || c >= 0) biz.add(Issue.of("UNDECIDED_WITH_AMOUNT", "미정인데 금액이 있습니다.", "fee")); }
                case PAID -> {
                    if (a == 0 && c == 0) biz.add(Issue.of("PAID_ALL_ZERO", "유료인데 성인·아동 금액이 모두 0입니다.", "fee"));
                    if (a < 0 && c < 0) warn.add(Issue.of("PRICE_AMOUNT_UNKNOWN", "유료 금액이 없습니다.", "fee"));
                }
                case PARTIAL -> { }
            }
        }
        List<LocalDate> op = new ArrayList<>();
        if (!start.isAfter(end)) for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1))
            if (days.contains(d.getDayOfWeek()) && !closed.contains(d)) op.add(d);
        if (biz.isEmpty() && op.isEmpty()) biz.add(Issue.of("NO_OPERATING_DAY", "기간 안에 실제 운영일이 없습니다.", "operating_schedule.days_of_week"));

        NormalizedScenario n = new NormalizedScenario(name, type, desc, trim(in.facilityId()), start, end,
                new Schedule(List.copyOf(days), st, et, List.copyOf(closed)), fee, io, ta,
                attrs.stream().sorted().toList(),options);
        return new ValidationOutcome(n, List.of(), biz, warn, op);
    }

    private static String trim(String s) { return s == null ? null : s.strip().replace("\r\n", "\n"); }
    private static Issue err(String field, String msg) { return Issue.of("VALIDATION_ERROR", msg, field); }
    private static void len(List<Issue> fmt, String f, String v, int min, int max) {
        if (v == null) fmt.add(err(f, "필수"));
        else if (v.length() < min || v.length() > max) fmt.add(err(f, min + "~" + max + "자"));
    }
    private static LocalDate date(List<Issue> fmt, String f, String v) {
        if (v == null) { fmt.add(err(f, "필수")); return null; }
        if (!DATE.matcher(v).matches()) { fmt.add(err(f, "YYYY-MM-DD")); return null; }
        try { return LocalDate.parse(v); } catch (DateTimeParseException e) { fmt.add(err(f, "존재하지 않는 날짜")); return null; }
    }
    private static LocalTime time(List<Issue> fmt, String f, String v) {
        if (v == null || !TIME.matcher(v).matches()) { fmt.add(err(f, "HH:mm")); return null; }
        return LocalTime.parse(v);
    }
    private static <E extends Enum<E>> E enumOf(List<Issue> fmt, String f, String v, Class<E> c) {
        if (v == null) { fmt.add(err(f, "필수")); return null; }
        try { return Enum.valueOf(c, v); } catch (IllegalArgumentException e) { fmt.add(err(f, "허용되지 않은 값: " + v)); return null; }
    }
}
