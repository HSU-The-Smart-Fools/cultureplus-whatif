import {test} from 'node:test';import assert from 'node:assert/strict';
import {planningIssues} from '../src/input-policy.js';
const policy={forecast_window:{first_date:'2026-11-19',last_date:'2027-11-18',max_program_days:182,accuracy_verified:false}};
for(const month of ['01','03','07'])test(`future program 2027-${month} within horizon`,()=>assert.deepEqual(planningIssues(policy,`2027-${month}-02`,`2027-${month}-17`),[]));
test('horizon and program length are independent',()=>{assert.match(planningIssues(policy,'2027-11-01','2027-12-01')[0],/予測|예측/);assert.match(planningIssues(policy,'2027-01-01','2027-07-31')[0],/182/);});
test('legacy policy remains usable',()=>assert.deepEqual(planningIssues({},'2027-01-02','2027-01-17'),[]));
