"""AI-only HTTP contract tests. These do not simulate or test Spring Backend."""

import copy
import json
from http.client import HTTPConnection
from pathlib import Path
import threading
import unittest

from ai.api.mock_server import create_mock_server
from ai.api.schema import validate_response
from ai.api.server import AIServer
from ai.mock.predictor import predict


ROOT = Path(__file__).resolve().parents[2]


class MockAPITests(unittest.TestCase):
    def setUp(self):
        self.payload = json.loads((ROOT / 'contracts/ai_predict.request.example.json').read_text(encoding='utf-8'))
        self.server = self.start(create_mock_server(port=0))

    def start(self, server):
        thread = threading.Thread(target=server.serve_forever, kwargs={'poll_interval': 0.01}, daemon=True)
        thread.start()
        def cleanup():
            server.shutdown()
            server.server_close()
            thread.join(timeout=2)
        self.addCleanup(cleanup)
        return server

    def request(self, payload=None, *, path='/internal/predict', raw=None, server=None,
                content_type='application/json', method=None):
        server = server or self.server
        body = raw if raw is not None else (json.dumps(payload).encode('utf-8') if payload is not None else None)
        connection = HTTPConnection('127.0.0.1', server.server_port, timeout=5)
        try:
            connection.request(method or ('POST' if body is not None else 'GET'), path, body,
                               {'Content-Type': content_type})
            response = connection.getresponse()
            return response.status, json.loads(response.read())
        finally:
            connection.close()

    def test_health_and_no_public_backend_endpoints(self):
        self.assertEqual(self.request(path='/health'), (200, {'status': 'ok', 'mode': 'mock'}))
        for path in ('/api/v1/facilities', '/api/v1/simulations', '/api/v1/simulations/123'):
            self.assertEqual(self.request(path=path)[0], 404)
        self.assertEqual(self.request(self.payload, path='/api/v1/simulations')[0], 404)

    def test_response_contract_and_published_example(self):
        status, response = self.request(self.payload)
        self.assertEqual(status, 200)
        validate_response(response)
        expected = json.loads((ROOT / 'contracts/ai_predict.response.example.json').read_text(encoding='utf-8'))
        self.assertEqual(response, expected)
        self.assertEqual([p['week'] for p in response['predictions']], ['2027-W39', '2027-W40', '2027-W41', '2027-W42'])
        self.assertEqual(response['calendar_context']['weekend_open_days'], 8)
        self.assertIsNone(response['calendar_context']['holiday_open_days'])
        self.assertEqual(response['confidence'], 'medium')
        self.assertEqual(response['data_quality']['analog_count'], len(response['historical_analogs']))
        self.assertIn('fee_status', response['applied_features'])
        self.assertNotIn('fee_krw', response['applied_features'])
        self.assertTrue(response['limitations'])
        self.assertEqual(response['metadata']['mode'], 'mock')
        self.assertEqual(response['metadata']['contract_version'], 'v1')

    def test_determinism_and_fee_amount_omission(self):
        original = self.request(self.payload)
        self.assertEqual(self.request(self.payload), original)
        self.payload['fee_krw'] = 999999
        self.assertEqual(self.request(self.payload), original)

    def test_required_fields_and_invalid_values(self):
        for field in ('facility_id', 'program_name', 'event_type', 'start_date', 'end_date',
                      'operating_schedule', 'fee_status', 'forecast_origin'):
            body = copy.deepcopy(self.payload)
            del body[field]
            with self.subTest(missing=field):
                self.assertEqual(self.request(body)[0], 422)
        for key, value in [('start_date', 'bad'), ('end_date', '2020-01-01'), ('fee_status', 'OTHER'),
                           ('fee_krw', True), ('fee_krw', -1), ('operating_schedule', None),
                           ('target_audience', '20s'), ('forecast_origin', '2027-01-01'), ('extra', 1)]:
            body = copy.deepcopy(self.payload)
            body[key] = value
            with self.subTest(field=key):
                status, error = self.request(body)
                self.assertEqual(status, 422)
                self.assertEqual(error['error']['code'], 'VALIDATION_ERROR')
        self.assertEqual(self.request([])[0], 422)

    def test_malformed_json_and_http_errors(self):
        self.assertEqual(self.request(raw=b'{broken')[0], 400)
        self.assertEqual(self.request(raw=b'{"value":NaN}')[0], 400)
        self.assertEqual(self.request(self.payload, content_type='text/plain')[0], 415)
        self.assertEqual(self.request(raw=b'x' * 65537)[0], 413)

    def test_year_boundary_single_day_and_weekday_schedule(self):
        self.payload.update(start_date='2027-01-01', end_date='2027-01-04')
        status, result = self.request(self.payload)
        self.assertEqual(status, 200)
        self.assertEqual([p['week'] for p in result['predictions']], ['2026-W53', '2027-W01'])
        self.assertEqual(result['calendar_context']['season'], 'winter')
        self.payload['end_date'] = self.payload['start_date']
        self.assertEqual(len(self.request(self.payload)[1]['predictions']), 1)
        self.payload['operating_schedule']['days'] = ['MON']
        self.assertEqual(self.request(self.payload)[1]['calendar_context']['weekend_open_days'], 0)

    def test_mock_fault_option(self):
        server = self.start(create_mock_server(port=0, force_error=True))
        status, response = self.request(self.payload, server=server)
        self.assertEqual((status, response['error']['code']), (503, 'AI_UNAVAILABLE'))
        self.assertEqual(self.request(path='/health', server=server)[0], 200)

    def test_mock_delay_option(self):
        from time import monotonic
        server = self.start(create_mock_server(port=0, delay_seconds=0.06))
        started = monotonic()
        self.assertEqual(self.request(self.payload, server=server)[0], 200)
        self.assertGreaterEqual(monotonic() - started, 0.06)

    def test_predictor_failure_does_not_fallback(self):
        def failing_predictor(payload):
            raise RuntimeError('Test failure')
        server = self.start(AIServer(('127.0.0.1', 0), predictor=failing_predictor, mode='real'))
        with self.assertLogs(level='ERROR'):
            status, response = self.request(self.payload, server=server)
        self.assertEqual(status, 500)
        self.assertEqual(response['error']['code'], 'AI_INTERNAL_ERROR')
        self.assertNotIn('predictions', response)

    def test_mock_cannot_be_labeled_real(self):
        server = self.start(AIServer(('127.0.0.1', 0), predictor=predict, mode='real'))
        with self.assertLogs(level='ERROR'):
            self.assertEqual(self.request(self.payload, server=server)[0], 500)

    def test_response_validation_failure_is_server_error(self):
        server = self.start(AIServer(('127.0.0.1', 0), predictor=lambda payload: {}, mode='real'))
        with self.assertLogs(level='ERROR'):
            self.assertEqual(self.request(self.payload, server=server)[0], 500)


if __name__ == '__main__':
    unittest.main()
