"""Reusable AI API boundary. A predictor must be explicitly supplied; no fallback."""

import logging
from http.server import ThreadingHTTPServer

from ai.api.http import JSONHandler
from ai.api.schema import validate_request, validate_response


class PredictionUnavailable(Exception):
    """The inference service is temporarily unavailable."""


class AIServer(ThreadingHTTPServer):
    def __init__(self, address, *, predictor, mode):
        if not callable(predictor) or mode not in ('mock', 'real'):
            raise ValueError('Explicit predictor and mock/real mode are required')
        self.predictor = predictor
        self.mode = mode
        super().__init__(address, AIHandler)


class AIHandler(JSONHandler):
    def do_GET(self):
        if self.path == '/health':
            self.send_json(200, {'status': 'ok', 'mode': self.server.mode})
        else:
            self.error(404, 'NOT_FOUND', 'Unknown endpoint')

    def do_POST(self):
        if self.path != '/internal/predict':
            self.error(404, 'NOT_FOUND', 'Unknown endpoint')
            return
        self.handle_json(self.run_prediction)

    def run_prediction(self, payload):
        validate_request(payload)
        try:
            result = validate_response(self.server.predictor(payload))
            if result['metadata']['mode'] != self.server.mode:
                raise ValueError('Predictor mode does not match server mode')
            return 200, result
        except PredictionUnavailable:
            return 503, {'error': {'code': 'AI_UNAVAILABLE', 'message': 'Prediction service unavailable'}}
        except Exception:
            logging.exception('AI prediction failed; no synthetic fallback is used')
            return 500, {'error': {'code': 'AI_INTERNAL_ERROR', 'message': 'Prediction failed'}}
