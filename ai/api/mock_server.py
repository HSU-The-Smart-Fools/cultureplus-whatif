"""Explicit AI mock entry point. Never used to launch a real model."""

import argparse
import math
import time

from ai.api.server import AIServer, PredictionUnavailable
from ai.mock.predictor import predict


def create_mock_server(host='127.0.0.1', port=8001, *, delay_seconds=0, force_error=False):
    if not math.isfinite(delay_seconds) or not 0 <= delay_seconds <= 60:
        raise ValueError('delay_seconds must be between 0 and 60')

    def mock_prediction(payload):
        if delay_seconds:
            time.sleep(delay_seconds)
        if force_error:
            raise PredictionUnavailable('Explicit mock fault injection')
        return predict(payload)

    return AIServer((host, port), predictor=mock_prediction, mode='mock')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--host', default='127.0.0.1', help='Bind address reachable by Spring Backend')
    parser.add_argument('--port', type=int, default=8001)
    parser.add_argument('--delay-seconds', type=float, default=0, help='Mock only: test Spring read timeout')
    parser.add_argument('--force-error', action='store_true', help='Mock only: predict returns 503')
    args = parser.parse_args()
    with create_mock_server(args.host, args.port, delay_seconds=args.delay_seconds,
                            force_error=args.force_error) as server:
        print(f'AI MOCK ONLY: http://{args.host}:{server.server_port}', flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
