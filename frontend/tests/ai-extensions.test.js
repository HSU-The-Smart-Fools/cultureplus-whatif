import {test} from 'node:test';import assert from 'node:assert/strict';import fs from 'node:fs';
import {aiOptionsIssues} from '../src/input-policy.js';import {normalizeResult} from '../src/result-normalize.js';
const policy={ai_options_supported:true};
for(const n of [4,8,24])test(`interview count ${n}`,()=>assert.deepEqual(aiOptionsIssues(policy,{interview:true,nPersonas:n,goalVisitors:''}),[]));
for(const n of [3,25,4.5,''])test(`invalid interview count ${n}`,()=>assert(aiOptionsIssues(policy,{interview:true,nPersonas:n,goalVisitors:''}).length));
test('goal and capability validation',()=>{for(const n of [0,-1,1.5,1000000001])assert(aiOptionsIssues(policy,{interview:false,goalVisitors:n}).length);assert(aiOptionsIssues(null,{interview:true,nPersonas:8}).length);});
test('extension version merges reviewed blocks and availability without changing core',()=>{
 const raw=JSON.parse(fs.readFileSync(new URL('../src/mock/fixtures/33_result_compat2_backend_example.json',import.meta.url)));const old=normalizeResult(raw);
 raw.ai_insights.contract_version='python-ai-insights.2';raw.ai_insights.extensions={contract_version:'python-ai-extensions.1',blocks:{interview:{status:'UNAVAILABLE',reason_code:'LLM_NOT_CONFIGURED'},goal_probability:{goal:30000,predicted:120,probability_pct:7}},availability:{interview:'PROVIDED_ALLOWLISTED_FIELDS_ONLY',goal_probability:'PROVIDED_ALLOWLISTED_FIELDS_ONLY'}};
 const n=normalizeResult(raw);assert(n.ok);assert.equal(n.R.insights.blocks.interview.status,'UNAVAILABLE');assert.equal(n.R.insights.blocks.goal_probability.probability_pct,7);assert.deepEqual(n.R.period_summary,old.R.period_summary);
 raw.ai_insights.extensions.contract_version='unknown';assert.equal(normalizeResult(raw).R.insights.blocks.interview,undefined);
});
test('UI includes mandatory disclosure and never shows mock as meaningful',()=>{
 const source=fs.readFileSync(new URL('../src/screens/result.js',import.meta.url),'utf8');assert(source.includes('iv.meaningful !== true'));assert(source.includes('실제 이용자를 대상으로 실시한 설문조사가 아닙니다.'));
});
test('OpenAI interview preserves synthetic basis without changing forecast',()=>{
 const raw=JSON.parse(fs.readFileSync(new URL('../src/mock/fixtures/33_result_compat2_backend_example.json',import.meta.url)));const before=normalizeResult(raw).R.period_summary;
 raw.ai_insights.contract_version='python-ai-insights.2';raw.ai_insights.extensions={contract_version:'python-ai-extensions.1',blocks:{interview:{status:'COMPLETED',meaningful:true,provider:'openai:gpt-6-luna',data_basis:'SYNTHETIC_PERSONAS_MINIMAL_PROGRAM',n_personas:4,answers:[],summary:{}}},availability:{interview:'PROVIDED_ALLOWLISTED_FIELDS_ONLY'}};
 const r=normalizeResult(raw);assert.equal(r.R.insights.blocks.interview.data_basis,'SYNTHETIC_PERSONAS_MINIMAL_PROGRAM');assert.deepEqual(r.R.period_summary,before);
});
test('UI explains provider failures and minimal synthetic input',()=>{
 const source=fs.readFileSync(new URL('../src/screens/result.js',import.meta.url),'utf8');for(const key of ['AUTH_FAILED','BILLING_LIMIT','RATE_LIMIT','PROVIDER_SERVER_ERROR','INTERVIEW_COUNT_MISMATCH','INVALID_INTERVIEW_RESULT','BUDGET_LIMIT'])assert(source.includes(key));assert(source.includes('시설별 근거는 사용하지 않았습니다.'));
});
test('durable budget and uncertainty have explicit UI explanations',()=>{
 const source=fs.readFileSync(new URL('../src/screens/result.js',import.meta.url),'utf8');for(const reason of ['BUDGET_UNAVAILABLE','INTERVIEW_ALREADY_DISPATCHED','INTERVIEW_REQUEST_CONFLICT','INTERVIEW_BUSY','INTERVIEW_QUALITY_REJECTED'])assert(source.includes(reason));assert(source.includes('중복 과금 방지'));assert(source.includes('영속 호출·예상 비용 한도'));
});
test('budget refusal keeps forecast normalization and restores reason',()=>{
 const raw=JSON.parse(fs.readFileSync(new URL('../src/mock/fixtures/33_result_compat2_backend_example.json',import.meta.url)));const before=normalizeResult(raw).R.period_summary;
 raw.ai_insights.contract_version='python-ai-insights.2';raw.ai_insights.extensions={contract_version:'python-ai-extensions.1',blocks:{interview:{status:'UNAVAILABLE',meaningful:false,reason_code:'BUDGET_LIMIT',n_personas:0,answers:[],summary:{}}},availability:{interview:'PROVIDED_ALLOWLISTED_FIELDS_ONLY'}};
 const n=normalizeResult(raw);assert(n.ok);assert.deepEqual(n.R.period_summary,before);assert.equal(n.R.insights.blocks.interview.reason_code,'BUDGET_LIMIT');
});
