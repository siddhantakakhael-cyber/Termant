#!/usr/bin/env python3
"""TEST ONLY: a scripted localhost model endpoint, no AI weights and no network forwarding."""
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args): pass
    def reply(self, code, body):
        data = json.dumps(body).encode()
        self.send_response(code)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)
    def do_GET(self):
        self.reply(200 if self.path == '/health' else 404, {'status': 'ok'})
    def do_POST(self):
        if self.path != '/v1/chat/completions':
            return self.reply(404, {})
        body = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        assert body.get('model') == 'qwen3.5-4b'
        view = body['messages'][-1]['content']
        print('mock-screen=' + repr(view[:1200]), flush=True)
        if 'MOCK CHAT OPENED' in view:
            answer = {'action': 'done'}
        elif '"TIKU"' in view.upper():
            answer = {'action': 'tap', 'target': 'Tiku'}
        elif '"SEARCH"' in view.upper():
            answer = {'action': 'tap', 'target': 'Search'}
        else:
            answer = {'action': 'type', 'target': 'Tiku'}
        print('local-action=' + answer['action'], flush=True)
        self.reply(200, {'choices': [{'message': {'content': json.dumps(answer)}}]})

ThreadingHTTPServer(('127.0.0.1', int(sys.argv[1])), Handler).serve_forever()
