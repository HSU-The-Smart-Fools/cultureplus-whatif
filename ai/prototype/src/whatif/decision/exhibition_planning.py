"""Compare dates using the same exhibition attendance estimate as the original plan."""

from datetime import date, timedelta

from program_attendance import r10


def compare(
    eng, pa, plan, closed_text, first, last, search, goal, simulate_current, current_est, current_frame
):
    from service import parse_closed

    def metrics(p, sim, est, frame):
        share = frame["s20"]
        row = dict(
            start_date=p["start_date"],
            end_date=p["end_date"],
            operating_days=est["operating_days"],
            participants=r10(est["point"]),
            visitors=sim["summary"]["with_program_visitors"],
            delta_pct=sim["summary"]["delta_pct"],
            baseline=sim["summary"]["baseline_visitors"],
        )
        audience = sim.get("target_audience") or {}
        row["target_visitors"] = (audience.get("visitor_weighted") or {}).get("with_program")
        if p.get("target") and share.notna().all():
            row["lg_share"] = round(100 * float(share.mean()), 1)
        if goal:
            row["goal_probability_pct"] = pa.goal_probability(est, goal)
        return row

    start, end = map(date.fromisoformat, (plan["start_date"], plan["end_date"]))
    current = metrics(plan, simulate_current, current_est, current_frame)
    cache = {(start, end): current}

    def evaluate(s, e):
        if (s, e) not in cache:
            dates = dict(start_date=s.isoformat(), end_date=e.isoformat())
            closed = parse_closed(closed_text or "", s.year, dates["start_date"], dates["end_date"])
            p = dict(plan, **dates)
            p.update(days_of_week=closed["days_of_week"], closed_dates=closed["closed_dates"])
            sim = eng.simulate(p)
            row = None
            if sim["status"] == "COMPLETED":
                est = pa.estimate(p["facility"], eng._last_frame, eng._last_schedule, p)
                if est:
                    row = metrics(p, sim, est, eng._last_frame)
            cache[s, e] = row
        return cache[s, e]

    def gain(row):
        return (
            round(100 * (row["participants"] / current["participants"] - 1), 1)
            if current["participants"]
            else 0
        )

    candidates = []
    day = first
    while search and day + (end - start) <= last:
        row = evaluate(day, day + (end - start))
        if row:
            candidates.append(row)
        day += timedelta(days=14)
    candidates.sort(key=lambda r: (-r["participants"], r["start_date"]))
    windows = dict(
        status="COMPLETED",
        objective="program_participants",
        objective_label="예상 전시 참여자",
        current=dict(start_date=plan["start_date"], value=current["participants"]),
        n_candidates=len(candidates),
        top=[
            dict(
                start_date=r["start_date"],
                end_date=r["end_date"],
                operating_days=r["operating_days"],
                baseline_visitors=r["baseline"],
                with_program_visitors=r["visitors"],
                delta_pct=r["delta_pct"],
                objective_value=r["participants"],
                vs_current_pct=gain(r),
                reliability="전시별 순위 미검증",
            )
            for r in candidates[:3]
        ],
    )
    # Keep the existing 10% practical threshold without claiming a calibrated ranking probability.
    best = candidates[0] if candidates else current
    selected = best if best["participants"] > current["participants"] and gain(best) >= 10 else current

    def lengths(base):
        s, e = map(date.fromisoformat, (base["start_date"], base["end_date"]))
        for delta in (-28, -14, 14, 28):
            new_end = e + timedelta(days=delta)
            if new_end <= last and 7 <= (new_end - s).days + 1 <= 182:
                row = evaluate(s, new_end)
                if row and row["operating_days"] != base["operating_days"]:
                    yield delta, row

    options = []
    for delta, row in lengths(current):
        added = row["operating_days"] - current["operating_days"]
        marginal = (row["participants"] - current["participants"]) / added
        options.append(
            dict(
                change_days=delta,
                end_date=row["end_date"],
                operating_days=row["operating_days"],
                visitors=row["participants"],
                change_pct=gain(row),
                added_days_per_day=round(marginal),
                proportional_rule_pct=round(100 * added / current["operating_days"], 1),
                added_days_vs_current_avg=round(
                    marginal / max(1, current["participants"] / current["operating_days"]), 2
                ),
                reading="전시 참여자 추정",
                reliability="전시별 순위 미검증",
                **({"goal_probability_pct": row["goal_probability_pct"]} if goal else {}),
            )
        )
    duration = (
        dict(
            what="전시 참여자",
            current=dict(
                end_date=current["end_date"],
                operating_days=current["operating_days"],
                visitors=current["participants"],
                daily_avg=round(current["participants"] / current["operating_days"]),
            ),
            options=options,
            note="운영일 기준 전시 참여자 추정",
        )
        if options
        else None
    )
    if duration and goal:
        duration["goal"] = goal
        duration["current"]["goal_probability_pct"] = current["goal_probability_pct"]
    if goal and selected["goal_probability_pct"] < 70:
        selected = next(
            (r for d, r in lengths(selected) if d > 0 and r["goal_probability_pct"] >= 70), selected
        )
    changes = int(selected["start_date"] != current["start_date"]) + int(
        (date.fromisoformat(selected["end_date"]) - date.fromisoformat(selected["start_date"])) != end - start
    )
    recommendation = dict(
        status="COMPLETED",
        tier="A",
        adopted_changes=changes,
        verdict=f"{changes}개 항목 조정 권장" if changes else "현재안 유지 권장(검증 기준을 넘는 개선 없음)",
        recommended_plan={k: selected[k] for k in ("start_date", "end_date", "operating_days")},
        result={"current": current, "recommended": selected},
        changes=[],
        notes=["전시별 일정 순위는 검증 전입니다."],
    )
    alternative = (
        selected
        if changes
        else next((r for r in candidates if r["start_date"] != current["start_date"]), None)
    )
    if alternative and "lg_share" in current and "lg_share" in alternative:
        recommendation["lg_comparison"] = dict(
            start_date=alternative["start_date"],
            end_date=alternative["end_date"],
            current_pct=current["lg_share"],
            alternative_pct=alternative["lg_share"],
        )
    return windows, duration, recommendation
