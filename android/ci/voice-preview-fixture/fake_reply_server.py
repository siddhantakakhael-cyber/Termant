#!/usr/bin/env python3
"""TEST ONLY: local deterministic tone; no API key, no Gemini, no speech."""
import io
import json
import math
import os
import struct
import sys
import time
import urllib.parse
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

class Handler(BaseHTTPRequestHandler):
    def send(self, status, data, kind):
        self.send_response(status)
        self.send_header('Content-Type', kind)
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)
    def do_GET(self):
        self.send(200, b'{"ok":1}', 'application/json')
    def do_POST(self):
        args = urllib.parse.parse_qs(self.rfile.read(int(self.headers.get('Content-Length', '0'))).decode())
        persona = args.get('persona', [''])[0]
        print('persona=' + persona, flush=True)
        time.sleep(float(os.environ.get('REPLY_DELAY', '0.5')))
        if args.get('text', [''])[0] in ('fixture error', 'fixture no key'):
            self.send(503, b'{}', 'application/json')
            return
        out = io.BytesIO()
        with wave.open(out, 'wb') as wav:
            wav.setnchannels(1); wav.setsampwidth(2); wav.setframerate(16000)
            wav.writeframes(b''.join(struct.pack('<h', int(1200 * math.sin(i * 2 * math.pi * 440 / 16000))) for i in range(16000 * int(os.environ.get('AUDIO_SECONDS', '4')))))
        self.send(200, out.getvalue(), 'audio/wav')
    def log_message(self, *args): pass

ThreadingHTTPServer(('127.0.0.1', int(sys.argv[1])), Handler).serve_forever()
