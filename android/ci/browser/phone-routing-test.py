#!/usr/bin/env python3
"""Exercise the real guest phone wrapper against a disposable loopback bridge."""
import os
import pathlib
import socket
import subprocess
import tempfile
import threading

source = pathlib.Path(__file__).resolve().parents[2] / 'assets/guest/phone'
with tempfile.TemporaryDirectory(prefix='termant-phone-test-') as tmp:
    root = pathlib.Path(tmp)
    (root / '.cache/termant').mkdir(parents=True)
    bridge_file = root / 'bridge'
    wrapper = root / 'phone'
    # The production path is absolute inside PRoot. Redirect only this test copy.
    script = source.read_text()
    assert script.count('/etc/termant/bridge') == 1
    wrapper.write_text(script.replace('/etc/termant/bridge', str(bridge_file)))

    def run(args, env):
        listener = socket.socket()
        listener.bind(('127.0.0.1', 0))
        listener.listen(1)
        listener.settimeout(5)
        bridge_file.write_text(f'{listener.getsockname()[1]} fake-token\n')
        requests = []
        errors = []
        def serve():
            try:
                with listener, listener.accept()[0] as conn:
                    conn.settimeout(5)
                    stream = conn.makefile('rb')
                    def field():
                        value = bytearray()
                        while True:
                            b = stream.read(1)
                            if not b:
                                raise AssertionError('short bridge request')
                            if b == b'\0':
                                return value.decode('utf-8')
                            value.extend(b)
                    token, count = field(), int(field())
                    requests.append((token, [field() for _ in range(count)]))
                    conn.sendall(b'OK\nsynthetic bridge response\n')
            except Exception as exc:
                errors.append(exc)
        thread = threading.Thread(target=serve, daemon=True)
        thread.start()
        clean = os.environ.copy()
        clean.pop('TERMANT_TURN', None)
        clean.pop('TERMANT_CHAT', None)
        clean.update(HOME=tmp, **env)
        result = subprocess.run(['bash', str(wrapper), *args], env=clean,
                                text=True, capture_output=True, timeout=10)
        thread.join(timeout=5)
        assert not thread.is_alive() and not errors, errors
        assert result.returncode == 0, result.stderr
        assert result.stdout.strip() == 'synthetic bridge response'
        assert requests[0][0] == 'fake-token'
        return requests[0][1]

    turn = 'current-turn-1234'
    (root / '.cache/termant/turn').write_text(turn + '\n')
    expected = ['browser', turn, 'open', 'https://example.com/']
    assert run(['browser', 'open', 'https://example.com/'],
               {'TERMANT_CHAT': '1', 'TERMANT_TURN': turn}) == expected
    assert run(['browser', 'open', 'https://example.com/'],
               {'TERMANT_CHAT': '1'}) == expected  # kept server
    assert run(['browser', 'read'], {'TERMANT_CHAT': '1'}) == ['browser', turn, 'read']
    assert run(['open', 'https://example.com/'], {'TERMANT_CHAT': '1'}) == ['open', 'https://example.com/']
print('guest phone browser routing: PASS (standalone and kept-server turns)')
