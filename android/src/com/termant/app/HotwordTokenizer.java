package com.termant.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Restricted English SentencePiece unigram for the pinned GigaSpeech keyword model.
 * This class does not start a microphone or enable wake listening. */
final class HotwordTokenizer {
    private static final int MAX_MODEL_BYTES = 4 * 1024 * 1024;
    private final Map<String, Float> scores = new HashMap<>();
    private final Set<String> acousticTokens;

    HotwordTokenizer(InputStream model, Set<String> tokens) throws IOException {
        if (tokens == null || tokens.isEmpty()) throw new IOException("empty acoustic token table");
        acousticTokens = new java.util.HashSet<>(tokens);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = model.read(buf)) != -1;) {
            if (n == 0 || bytes.size() + n > MAX_MODEL_BYTES) throw new IOException("invalid tokenizer model size");
            bytes.write(buf, 0, n);
        }
        Reader all = new Reader(bytes.toByteArray());
        while (all.hasRemaining()) {
            long tag = all.varint();
            int field = (int) (tag >>> 3), wire = (int) (tag & 7);
            if (field == 1 && wire == 2) readPiece(all.block());
            else all.skip(wire);
        }
        if (scores.isEmpty()) throw new IOException("tokenizer has no usable pieces");
    }

    private void readPiece(Reader r) throws IOException {
        String piece = "";
        float score = 0;
        int type = 1;
        while (r.hasRemaining()) {
            long tag = r.varint();
            int field = (int) (tag >>> 3), wire = (int) (tag & 7);
            if (field == 1 && wire == 2) piece = new String(r.block().remainingBytes(), StandardCharsets.UTF_8);
            else if (field == 2 && wire == 5) score = Float.intBitsToFloat(r.fixed32());
            else if (field == 3 && wire == 0) type = (int) r.varint();
            else r.skip(wire);
        }
        if (type == 1 && !piece.isEmpty() && Float.isFinite(score)) scores.put(piece, score);
    }

    /** Reject unsupported text instead of silently inventing pronunciations or tokens. */
    List<String> encode(String phrase) throws IOException {
        if (phrase == null) throw new IOException("empty phrase");
        String text = phrase.trim().replaceAll(" +", " ").toUpperCase(Locale.ROOT);
        if (text.length() < 3 || text.length() > 80 || !text.matches("[A-Z ]+"))
            throw new IOException("use 3–80 English letters and spaces");
        String normalized = "▁" + text.replace(' ', '▁');
        // SentencePiece unigram chooses the highest total log-probability,
        // not greedy longest-match or BPE merges. Keep every boundary until the
        // Viterbi pass has considered all alternatives.
        double[] best = new double[normalized.length() + 1];
        java.util.Arrays.fill(best, Double.NEGATIVE_INFINITY);
        int[] prior = new int[normalized.length() + 1];
        java.util.Arrays.fill(prior, -1);
        best[0] = 0;
        for (int i = 0; i < normalized.length(); i++) {
            if (prior[i] < 0 && i != 0) continue;
            for (int end = i + 1; end <= normalized.length(); end++) {
                String candidate = normalized.substring(i, end);
                Float score = scores.get(candidate);
                if (score != null && best[i] + score > best[end]) {
                    best[end] = best[i] + score;
                    prior[end] = i;
                }
            }
        }
        List<String> pieces = new ArrayList<>();
        for (int end = normalized.length(); end > 0;) {
            int start = prior[end];
            if (start < 0) throw new IOException("phrase cannot be represented by this model");
            pieces.add(0, normalized.substring(start, end));
            end = start;
        }
        for (String piece : pieces) if (!acousticTokens.contains(piece))
            throw new IOException("phrase cannot be represented by this model");
        return pieces;
    }

    private static final class Reader {
        private final byte[] data;
        private int pos, end;
        Reader(byte[] data) { this(data, 0, data.length); }
        Reader(byte[] data, int pos, int end) { this.data = data; this.pos = pos; this.end = end; }
        boolean hasRemaining() { return pos < end; }
        long varint() throws IOException {
            long value = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                if (pos >= end) throw new IOException("truncated tokenizer model");
                int b = data[pos++] & 255;
                value |= (long) (b & 127) << shift;
                if ((b & 128) == 0) return value;
            }
            throw new IOException("invalid tokenizer varint");
        }
        Reader block() throws IOException {
            long size = varint();
            if (size < 0 || size > end - pos) throw new IOException("invalid tokenizer block");
            Reader result = new Reader(data, pos, pos + (int) size);
            pos += (int) size;
            return result;
        }
        byte[] remainingBytes() { return java.util.Arrays.copyOfRange(data, pos, end); }
        int fixed32() throws IOException {
            if (end - pos < 4) throw new IOException("truncated tokenizer float");
            int value = (data[pos] & 255) | ((data[pos+1] & 255) << 8)
                    | ((data[pos+2] & 255) << 16) | ((data[pos+3] & 255) << 24);
            pos += 4;
            return value;
        }
        void skip(int wire) throws IOException {
            if (wire == 0) { varint(); return; }
            if (wire == 2) { block(); return; }
            int n = wire == 1 ? 8 : wire == 5 ? 4 : -1;
            if (n < 0 || end - pos < n) throw new IOException("invalid tokenizer field");
            pos += n;
        }
    }
}
