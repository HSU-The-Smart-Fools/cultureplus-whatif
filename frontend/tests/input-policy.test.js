import {test} from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {parseInputPolicy,inputPolicyIssues,STANDARD_INPUT_POLICY as standard} from '../src/input-policy.js';
import {normalizeResult} from '../src/result-normalize.js';
const daily={contract_version:'input-policy.1',mode:'DAILY_PYTHON_DEMO',description_required:false,description_max_length:1000,operating_time_required:false};
for(const description of [undefined,null,'','   ','가'.repeat(1000)])test(`daily accepts description ${description?.length ?? 'missing/null'}`,()=>{
 assert.deepEqual(inputPolicyIssues(parseInputPolicy(daily),description,null,null),[]);
});
test('daily rejects 1001 without truncation',()=>{const text='가'.repeat(1001);assert.match(inputPolicyIssues(daily,text,null,null)[0],/1,000/);assert.equal(text.length,1001);});
test('standard valid explicit times and description',()=>assert.deepEqual(inputPolicyIssues(standard,'내용','14:00','20:00'),[]));
test('standard missing/partial/reversed times',()=>{for(const [s,e]of [[null,null],['14:00',null],['20:00','14:00']])assert(inputPolicyIssues(standard,'내용',s,e).length);});
test('standard requires description',()=>{for(const d of [null,'',' '])assert(inputPolicyIssues(standard,d,'14:00','20:00').length);});
test('standard preserves 5000 limit',()=>{assert.deepEqual(inputPolicyIssues(standard,'가'.repeat(5000),'14:00','20:00'),[]);assert(inputPolicyIssues(standard,'가'.repeat(5001),'14:00','20:00').length);});
test('standard Python-sync is strict but uses 1000 model limit',()=>{
 const p=parseInputPolicy({...standard,mode:'STANDARD_PYTHON_SYNC',description_max_length:1000});
 assert.deepEqual(inputPolicyIssues(p,'가'.repeat(1000),'14:00','20:00'),[]);
 assert(inputPolicyIssues(p,'가'.repeat(1001),'14:00','20:00').length);
 assert(inputPolicyIssues(p,'',null,null).length);
});
test('unknown unavailable conflicting capability fails closed',()=>{
 for(const x of [null,{}, {...daily,mode:'REAL'}, {...daily,description_max_length:5000},{...daily,operating_time_required:true}])assert.throws(()=>parseInputPolicy(x));
 assert(inputPolicyIssues(null,'내용','14:00','20:00').length);
});
globalThis.matchMedia=()=>({matches:true});globalThis.location={search:''};
const fields={pname:{value:'프로젝트 이름'},pdesc:{value:''}};
globalThis.document={getElementById:id=>fields[id]};
const {S,INPUT,toScenarioInput}=await import('../src/core.js');
Object.assign(S,{place:{facility_id:'FAC_DEMO_001'},etype:'EXHIBITION',start:new Date(2026,10,16),end:new Date(2026,10,29),offW:new Set([1,2,3,4,5]),feeType:'FREE'});
test('new form has no default times',()=>{assert.equal(S.t0,null);assert.equal(S.t1,null);});
test('daily actual scenario serialization omits hidden times and preserves empty description',()=>{
 INPUT.policy=parseInputPolicy(daily);S.t0=840;S.t1=1200;const b=JSON.parse(JSON.stringify(toScenarioInput()));assert.equal(b.description,'');assert(!('start_time'in b.operating_schedule));assert(!('end_time'in b.operating_schedule));
});
test('standard serialization requires explicit inputs',()=>{
 INPUT.policy=standard;S.t0=null;S.t1=null;fields.pdesc.value='내용';assert.throws(toScenarioInput);
 S.t0=840;S.t1=1200;const b=toScenarioInput();assert.equal(b.operating_schedule.start_time,'14:00');assert.equal(b.operating_schedule.end_time,'20:00');
 fields.pdesc.value='';assert.throws(toScenarioInput);
});
test('unknown policy cannot serialize',()=>{INPUT.policy=null;assert.throws(toScenarioInput);});
test('no goal or interview input is invented',()=>{INPUT.policy=daily;fields.pdesc.value='';const b=toScenarioInput();for(const k of ['interview','n_personas','goal','goal_visitors'])assert(!(k in b));});
test('extension input serializes only explicit enabled options',()=>{
 INPUT.policy={...daily,ai_options_supported:true};S.interview=true;S.nPersonas=24;S.goalVisitors='30000';
 assert.deepEqual(JSON.parse(JSON.stringify(toScenarioInput())).ai_options,{interview:true,n_personas:24,goal_visitors:30000});
 S.interview=false;S.goalVisitors='';assert.deepEqual(toScenarioInput().ai_options,{interview:false});
});
test('invalid extension input cannot serialize or silently round',()=>{
 INPUT.policy={...daily,ai_options_supported:true};S.interview=true;S.nPersonas=4.5;assert.throws(toScenarioInput);
 S.nPersonas=8;S.interview=false;S.goalVisitors=0;assert.throws(toScenarioInput);S.goalVisitors='';
});
for(const file of fs.readdirSync(new URL('../src/mock/fixtures/',import.meta.url)).filter(x=>/^2[89]_|^3[0-6]_/.test(x)||x==='11_simulation_result_response.json'))test('normalize '+file,()=>{
 const raw=JSON.parse(fs.readFileSync(new URL('../src/mock/fixtures/'+file,import.meta.url)));const normalized=normalizeResult(raw);assert(normalized.ok);
});
test('unknown/null/missing blocks safe',()=>{
 assert.equal(normalizeResult(null).ok,false);assert.equal(normalizeResult({contract_version:'9.9.9'}).ok,false);
 const raw=JSON.parse(fs.readFileSync(new URL('../src/mock/fixtures/33_result_compat2_backend_example.json',import.meta.url)));raw.ai_insights.blocks={};assert(normalizeResult(raw).ok);
});
test('real API client discovers policy then serializes P04/P05/P06 without transformations',async()=>{
 const calls=[],original=globalThis.fetch;
 globalThis.fetch=async(url,options)=>{calls.push({url,...options});return {ok:true,status:200,headers:new Headers(),text:async()=>JSON.stringify(url.endsWith('input-policy')?daily:{ok:true})};};
 try {
  let source=fs.readFileSync(new URL('../src/api.js',import.meta.url),'utf8');
  source=source.replace("import * as mock from './mock/mockServer.js';",'const mock={};')
   .replace("'./input-policy.js'",JSON.stringify(new URL('../src/input-policy.js',import.meta.url).href))
   .replace('import.meta.env',JSON.stringify({VITE_USE_MOCK:'false',VITE_SAME_ORIGIN_API:'true'}));
  const api=await import('data:text/javascript;base64,'+Buffer.from(source).toString('base64'));
  INPUT.policy=parseInputPolicy(await api.getInputPolicy());fields.pdesc.value='';const b=toScenarioInput();
  await api.structurePlan(b);await api.validateScenario(b);await api.startSimulation(b,'INPUT_POLICY_TEST');
  assert.equal(calls[0].url,'/api/v1/planner/input-policy');
  assert.deepEqual(Object.keys(JSON.parse(calls[1].body)).sort(),['description','event_type','program_name']);
  assert.equal(JSON.parse(calls[1].body).description,'');assert.equal(calls[2].body,calls[3].body);
  assert(!('start_time'in JSON.parse(calls[3].body).operating_schedule));
  assert.equal(calls[3].headers['Idempotency-Key'],'INPUT_POLICY_TEST');
 } finally {globalThis.fetch=original;}
});
