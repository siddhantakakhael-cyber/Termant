package com.termant.app;

public final class StrictJsonTest {
    private static void reject(String s) throws Exception {
        try { StrictJson.object(s); } catch (Exception expected) { return; }
        throw new AssertionError("Accepted invalid JSON: " + s);
    }
    public static void main(String[] args) throws Exception {
        StrictJson.object("{\"schemaVersion\":1,\"x\":[true,null,-12.3e+2,\"a\\n\"]}");
        String[] invalid = {"[]", "{title:'hello'}", "{\"a\":1,}", "{\"a\":1} trailing",
                "{\"a\":1,\"a\":2}", "{\"a\":1,\"\\u0061\":2}", "{\"a\":01}",
                "{\"a\":+1}", "{\"a\":NaN}", "{\"a\":\"bad\\x\"}", "{\"a\":\"bad\n\"}", "{\"a\":[1,]}"};
        for (String value : invalid) reject(value);
        String deep = "{\"a\":"; for (int i = 0; i < 40; i++) deep += "[";
        deep += "0"; for (int i = 0; i < 40; i++) deep += "]";
        reject(deep + "}");
        System.out.println("strict-json=PASS");
    }
}
