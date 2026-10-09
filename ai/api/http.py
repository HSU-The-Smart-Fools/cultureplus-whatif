"""HTTP transport for the local AI API. No Backend dependency."""

import json
from http.server import BaseHTTPRequestHandler

from ai.api.schema import ValidationError


class JSONHandler(BaseHTTPRequestHandler):
    def send_json(self, status, payload):
        body = json.dumps(payload, ensure_ascii=False, allow_nan=False).encode('utf-8')
        self.send_response(status)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            # A Spring timeout test may disconnect before the delayed response.
            pass

    def error(self, status, code, message):
        # Drain bounded, already-sent request data before closing, otherwise
        # Windows can reset the connection and hide the intended HTTP error.
        if not getattr(self, '_body_read', False):
            try:
                remaining = min(max(int(self.headers.get('Content-Length', '0')), 0), 1048576)
                self.connection.settimeout(0.2)
                while remaining:
                    chunk = self.rfile.read1(min(remaining, 65536))
                    if not chunk:
                        break
                    remaining -= len(chunk)
            except (ValueError, OSError):
                pass
            finally:
                self.connection.settimeout(None)
                self._body_read = True
        self.send_json(status, {'error': {'code': code, 'message': message}})

    def handle_json(self, callback):
        if self.headers.get('Content-Type', '').split(';')[0].strip().lower() != 'application/json':
            self.error(415, 'UNSUPPORTED_MEDIA_TYPE', 'Use application/json')
            return
        try:
            length = int(self.headers.get('Content-Length', '0'))
        except ValueError:
            self.error(400, 'INVALID_JSON', 'Invalid Content-Length')
            return
        if not 0 < length <= 65536:
            self.error(413 if length > 65536 else 400, 'INVALID_BODY_SIZE', 'Body must be 1..65536 bytes')
            return
        try:
            def reject_constant(value):
                raise ValueError('Non-finite JSON number')
            raw = self.rfile.read(length)
            self._body_read = True
            payload = json.loads(raw, parse_constant=reject_constant)
        except (ValueError, UnicodeDecodeError):
            self.error(400, 'INVALID_JSON', 'Malformed JSON')
            return
        try:
            status, result = callback(payload)
        except ValidationError as exc:
            self.error(422, 'VALIDATION_ERROR', str(exc))
            return
        self.send_json(status, result)
