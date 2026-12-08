#!/usr/bin/env python3
# A pretend Gemini Live API for the emulator test: it accepts the WebSocket
# handshake the app sends, answers the setup, and speaks one short tone with
# the word "pong" — at the first audio the microphone sends, or a moment
# after the setup, so the test does not wait for the emulator's mic.
# The frame rules are the few ones of RFC 6455, without a library, the way
# the app itself does them.
import base64
import hashlib
import json
import math
import socket
import struct
import sys
import threading
import time

PORT_FILE = sys.argv[1]
ASKED = sys.argv[2] if len(sys.argv) > 2 else "live-asked.txt"
BIND = sys.argv[3] if len(sys.argv) > 3 else "127.0.0.1"
GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"


def log(line):
    print(line, flush=True)


def asked(line):
    with open(ASKED, "a") as f:
        f.write(line + "\n")


def tone():
    """A little 440 Hz note, 24 kHz 16-bit, the way the model's voice comes."""
    samples = []
    for i in range(24000 * 35 // 100):  # 0.35 s
        samples.append(int(8000 * math.sin(2 * math.pi * 440 * i / 24000)))
    return base64.b64encode(struct.pack("<%dh" % len(samples), *samples)).decode()


def send_all(sock, data):
    sock.sendall(data)


def send_text(sock, text):
    body = text.encode("utf-8")
    n = len(body)
    head = b"\x81"
    if n < 126:
        head += bytes([n])
    elif n < 65536:
        head += bytes([126]) + struct.pack(">H", n)
    else:
        head += bytes([127]) + struct.pack(">Q", n)
    send_all(sock, head + body)


def read_exact(f, n):
    got = b""
    while len(got) < n:
        chunk = f.read(n - len(got))
        if not chunk:
            raise EOFError
        got += chunk
    return got


def read_request(f):
    """The handshake request, a byte at a time until the blank line: the client
    holds the wire open, so reading a fixed chunk would wait for bytes that
    never come."""
    data = b""
    while b"\r\n\r\n" not in data:
        chunk = f.read(1)
        if not chunk:
            raise EOFError
        data += chunk
        if len(data) > 8192:
            raise ValueError("the handshake was too long")
    return data


def read_frame(f):
    b0 = read_exact(f, 1)[0]
    b1 = read_exact(f, 1)[0]
    op = b0 & 0x0F
    n = b1 & 0x7F
    if n == 126:
        n = struct.unpack(">H", read_exact(f, 2))[0]
    elif n == 127:
        n = struct.unpack(">Q", read_exact(f, 8))[0]
    masked = (b1 & 0x80) != 0
    mask = read_exact(f, 4) if masked else b""
    body = read_exact(f, n) if n else b""
    if masked:
        body = bytes(b ^ mask[i % 4] for i, b in enumerate(body))
    return op, body


def handshake(sock, f):
    request = read_request(f)
    key = ""
    for line in request.split(b"\r\n"):
        if line.lower().startswith(b"sec-websocket-key:"):
            key = line.split(b":", 1)[1].strip().decode()
    if not key:
        raise ValueError("no key in the handshake")
    accept = base64.b64encode(hashlib.sha1((key + GUID).encode()).digest()).decode()
    send_all(sock, (
        "HTTP/1.1 101 Switching Protocols\r\n"
        "Upgrade: websocket\r\n"
        "Connection: Upgrade\r\n"
        "Sec-WebSocket-Accept: " + accept + "\r\n\r\n"
    ).encode())


def speak(sock, lock, spoken):
    """One answer from the "model": a note and a word. Only one, ever: the
    microphone's first audio or the little delay, whichever comes first."""
    with lock:
        if spoken[0]:
            return
        spoken[0] = True
    turn = {"parts": [
        {"inlineData": {"mimeType": "audio/pcm;rate=24000", "data": tone()}},
        {"outputAudioTranscription": {"text": "pong"}},
    ]}
    with lock:
        try:
            send_text(sock, json.dumps({"serverContent": {"modelTurn": turn}}))
            send_text(sock, json.dumps({"serverContent": {"turnComplete": True}}))
        except OSError as e:  # the app may have hung up in the meantime
            log("the word went unheard: %r" % (e,))


def serve(sock):
    try:
        f = sock.makefile("rb")
        handshake(sock, f)
        log("handshake: the app is in")
        lock = threading.Lock()
        spoken = [False]
        threading.Timer(3.0, lambda: (log("the mic stayed silent; the service speaks anyway"),
                                      speak(sock, lock, spoken))).start()
        while True:
            op, body = read_frame(f)
            if op == 0x8:  # close
                log("the app closed the call")
                break
            if op == 0x9:  # a ping comes back as a pong
                with lock:
                    send_all(sock, b"\x8a\x00")
                continue
            if op not in (0x1, 0x2):
                continue
            text = body.decode("utf-8", "replace")
            if not text.startswith('{"realtimeInput"'):  # the audio frames only say their size
                log("frame: %d bytes: %s" % (len(text), text[:120]))
            try:
                o = json.loads(text)
            except json.JSONDecodeError as e:
                log("the frame was not JSON: %r" % (e,))
                continue
            if "setup" in o:
                s = o["setup"]
                asked("model=" + str(s.get("model", "")))
                try:
                    asked("voice=" + s["generationConfig"]["speechConfig"]["voiceConfig"]["prebuiltVoiceConfig"]["voiceName"])
                except Exception:
                    asked("voice=?")
                log("setup: " + json.dumps(s)[:200])
                with lock:
                    send_text(sock, json.dumps({"setupComplete": {}}))
            elif "realtimeInput" in o:
                log("audio: the microphone speaks")
                speak(sock, lock, spoken)
            # the app's silences and anything else: the test does not need them
    except (EOFError, ConnectionError, ValueError, OSError) as e:
        log("the wire went: %r" % (e,))
    finally:
        try:
            sock.close()
        except OSError:
            pass


def main():
    server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind((BIND, 0))
    server.listen(2)
    port = server.getsockname()[1]
    with open(PORT_FILE, "w") as f:
        f.write(str(port))
    log("the pretend Live API listens on " + str(port))
    while True:
        sock, _ = server.accept()
        threading.Thread(target=serve, args=(sock,), daemon=True).start()


if __name__ == "__main__":
    main()
