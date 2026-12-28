import pathlib
import random
import sys
import wave

import numpy as np
import sentencepiece as spm
import sherpa_onnx

root = pathlib.Path(sys.argv[1])
model = next(root.rglob('bpe.model')).parent
print('MODEL DIRECTORY', model)
sp = spm.SentencePieceProcessor(model_file=str(model / 'bpe.model'))
print('TOKEN COUNT', sp.get_piece_size())
for x in ['▁', '▁T', 'TE', 'TER', '▁TE', 'T', 'E', 'ER', '▁TER', 'R']:
    n = sp.piece_to_id(x)
    print('PIECE', x, 'id', n, 'score', sp.get_score(n), 'unused', sp.is_unused(n), 'control', sp.is_control(n))
for value in ['HEY TERMANT', 'HEY JARVIS', 'HEY FRIDAY', 'HEY ULTRON', 'HEY MISS MINUTE', 'hello world']:
    print('TOKENIZE', value, ' => ', ' '.join(sp.encode(value, out_type=str)))
examples = ['HEY TERMANT', 'HEY JARVIS', 'HEY FRIDAY', 'HEY ULTRON', 'HEY MISS MINUTE', 'HELLO WORLD', 'OPEN THE DOOR', 'GO HOME', 'A VERY LONG CUSTOM PHRASE']
rng = random.Random(42)
for _ in range(200):
    value = ' '.join(''.join(rng.choice('ABCDEFGHIJKLMNOPQRSTUVWXYZ') for _ in range(rng.randrange(1, 10))) for _ in range(rng.randrange(1, 5)))
    if len(value) >= 3:
        examples.append(value)
pathlib.Path('/tmp/hotword-vectors.tsv').write_text(''.join(text + '\t' + ' '.join(sp.encode(text, out_type=str)) + '\n' for text in examples), encoding='utf-8')
for p in model.rglob('*keywords*.txt'):
    print('KEYWORDS', p.relative_to(model), '\n', p.read_text())
enc = next(model.glob('encoder*.int8.onnx'), None) or next(model.glob('encoder*.onnx'))
dec = next(model.glob('decoder*.onnx'))
join = next(model.glob('joiner*.int8.onnx'), None) or next(model.glob('joiner*.onnx'))
keywords = next(model.rglob('test_keywords.txt'))
spotter = sherpa_onnx.KeywordSpotter(tokens=str(model/'tokens.txt'), encoder=str(enc), decoder=str(dec), joiner=str(join), keywords_file=str(keywords), num_threads=2)
found = []
for wav in sorted(model.rglob('*.wav')):
    with wave.open(str(wav)) as f:
        if f.getnchannels() != 1 or f.getsampwidth() != 2:
            continue
        sample_rate = f.getframerate()
        samples = np.frombuffer(f.readframes(f.getnframes()), np.int16).astype(np.float32)/32768
    stream = spotter.create_stream()
    stream.accept_waveform(sample_rate, samples)
    stream.accept_waveform(sample_rate, np.zeros(int(sample_rate*.8), dtype=np.float32))
    while spotter.is_ready(stream):
        spotter.decode_stream(stream)
        result = spotter.get_result(stream)
        if result:
            print('DETECTED', wav.name, result)
            found.append(result)
            spotter.reset_stream(stream)
if not found:
    raise RuntimeError('No keyword detected in packaged WAVs')
print('RECORDED MODEL SMOKE PASS; no microphone or custom-phrase quality claim')
