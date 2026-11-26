import socket
import unittest
from unittest.mock import MagicMock, patch

import proxy

PUBLIC = [(socket.AF_INET, socket.SOCK_STREAM, 6, '', ('162.159.140.245', 443))]


def resolves_to(*ips):
    return [(socket.AF_INET6 if ':' in ip else socket.AF_INET, socket.SOCK_STREAM, 6, '', (ip, 443)) for ip in ips]


def relay(request, resolved=PUBLIC, upstream=None):
    """Run one handler with a fake client; returns (client mock, create_connection mock)."""
    client = MagicMock()
    client.recv.return_value = request
    with patch('socket.getaddrinfo', return_value=resolved), \
            patch('socket.create_connection', **({'side_effect': upstream} if upstream else {})) as dial, \
            patch('select.select', return_value=([], [], [])):  # tunnel opens, then idles out immediately
        proxy.Relay(client, None, None)
    return client, dial


class AllowListTest(unittest.TestCase):
    def test_default_providers_over_http_1_0_and_1_1(self):
        # Python 3.11 urllib tunnels with HTTP/1.0; the Backend JVM with HTTP/1.1.
        for host in (b'api.openai.com', b'generativelanguage.googleapis.com'):
            for version in (b'1.0', b'1.1'):
                self.assertTrue(proxy.allowed(b'CONNECT ' + host + b':443 HTTP/' + version))

    def test_configured_extra_hosts(self):
        allow = proxy.parse_allow('api.openai.com, LLM.Example.org ,gpu.example.net:8443')
        self.assertTrue(proxy.allowed(b'CONNECT llm.example.org:443 HTTP/1.0', allow))
        self.assertTrue(proxy.allowed(b'CONNECT gpu.example.net:8443 HTTP/1.1', allow))
        self.assertFalse(proxy.allowed(b'CONNECT gpu.example.net:443 HTTP/1.1', allow))
        self.assertFalse(proxy.allowed(b'CONNECT generativelanguage.googleapis.com:443 HTTP/1.1', allow))

    def test_other_destinations_denied(self):
        for line in (b'CONNECT example.com:443 HTTP/1.1', b'CONNECT api.openai.com:80 HTTP/1.1',
                     b'CONNECT api.openai.com:8443 HTTP/1.0', b'CONNECT api.openai.com.evil.invalid:443 HTTP/1.1',
                     b'CONNECT generativelanguage.googleapis.com.evil:443 HTTP/1.1',
                     b'CONNECT evil.googleapis.com:443 HTTP/1.1', b'CONNECT *.googleapis.com:443 HTTP/1.1',
                     b'GET https://api.openai.com/v1 HTTP/1.1', b'CONNECT 162.159.140.245:443 HTTP/1.1',
                     b'CONNECT [::1]:443 HTTP/1.1', b'CONNECT localhost:443 HTTP/1.1',
                     b'CONNECT api.openai.com:443 HTTP/2.0', b'CONNECT api.openai.com:443 HTTP/1.1 extra',
                     b'CONNECT api.openai.com:0443 HTTP/1.1', b'connect api.openai.com:443 HTTP/1.1'):
            self.assertFalse(proxy.allowed(line), line)

    def test_invalid_configuration_rejected(self):
        for text in ('', '  ', ' , ', 'api.openai.com,', '*.googleapis.com', '*', '1.2.3.4', '10.0.0.1:443',
                     '[::1]', 'localhost', 'gpu.localhost', 'box.local', 'https://api.openai.com',
                     'api.openai.com/v1', 'api.openai.com:0', 'api.openai.com:65536', 'api.openai.com:', ':443',
                     'openai', 'api openai.com', '-bad.example.com'):
            with self.assertRaises(ValueError, msg=text):
                proxy.parse_allow(text)

    def test_invalid_configuration_refuses_to_start(self):
        with patch.object(proxy, 'Server') as server, patch('sys.stderr'):
            self.assertEqual(proxy.main({'DEMO_EGRESS_ALLOW': '*.googleapis.com'}), 2)
            self.assertEqual(proxy.main({'DEMO_EGRESS_ALLOW': ''}), 2)
            server.assert_not_called()

    def test_error_message_does_not_echo_values(self):
        with self.assertRaises(ValueError) as ctx:
            proxy.parse_allow('api.openai.com,sk-not-a-host-SECRET')
        self.assertNotIn('SECRET', str(ctx.exception))


class RelayTest(unittest.TestCase):
    def test_denied_target_never_opens_upstream(self):
        client, dial = relay(b'CONNECT example.com:443 HTTP/1.1\r\n\r\n')
        dial.assert_not_called()
        self.assertIn(b'403 Forbidden', client.sendall.call_args.args[0])

    def test_allowed_target_dials_requested_host(self):
        client, dial = relay(b'CONNECT generativelanguage.googleapis.com:443 HTTP/1.0\r\n\r\n')
        dial.assert_called_once_with(('162.159.140.245', 443), timeout=5)
        self.assertIn(b'200 Connection Established', client.sendall.call_args_list[0].args[0])

    def test_allowed_host_resolving_to_private_address_refused(self):
        for ips in (('10.0.0.5',), ('127.0.0.1',), ('100.100.1.1',), ('169.254.169.254',), ('192.168.0.2',),
                    ('::1',), ('fd00::1',), ('162.159.140.245', '172.16.0.1')):
            client, dial = relay(b'CONNECT api.openai.com:443 HTTP/1.1\r\n\r\n', resolves_to(*ips))
            dial.assert_not_called()
            self.assertIn(b'403 Forbidden', client.sendall.call_args.args[0], ips)

    def test_idle_cut_outlives_backend_http_deadline(self):
        # OpenAiInterviewGateway caps a call at 120 s; the tunnel must not close first.
        self.assertGreater(proxy.IDLE_SECONDS, 120)

    def test_unreachable_upstream_never_confirms_tunnel(self):
        # No "200 Connection Established" means the client never sends the request body (Backend records NOT_SENT).
        client, _ = relay(b'CONNECT api.openai.com:443 HTTP/1.1\r\n\r\n', upstream=OSError('unreachable'))
        self.assertFalse(any(b'200' in c.args[0] for c in client.sendall.call_args_list))


if __name__ == '__main__':
    unittest.main()
