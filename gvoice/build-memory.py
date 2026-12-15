#!/usr/bin/env python3
"""build-memory.py — gvoice ke liye chhota memory.txt banata hai (stdlib only).

Sources: chat.txt (gvoice dir, phir ~/.config/termant/) + transcript.txt tail.
Server is file ko background thread me har 120s dobara chalata hai.
"""
import datetime
import os

DIR = os.path.dirname(os.path.abspath(__file__))
HOME = os.path.expanduser('~')
CFG = os.path.join(HOME, '.config', 'termant')
MEMORY_FILE = os.path.join(DIR, 'memory.txt')
TRANSCRIPT_FILE = os.path.join(DIR, 'transcript.txt')
CHAT_CANDIDATES = (os.path.join(DIR, 'chat.txt'), os.path.join(CFG, 'chat.txt'))


def read(path, n=3000):
    try:
        with open(path, 'r', encoding='utf-8', errors='replace') as f:
            return f.read()[-n:]
    except OSError:
        return ''


def tail_lines(text, k):
    return [l.strip() for l in text.splitlines() if l.strip()][-k:]


def main():
    chat = ''
    for cand in CHAT_CANDIDATES:
        chat = read(cand)
        if chat.strip():
            break
    tr = read(TRANSCRIPT_FILE)

    now = datetime.datetime.now().strftime('%Y-%m-%d %H:%M')
    out = ['# gvoice memory (auto-build %s)' % now]
    if chat.strip():
        out.append('Termant chat — aakhri lines:')
        out.extend(tail_lines(chat, 8))
    if tr.strip():
        out.append('Pichhli voice calls — aakhri lines:')
        out.extend(tail_lines(tr, 8))
    if len(out) == 1:
        out.append('(abhi koi context nahi — memory khali hai)')

    text = '\n'.join(out) + '\n'
    tmp = MEMORY_FILE + '.tmp'
    with open(tmp, 'w', encoding='utf-8') as f:
        f.write(text)
    os.replace(tmp, MEMORY_FILE)
    print('memory.txt written (%d bytes)' % len(text.encode('utf-8')))


if __name__ == '__main__':
    main()
