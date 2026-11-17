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

export function inputPolicyIssues(policy, description, startTime, endTime) {
  if (!policy) return ['백엔드 입력 정책을 확인하지 못했습니다. 다시 불러온 뒤 진행해 주세요.'];
  const issues = [], text = String(description ?? '').trim().replace(/\r\n/g, '\n');
  if (policy.description_required && !text) issues.push('프로그램 설명을 입력해 주세요.');
  if (text.length > policy.description_max_length) issues.push(`설명은 ${policy.description_max_length.toLocaleString()}자 이하여야 합니다. 입력을 직접 줄여 주세요.`);
  if (policy.operating_time_required) {
    const time = /^(?:[01]\d|2[0-3]):[0-5]\d$/;
    if (!time.test(startTime ?? '') || !time.test(endTime ?? '')) issues.push('운영 시작·종료 시간을 직접 선택해 주세요.');
    else if (startTime >= endTime) issues.push('종료 시간은 시작 시간보다 늦어야 합니다.');
  }
  return issues;
}
