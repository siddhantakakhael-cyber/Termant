package com.termant.app;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The fast answer, run on the host's own JDK: the question filter, the
 * request it makes, the key it reads, and the model's stream lines.
 */
public final class FastTest {

    private static int failed = 0;
    private static int count = 0;

    private static void check(String name, boolean ok, Object detail) {
        count++;
        if (!ok) failed++;
        System.out.println((ok ? "PASS " : "FAIL ") + name + (ok ? "" : " :: " + String.valueOf(detail)));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        return (List<Object>) o;
    }

    private static List<Fast.Turn> turns(Object... userAndText) {
        List<Fast.Turn> t = new ArrayList<Fast.Turn>();
        for (int i = 0; i < userAndText.length; i += 2) t.add(new Fast.Turn((Boolean) userAndText[i], (String) userAndText[i + 1]));
        return t;
    }

    public static void main(String[] args) throws Exception {
        // ------------------------------------------------------------ the filter
        check("a plain question is fast", Fast.eligible("Hello, how are you?", "auto"), "");
        for (String question : new String[]{"What is gravity?", "Explain photosynthesis", "photosynthesis kya hai?", "गुरुत्वाकर्षण क्या है?"})
            check("self-contained knowledge question is fast: " + question, Fast.eligible(question, "auto"), "");
        for (String question : new String[]{"What is my account balance?", "What is the latest news?",
                "What is the time?", "What is gravity and open Instagram", "mera naam kya hai?",
                "phone settings kya hai?", "व्हाट्सएप खोलो क्या है?", "what is it?"})
            check("context, fresh data or action needs the agent: " + question, !Fast.eligible(question, "auto"), "");
        check("date question goes to the agent", !Fast.eligible("Aaj ki date kya hai?", "auto"), "");
        check("a contextual question goes to the agent", !Fast.eligible("Kya mujhe mera naam yaad hai?", "auto"), "");
        check("Hinglish chit-chat is fast", Fast.eligible("bhai, kya haal hai?", "auto"), "");
        check("a command is not fast", !Fast.eligible("run: ls", "auto"), "");
        check("a pc line is not fast", !Fast.eligible("pc open notepad", "auto"), "");
        check("asking for a file is not fast", !Fast.eligible("Is file ko padh ke batao kya hai", "auto"), "");
        check("asking to make something is not fast", !Fast.eligible("Ek excel banao jisme shopping list ho", "auto"), "");
        check("asking the phone to work is not fast", !Fast.eligible("Notepad kholo", "auto"), "");
        StringBuilder longOne = new StringBuilder();
        for (int i = 0; i < 60; i++) longOne.append("word ");
        check("a long message is not fast", !Fast.eligible(longOne.toString(), "auto"), "");
        check("off never is fast", !Fast.eligible("Hello?", "off"), "");
        check("on keeps simple greetings fast", Fast.eligible("Kya haal hai?", "on"), "");
        check("on has a few more safe greetings", Fast.eligible("Who are you?", "on") && !Fast.eligible("Who are you?", "auto"), "");
        String[] tasks = { "Instagram kholkar 10 video lagakar FIR Wapas Yahan a jao",
                "व्हाट्सएप खोलकर मम्मी को संदेश भेजो", "YouTube par video chalake laut aao",
                "Open Instagram and watch ten videos", "whatsapp pe message kar do",
                "ab wahi karo", "uske baad wapas aao", "instagram reels chala do",
                "aaj ka mausam batao", "Please book it for me", "insta kholo", "📱 इंस्टाग्राम खोलो" };
        for (String task : tasks) {
            check("task does not enter auto no-tools path: " + task, !Fast.eligible(task, "auto"), "");
            check("task does not enter forced no-tools path: " + task, !Fast.eligible(task, "on"), "");
        }
        check("screenshot phone task is recognised", Fast.phoneTask(tasks[0]), "");
        check("English phone task is recognised", Fast.phoneTask(tasks[3]), "");
        check("unrelated question is not a phone task", !Fast.phoneTask("What is Instagram?"), "");
        check("negative instruction is not flagged as an action", !Fast.phoneTask("Instagram mat kholna"), "");
        for (String task : new String[]{"torch band karo", "turn off the flashlight", "torch off",
                "टॉर्च बंद करो", "set the digital watch", "set screen timeout to 30 seconds"})
            check("phone device task gets the no-evidence safeguard: " + task, Fast.phoneTask(task), "");
        check("torch how-to is not flagged as an action", !Fast.phoneTask("torch kaise band karna hai?"), "");
        check("negative torch instruction is not an action", !Fast.phoneTask("torch mat band karo"), "");
        check("how-to question is not flagged as an action", !Fast.phoneTask("Instagram kaise kholo?"), "");
        check("phone tool attempt is detected", Fast.phoneAttempt(java.util.Arrays.asList("phone app Instagram")), "");
        check("shell sequence detects phone tool attempt", Fast.phoneAttempt(java.util.Arrays.asList("cd /tmp && phone screen")), "");
        check("unrelated command and narration are not phone attempts", !Fast.phoneAttempt(java.util.Arrays.asList("echo phone", "Opening Instagram")), "");
        check("no observed commands is not a phone attempt", !Fast.phoneAttempt(java.util.Collections.<String>emptyList()), "");
        check("on still refuses a command line", !Fast.eligible("run: echo hi", "on"), "");
        check("an empty message is not fast", !Fast.eligible("   ", "on"), "");

        // ------------------------------------------------------------ the key file
        File dir = new File(System.getProperty("java.io.tmpdir"), "fasttest-" + System.currentTimeMillis());
        dir.mkdirs();
        File keys = new File(dir, "keys.env");
        FileOutputStream out = new FileOutputStream(keys);
        out.write("export OTHER_KEY='zzz'\nexport GOOGLE_GENERATIVE_AI_API_KEY='AIzaSyFakeKeyForTheTest123456'\n".getBytes("UTF-8"));
        out.close();
        check("the key is read from the stored file", "AIzaSyFakeKeyForTheTest123456".equals(Fast.geminiKey(keys)), Fast.geminiKey(keys));
        check("a missing file is no key", "".equals(Fast.geminiKey(new File(dir, "nope"))), "");

        // ------------------------------------------------------------ the request
        check("Hindi screen tasks do not take the fast road", !Fast.eligible("व्हाट्सएप खोलो", "auto"), "Hindi app command");
        check("screen-agent mode uses tools even with fast forced on", !Fast.eligibleForTurn("hello", "on", "agent", false), "agent mode");
        check("spoken commands use tools even with fast forced on", !Fast.eligibleForTurn("hello", "on", "chat", true), "hands free");
        check("normal chat can still use the fast road", Fast.eligibleForTurn("hello", "on", "chat", false), "chat mode");
        String body = Fast.requestBody("Persona: the test.", turns(
                true, "What is 2 plus 2?",
                false, "It is 4.",
                true, "And with \"quotes\" and\na newline?"));
        Object req = Fast.Json.parse(body);
        List<Object> contents = list(map(req).get("contents"));
        check("the request keeps the turns in order", contents.size() == 3, contents.size());
        check("the request names who spoke", "user".equals(map(contents.get(0)).get("role"))
                && "model".equals(map(contents.get(1)).get("role"))
                && "user".equals(map(contents.get(2)).get("role")), contents.get(2));
        Object lastText = map(list(map(contents.get(2)).get("parts")).get(0)).get("text");
        check("the request keeps tricky text intact",
                "And with \"quotes\" and\na newline?".equals(lastText), lastText);
        List<Object> sys = list(map(map(req).get("systemInstruction")).get("parts"));
        String said = String.valueOf(map(sys.get(0)).get("text"));
        check("the request says who it is", said.startsWith("You are Termant") && said.contains("Persona: the test."), said);
        check("the fast voice wording requests Hindi in Devanagari but preserves code", said.contains("Devanagari") && said.contains("code unchanged"), said);
        Object gen = map(req).get("generationConfig");
        check("the request sets the limits", gen != null, gen);

        // the tidy: empties out, twelve at most
        List<Fast.Turn> longHistory = new ArrayList<Fast.Turn>();
        for (int i = 0; i < 20; i++) longHistory.add(new Fast.Turn(true, "m" + i));
        List<Fast.Turn> kept = Fast.tidy(longHistory);
        check("the tidy keeps the last twelve", kept.size() == 12 && "m8".equals(kept.get(0).text), kept.size());
        List<Fast.Turn> withEmpty = Fast.tidy(turns(false, "hi", true, "  ", true, "there"));
        check("the tidy drops the empty", withEmpty.size() == 2, withEmpty.size());

        // ------------------------------------------------------------ the stream lines
        Fast.Ndjson stream = new Fast.Ndjson();
        check("a line with words brings words", stream.feed(
                "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Nam\"}]}}]}") && "Nam".equals(stream.text()),
                stream.text());
        check("a line without candidates brings none", !stream.feed(
                "{\"candidates\":[]}") && "Nam".equals(stream.text()), stream.text());
        check("a torn line is skipped, not fatal", !stream.feed(
                "{\"candidates\":[{\"content\":{\"parts\":[{\"tex") && "Nam".equals(stream.text()), stream.text());
        check("several parts in one line all come", stream.feed(
                "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"as\"},{\"text\":\"te\"}]}}]}")
                && "Namaste".equals(stream.text()), stream.text());
        check("a noise line is skipped", !stream.feed("not json at all") && "Namaste".equals(stream.text()), stream.text());

        // ------------------------------------------------------------ the reader
        check("the reader reads a nested object",
                list(map(map(Fast.Json.parse("{\"a\":{\"b\":[1,2,{\"c\":\"x\"}]}}")).get("a")).get("b")).size() == 3, "");
        String jsonText = "\"A\\\"\\\\/\\n\\t\"";
        String decoded = String.valueOf(Fast.Json.parse(jsonText));
        check("the reader reads escapes", "A\"\\/\n\t".equals(decoded), decoded);
        check("the reader reads numbers and words", "1.5".equals(String.valueOf(Fast.Json.parse("1.5")))
                && Boolean.TRUE.equals(Fast.Json.parse("true")) && Fast.Json.parse("null") == null, "");
        boolean threw = false;
        try {
            Fast.Json.parse("{\"a\":}");
        } catch (RuntimeException e) {
            threw = true;
        }
        check("the reader refuses a broken object", threw, "");
        threw = false;
        try {
            Fast.Json.parse("{\"a\":1} trailing");
        } catch (RuntimeException e) {
            threw = true;
        }
        check("the reader refuses a trailing word", threw, "");

        dir.delete();
        System.out.println("RESULT: " + (failed == 0 ? "PASS" : "FAIL") + " (" + count + " checks, " + failed + " failed)");
        System.exit(failed == 0 ? 0 : 1);
    }
}
