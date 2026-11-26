"""Allow-listed CONNECT relay for outbound LLM HTTPS calls (Backend JVM and/or Python interview process).

Only `CONNECT host:port HTTP/1.0|1.1` to an exact (host, port) in DEMO_EGRESS_ALLOW is relayed; TLS stays end-to-end
in the client, which validates the provider's hostname and certificate. The allow list is the only thing logged:
no API keys, HTTP headers, bodies or per-request logs. No model/data mounts. Not a general-purpose proxy.

DEMO_EGRESS_ALLOW  comma-separated exact host names, optional :port (default 443).
                   Default: api.openai.com,generativelanguage.googleapis.com
                   Rejected at startup: empty values/entries, wildcards, IP literals, localhost/.local/.internal names.
DEMO_EGRESS_SOCKET Unix socket path (default /run/openai/proxy.sock).
"""
import ipaddress
import os
import re
import select
import socket
import socketserver
import sys

DEFAULT_SOCKET = '/run/openai/proxy.sock'
DEFAULT_ALLOW = 'api.openai.com,generativelanguage.googleapis.com'
# A non-streaming completion sends no bytes until it is done. The tunnel must outlive the clients' HTTP deadline
# (Backend DEMO_OPENAI_TIMEOUT_MS <= 120 s, Python urlopen timeout 120 s); a shorter idle cut drops a paid answer.
IDLE_SECONDS = 130

_LABEL = re.compile(r'(?!-)[a-z0-9-]{1,63}(?<!-)\Z')
_CONNECT = re.compile(rb'CONNECT ([^\s:]+):([0-9]{1,5}) HTTP/1\.[01]\Z')
_LOCAL_SUFFIXES = ('.localhost', '.local', '.internal', '.home.arpa')


def _host(name):
    """Exact public-looking DNS name (lowercase) or ValueError. IP literals and local names are refused."""
    name = name.lower()
    if not name or '*' in name:
        raise ValueError('wildcards and empty host names are not allowed')
    try:
        ipaddress.ip_address(name.strip('[]'))
    except ValueError:
        pass
    else:
        raise ValueError('IP literals are not allowed')
    labels = name.split('.')
    if len(name) > 253 or len(labels) < 2 or not all(_LABEL.match(label) for label in labels):
        raise ValueError('not an exact host name')
    if labels[-1].isdigit():
        raise ValueError('IP literals are not allowed')
    if name == 'localhost' or name.endswith(_LOCAL_SUFFIXES):
        raise ValueError('local host names are not allowed')
    return name


def _port(text):
    if not text.isdigit() or text.startswith('0') or not 1 <= int(text) <= 65535:
        raise ValueError('port must be 1-65535')
    return int(text)


def parse_allow(text):
    """'host[:port],...' -> frozenset of (host, port). Any invalid or empty entry rejects the whole list."""
    if text is None or not text.strip():
        raise ValueError('allow list is empty')
    out = set()
    for index, raw in enumerate(text.split(','), 1):
        item = raw.strip()
        try:
            if not item:
                raise ValueError('empty entry')
            host, sep, port = item.rpartition(':') if ':' in item else (item, '', '443')
            out.add((_host(host), _port(port)))
        except ValueError as ex:
            # Entry position only: never echo configuration values (they could be mistyped secrets).
            raise ValueError(f'entry {index}: {ex}') from None
    return frozenset(out)


def parse_connect(line):
    """Request line -> (host, port) for a well-formed CONNECT, else None."""
    match = _CONNECT.match(line)
    if not match:
        return None
    try:
        return _host(match.group(1).decode('ascii')), _port(match.group(2).decode('ascii'))
    except (UnicodeDecodeError, ValueError):
        return None


ALLOW = parse_allow(DEFAULT_ALLOW)  # replaced from the environment in main()


def allowed(line, allow=None):
    target = parse_connect(line)
    return target is not None and target in (ALLOW if allow is None else allow)


def public_addresses(host, port):
    """Resolved addresses, or None if any of them is not globally routable (private, loopback, link-local,
    CGNAT/Tailscale, reserved...). Connecting to the vetted addresses avoids a second, rebindable lookup."""
    addresses = []
    for family, _, _, _, sockaddr in socket.getaddrinfo(host, port, type=socket.SOCK_STREAM):
        if family not in (socket.AF_INET, socket.AF_INET6):
            return None
        ip = ipaddress.ip_address(sockaddr[0].split('%', 1)[0])
        if not ip.is_global:
            return None
        if (str(ip), port) not in addresses:
            addresses.append((str(ip), port))
    return addresses or None


def dial(addresses):
    last = OSError('no address')
    for address in addresses:
        try:
            return socket.create_connection(address, timeout=5)
        except OSError as ex:
            last = ex
    raise last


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
            line = data.split(b'\r\n', 1)[0]
            addresses = public_addresses(*parse_connect(line)) if allowed(line) else None
            if not addresses:
                self.request.sendall(b'HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n')
                return
            # No "200 Connection Established" unless upstream accepted: the client then never sends its request.
            with dial(addresses) as remote:
                self.request.sendall(b'HTTP/1.1 200 Connection Established\r\n\r\n')
                self.request.setblocking(False)
                remote.setblocking(False)
                while True:
                    ready, _, _ = select.select([self.request, remote], [], [], IDLE_SECONDS)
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


def main(environ=os.environ):
    global ALLOW
    try:
        ALLOW = parse_allow(environ.get('DEMO_EGRESS_ALLOW', DEFAULT_ALLOW))
    except ValueError as ex:
        print(f'llm-egress: invalid DEMO_EGRESS_ALLOW ({ex}); refusing to start', file=sys.stderr, flush=True)
        return 2
    print('llm-egress allow: ' + ', '.join(f'{h}:{p}' for h, p in sorted(ALLOW)), flush=True)
    path = environ.get('DEMO_EGRESS_SOCKET') or DEFAULT_SOCKET
    if os.path.exists(path):
        os.unlink(path)  # Only this service's socket in its dedicated ephemeral volume.
    with Server(path, Relay) as server:
        os.chmod(path, 0o666)
        server.serve_forever()
    return 0


if __name__ == '__main__':
    sys.exit(main())
