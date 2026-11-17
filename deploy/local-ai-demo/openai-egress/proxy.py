"""Backend-owned CONNECT relay. Only api.openai.com:443; TLS remains end-to-end in the JVM.
No model/data mounts, API keys, HTTP bodies or request logs. Never reuse as a general proxy.
"""
import os
import select
import socket
import socketserver

SOCKET = '/run/openai/proxy.sock'


def allowed(line):
    return line == b'CONNECT api.openai.com:443 HTTP/1.1'


class Relay(socketserver.BaseRequestHandler):
    def handle(self):
        self.request.settimeout(5)
        data = b''
        try:
            while b'\r\n\r\n' not in data:
                chunk = self.request.recv(1024)
                if not chunk or len(data) + len(chunk) > 4096:
                    return
                data += chunk
            if not allowed(data.split(b'\r\n', 1)[0]):
                self.request.sendall(b'HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n')
                return
            with socket.create_connection(('api.openai.com', 443), timeout=5) as remote:
                self.request.sendall(b'HTTP/1.1 200 Connection Established\r\n\r\n')
                self.request.setblocking(False)
                remote.setblocking(False)
                # JVM validates OpenAI's hostname and certificate through this opaque TLS tunnel.
                while True:
                    ready, _, _ = select.select([self.request, remote], [], [], 35)
                    if not ready:
                        return
                    for source in ready:
                        chunk = source.recv(65536)
                        if not chunk:
                            return
                        dest = remote if source is self.request else self.request
                        dest.settimeout(5)
                        dest.sendall(chunk)
                        dest.setblocking(False)
        except (OSError, ValueError):
            return


class Server(socketserver.ThreadingUnixStreamServer):
    daemon_threads = True
    request_queue_size = 4


if __name__ == '__main__':
    if os.path.exists(SOCKET):
        os.unlink(SOCKET)  # Only this service's socket in its dedicated ephemeral volume.
    with Server(SOCKET, Relay) as server:
        os.chmod(SOCKET, 0o666)
        server.serve_forever()
