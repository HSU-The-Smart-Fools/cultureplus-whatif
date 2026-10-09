"""Synthetic fixtures only; never import this module from real model inference."""

from datetime import date, timedelta
from ai.api.schema import DAYS, validate_request


def predict(payload):
    validate_request(payload)
    start = date.fromisoformat(payload['start_date'])
    end = date.fromisoformat(payload['end_date'])
    dates = [start + timedelta(days=i) for i in range((end - start).days + 1)]
    weeks = list(dict.fromkeys(f'{d.isocalendar().year}-W{d.isocalendar().week:02d}' for d in dates))
    opened = [d for d in dates if DAYS[d.weekday()] in payload['operating_schedule']['days']]
    season = ('winter', 'spring', 'summer', 'autumn')[start.month % 12 // 3]
    # Deliberately artificial sequence. No fee amount, fitted model, or probability.
    predictions = [dict(week=week, estimate=10000 + i * 300,
                        lower=8500 + i * 300, upper=11500 + i * 300)
                   for i, week in enumerate(weeks)]
    analogs = [
        {'name': '가상 사례 A (Mock)', 'same_conditions': [season],
         'different_conditions': ['시설·행사 유형은 비교하지 않은 고정 예시']},
        {'name': '가상 사례 B (Mock)', 'same_conditions': [payload['fee_status']],
         'different_conditions': ['운영요일은 비교하지 않은 고정 예시']},
    ]
    omitted = {
        'fee_krw': 'numeric fee feature is not validated in MVP',
        'holiday_open_days': '공휴일·대체공휴일 데이터 미연결; 연휴도 계산하지 않음',
        'audience': 'Culture+ 대응 데이터 및 성능 미검증',
        'dwell': 'Culture+ 체류 데이터 및 성능 미검증',
        'weather': '고도화 범위',
        'school_vacation': '고도화 범위',
    }
    return {
        'predictions': predictions,
        'historical_analogs': analogs,
        'calendar_context': {'season': season, 'weekend_open_days': sum(d.weekday() >= 5 for d in opened),
                             'holiday_open_days': None},
        'applied_features': ['season', 'weekend_open_days', 'fee_status'],
        'omitted_features_with_reasons': [dict(feature=k, reason=v) for k, v in omitted.items()],
        'confidence': 'medium',
        'data_quality': {'level': 'medium', 'analog_count': len(analogs)},
        'limitations': [
            'Mock response - 실제 AI 예측 결과가 아님',
            '숫자·구간·Confidence·Data Quality는 테스트 값이며 성능·확률·구간 커버리지를 의미하지 않음',
            'applied_features는 조건 표시용이며 예측 숫자에는 적용하지 않음',
            'Historical Analog는 가상 표시 예시이며 실제 검색 결과가 아님',
            '시설 방문규모이며 프로그램 참여자·티켓 구매자·순증 방문자·매출이 아님',
            '미래 동일 시설의 다른 동시행사는 반영되지 않음',
            '시설 휴관일 및 공휴일·연휴 미반영; season은 시작일 기준',
            '주차는 ISO 월~일 기준이며 기간 경계의 일부 주 및 운영일 없는 주도 테스트 값 반환',
        ],
        'metadata': {'mode': 'mock', 'contract_version': 'v1', 'aggregation': 'facility_week'},
    }

