import unittest
from unittest.mock import patch
import proxy


class ProxyTest(unittest.TestCase):
    def test_official_tls_only(self):
        self.assertTrue(proxy.allowed(b'CONNECT api.openai.com:443 HTTP/1.1'))

    def test_other_destinations_denied(self):
        for line in (b'CONNECT example.com:443 HTTP/1.1', b'CONNECT api.openai.com:80 HTTP/1.1',
                     b'CONNECT api.openai.com.evil.invalid:443 HTTP/1.1', b'GET https://api.openai.com/v1 HTTP/1.1'):
            self.assertFalse(proxy.allowed(line))

    def test_denied_target_never_opens_upstream(self):
        from unittest.mock import MagicMock
        client=MagicMock()
        client.recv.return_value=b'CONNECT example.com:443 HTTP/1.1\r\n\r\n'
        with patch('socket.create_connection') as dial:
            proxy.Relay(client, None, None)
            dial.assert_not_called()
        self.assertIn(b'403 Forbidden', client.sendall.call_args.args[0])


if __name__ == '__main__':
    unittest.main()
