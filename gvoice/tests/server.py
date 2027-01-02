"""Local call server smoke checks; does not need a key, device or network service."""
import importlib.util
import base64
import io
import wave
from unittest import mock
import json
import pathlib
import tempfile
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

    def test_reply_persona_audio_and_legacy_tts_are_separate(self):
        bodies = []
        class Response:
            def __enter__(self): return self
            def __exit__(self, *args): return False
            def read(self):
                return json.dumps({'candidates': [{'content': {'parts': [{'inlineData': {
                    'mimeType': 'audio/L16;rate=24000',
                    'data': base64.b64encode(b'\x00\x00' * 20).decode(),
                }}]}}]}).encode()
        def fake_open(req, timeout):
            bodies.append(json.loads(req.data))
            return Response()
        with mock.patch.object(server.urllib.request, 'urlopen', side_effect=fake_open):
            audio = server.reply_tts_audio('hello', 'ultron')
            server.reply_tts_audio('hello', 'gf')
        self.assertEqual(bodies[0]['generationConfig']['speechConfig']['voiceConfig']['prebuiltVoiceConfig']['voiceName'], 'Charon')
        self.assertEqual(bodies[1]['generationConfig']['speechConfig']['voiceConfig']['prebuiltVoiceConfig']['voiceName'], 'Kore')
        self.assertIn('mechanical', bodies[0]['contents'][0]['parts'][0]['text'])
        with wave.open(io.BytesIO(audio), 'rb') as wav:
            self.assertEqual((wav.getnchannels(), wav.getsampwidth(), wav.getframerate()), (1, 2, 24000))

    def test_miss_minute_has_reply_voice(self):
        self.assertEqual(server.REPLY_VOICES['miss_minute'][0], 'Kore')

    def test_reply_key_prefers_voice_key_then_google_settings_key(self):
        with tempfile.TemporaryDirectory() as directory, mock.patch.object(server, 'CFG', directory):
            keys = pathlib.Path(directory) / 'keys.env'
            keys.write_text("export OPENAI_API_KEY='other'\nexport GOOGLE_GENERATIVE_AI_API_KEY='settings-key'\n")
            with mock.patch.object(server, 'read_key', return_value='voice-key'):
                self.assertEqual(server.reply_tts_key(), 'voice-key')
            with mock.patch.object(server, 'read_key', return_value=''):
                self.assertEqual(server.reply_tts_key(), 'settings-key')
                keys.write_text("export GOOGLE_GENERATIVE_AI_API_KEY='broken'garbage'\n")
                self.assertEqual(server.reply_tts_key(), '')
                keys.unlink()
                self.assertEqual(server.reply_tts_key(), '')

    def test_reply_endpoint_reports_missing_key_without_exposing_secrets(self):
        import urllib.error
        with mock.patch.object(server, 'reply_tts_key', return_value=''):
            req = urllib.request.Request(self.base + '/reply-tts', data=b'text=hello&persona=gf', headers={'X-Termant-Reply': '1'})
            with self.assertRaises(urllib.error.HTTPError) as e:
                urllib.request.urlopen(req)
            self.assertEqual(e.exception.code, 503)
            self.assertEqual(json.loads(e.exception.read())['err'], 'no_gemini_key')

    def test_reply_endpoint_rejects_unknown_persona(self):
        import urllib.error
        data = b'text=hello&persona=not-a-persona'
        req = urllib.request.Request(self.base + '/reply-tts', data=data, headers={'X-Termant-Reply': '1'})
        with self.assertRaises(urllib.error.HTTPError) as e:
            urllib.request.urlopen(req)
        self.assertEqual(e.exception.code, 400)

    def test_reply_endpoint_accepts_long_hindi_without_truncating_form(self):
        from urllib.parse import urlencode
        text = 'नमस्ते ' * 1000
        data = urlencode({'text': text, 'persona': 'friday'}).encode()
        self.assertGreater(len(data), 8192)
        req = urllib.request.Request(self.base + '/reply-tts', data=data, headers={'X-Termant-Reply': '1'})
        with mock.patch.object(server, 'reply_tts_audio', return_value=b'RIFFtest') as generate:
            with urllib.request.urlopen(req) as response:
                self.assertEqual(response.read(), b'RIFFtest')
            generate.assert_called_once_with(text.strip(), 'friday')

    def test_reply_endpoint_requires_app_header(self):
        import urllib.error
        req = urllib.request.Request(self.base + '/reply-tts', data=b'text=hello')
        with self.assertRaises(urllib.error.HTTPError) as e:
            urllib.request.urlopen(req)
        self.assertEqual(e.exception.code, 403)

    def test_config_has_no_wildcard_cors(self):
        result, headers = self.request('/config', headers={'Origin': 'https://other.example'})
        self.assertEqual(result['key'], 'test-key')
        self.assertEqual(result['model'], 'gemini-3.1-flash-live-preview')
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
