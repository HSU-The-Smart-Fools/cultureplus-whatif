"""v1.3 static contract checks. Does not run Spring, FastAPI, DB or any model.

Checks: OpenAPI 3.0.3 syntax, every fixture against its schema, 14 operation IDs,
cross-fixture ID/version consistency, result arithmetic, Before/After invariants,
and negative mutations that must be rejected.
"""
import json
import sys
from copy import deepcopy
from datetime import date, timedelta
from decimal import Decimal, ROUND_HALF_UP
from pathlib import Path

from openapi_spec_validator import validate
from openapi_schema_validator import OAS30Validator

ROOT = Path(__file__).resolve().parents[1]
spec = json.loads((ROOT / 'openapi_v1.3.json').read_text(encoding='utf-8'))
validate(spec)  # OpenAPI document syntax
import yaml
assert yaml.safe_load((ROOT / 'openapi_v1.3.yaml').read_text(encoding='utf-8')) == spec, 'YAML and JSON differ'

def validator(name):
    # Root wrapper so that '#/components/schemas/...' references resolve inside the spec.
    schema = {'$ref': f'#/components/schemas/{name}', 'components': spec['components']}
    return OAS30Validator(schema, format_checker=OAS30Validator.FORMAT_CHECKER)

results = []
def ok(label):
    results.append(label)

manifest = json.loads((ROOT / 'fixture_manifest.json').read_text(encoding='utf-8'))
for item in manifest:
    payload = json.loads((ROOT / item['file']).read_text(encoding='utf-8'))
    validator(item['schema']).validate(payload)
ok(f'schema: {len(manifest)} fixtures valid')

def read(name):
    return json.loads((ROOT / 'examples' / name).read_text(encoding='utf-8'))

def pct(b, p):
    return float((Decimal(str(p - b)) / Decimal(str(b)) * 100).quantize(Decimal('0.01'), rounding=ROUND_HALF_UP))

DAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN']

def operating_days(start, end, schedule):
    """Actual program days = period ∩ weekdays − closed_dates (verified facility closures are AI/Data-side)."""
    a, e = date.fromisoformat(start), date.fromisoformat(end)
    closed = set(schedule.get('closed_dates', []))
    days = [(a + timedelta(n)) for n in range((e - a).days + 1)]
    return [d.isoformat() for d in days if DAYS[d.weekday()] in schedule['days_of_week'] and d.isoformat() not in closed]

def check_prediction(pr, *, scenario, status, mode, origin, selected_model, snapshot, fallbacks):
    """B2 result-validation rules expressed as assertions. pr = PredictionPayload-shaped dict."""
    ws = pr['weekly_predictions']; p = pr['period_summary']; base = pr['baseline']
    assert pr['model_version'] == selected_model and pr['data_snapshot_id'] == snapshot
    # model versions / FALLBACK
    if status == 'COMPLETED':
        assert pr['executed_model_version'] == selected_model and pr['fallback_reason_code'] is None
    else:
        assert pr['executed_model_version'] != selected_model and pr['executed_model_version'] in fallbacks
        assert pr['fallback_reason_code']
    # weeks and period
    starts = [w['week']['start_date'] for w in ws]
    assert ws and len(ws) == p['week_count'] and len(set(starts)) == len(ws) and starts == sorted(starts)
    assert abs(sum(w['with_program']['estimate'] for w in ws) - p['with_program_total']) <= .01
    assert p['requested_start_date'] == scenario['start_date'] and p['requested_end_date'] == scenario['end_date']
    assert p['aggregated_start_date'] == ws[0]['week']['start_date'] and p['aggregated_end_date'] == ws[-1]['week']['end_date']
    assert p['aggregation_note_code'] == 'FULL_SOURCE_WEEKS_NOT_EXACT_EVENT_DAYS'
    for w in ws:
        z = w['week']; a = date.fromisoformat(z['start_date']); e = date.fromisoformat(z['end_date'])
        assert 0 <= (e - a).days <= 6
        assert z['overlap_start_date'] == max(z['start_date'], p['requested_start_date'])
        assert z['overlap_end_date'] == min(z['end_date'], p['requested_end_date'])
        assert operating_days(z['overlap_start_date'], z['overlap_end_date'], scenario['operating_schedule']) == z['program_operating_days']
        assert z['program_operating_days'], 'week without operating day must be excluded'
        i = w['with_program']; assert (i['lower'] is None) == (i['upper'] is None)
        if i['lower'] is None: assert i['interval_reason_code']
        else: assert 0 <= i['lower'] <= i['estimate'] <= i['upper']
    assert (p['lower'] is None) == (p['upper'] is None)
    if p['lower'] is None: assert p['interval_reason_code']
    # scenario runs: same model conditions for Before and After
    runs = {r['scenario']: r for r in pr['scenario_runs']}
    assert set(runs) == {'WITH_PROGRAM', 'WITHOUT_PROGRAM'}
    wp, wo = runs['WITH_PROGRAM'], runs['WITHOUT_PROGRAM']
    ref = (pr['executed_model_version'], snapshot, origin, starts)
    assert wp['run_status'] == 'EXECUTED' and wp['excluded_feature_groups'] == []
    assert (wp['model_version'], wp['data_snapshot_id'], wp['forecast_origin'], wp['target_week_start_dates']) == ref
    assert wo['excluded_feature_groups'] == ['NEW_PROGRAM']
    bs = [w['baseline'] for w in ws]
    if wo['run_status'] == 'NOT_RUN':
        assert wo['reason_code'] and wo['model_version'] is None and wo['target_week_start_dates'] == []
        assert all(x is None for x in bs)
        assert {'metric': 'baseline', 'reason_code': base['reason_code']} in pr['unavailable_metrics']
    else:
        assert (wo['model_version'], wo['data_snapshot_id'], wo['forecast_origin'], wo['target_week_start_dates']) == ref
        assert wo['feature_set_version'] == wp['feature_set_version']
        assert all(x is not None for x in bs)
    # Before definition and status
    assert base['method'] == 'MODEL_WITHOUT_PROGRAM' and base['is_counterfactual'] is True
    assert base['counterfactual_basis'] == 'MODEL_CONDITIONAL' and base['selection_rule'] == 'EXCLUDE_NEW_PROGRAM'
    total = sum(bs) if all(x is not None for x in bs) else None
    assert p['baseline_total'] == total == base['period_total']
    if total is None: assert base['reason_code']
    new_program_applied = any(f['feature_group'] == 'NEW_PROGRAM' for f in pr['applied_features'])
    if mode == 'MOCK':
        assert base['provenance'] == 'MOCK' and base['validation_status'] in ('NOT_EVALUATED', 'NOT_VALIDATED')
        assert pr['target_definition']['point_estimate_type'] == 'MOCK_FIXED'
        assert pr['validation_metrics'] is None
        assert any(l['code'] == 'MOCK_ONLY' for l in pr['limitations'])
    else:
        assert base['provenance'] == 'MODEL' and all(w['provenance'] != 'MOCK' for w in ws)
        assert pr['target_definition']['point_estimate_type'] != 'MOCK_FIXED'
        if total is not None: assert base['validation_status'] == 'VALIDATED'
        if not new_program_applied:  # inputs did not reach the model -> Before must equal After
            assert wo['run_status'] == 'REUSED_WITH_PROGRAM' and wo['reason_code'] == 'PROGRAM_FEATURES_NOT_APPLIED'
    if wo['run_status'] == 'REUSED_WITH_PROGRAM':
        assert all(w['baseline'] == w['with_program']['estimate'] for w in ws)
    # comparisons
    comps = [(w['baseline'], w['with_program']['estimate'], w['comparison']) for w in ws]
    comps.append((total, p['with_program_total'], pr['comparison']))
    for b, x, c in comps:
        assert c['comparison_type'] == 'MODEL_SCENARIO_DIFFERENCE' and c['is_causal_effect'] is False
        if b is None:
            assert c['absolute_change'] is None and c['percent_change'] is None and c['reason_code'] == 'BASELINE_UNAVAILABLE'
        else:
            assert abs(c['absolute_change'] - (x - b)) <= .01
            if b == 0: assert c['percent_change'] is None and c['reason_code'] == 'ZERO_BASELINE'
            else: assert abs(c['percent_change'] - pct(b, x)) <= .01
    codes = {l['code'] for l in pr['limitations']}
    assert {'NOT_CAUSAL', 'MODEL_CONDITIONAL_DIFFERENCE'} <= codes
    assert pr['data_quality']['analog_count'] >= len(pr['historical_analogs'])
    assert len({a['event_id'] for a in pr['historical_analogs']}) == len(pr['historical_analogs'])

req = read('06_simulation_request.json')
val = read('13_internal_validate_response.json')
job = read('14_internal_job_request.json')
pub = read('11_simulation_result_response.json')
ai = read('17_internal_job_result.json')
pub_noB = read('25_result_before_unavailable.json')
ai_fb = read('26_internal_job_result_fallback.json')

ctx = dict(origin=job['forecast_origin'], selected_model=job['model_version'],
           snapshot=job['data_snapshot_id'], fallbacks=val['fallback_model_versions'])
# fixed at admission: I02 -> I03 -> result
assert val['model_version'] == job['model_version'] and val['data_snapshot_id'] == job['data_snapshot_id']
assert read('07_validate_response.json')['model_version'] == val['model_version']
for r in (pub, pub_noB):
    assert r['contract_version'] == '1.3.0'
    for k in ['simulation_id', 'forecast_origin', 'data_mode']: assert r[k] == job[k]
    check_prediction(r, scenario=r['plan']['scenario'], status=r['status'], mode=r['data_mode'], **ctx)
for env in (ai, ai_fb):
    for k in ['simulation_id', 'forecast_origin', 'data_mode']: assert env[k] == job[k]
    for field in ['plan', 'simulation_id', 'contract_version']: assert field not in env['prediction']
    check_prediction(env['prediction'], scenario=job['simulation_request'], status=env['status'],
                     mode=env['data_mode'], **ctx)
# Public result = AI prediction + envelope (no value changed by B2)
for k, v in ai['prediction'].items(): assert pub[k] == v, k
assert {a['attr_id'] for a in job['confirmed_attributes']} == set(job['simulation_request']['confirmed_attributes'])
ok('fixtures: IDs, versions, arithmetic, Before/After invariants (11, 17, 25, 26)')

# closed_dates: excluded from operating days; normalized form always has the field
c27 = read('27_simulation_request_closed_dates.json')
assert operating_days('2026-11-16', '2026-11-22', c27['operating_schedule']) == ['2026-11-21']
assert operating_days('2026-11-23', '2026-11-29', c27['operating_schedule']) == ['2026-11-28', '2026-11-29']
assert all(c27['start_date'] <= d <= c27['end_date'] for d in c27['operating_schedule']['closed_dates'])
for env in (job, read('12_internal_validate_request.json')):
    assert env['simulation_request']['operating_schedule']['closed_dates'] == sorted(set(env['simulation_request']['operating_schedule']['closed_dates']))
ok('closed_dates: excluded from program_operating_days (examples/27)')

# ---------- negative mutations: each must be rejected
def realize(r):
    """Turn the MOCK result into a REAL-shaped object for REAL-only rules (test-only, not a fixture)."""
    r = deepcopy(r); r['data_mode'] = 'REAL'
    r['baseline'].update(provenance='MODEL', validation_status='VALIDATED', reason_code=None)
    r['target_definition']['point_estimate_type'] = 'MEAN'
    for w in r['weekly_predictions']: w['provenance'] = 'MODEL'
    r['applied_features'] = [{"name": "open_days_week", "purpose": "PREDICTION", "provenance": "MODEL", "feature_group": "NEW_PROGRAM"}]
    return r

def must_fail(label, obj, **kw):
    c = dict(ctx); c.update(kw.pop('ctx', {}))
    try:
        check_prediction(obj, scenario=obj['plan']['scenario'], status=obj['status'], mode=obj['data_mode'], **c)
    except AssertionError:
        return label
    raise AssertionError('negative check missed: ' + label)

real = realize(pub)
check_prediction(real, scenario=real['plan']['scenario'], status='COMPLETED', mode='REAL', **ctx)  # sanity: REAL shape passes
neg = []
def m(label, fn, base=pub):
    bad = deepcopy(base); fn(bad); neg.append(must_fail(label, bad))
m('sum mismatch', lambda b: b['period_summary'].__setitem__('with_program_total', 20000))
m('interval one-sided', lambda b: b['weekly_predictions'][0]['with_program'].__setitem__('upper', 100))
m('causal flag', lambda b: b['comparison'].__setitem__('is_causal_effect', True))
m('duplicate week', lambda b: b['weekly_predictions'].append(deepcopy(b['weekly_predictions'][0])))
m('Before from different model', lambda b: b['scenario_runs'][1].__setitem__('model_version', 'other_model'))
m('Before different snapshot', lambda b: b['scenario_runs'][1].__setitem__('data_snapshot_id', 'other_snapshot'))
m('Before different forecast_origin', lambda b: b['scenario_runs'][1].__setitem__('forecast_origin', '2026-10-01'))
m('Before different target weeks', lambda b: b['scenario_runs'][1].__setitem__('target_week_start_dates', ['2026-11-16']))
m('Before did not exclude NEW_PROGRAM', lambda b: b['scenario_runs'][1].__setitem__('excluded_feature_groups', []))
m('wrong baseline method', lambda b: b['baseline'].__setitem__('method', 'HISTORICAL_REFERENCE'))
m('Before null but comparison numeric', lambda b: b['comparison'].__setitem__('absolute_change', 1), base=pub_noB)
m('Before null but week value present', lambda b: b['weekly_predictions'][0].__setitem__('baseline', 8200), base=pub_noB)
m('COMPLETED with different executed model', lambda b: b.__setitem__('executed_model_version', 'mock_fallback_1.3'))
def fb_no_reason(b): b['status'] = 'FALLBACK'; b['executed_model_version'] = 'mock_fallback_1.3'; b['scenario_runs'][0]['model_version'] = b['scenario_runs'][1]['model_version'] = 'mock_fallback_1.3'
m('FALLBACK without reason', fb_no_reason)
def fb_unlisted(b): fb_no_reason(b); b['fallback_reason_code'] = 'X'; b['executed_model_version'] = 'unlisted'; b['scenario_runs'][0]['model_version'] = b['scenario_runs'][1]['model_version'] = 'unlisted'
m('FALLBACK model not allowed at I02', fb_unlisted)
m('MOCK claims VALIDATED Before', lambda b: b['baseline'].__setitem__('validation_status', 'VALIDATED') or b['baseline'].__setitem__('provenance', 'MODEL'))
m('REAL Before not validated', lambda b: b['baseline'].__setitem__('validation_status', 'NOT_VALIDATED'), base=real)
m('REAL MOCK_FIXED estimate type', lambda b: b['target_definition'].__setitem__('point_estimate_type', 'MOCK_FIXED'), base=real)
def no_program(b): b['applied_features'][0]['feature_group'] = 'FACILITY_PROFILE'
m('REAL inputs unapplied but Before != After', no_program, base=real)
def closed_not_excluded(b): b['plan']['scenario']['operating_schedule']['closed_dates'] = ['2026-11-22']
m('closed date still counted as operating day', closed_not_excluded)
m('missing MODEL_CONDITIONAL_DIFFERENCE limitation', lambda b: b.__setitem__('limitations', [l for l in b['limitations'] if l['code'] != 'MODEL_CONDITIONAL_DIFFERENCE']))
# REAL + unapplied + REUSED with equal values must PASS
eq = deepcopy(real); no_program(eq)
for w in eq['weekly_predictions']:
    w['baseline'] = w['with_program']['estimate']; w['comparison'].update(absolute_change=0, percent_change=0.0)
eq['baseline']['period_total'] = eq['period_summary']['baseline_total'] = eq['period_summary']['with_program_total']
eq['comparison'].update(absolute_change=0, percent_change=0.0)
eq['scenario_runs'][1].update(run_status='REUSED_WITH_PROGRAM', reason_code='PROGRAM_FEATURES_NOT_APPLIED')
check_prediction(eq, scenario=eq['plan']['scenario'], status='COMPLETED', mode='REAL', **ctx)
ok(f'negative: {len(neg)} invalid results rejected; REAL-shaped valid and Before=After cases accepted')

# ---------- schema-level rejections
def schema_rejects(schema, obj): return bool(list(validator(schema).iter_errors(obj)))
for k, v in [('data_mode', 'REAL'), ('event_type', 'WRONG'), ('fee', None), ('plan_version', 0)]:
    bad = read('06_simulation_request.json'); bad[k] = v
    assert schema_rejects('ScenarioInput', bad), k
for path, v in [(('baseline', 'is_counterfactual'), False), (('baseline', 'method'), 'MOCK_FIXTURE'),
                (('comparison', 'comparison_type'), 'REFERENCE_BASELINE'), (('baseline', 'validation_status'), None)]:
    bad = deepcopy(pub); bad[path[0]][path[1]] = v
    assert schema_rejects('SimulationResult', bad), path
bad = deepcopy(pub); del bad['scenario_runs']; assert schema_rejects('SimulationResult', bad)
bad = deepcopy(pub); bad['scenario_runs'] = bad['scenario_runs'][:1]; assert schema_rejects('SimulationResult', bad)
bad = deepcopy(val); del bad['fallback_model_versions']; assert schema_rejects('AIValidateResponse', bad)
bad = deepcopy(c27); bad['operating_schedule']['closed_dates'] = ['2026-11-22', '2026-11-22']; assert schema_rejects('ScenarioInput', bad)
bad = deepcopy(c27); bad['operating_schedule']['closed_dates'] = ['2026/11/22']; assert schema_rejects('ScenarioInput', bad)
bad = deepcopy(job); del bad['simulation_request']['operating_schedule']['closed_dates']; assert schema_rejects('AIJobRequest', bad)
ok('schema rejects: unknown/enum/null on input; old v1.2 baseline values; missing scenario_runs/fallback list; duplicate/bad closed_dates; normalized schedule without closed_dates')

expected = {f'P{i:02}' for i in range(1, 9)} | {f'I{i:02}' for i in range(1, 6)} | {'H01'}
actual = {op['operationId'] for p in spec['paths'].values() for method, op in p.items() if method in ['get', 'post']}
assert expected == actual
ok('operations: 8 Public + 5 Internal + Health')

for line in results: print('PASS', line)
print(f'PASS: OpenAPI 3.0.3, {len(manifest)} fixtures, 14 operations, Before/After invariants, {len(neg)} negative cases')
