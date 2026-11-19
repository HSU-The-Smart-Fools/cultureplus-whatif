/* Authoritative server capability. Never infer it from data_mode=REAL or a result version. */
export function parseInputPolicy(value) {
  if (!value || value.contract_version !== 'input-policy.1') throw new Error('입력 정책 버전을 확인할 수 없습니다.');
  const daily = value.mode === 'DAILY_PYTHON_DEMO', standard = value.mode === 'STANDARD', sync = value.mode === 'STANDARD_PYTHON_SYNC';
  if ((!daily && !standard && !sync) || value.description_required !== !daily ||
      value.operating_time_required !== !daily || value.description_max_length !== (standard ? 5000 : 1000))
    throw new Error('지원하지 않는 입력 정책입니다.');
  return Object.freeze({ ...value });
}
export const STANDARD_INPUT_POLICY = Object.freeze({contract_version:'input-policy.1',mode:'STANDARD',
  description_required:true,description_max_length:5000,operating_time_required:true});

export function planningIssues(policy,start,end) {
 const w=policy?.forecast_window;if(!w||!start||!end)return [];
 const issues=[];
 if(start<w.first_date||end>w.last_date)issues.push(`예측 가능 기간은 ${w.first_date} ~ ${w.last_date}입니다.`);
 const days=(Date.parse(end+'T00:00:00Z')-Date.parse(start+'T00:00:00Z'))/86400000+1;
 if(days>w.max_program_days)issues.push(`한 기획안의 운영 기간은 최대 ${w.max_program_days}일입니다.`);
 return issues;
}

export function inputPolicyIssues(policy, description, startTime, endTime) {
  if (!policy) return ['입력 조건을 불러오지 못했습니다. 다시 불러온 뒤 진행하십시오.'];
  const issues = [], text = String(description ?? '').trim().replace(/\r\n/g, '\n');
  if (policy.description_required && !text) issues.push('기획안 설명을 입력하십시오.');
  if (text.length > policy.description_max_length) issues.push(`기획안 설명은 ${policy.description_max_length.toLocaleString()}자 이하로 입력하십시오.`);
  if (policy.operating_time_required) {
    const time = /^(?:[01]\d|2[0-3]):[0-5]\d$/;
    if (!time.test(startTime ?? '') || !time.test(endTime ?? '')) issues.push('운영 시작·종료 시간을 선택하십시오.');
    else if (startTime >= endTime) issues.push('종료 시간은 시작 시간보다 늦어야 합니다.');
  }
  return issues;
}

export function aiOptionsIssues(policy,options) {
 const requested=options.interview || options.goalVisitors !== '' && options.goalVisitors != null;
 if(requested && !policy?.ai_options_supported)return ['현재 목표 인원·가상인터뷰를 사용할 수 없습니다. 해당 항목을 비우고 진행하십시오.'];
 const issues=[];
 if(options.interview && (!Number.isInteger(Number(options.nPersonas))||Number(options.nPersonas)<4||Number(options.nPersonas)>24))issues.push('가상인터뷰 인원은 4~24명 사이의 정수로 입력하십시오.');
 if(options.goalVisitors!==''&&options.goalVisitors!=null&&(!Number.isSafeInteger(Number(options.goalVisitors))||Number(options.goalVisitors)<1||Number(options.goalVisitors)>1000000000))issues.push('목표 인원은 1~1,000,000,000명 사이의 정수로 입력하십시오.');
 return issues;
}
