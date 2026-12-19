"""Local call server smoke checks; does not need a key, device or network service."""
import importlib.util
import json
import pathlib
import threading
import unittest
import urllib.request

path = pathlib.Path(__file__).resolve().parents[1] / 'server.py'
spec = importlib.util.spec_from_file_location('gvoice_server', path)
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)


class ServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        server.append_call = lambda *args: None
        server.log_message = lambda *args: None
        server.build_instruction = lambda: ''
        server.read_key = lambda: 'test-key'
        cls.http = server.ThreadingHTTPServer(('127.0.0.1', 0), server.Handler)
        cls.thread = threading.Thread(target=cls.http.serve_forever, daemon=True)
        cls.thread.start()
        cls.base = 'http://127.0.0.1:%d' % cls.http.server_port

    @classmethod
    def tearDownClass(cls):
        cls.http.shutdown()
        cls.thread.join()
        cls.http.server_close()

    def request(self, path, post=False, headers=None):
        req = urllib.request.Request(self.base + path, data=b'' if post else None,
                                     headers=headers or {})
        with urllib.request.urlopen(req) as response:
            return json.load(response), response.headers

    def test_config_has_no_wildcard_cors(self):
        result, headers = self.request('/config', headers={'Origin': 'https://other.example'})
        self.assertEqual(result['key'], 'test-key')
        self.assertIsNone(headers.get('Access-Control-Allow-Origin'))

    def test_begin_and_back_clear_call_state(self):
        self.request('/begin', post=True)
        state, _ = self.request('/state')
        self.assertTrue(state['call']['picked'])
        self.request('/back', post=True)
        state, _ = self.request('/state')
        self.assertIsNone(state['call'])


if __name__ == '__main__':
    unittest.main()
