/* =========================================================
   result-normalize.js — P08 결과를 화면이 쓰는 한 가지 모양으로 맞춤 (F1·F2·F8)

   받을 수 있는 결과 (contract_version)
     1.3.0                                  기존 Fixture/MOCK. 그대로 사용
     1.4.0                                  정식 Public 1.4 (공식 관람객, 요청 기준 7일 창)
     1.4.0-python-sync-compat.1             실제 Python v3.2 호환 결과 (prediction.* 아래 보고값)
     1.4.0-python-sync-compat.local-test.1  로컬 기술 시연 봉투 → compatibility_result 를 풀어서 사용
   그 밖의 버전은 화면에 그리지 않고 '지원하지 않는 결과 형식'으로 안내합니다.

   ★ 숫자는 서버 값을 그대로 옮기기만 합니다. 합계·차이·비율을 다시 계산하거나 맞추지 않습니다 (F6).
   ★ 값이 없으면 null 로 두고, 화면은 '없음 + 이유'로 그립니다.
   ========================================================= */

export const KNOWN = {
  LEGACY: '1.3.0',
  PUBLIC14: '1.4.0',
  COMPAT: '1.4.0-python-sync-compat.1',
  LOCAL: '1.4.0-python-sync-compat.local-test.1',
  COMPAT2: '1.4.0-python-sync-compat.2',            // compat.1 + 최상위 ai_insights (python-ai-insights.1)
  LOCAL2: '1.4.0-python-sync-compat.local-test.2'   // 봉투 안 compatibility_result = compat.2
};
const COMPATS = [KNOWN.COMPAT, KNOWN.COMPAT2];

/* ai_insights.availability 사유 → 쉬운 말 */
export const AVAIL_KO = {
  NOT_REQUESTED:'요청하지 않은 항목입니다',
  NOT_RETURNED_OR_NOT_CALCULABLE:'산출 결과가 제공되지 않았습니다',
  PROVIDED_ALLOWLISTED_FIELDS_ONLY: '제공',
  NOT_RETURNED: '이번 분석에서 제공되지 않았습니다',
  WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE: '데이터 형식 확인 전으로 표시하지 않습니다',
  WITHHELD_CONFIDENTIAL_OR_MIXED_PROVENANCE: 'LG U+ 데이터 공개 승인 전으로 표시하지 않습니다',
  WITHHELD_UNSUPPORTED_PUBLIC_GOAL_INPUT: '목표 인원 입력 미지원으로 산출하지 않았습니다',
  DISABLED_NO_EXTERNAL_LLM: '가상인터뷰가 비활성화되어 있습니다',
  WITHHELD_UNREVIEWED_FREE_TEXT: '문구 검토 전으로 표시하지 않습니다',
  NOT_IN_THIS_RESULT: '이번 결과에 포함되지 않은 정보입니다',
  WITHHELD_LOW_SAMPLE: '이 기간은 성·연령 표본이 적어 표시하지 않습니다',
};
/* ai_insights 를 화면용으로 정리: blocks 는 있는 것만, availability 는 사유 그대로 */
function readInsights(ai) {
  if (!isObj(ai)) return null;
  const ext=ai.contract_version==='python-ai-insights.2'&&ai.extensions?.contract_version==='python-ai-extensions.1'&&isObj(ai.extensions.blocks)?ai.extensions:null;
  const blocks = {...(isObj(ai.blocks)?ai.blocks:{}),...(ext?.blocks||{})};
  return {
    version: ai.contract_version ?? null,
    verified: ai.independently_verified === true,
    intervalValidated: ai.schedule_interval_validated === true,
    blocks,
    availability: {...(isObj(ai.availability)?ai.availability:{}),...(isObj(ext?.availability)?ext.availability:{})}
  };
}

const isObj = v => v !== null && typeof v === 'object' && !Array.isArray(v);
const arr = v => (Array.isArray(v) ? v : []);
const num = v => (typeof v === 'number' && Number.isFinite(v) ? v : null);

/* 제한사항 코드 → 쉬운 한국어 (F7). 모르는 코드는 서버 message 또는 코드 그대로 */
export const LIMIT_KO = {
  NOT_CAUSAL: '두 예측의 차이는 실제로 늘어나는 관람객 수(인과효과)가 아닙니다.',
  MODEL_CONDITIONAL_DIFFERENCE: '같은 모델에서 일부 조건만 달리한 예측의 차이입니다.',
  DAILY_GRAIN_ONLY: '하루 단위로 예측하므로 운영 시간은 예측 총량에 반영되지 않습니다.',
  TEXT_NOT_USED_IN_TOTAL: '프로젝트명·설명은 예측 총량에 반영되지 않습니다.',
  FEE_NOT_USED_IN_TOTAL: '요금은 예측 총량에 반영되지 않습니다.',
  TARGET_NOT_USED_IN_TOTAL: '목표 관객층·목표 인원은 예측 총량에 반영되지 않습니다.',
  INDEPENDENTLY_ROUNDED_TOTALS: '주차별 값과 기간 합계를 각각 10명 단위로 반올림해, 더한 값이 기간 합계와 다를 수 있습니다.',
  EXECUTION_METADATA_NOT_ATTESTED: 'AI 서버가 실제로 실행한 모델·데이터 정보는 확인되지 않았습니다.',
  MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED: '모델의 예측 정확도는 독립적으로 검증되지 않았습니다.',
  OFFICIAL_ATTENDANCE_NOT_CULTUREPLUS: '기관이 집계한 공식 관람객 수이며, Culture+ 시설 방문 수가 아닙니다.',
  BACKGROUND_SCHEDULE_ASSUMPTION: '기존 전시·행사 일정은 알려진 정보로만 가정했습니다.'
};

/* 1.3/1.4 의 limitations: [{code,message}] · compat: ["CODE", ...] → [{code, message(한국어)}] */
function koLimitations(list) {
  return arr(list).map(x => {
    const code = typeof x === 'string' ? x : x?.code;
    const msg = typeof x === 'string' ? null : x?.message;
    return { code: code || 'UNKNOWN', message: LIMIT_KO[code] || msg || code || '알 수 없는 제한사항' };
  });
}

/* compat 의 prediction.* → 기존 화면이 쓰는 1.3 모양 */
function fromCompat(c) {
  const p = isObj(c.prediction) ? c.prediction : {};
  const per = isObj(p.period_reported) ? p.period_reported : {};
  const weeks = arr(p.weekly_reported);
  const dep = isObj(c.deployment_declaration) ? c.deployment_declaration : {};
  const prov = isObj(p.provenance) ? p.provenance : {};
  const first = weeks[0], last = weeks[weeks.length - 1];
  return {
    contract_version: c.contract_version,
    simulation_id: c.simulation_id,
    status: c.status,
    data_mode: c.data_mode,
    forecast_origin: c.forecast_origin,
    plan: c.plan,
    target_definition: c.target_definition,
    data_snapshot_id: dep.data_snapshot_id ?? null,
    model_version: dep.model_version ?? (prov.model_version_reported ? `v${prov.model_version_reported}` : null),
    executed_model_version: prov.executed_model_version ?? null,
    source_cutoffs: [],
    baseline: { period_total: num(per.before), reason_code: null },
    period_summary: {
      baseline_total: num(per.before),
      with_program_total: num(per.after),
      /* 11/22 백엔드 추가: 기획안(전시) 참여 예상 인원 — 시설 전체 관람객(after)과 다른 값. 없거나 null이면 표시 안 함 */
      program_participants: num(per.program_participants),
      lower: null, upper: null,
      interval_reason_code: p.interval_reason_code || 'INTERVAL_NOT_VALIDATED_FOR_SCHEDULE',
      aggregation_note_code: 'REQUEST_OPERATING_DAYS_ONLY',
      aggregated_start_date: first?.operating_start_date ?? null,
      aggregated_end_date: last?.operating_end_date ?? null,
      week_count: weeks.length
    },
    comparison: {
      absolute_change: num(per.absolute_change),
      percent_change: num(per.percent_change),
      reason_code: per.percent_reason_code ?? null,
      is_causal_effect: false
    },
    weekly_predictions: weeks.map(w => ({
      week: {
        window_index: w?.window_index ?? null,
        start_date: w?.operating_start_date ?? null,
        end_date: w?.operating_end_date ?? null,
        operating_day_count: num(w?.operating_day_count)
      },
      baseline: num(w?.before),
      with_program: { estimate: num(w?.after), lower: null, upper: null, interval_reason_code: 'WEEKLY_INTERVAL_UNAVAILABLE' },
      comparison: { percent_change: num(w?.percent_change), reason_code: w?.percent_reason_code ?? null }
    })),
    input_application: null,                // 이 형식은 입력별 반영 정보를 주지 않음 (지어내지 않음)
    omitted_features_with_reasons: [],
    data_quality: null,
    validation_metrics: null,
    historical_analogs: [],
    audience: null,
    dwell: null,
    limitations: koLimitations(p.limitations),
    unavailable_metrics: [{ metric: 'weekly_interval', reason_code: 'WEEKLY_INTERVAL_UNAVAILABLE' }, { metric: 'period_interval', reason_code: p.interval_reason_code || 'INTERVAL_NOT_VALIDATED_FOR_SCHEDULE' }],
    _consistency: isObj(p.consistency) ? p.consistency : null,
    _rounding: p.rounding || null
  };
}

/** raw(P08 응답) → { ok, kind, version, R, notices } · 실패해도 throw 하지 않음 */
export function normalizeResult(raw) {
  if (!isObj(raw)) return { ok: false, kind: 'invalid', version: null, reason: '결과가 JSON 객체가 아닙니다.' };
  const version = raw.contract_version ?? null;
  const notices = { unverified: null, rounding: null, limitations: [] };

  try {
    if (version === KNOWN.LOCAL || version === KNOWN.LOCAL2) {
      const inner = raw.compatibility_result, want = version === KNOWN.LOCAL2 ? KNOWN.COMPAT2 : KNOWN.COMPAT;   // outer2/inner2 · outer1/inner1 조합만
      if (!isObj(inner) || inner.contract_version !== want) return { ok: false, kind: 'invalid', version, reason: '로컬 시연 결과 안의 호환 결과 버전이 맞지 않습니다.' };
      const v = isObj(raw.verification) ? raw.verification : {};
      const R = fromCompat(inner);
      R._envelope_version = version;   // 화면 표시용: 바깥 봉투 버전
      notices.unverified = {
        level: 'local',
        items: [
          v.manifest_approved === true ? null : '정식 REAL Manifest가 승인되지 않았습니다.',
          v.as_of_verified === true ? null : '데이터 가용 시점(as-of) 확인이 끝나지 않았습니다.',
          v.model_accuracy_verified === true ? null : '모델 예측 정확도가 검증되지 않았습니다.',
          v.production_approved === true ? null : '운영 배포가 승인되지 않은 로컬 기술 시연 결과입니다.'
        ].filter(Boolean)
      };
      R.insights = readInsights(inner.ai_insights);
      finish(R, notices);
      return { ok: true, kind: 'local', version, R, notices };
    }
    if (COMPATS.includes(version)) {
      const R = fromCompat(raw);
      if (raw.deployment_declaration?.execution_verified !== true)
        notices.unverified = { level: 'compat', items: ['AI 서버가 실행한 모델·데이터 정보가 확인되지 않았습니다.', '모델 예측 정확도는 독립적으로 검증되지 않았습니다.'] };
      R.insights = readInsights(raw.ai_insights);
      finish(R, notices);
      return { ok: true, kind: 'compat', version, R, notices };
    }
    if (version === KNOWN.PUBLIC14 || version === KNOWN.LEGACY || /^1\.3\./.test(version || '')) {
      const R = { ...raw, limitations: koLimitations(raw.limitations), insights: null };
      if (raw.data_mode === 'REAL' && raw.baseline?.validation_status && raw.baseline.validation_status !== 'VALIDATED')
        notices.unverified = { level: 'reference', items: ['모델 예측 정확도는 독립적으로 검증되지 않은 참고 결과입니다.'] };
      finish(R, notices);
      return { ok: true, kind: version === KNOWN.PUBLIC14 ? 'public14' : 'legacy', version, R, notices };
    }
  } catch (e) {
    return { ok: false, kind: 'invalid', version, reason: '결과 형식을 읽는 중 문제가 생겼습니다.', error: e };
  }
  return { ok: false, kind: 'unsupported_version', version, reason: `지원하지 않는 결과 형식입니다 (버전 ${version ?? '없음'}).` };
}

/* 반올림·집계 차이 안내 (F6) — 서버가 준 consistency 플래그만 보고, 숫자는 바꾸지 않음 */
function finish(R, notices) {
  const c = R._consistency;
  if (c) {
    const diffs = [];
    if (c.before_period_matches_weekly_sum === false) diffs.push({ label: 'baseline', period: R.period_summary?.baseline_total, weekly: c.before_weekly_sum });
    if (c.after_period_matches_weekly_sum === false) diffs.push({ label: '예상 관람객', period: R.period_summary?.with_program_total, weekly: c.after_weekly_sum });
    const deltaOff = c.delta_matches_reported_period === false;
    if (diffs.length || deltaOff) notices.rounding = { diffs, deltaOff };
  }
  notices.limitations = R.limitations || [];
}

/* 공식 관람객 / Culture+ 방문 — 지표에 맞는 표현 (F3) */
export function terms(R) {
  const official = R?.target_definition?.target === 'OFFICIAL_ATTENDANCE';
  return official
    ? { metric: '공식 관람객 수', unit: '요청 기간 운영일 합계', target: '기관 공식 관람객 집계', weekNote: '주차는 시작일부터 7일 단위로 나눈 구간이며, 구간 내 운영일 관람객만 합산했습니다.', notPart: '행사 참여 인원이 아닌, 기관이 집계한 시설 전체 공식 관람객 기준입니다' }
    : { metric: '시설 방문량', unit: '운영 주차 합계', target: '시설 전체 유입 · Culture+ 주차', weekNote: '주차는 Culture+ 원천 주차 기준이며, 운영일이 포함된 주차의 시설 전체 방문을 합산했습니다(운영일 외 방문 포함).', notPart: '행사 참여 인원이 아닌 시설 전체 방문 기준입니다' };
}

/* 주차 이름: 1.3 = 'M월 N주차', 1.4/compat = 'N주차' (window_index) */
export function weekLabel(w) {
  if (!w) return '주차';
  if (w.month != null && w.week_of_month != null) return `${w.month}월 ${w.week_of_month}주차`;
  if (w.window_index != null) return `${w.window_index}주차`;
  return '주차';
}
export function opDayCount(w) {
  if (!w) return null;
  if (typeof w.operating_day_count === 'number') return w.operating_day_count;
  if (Array.isArray(w.program_operating_days)) return w.program_operating_days.length;
  return null;
}
