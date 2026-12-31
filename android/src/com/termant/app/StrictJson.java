package com.termant.app;

import java.util.HashSet;
import java.util.Set;

/** Strict syntax and bounded nesting before Android's deliberately lenient JSONTokener. */
final class StrictJson {
    private final String s;
    private int at;
    private StrictJson(String text) { s = text; }
    static void object(String text) throws Exception {
        StrictJson p = new StrictJson(text);
        p.space();
        if (p.peek() != '{') throw new Exception("Expected a JSON object");
        p.value(0); p.space();
        if (p.at != text.length()) throw new Exception("Trailing JSON content");
    }
    private char peek() { return at < s.length() ? s.charAt(at) : '\0'; }
    private void space() { while (at < s.length() && " \t\r\n".indexOf(s.charAt(at)) >= 0) at++; }
    private void expect(char c) throws Exception {
        if (peek() != c) throw new Exception("Invalid JSON syntax");
        at++;
    }
    private void value(int depth) throws Exception {
        if (depth > 32) throw new Exception("JSON nesting is too deep");
        space(); char c = peek();
        if (c == '{') {
            at++; space(); Set<String> keys = new HashSet<>();
            if (peek() == '}') { at++; return; }
            while (true) {
                space(); String key = string();
                if (!keys.add(key)) throw new Exception("Duplicate JSON field");
                space(); expect(':'); value(depth + 1); space();
                if (peek() == '}') { at++; return; }
                expect(',');
            }
        } else if (c == '[') {
            at++; space(); if (peek() == ']') { at++; return; }
            while (true) {
                value(depth + 1); space();
                if (peek() == ']') { at++; return; }
                expect(',');
            }
        } else if (c == '"') string();
        else if (c == 't') literal("true");
        else if (c == 'f') literal("false");
        else if (c == 'n') literal("null");
        else number();
    }
    private void literal(String word) throws Exception {
        if (!s.startsWith(word, at)) throw new Exception("Invalid JSON literal");
        at += word.length();
    }
    private void number() throws Exception {
        if (peek() == '-') at++;
        if (peek() == '0') at++;
        else {
            if (peek() < '1' || peek() > '9') throw new Exception("Invalid JSON number");
            while (peek() >= '0' && peek() <= '9') at++;
        }
        if (peek() == '.') { at++; digits(); }
        if (peek() == 'e' || peek() == 'E') {
            at++; if (peek() == '+' || peek() == '-') at++; digits();
        }
    }
    private void digits() throws Exception {
        if (peek() < '0' || peek() > '9') throw new Exception("Invalid JSON number");
        while (peek() >= '0' && peek() <= '9') at++;
    }
    private String string() throws Exception {
        expect('"'); StringBuilder out = new StringBuilder();
        while (at < s.length()) {
            char c = s.charAt(at++);
            if (c == '"') return out.toString();
            if (c < 0x20) throw new Exception("Invalid JSON string");
            if (c == '\\') {
                if (at >= s.length()) throw new Exception("Invalid JSON escape");
                c = s.charAt(at++);
                switch (c) {
                    case '"': case '\\': case '/': break;
                    case 'b': c = '\b'; break; case 'f': c = '\f'; break;
                    case 'n': c = '\n'; break; case 'r': c = '\r'; break; case 't': c = '\t'; break;
                    case 'u':
                        if (at + 4 > s.length()) throw new Exception("Invalid JSON escape");
                        int code = 0;
                        for (int i = 0; i < 4; i++) {
                            char h = s.charAt(at++);
                            int n = h >= '0' && h <= '9' ? h - '0'
                                    : h >= 'a' && h <= 'f' ? h - 'a' + 10
                                    : h >= 'A' && h <= 'F' ? h - 'A' + 10 : -1;
                            if (n < 0) throw new Exception("Invalid JSON escape");
                            code = code * 16 + n;
                        }
                        c = (char) code; break;
                    default: throw new Exception("Invalid JSON escape");
                }
            }
            out.append(c);
        }
        throw new Exception("Unterminated JSON string");
    }
}
