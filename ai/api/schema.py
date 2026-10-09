"""AI internal v1 request/response validation shared by mock and future inference (Python 3.10+)."""

from datetime import date, datetime


DAYS = ('MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN')
FEES = ('FREE', 'PAID', 'PARTLY_PAID', 'UNKNOWN')


class ValidationError(ValueError):
    pass


def require(condition, message):
    if not condition:
        raise ValidationError(message)


def validate_request(payload):
    require(isinstance(payload, dict), 'Request must be a JSON object')
    required = {'facility_id', 'program_name', 'event_type', 'start_date',
                'end_date', 'operating_schedule', 'fee_status', 'forecast_origin'}
    allowed = required | {'description', 'target_audience', 'fee_krw'}
    require(not (required - payload.keys()),
            'Missing fields: ' + ', '.join(sorted(required - payload.keys())))
    require(not (payload.keys() - allowed),
            'Unknown fields: ' + ', '.join(sorted(payload.keys() - allowed)))
    for name in ('facility_id', 'program_name', 'event_type'):
        require(isinstance(payload[name], str) and bool(payload[name].strip()),
                name + ' must be a non-empty string')
    require(isinstance(payload.get('description', ''), str), 'description must be a string')
    dates = []
    for name in ('start_date', 'end_date'):
        value = payload[name]
        require(isinstance(value, str), name + ' must be YYYY-MM-DD')
        try:
            parsed = date.fromisoformat(value)
        except ValueError:
            raise ValidationError(name + ' must be YYYY-MM-DD') from None
        require(parsed.isoformat() == value, name + ' must be YYYY-MM-DD')
        dates.append(parsed)
    require(0 <= (dates[1] - dates[0]).days <= 365,
            'Date range must be ordered and at most 366 inclusive days')
    schedule = payload['operating_schedule']
    require(isinstance(schedule, dict), 'operating_schedule must be an object')
    require(set(schedule) == {'days', 'start_time', 'end_time'},
            'operating_schedule requires only days, start_time, end_time')
    days = schedule['days']
    require(isinstance(days, list) and bool(days), 'days must be a non-empty array')
    require(all(isinstance(day, str) and day in DAYS for day in days), 'Invalid operating day')
    require(len(set(days)) == len(days), 'Duplicate operating days')
    for name in ('start_time', 'end_time'):
        value = schedule[name]
        require(isinstance(value, str), name + ' must be HH:MM')
        try:
            parsed = datetime.strptime(value, '%H:%M')
        except ValueError:
            raise ValidationError(name + ' must be HH:MM') from None
        require(parsed.strftime('%H:%M') == value, name + ' must be HH:MM')
    require(schedule['start_time'] < schedule['end_time'], 'Operating times must be ordered within one day')
    require(payload['fee_status'] in FEES, 'Invalid fee_status')
    fee = payload.get('fee_krw')
    require(fee is None or (type(fee) is int and fee >= 0), 'fee_krw must be a nonnegative integer or null')
    audience = payload.get('target_audience', [])
    require(isinstance(audience, list) and all(isinstance(a, str) for a in audience),
            'target_audience must be an array of strings')
    origin = payload['forecast_origin']
    require(isinstance(origin, str), 'forecast_origin must be an ISO timestamp with timezone')
    try:
        parsed = datetime.fromisoformat(origin.replace('Z', '+00:00'))
    except ValueError:
        raise ValidationError('Invalid forecast_origin') from None
    require(parsed.tzinfo is not None, 'forecast_origin requires a timezone')
    return payload


def validate_response(payload):
    """Fail closed if the upstream cannot supply the UI's minimum result fields."""
    require(isinstance(payload, dict), 'AI response must be an object')
    required = {'predictions', 'historical_analogs', 'calendar_context', 'applied_features',
                'omitted_features_with_reasons', 'confidence', 'data_quality', 'limitations', 'metadata'}
    require(required <= payload.keys(), 'AI response is missing result fields')
    metadata = payload['metadata']
    require(isinstance(metadata, dict) and metadata.get('mode') in ('mock', 'real')
            and metadata.get('contract_version') == 'v1'
            and metadata.get('aggregation') == 'facility_week', 'Invalid metadata')
    require(isinstance(payload['predictions'], list) and bool(payload['predictions']), 'Missing predictions')
    for prediction in payload['predictions']:
        require(isinstance(prediction, dict) and {'week', 'estimate', 'lower', 'upper'} <= prediction.keys(),
                'Invalid prediction')
        require(isinstance(prediction['week'], str), 'Invalid week')
        try:
            date.fromisocalendar(int(prediction['week'][:4]), int(prediction['week'][6:]), 1)
        except (ValueError, TypeError):
            raise ValidationError('Invalid ISO week') from None
        require(len(prediction['week']) == 8 and prediction['week'][4:6] == '-W', 'Invalid ISO week')
        require(all(type(prediction[key]) is int for key in ('lower', 'estimate', 'upper')),
                'Prediction values must be integers')
        require(0 <= prediction['lower'] <= prediction['estimate'] <= prediction['upper'], 'Invalid interval')
    require(payload['confidence'] in ('low', 'medium', 'high'), 'Invalid confidence')
    quality = payload['data_quality']
    require(isinstance(quality, dict) and quality.get('level') in ('low', 'medium', 'high')
            and type(quality.get('analog_count')) is int and quality['analog_count'] >= 0, 'Invalid data_quality')
    calendar = payload['calendar_context']
    require(isinstance(calendar, dict) and calendar.get('season') in ('spring', 'summer', 'autumn', 'winter')
            and type(calendar.get('weekend_open_days')) is int and calendar['weekend_open_days'] >= 0
            and 'holiday_open_days' in calendar, 'Invalid calendar_context')
    require(calendar['holiday_open_days'] is None or
            (type(calendar['holiday_open_days']) is int and calendar['holiday_open_days'] >= 0), 'Invalid holiday count')
    for name in ('applied_features', 'limitations'):
        require(isinstance(payload[name], list) and all(isinstance(v, str) for v in payload[name]), 'Invalid ' + name)
    require(isinstance(payload['historical_analogs'], list), 'Invalid analogs')
    for analog in payload['historical_analogs']:
        require(isinstance(analog, dict) and isinstance(analog.get('name'), str), 'Invalid analog')
        for key in ('same_conditions', 'different_conditions'):
            require(isinstance(analog.get(key), list) and all(isinstance(v, str) for v in analog[key]), 'Invalid analog conditions')
    require(isinstance(payload['omitted_features_with_reasons'], list), 'Invalid omitted features')
    for item in payload['omitted_features_with_reasons']:
        require(isinstance(item, dict) and all(isinstance(item.get(key), str) for key in ('feature', 'reason')),
                'Invalid omission reason')
    return payload
