package com.termant.previewfixture;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.os.SystemClock;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** TEST ONLY: supplies synthetic partials to the real service, against a separate mock app. */
public final class PreviewTest extends Instrumentation {
    private Object preview;
    private Method partial, finish, cancel, getScreen, foreground, describe;
    private boolean realModelPassed;
    private boolean indicModelPassed;

    @Override public void onCreate(Bundle b) { super.onCreate(b); start(); }

    /** Synthetic manifest, consent surface, and per-chat inbox checks; not a device assistant test. */
    private void checkAssistantAndShare(ClassLoader loader) throws Exception {
        android.content.Context c = getTargetContext();
        android.content.pm.PackageManager pm = c.getPackageManager();
        android.content.ComponentName entry = new android.content.ComponentName(c, "com.termant.app.AssistantEntryActivity");
        if (pm.getActivityInfo(entry, 0).exported) throw new AssertionError("assistant entry exported");
        android.content.ComponentName voice = new android.content.ComponentName(c, "com.termant.app.AssistantService");
        android.content.pm.ServiceInfo info = pm.getServiceInfo(voice, android.content.pm.PackageManager.GET_META_DATA);
        if (!"android.permission.BIND_VOICE_INTERACTION".equals(info.permission) || info.metaData == null)
            throw new AssertionError("assistant service permission or metadata");
        Class<?> inbox = loader.loadClass("com.termant.app.ShareInbox");
        Method add = inbox.getDeclaredMethod("add", android.content.Context.class, String.class, String.class); add.setAccessible(true);
        Method take = inbox.getDeclaredMethod("take", android.content.Context.class, String.class, int.class); take.setAccessible(true);
        String a = "fixture-share-a", b = "fixture-share-b";
        c.getSharedPreferences("termant_share_inbox", 0).edit().remove(a).remove(b).commit();
        add.invoke(null, c, a, "/root/uploads/a.png");
        add.invoke(null, c, a, "/root/uploads/b.png");
        add.invoke(null, c, a, "/root/uploads/a.png");
        add.invoke(null, c, b, "/root/uploads/c.png");
        add.invoke(null, c, b, "/elsewhere/unsafe.png");
        if (!take.invoke(null, c, a, 1).equals(java.util.Arrays.asList("/root/uploads/a.png")) ||
            !take.invoke(null, c, b, 10).equals(java.util.Arrays.asList("/root/uploads/c.png")) ||
            !take.invoke(null, c, a, 10).equals(java.util.Arrays.asList("/root/uploads/b.png")) ||
            !((java.util.List) take.invoke(null, c, a, 10)).isEmpty())
            throw new AssertionError("per-chat share inbox isolation or limit");
        android.util.Log.i("Termant", "assistant/share synthetic fixture PASS");
    }

    /** Android-backed persistence and rendering smoke test; not physical-device visual QA. */
    private void checkThemeAndWallpaper(ClassLoader loader) throws Exception {
        android.content.Context c = getTargetContext();
        android.content.SharedPreferences themePrefs = c.getSharedPreferences("termant", 0);
        boolean hadTheme = themePrefs.contains("theme");
        String oldTheme = themePrefs.getString("theme", "dark");
        android.content.SharedPreferences wallpaperPrefs = c.getSharedPreferences("termant_chat_wallpaper", 0);
        java.util.Map<String, ?> oldWallpaper = new java.util.HashMap<>(wallpaperPrefs.getAll());
        Class<?> theme = loader.loadClass("com.termant.app.Theme");
        Method set = theme.getDeclaredMethod("set", android.content.Context.class, String.class); set.setAccessible(true);
        Method apply = theme.getDeclaredMethod("apply", android.content.Context.class); apply.setAccessible(true);
        Method bg = theme.getDeclaredMethod("bg"); bg.setAccessible(true);
        Class<?> wall = loader.loadClass("com.termant.app.ChatWallpaper");
        Method setColor = wall.getDeclaredMethod("setColor", android.content.Context.class, int.class); setColor.setAccessible(true);
        Method setDim = wall.getDeclaredMethod("setDim", android.content.Context.class, int.class); setDim.setAccessible(true);
        Method dim = wall.getDeclaredMethod("dim", android.content.Context.class); dim.setAccessible(true);
        Method setGallery = wall.getDeclaredMethod("setGallery", android.content.Context.class, android.net.Uri.class); setGallery.setAccessible(true);
        Method drawable = wall.getDeclaredMethod("drawable", android.content.Context.class, android.graphics.Bitmap.class); drawable.setAccessible(true);
        try {
            set.invoke(null, c, "light");
            if ((Integer) bg.invoke(null) != 0xffefeae2) throw new AssertionError("light theme");
            set.invoke(null, c, "oled");
            if ((Integer) bg.invoke(null) != 0xff000000) throw new AssertionError("OLED theme");
            set.invoke(null, c, "dark");
            if ((Integer) bg.invoke(null) != 0xff0b141a) throw new AssertionError("dark theme");
            setColor.invoke(null, c, 0xff123456); setDim.invoke(null, c, 0);
            android.graphics.drawable.Drawable image = (android.graphics.drawable.Drawable) drawable.invoke(null, c, null);
            image.setBounds(0, 0, 16, 16);
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888);
            image.draw(new android.graphics.Canvas(bitmap));
            if (bitmap.getPixel(8, 8) != 0xff123456) throw new AssertionError("solid wallpaper draw");
            bitmap.recycle();
            setDim.invoke(null, c, 100);
            if ((Integer) dim.invoke(null, c) != 85 || (Boolean) setGallery.invoke(null, c, android.net.Uri.parse("file:///unsafe")))
                throw new AssertionError("wallpaper policy");
        } finally {
            android.content.SharedPreferences.Editor restoreTheme = themePrefs.edit();
            if (hadTheme) restoreTheme.putString("theme", oldTheme); else restoreTheme.remove("theme");
            restoreTheme.commit(); apply.invoke(null, c);
            android.content.SharedPreferences.Editor restore = wallpaperPrefs.edit().clear();
            for (java.util.Map.Entry<String, ?> entry : oldWallpaper.entrySet()) {
                Object v = entry.getValue();
                if (v instanceof String) restore.putString(entry.getKey(), (String) v);
                else if (v instanceof Integer) restore.putInt(entry.getKey(), (Integer) v);
            }
            restore.commit();
        }
        android.util.Log.i("Termant", "theme/wallpaper Android fixture PASS");
    }

    /** Only the packaged root page may retain the native call bridge. */
    private void checkCallPageScope(ClassLoader loader) throws Exception {
        Class<?> type = loader.loadClass("com.termant.app.CallActivity");
        Object activity = type.getDeclaredConstructor().newInstance();
        Method trusted = type.getDeclaredMethod("trustedCallPage", String.class); trusted.setAccessible(true);
        for (String url : new String[]{"http://127.0.0.1:8765/", "http://localhost:8765/?embed=1"})
            if (!(Boolean) trusted.invoke(activity, url)) throw new AssertionError("valid call page rejected");
        for (String url : new String[]{"http://127.0.0.1:8765/config", "http://127.0.0.1:8765/elsewhere",
                "http://127.0.0.1:8765.evil.example/", "http://localhost:8766/",
                "http://evil.example@localhost:8765/", "https://localhost:8765/", "javascript:alert(1)"})
            if ((Boolean) trusted.invoke(activity, url)) throw new AssertionError("untrusted call page accepted: " + url);
        android.util.Log.i("Termant", "call page scope fixture PASS");
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            ClassLoader loader = getTargetContext().getClassLoader();
            checkCallPageScope(loader);
            checkAssistantAndShare(loader);
            checkThemeAndWallpaper(loader);
            checkSherpaRuntime(loader);
            realModelPassed = checkAndroidNemotron(loader);
            indicModelPassed = checkAndroidIndic(loader);
            checkOfflineEngineSelection(loader);
            checkLocalRouting(loader);
            Class<?> screen = loader.loadClass("com.termant.app.ScreenService");
            getScreen = screen.getDeclaredMethod("get"); getScreen.setAccessible(true);
            foreground = screen.getDeclaredMethod("foregroundIs", String.class); foreground.setAccessible(true);
            describe = screen.getDeclaredMethod("describe", int.class); describe.setAccessible(true);
            Object service = null;
            android.util.Log.i("Termant", "preview fixture: instrumentation started");
            long until = SystemClock.uptimeMillis() + 30000;
            while (service == null && SystemClock.uptimeMillis() < until) { service = getScreen.invoke(null); SystemClock.sleep(200); }
            if (service == null) throw new AssertionError("Screen control service did not start");
            final Object target = service;
            Class<?> host = loader.loadClass("com.termant.app.LiveVoicePreview$Host");
            Object callback = Proxy.newProxyInstance(loader, new Class<?>[]{host}, (p, method, args) -> {
                if (method.getName().equals("mayAct")) return true;
                if (method.getName().equals("toString")) return "test host";
                if (method.getName().equals("hashCode")) return 1;
                if (method.getName().equals("equals")) return p == args[0];
                return null;
            });
            Class<?> type = loader.loadClass("com.termant.app.LiveVoicePreview");
            Constructor<?> ctor = type.getDeclaredConstructor(host); ctor.setAccessible(true);
            preview = ctor.newInstance(callback);
            partial = type.getDeclaredMethod("partial", int.class, String.class); partial.setAccessible(true);
            finish = type.getDeclaredMethod("finish", int.class, String.class); finish.setAccessible(true);
            cancel = type.getDeclaredMethod("cancel"); cancel.setAccessible(true);
            runOnMainSync(() -> invoke(partial, 1, "व्हाट्सएप"));
            until = SystemClock.uptimeMillis() + 10000;
            while (SystemClock.uptimeMillis() < until && !(Boolean) foreground.invoke(target, "com.whatsapp")) SystemClock.sleep(150);
            if (!(Boolean) foreground.invoke(target, "com.whatsapp")) throw new AssertionError("mock WhatsApp did not open on partial");
            runOnMainSync(() -> invoke(partial, 1, "व्हाट्सएप पे टिकू"));
            until = SystemClock.uptimeMillis() + 10000;
            String text = "";
            while (SystemClock.uptimeMillis() < until) {
                text = String.valueOf(describe.invoke(target, 80));
                if (text.contains("MOCK CHAT OPENED: Tiku")) break;
                SystemClock.sleep(200);
            }
            if (!text.contains("MOCK CHAT OPENED: Tiku")) throw new AssertionError("mock contact did not open: " + text);
            // A named screen snapshot must be rejected after the mock changes.
            describe.invoke(target, 80);
            checkOfflineScreenAction(loader, target);
            SystemClock.sleep(350);
            Method tap = screen.getDeclaredMethod("tap", java.util.List.class); tap.setAccessible(true);
            try { tap.invoke(target, java.util.Arrays.asList("1")); throw new AssertionError("stale tap was accepted"); }
            catch (java.lang.reflect.InvocationTargetException expected) {
                if (!String.valueOf(expected.getCause()).contains("screen changed")) throw expected;
            }
            // The planner's model-independent target guard must refuse a send label.
            describe.invoke(target, 80);
            Method hash = screen.getDeclaredMethod("screenHash"); hash.setAccessible(true);
            int snapshot = (Integer) hash.invoke(target);
            Class<?> guardType = loader.loadClass("com.termant.app.ScreenService$PreviewGuard");
            Object guard = Proxy.newProxyInstance(loader, new Class<?>[]{guardType}, (p, m, a) -> true);
            Method guardedTap = screen.getDeclaredMethod("offlinePlannerTap", String.class, String.class, int.class, guardType);
            guardedTap.setAccessible(true);
            try { guardedTap.invoke(target, "click Send", "Send", snapshot, guard); throw new AssertionError("unsafe planner tap accepted"); }
            catch (java.lang.reflect.InvocationTargetException expected) {
                if (!String.valueOf(expected.getCause()).contains("Unsafe")) throw expected;
            }
            Method typeText = screen.getDeclaredMethod("type", String.class); typeText.setAccessible(true);
            try { typeText.invoke(target, "do not type"); throw new AssertionError("ambiguous input was accepted"); }
            catch (java.lang.reflect.InvocationTargetException expected) {
                if (!String.valueOf(expected.getCause()).contains("More than one text box")) throw expected;
            }
            runOnMainSync(() -> invoke(finish, 1, "व्हाट्सएप पे टिकू को मैसेज करो"));
            runOnMainSync(() -> invoke(cancel));
            checkOfflinePlanner(loader, target);
            checkCompactTapPlanner(loader, target);
            checkLocalLoopbackPlanner(loader, target);
            checkDelayedScreen(loader, target, false);
            checkDelayedScreen(loader, target, true);
            checkScreenApproval(loader, target);
            checkApprovalReview(loader);
            checkDockApproval(loader);
            checkNoImaginaryPhoneAction(loader);
            checkAskResolution(loader);
            // Run this after pointer capture: archive extraction can take several
            // minutes on the emulator. Remove it before fake-cloud playback checks.
            checkAndroidOfflineReply(loader);
            checkReplyAudio(loader);
            checkAutoSpokenReply(loader);
            checkStreamingReply(loader);
            checkSpokenProgress(loader);
            checkModelRetry(loader);
            checkHotwordInstall(loader);
            checkDynamicChatUi(loader);
            checkSimpleReplyUi(loader);
            checkPersonaChats(loader);
            checkHomeAndBrowser(loader);
            checkWakeAndNoCapsule(loader);
            checkManualBrowserSession(loader);
            checkGuestRefresh(loader);
            checkAgentBrowser(loader);
            result.putString("stream", "\npreview=PASS (synthetic partials; mocked planner and loopback; mock WhatsApp; no message sent; synthetic audio)\n"
                    + "android-offline-reply=PASS (real model; mixed-script text; emulator; not a quality rating)\n"
                    + "streaming-supertonic=PASS (real model; synthetic phrases; no microphone)\n"
                    + "android-nemotron=" + (realModelPassed ? "PASS (recorded audio; emulator)" : "SKIPPED (model absent)") + "\n"
                    + "android-indic=" + (indicModelPassed ? "PASS (recorded Hindi audio; emulator)" : "SKIPPED (model absent)") + "\n"
                    + "spoken-reply=PASS (synthetic turn; mocked audio; no microphone)\n"
                    + "streaming-reply=PASS (synthetic partials; mock phone TTS; no microphone)\n"
                    + "spoken-progress=PASS (activity labels silent; synthetic messages; mock phone TTS)\n"
                    + "model-retry=PASS (synthetic provider events; no real service)\n"
                    + "hotword-model-install=PASS (pinned archive; corruption, nonreplacement, recorded KWS)\n"
                    + "phone-action-report=PASS (synthetic model text and tool events)\n"
                    + "compact-tap=PASS (mock decision and mock app; no real model)\n"
                    + "direct-navigation=PASS (mock app; no model or microphone)\n"
                    + "hindi-screen-marker=PASS (mock app; no Hindi model or microphone)\n"
                    + "dynamic-chat-ui=PASS (synthetic configuration, consent and draft preservation)\n"
                    + "simple-reply-ui=PASS (synthetic progress and word reveal)\n"
                    + "persona-chats=PASS (isolated persistence and running-task preservation)\n"
                    + "home-browser=PASS (synthetic swipes, filters, unread persistence, safe clear and URL restrictions; no web login)\n"
                    + "wake-and-no-capsule=PASS (synthetic Hindi wake; legacy UI absent)\n"
                    + "manual-browser=PASS (synthetic local HTML; same WebView after reopen; no login)\n"
                    + "browser-dom-policy=PASS (synthetic WebView fixture)\n"
                    + "guest-helper-refresh=PASS (same-version update and legacy mark)\n"
                    + "agent-browser=PASS (synthetic page, authenticated socket, ownership and inline allow/deny; no real website)\n"
                    + "delayed-screen=PASS (empty and initially unchanged mock transition; one tap each)\n"
                    + "screen-approval=PASS (routine actions; safe refusal; deny, allow, stale)\n"
                    + "dock-approval=PASS (synthetic status, persona selection, full review, deny, allow and stale button)\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable e) {
            java.io.StringWriter details = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(details));
            result.putString("stream", "\npreview=FAIL " + details + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void checkDelayedScreen(ClassLoader loader, Object service, boolean keepOldScreen) throws Exception {
        android.content.Intent intent = new android.content.Intent();
        intent.setClassName("com.whatsapp", "com.whatsapp.MockWhatsApp");
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("fixture_slow_screen", true);
        intent.putExtra("fixture_keep_old_screen", keepOldScreen);
        getTargetContext().startActivity(intent);
        String snapshot = "";
        String label = keepOldScreen ? "LATE TRANSITION" : "SLOW TRANSITION";
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (SystemClock.uptimeMillis() < deadline) {
            snapshot = String.valueOf(describe.invoke(service, 80));
            if (snapshot.contains(label)) break;
            SystemClock.sleep(100);
        }
        if (!snapshot.contains(label)) throw new AssertionError("mock transition screen unavailable");
        Method hash = service.getClass().getDeclaredMethod("screenHash"); hash.setAccessible(true);
        int before = (Integer) hash.invoke(service);
        if (before == 0) throw new AssertionError("mock screen baseline unavailable");
        Method tap = service.getClass().getDeclaredMethod("tap", java.util.List.class); tap.setAccessible(true);
        tap.invoke(service, java.util.Arrays.asList(label));
        Class<?> bridge = loader.loadClass("com.termant.app.PhoneBridge");
        Method after = bridge.getDeclaredMethod("after", service.getClass(), long.class, int.class); after.setAccessible(true);
        String reply = String.valueOf(after.invoke(null, service, 900L, before));
        if (!reply.contains("DELAYED SCREEN READY")) throw new AssertionError("delayed screen not observed: " + reply);
    }

    private void openApprovalFixture(Object screen) throws Exception {
        android.content.Intent intent = new android.content.Intent();
        intent.setClassName("com.whatsapp", "com.whatsapp.MockWhatsApp");
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        intent.putExtra("fixture_action_gate", true);
        getTargetContext().startActivity(intent);
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (SystemClock.uptimeMillis() < deadline) {
            if (String.valueOf(describe.invoke(screen, 80)).contains("GATE READY")) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("mock approval screen unavailable");
    }

    private void openRoutineFixture(Object screen) throws Exception {
        android.content.Intent intent = new android.content.Intent();
        intent.setClassName("com.whatsapp", "com.whatsapp.MockWhatsApp");
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        intent.putExtra("fixture_routine_gate", true);
        getTargetContext().startActivity(intent);
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (SystemClock.uptimeMillis() < deadline) {
            if (String.valueOf(describe.invoke(screen, 80)).contains("ROUTINE READY")) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("mock routine screen unavailable");
    }

    private void openEnterFixture(Object screen, boolean serious, boolean message) throws Exception {
        android.content.Intent intent = new android.content.Intent();
        intent.setClassName("com.whatsapp", "com.whatsapp.MockWhatsApp");
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        intent.putExtra("fixture_enter_gate", true);
        intent.putExtra("fixture_serious_enter", serious);
        intent.putExtra("fixture_message_enter", message);
        getTargetContext().startActivity(intent);
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (SystemClock.uptimeMillis() < deadline) {
            if (String.valueOf(describe.invoke(screen, 80)).contains("ENTER FIXTURE READY")) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("mock Enter screen unavailable");
    }

    private java.util.List<String> pointFor(Object screen, String label) throws Exception {
        describe.invoke(screen, 80);
        java.lang.reflect.Field names = screen.getClass().getDeclaredField("labels"); names.setAccessible(true);
        java.lang.reflect.Field bounds = screen.getClass().getDeclaredField("items"); bounds.setAccessible(true);
        java.util.List<?> allNames = (java.util.List<?>) names.get(screen);
        java.util.List<?> allBounds = (java.util.List<?>) bounds.get(screen);
        int index = -1;
        for (int i = 0; i < allNames.size(); i++) {
            if (label.equalsIgnoreCase(String.valueOf(allNames.get(i)))) { index = i; break; }
        }
        if (index < 0) throw new AssertionError("mock target not visible: " + label + " among " + allNames);
        android.graphics.Rect rect = (android.graphics.Rect) allBounds.get(index);
        return java.util.Arrays.asList(String.valueOf(rect.centerX()), String.valueOf(rect.centerY()));
    }

    private String runRoutineWithoutApproval(ClassLoader loader, Object screen, Method action, Object argument) throws Exception {
        Class<?> ask = loader.loadClass("com.termant.app.Ask");
        Method pending = ask.getDeclaredMethod("pending"); pending.setAccessible(true);
        final String[] result = {null};
        Thread worker = new Thread(() -> {
            try { result[0] = "OK:" + action.invoke(screen, argument); }
            catch (java.lang.reflect.InvocationTargetException e) { result[0] = "ERR:" + String.valueOf(e.getCause()); }
            catch (Exception e) { result[0] = "ERR:" + e; }
        });
        worker.start();
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (worker.isAlive() && SystemClock.uptimeMillis() < deadline) {
            if (pending.invoke(null) != null) {
                worker.interrupt(); worker.join(3000);
                throw new AssertionError("routine navigation unexpectedly asked for approval");
            }
            SystemClock.sleep(30);
        }
        if (worker.isAlive()) { worker.interrupt(); worker.join(3000); throw new AssertionError("routine navigation hung"); }
        if (result[0] == null || !result[0].startsWith("OK:")) throw new AssertionError("routine navigation failed: " + result[0]);
        return result[0];
    }

    private String runRefusedWithoutApproval(ClassLoader loader, Object screen, Method action, Object argument) throws Exception {
        Class<?> ask = loader.loadClass("com.termant.app.Ask");
        Method pending = ask.getDeclaredMethod("pending"); pending.setAccessible(true);
        final String[] result = {null};
        Thread worker = new Thread(() -> {
            try { result[0] = "OK:" + action.invoke(screen, argument); }
            catch (java.lang.reflect.InvocationTargetException e) { result[0] = "ERR:" + e.getCause(); }
            catch (Exception e) { result[0] = "ERR:" + e; }
        });
        worker.start();
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (worker.isAlive() && SystemClock.uptimeMillis() < deadline) {
            if (pending.invoke(null) != null) {
                worker.interrupt(); worker.join(3000);
                throw new AssertionError("ambiguous action unexpectedly requested approval");
            }
            SystemClock.sleep(30);
        }
        if (worker.isAlive()) { worker.interrupt(); worker.join(3000); throw new AssertionError("action hung"); }
        if (result[0] == null || !result[0].startsWith("ERR:")) throw new AssertionError("action should be refused: " + result[0]);
        return result[0];
    }

    private String runScreenApproval(ClassLoader loader, Object screen, Method action, Object argument,
                                     String answer, boolean changeScreen) throws Exception {
        Class<?> ask = loader.loadClass("com.termant.app.Ask");
        Class<?> question = loader.loadClass("com.termant.app.Ask$Question");
        Method pending = ask.getDeclaredMethod("pending"); pending.setAccessible(true);
        Method reply = ask.getDeclaredMethod("answer", question, String.class); reply.setAccessible(true);
        final String[] result = {""};
        Thread worker = new Thread(() -> {
            try { result[0] = "OK:" + action.invoke(screen, argument); }
            catch (java.lang.reflect.InvocationTargetException e) { result[0] = "ERR:" + String.valueOf(e.getCause().getMessage()); }
            catch (Exception e) { result[0] = "ERR:" + e; }
        });
        worker.start();
        Object q = null;
        long deadline = SystemClock.uptimeMillis() + 8000;
        while (SystemClock.uptimeMillis() < deadline && (q = pending.invoke(null)) == null) SystemClock.sleep(50);
        if (q == null) { worker.interrupt(); throw new AssertionError("screen approval did not appear: " + result[0]); }
        try {
            if (changeScreen) {
                Method tap = screen.getClass().getDeclaredMethod("tap", java.util.List.class); tap.setAccessible(true);
                tap.invoke(screen, java.util.Arrays.asList("Change state"));
                deadline = SystemClock.uptimeMillis() + 5000;
                while (SystemClock.uptimeMillis() < deadline && !String.valueOf(describe.invoke(screen, 80)).contains("GATE CHANGED"))
                    SystemClock.sleep(100);
                if (!String.valueOf(describe.invoke(screen, 80)).contains("GATE CHANGED"))
                    throw new AssertionError("mock screen did not change before approval");
            }
            if ("Deny".equals(answer) && argument instanceof java.util.List
                    && ((java.util.List<?>) argument).contains("Delete account")) {
                // Notification actions are bound to the request and can only cancel,
                // even if a stale or forged action carries an Allow choice.
                Class<?> serviceType = loader.loadClass("com.termant.app.TermService");
                Method get = serviceType.getDeclaredMethod("get"); get.setAccessible(true);
                Object service = get.invoke(null);
                if (service == null) throw new AssertionError("approval service unavailable");
                java.lang.reflect.Field nonce = question.getDeclaredField("nonce"); nonce.setAccessible(true);
                Method onStart = serviceType.getMethod("onStartCommand", android.content.Intent.class, int.class, int.class);
                android.content.Intent stale = new android.content.Intent("com.termant.app.PRIVATE_APPROVAL")
                        .putExtra("question", "obsolete").putExtra("choice", 1);
                onStart.invoke(service, stale, 0, 0);
                if (pending.invoke(null) != q) throw new AssertionError("stale notification answered a new question");
                android.content.Intent valid = new android.content.Intent("com.termant.app.PRIVATE_APPROVAL")
                        .putExtra("question", String.valueOf(nonce.get(q))).putExtra("choice", 0);
                onStart.invoke(service, valid, 0, 0);
            } else if ("Allow".equals(answer) && !changeScreen) {
                clickApprovalCard(loader, answer);
            } else {
                reply.invoke(null, q, answer);
            }
        } catch (Exception | Error failure) {
            worker.interrupt();
            worker.join(3000);
            throw failure;
        }
        worker.join(10000);
        if (worker.isAlive()) { worker.interrupt(); throw new AssertionError("screen approval did not finish"); }
        return result[0];
    }

    private android.view.View findText(android.view.View view, String text) {
        if (view instanceof android.widget.TextView && text.contentEquals(((android.widget.TextView) view).getText()))
            return view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.view.View found = findText(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void clickApprovalCard(ClassLoader loader, String answer) throws Exception {
        Class<?> overlay = loader.loadClass("com.termant.app.Overlay");
        java.lang.reflect.Field shown = overlay.getDeclaredField("shown"); shown.setAccessible(true);
        java.lang.reflect.Field card = overlay.getDeclaredField("card"); card.setAccessible(true);
        final int[] point = new int[2];
        final boolean[] found = {false};
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (!found[0] && SystemClock.uptimeMillis() < deadline) {
            runOnMainSync(() -> {
                try {
                    Object current = shown.get(null);
                    if (current == null) return;
                    android.view.View button = findText((android.view.View) card.get(current), answer);
                    if (button == null || !button.isShown() || button.getWidth() == 0) return;
                    button.getLocationOnScreen(point);
                    point[0] += button.getWidth() / 2;
                    point[1] += button.getHeight() / 2;
                    found[0] = true;
                } catch (IllegalAccessException e) { throw new RuntimeException(e); }
            });
            if (!found[0]) SystemClock.sleep(50);
        }
        if (!found[0]) throw new AssertionError("approval card was not visible");
        long now = SystemClock.uptimeMillis();
        android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, point[0], point[1], 0);
        android.view.MotionEvent up = android.view.MotionEvent.obtain(now, now + 50, android.view.MotionEvent.ACTION_UP, point[0], point[1], 0);
        try {
            android.app.UiAutomation automation = getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            if (!automation.injectInputEvent(down, true) || !automation.injectInputEvent(up, true))
                throw new AssertionError("could not press approval card");
        } finally { down.recycle(); up.recycle(); }
    }

    private void checkScreenApproval(ClassLoader loader, Object screen) throws Exception {
        Method tap = screen.getClass().getDeclaredMethod("tap", java.util.List.class); tap.setAccessible(true);
        Method key = screen.getClass().getDeclaredMethod("key", String.class); key.setAccessible(true);
        Method swipe = screen.getClass().getDeclaredMethod("swipe", String.class); swipe.setAccessible(true);
        android.content.Intent chatFixture = new android.content.Intent();
        chatFixture.setClassName("com.whatsapp", "com.whatsapp.MockWhatsApp");
        chatFixture.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        chatFixture.putExtra("fixture_chat_approval", true);
        getTargetContext().startActivity(chatFixture);
        long chatDeadline = SystemClock.uptimeMillis() + 10000;
        while (SystemClock.uptimeMillis() < chatDeadline && !String.valueOf(describe.invoke(screen, 80)).contains("MOCK CHAT LIST")) SystemClock.sleep(100);
        if (!String.valueOf(describe.invoke(screen, 80)).contains("MOCK CHAT LIST")) throw new AssertionError("mock chat list unavailable");
        runRoutineWithoutApproval(loader, screen, tap, java.util.Arrays.asList("Open chat"));
        Method draftType = screen.getClass().getDeclaredMethod("type", String.class); draftType.setAccessible(true);
        runRoutineWithoutApproval(loader, screen, draftType, "Hello from a draft");
        if (!String.valueOf(describe.invoke(screen, 80)).contains("Hello from a draft")) throw new AssertionError("draft not entered");
        String sendDenied = runScreenApproval(loader, screen, tap, java.util.Arrays.asList("Send"), "Deny", false);
        if (!sendDenied.startsWith("ERR:") || !String.valueOf(describe.invoke(screen, 80)).contains("MOCK CHAT OPEN")) throw new AssertionError("denied Send executed");
        String sendAllowed = runScreenApproval(loader, screen, tap, java.util.Arrays.asList("Send"), "Allow", false);
        if (!sendAllowed.startsWith("OK:")) throw new AssertionError("allowed Send failed: " + sendAllowed);
        chatDeadline = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < chatDeadline && !String.valueOf(describe.invoke(screen, 80)).contains("MOCK MESSAGE SENT")) SystemClock.sleep(100);
        if (!String.valueOf(describe.invoke(screen, 80)).contains("MOCK MESSAGE SENT")) throw new AssertionError("mock Send did not occur");
        openRoutineFixture(screen);
        runRoutineWithoutApproval(loader, screen, swipe, "up");
        runRoutineWithoutApproval(loader, screen, tap, java.util.Arrays.asList("Next"));
        if (!String.valueOf(describe.invoke(screen, 80)).contains("ROUTINE NEXT"))
            throw new AssertionError("routine labelled tap did not occur");
        openRoutineFixture(screen);
        runRoutineWithoutApproval(loader, screen, tap, pointFor(screen, "Next"));
        if (!String.valueOf(describe.invoke(screen, 80)).contains("ROUTINE NEXT"))
            throw new AssertionError("routine coordinate tap did not occur");
        Method type = screen.getClass().getDeclaredMethod("type", String.class); type.setAccessible(true);
        runRoutineWithoutApproval(loader, screen, type, "ordinary text");
        openEnterFixture(screen, false, false);
        runRoutineWithoutApproval(loader, screen, key, "enter");
        if (!String.valueOf(describe.invoke(screen, 80)).contains("MOCK ENTER PERFORMED"))
            throw new AssertionError("routine search Enter did not occur");
        openEnterFixture(screen, true, false);
        runRoutineWithoutApproval(loader, screen, key, "enter");
        if (!String.valueOf(describe.invoke(screen, 80)).contains("MOCK ENTER PERFORMED"))
            throw new AssertionError("search Enter should ignore unrelated screen text");
        openEnterFixture(screen, false, true);
        String messageEnter = runRefusedWithoutApproval(loader, screen, key, "enter");
        if (!messageEnter.startsWith("ERR:") || !String.valueOf(describe.invoke(screen, 80)).contains("ENTER FIXTURE READY"))
            throw new AssertionError("message Enter bypassed approval: " + messageEnter);
        openApprovalFixture(screen);
        String mismatch = runScreenApproval(loader, screen, tap, java.util.Arrays.asList("Open"), "Deny", false);
        if (!mismatch.startsWith("ERR:") || !String.valueOf(describe.invoke(screen, 80)).contains("GATE READY"))
            throw new AssertionError("sensitive accessibility description was ignored: " + mismatch);
        String mismatchPoint = runScreenApproval(loader, screen, tap, pointFor(screen, "Open"), "Deny", false);
        if (!mismatchPoint.startsWith("ERR:") || !String.valueOf(describe.invoke(screen, 80)).contains("GATE READY"))
            throw new AssertionError("sensitive coordinate description was ignored: " + mismatchPoint);
        runRoutineWithoutApproval(loader, screen, tap, java.util.Arrays.asList("Next"));
        if (!String.valueOf(describe.invoke(screen, 80)).contains("GATE NEXT"))
            throw new AssertionError("Next on an ordinary screen was not executed");
        openApprovalFixture(screen);
        String sensitivePoint = runScreenApproval(loader, screen, tap, pointFor(screen, "Delete account"), "Deny", false);
        if (!sensitivePoint.startsWith("ERR:") || !String.valueOf(describe.invoke(screen, 80)).contains("GATE READY"))
            throw new AssertionError("sensitive coordinate was executed: " + sensitivePoint);
        String denied = runScreenApproval(loader, screen, tap, java.util.Arrays.asList("Delete account"), "Deny", false);
        if (!denied.startsWith("ERR:") || !String.valueOf(describe.invoke(screen, 80)).contains("GATE READY"))
            throw new AssertionError("denied action was executed: " + denied);
        String stale = runScreenApproval(loader, screen, tap, java.util.Arrays.asList("Delete account"), "Allow", true);
        if (!stale.startsWith("ERR:") || !String.valueOf(describe.invoke(screen, 80)).contains("GATE CHANGED"))
            throw new AssertionError("stale approval was executed: " + stale);
        String point = runRefusedWithoutApproval(loader, screen, tap, java.util.Arrays.asList("5", "5"));
        if (!point.startsWith("ERR:")) throw new AssertionError("unknown coordinate bypassed approval: " + point);
        String enter = runRefusedWithoutApproval(loader, screen, key, "enter");
        if (!enter.startsWith("ERR:")) throw new AssertionError("enter bypassed approval: " + enter);
        openApprovalFixture(screen);
        String allowed = runScreenApproval(loader, screen, tap, java.util.Arrays.asList("Delete account"), "Allow", false);
        if (!allowed.startsWith("OK:")) throw new AssertionError("allowed mock action failed: " + allowed);
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < deadline && !String.valueOf(describe.invoke(screen, 80)).contains("GATE DELETED"))
            SystemClock.sleep(100);
        if (!String.valueOf(describe.invoke(screen, 80)).contains("GATE DELETED"))
            throw new AssertionError("allowed mock action did not occur");
    }

    /** A long private request must remain readable in the overlay before a choice. */
    private void checkApprovalReview(ClassLoader loader) throws Exception {
        Class<?> ask = loader.loadClass("com.termant.app.Ask");
        Class<?> serviceType = loader.loadClass("com.termant.app.TermService");
        Method get = serviceType.getDeclaredMethod("get"); get.setAccessible(true);
        Object service = get.invoke(null);
        Method pending = ask.getDeclaredMethod("pending"); pending.setAccessible(true);
        Method askPrivate = ask.getDeclaredMethod("askPrivate", serviceType, String.class, java.util.List.class);
        askPrivate.setAccessible(true);
        StringBuilder text = new StringBuilder("Review the complete message:\n");
        for (int i = 0; i < 18; i++) text.append("Line ").append(i).append(": example content.\n");
        final String content = text.toString().trim();
        final String[] result = {""};
        Thread worker = new Thread(() -> {
            try { result[0] = String.valueOf(askPrivate.invoke(null, service, content, java.util.Arrays.asList("Allow", "Deny"))); }
            catch (Exception e) { result[0] = "ERR:" + e; }
        });
        worker.start();
        try {
            Class<?> overlay = loader.loadClass("com.termant.app.Overlay");
            java.lang.reflect.Field shown = overlay.getDeclaredField("shown"); shown.setAccessible(true);
            java.lang.reflect.Field card = overlay.getDeclaredField("card"); card.setAccessible(true);
            final boolean[] reviewed = {false};
            long deadline = SystemClock.uptimeMillis() + 8000;
            while (!reviewed[0] && SystemClock.uptimeMillis() < deadline) {
                runOnMainSync(() -> {
                    try {
                        Object current = shown.get(null);
                        if (current == null) return;
                        android.view.View label = findText((android.view.View) card.get(current), content);
                        if (!(label instanceof android.widget.TextView) || !(label.getParent() instanceof android.widget.ScrollView)) return;
                        android.widget.TextView tv = (android.widget.TextView) label;
                        android.widget.ScrollView scroller = (android.widget.ScrollView) label.getParent();
                        if (tv.getEllipsize() != null || scroller.getHeight() <= 0) return;
                        scroller.fullScroll(android.view.View.FOCUS_DOWN);
                        reviewed[0] = scroller.getScrollY() > 0;
                    } catch (IllegalAccessException e) { throw new RuntimeException(e); }
                });
                if (!reviewed[0]) SystemClock.sleep(50);
            }
            if (!reviewed[0]) throw new AssertionError("private approval did not display a scrollable full request");
            clickApprovalCard(loader, "Deny");
            worker.join(5000);
            if (worker.isAlive() || !"Deny".equals(result[0])) throw new AssertionError("review choice not delivered: " + result[0]);
        } finally {
            if (worker.isAlive()) { worker.interrupt(); worker.join(3000); }
        }
    }

    /** A docked call uses one window for review; it never creates another call or microphone. */
    private void checkDockApproval(ClassLoader loader) throws Exception {
        Class<?> dockType = loader.loadClass("com.termant.app.LiveCallDock");
        Class<?> actionsType = loader.loadClass("com.termant.app.LiveCallDock$Actions");
        final String[] selectedPersona = {null};
        Object actions = Proxy.newProxyInstance(loader, new Class<?>[]{actionsType}, (proxy, method, args) -> {
            if (method.getName().equals("persona")) selectedPersona[0] = String.valueOf(args[0]);
            return null;
        });
        Method show = dockType.getDeclaredMethod("show", android.content.Context.class, actionsType); show.setAccessible(true);
        Method hide = dockType.getDeclaredMethod("hide"); hide.setAccessible(true);
        java.lang.reflect.Field viewField = dockType.getDeclaredField("view"); viewField.setAccessible(true);
        Class<?> overlay = loader.loadClass("com.termant.app.Overlay");
        java.lang.reflect.Field overlayShown = overlay.getDeclaredField("shown"); overlayShown.setAccessible(true);
        Class<?> ask = loader.loadClass("com.termant.app.Ask");
        Method pending = ask.getDeclaredMethod("pending"); pending.setAccessible(true);
        Class<?> serviceType = loader.loadClass("com.termant.app.TermService");
        Method get = serviceType.getDeclaredMethod("get"); get.setAccessible(true);
        Object service = get.invoke(null);
        Method askPrivate = ask.getDeclaredMethod("askPrivate", serviceType, String.class, java.util.List.class);
        askPrivate.setAccessible(true);
        final Object[] dock = {null};
        runOnMainSync(() -> { try { dock[0] = show.invoke(null, getTargetContext(), actions); }
                              catch (Exception e) { throw new RuntimeException(e); } });
        if (dock[0] == null) throw new AssertionError("dock did not open with accessibility overlay");
        // Test status with synthetic field values, then restore the real conversation unchanged.
        Class<?> chatType = loader.loadClass("com.termant.app.Chat");
        Class<?> conversationType = loader.loadClass("com.termant.app.Conversation");
        java.lang.reflect.Field chatField = serviceType.getDeclaredField("chat"); chatField.setAccessible(true);
        Object chat = chatField.get(service);
        java.lang.reflect.Field current = chatType.getDeclaredField("current"); current.setAccessible(true);
        Object conversation = current.get(chat);
        java.lang.reflect.Field busy = conversationType.getDeclaredField("busy"); busy.setAccessible(true);
        java.lang.reflect.Field quiet = conversationType.getDeclaredField("quiet"); quiet.setAccessible(true);
        java.lang.reflect.Field status = conversationType.getDeclaredField("status"); status.setAccessible(true);
        java.lang.reflect.Field taskButton = dockType.getDeclaredField("stopTask"); taskButton.setAccessible(true);
        java.lang.reflect.Field taskLabel = dockType.getDeclaredField("statusLabel"); taskLabel.setAccessible(true);
        Method syncStatus = dockType.getDeclaredMethod("syncStatus", chatType); syncStatus.setAccessible(true);
        runOnMainSync(() -> {
            try {
                boolean oldBusy = busy.getBoolean(conversation), oldQuiet = quiet.getBoolean(conversation);
                Object oldStatus = status.get(conversation);
                try {
                    busy.setBoolean(conversation, true); quiet.setBoolean(conversation, false);
                    status.set(conversation, "sensitive raw progress"); syncStatus.invoke(null, chat);
                    if (((android.view.View) taskButton.get(dock[0])).getVisibility() != android.view.View.VISIBLE
                            || String.valueOf(taskLabel.get(dock[0])).contains("sensitive raw progress"))
                        throw new AssertionError("dock status missing or raw output leaked");
                    quiet.setBoolean(conversation, true); syncStatus.invoke(null, chat);
                    if (((android.view.View) taskButton.get(dock[0])).getVisibility() != android.view.View.GONE)
                        throw new AssertionError("quiet check-in exposed as task");
                } finally {
                    busy.setBoolean(conversation, oldBusy); quiet.setBoolean(conversation, oldQuiet);
                    status.set(conversation, oldStatus); syncStatus.invoke(null, chat);
                }
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        java.lang.reflect.Field avatar = dockType.getDeclaredField("avatar"); avatar.setAccessible(true);
        java.lang.reflect.Field picker = dockType.getDeclaredField("personaPicker"); picker.setAccessible(true);
        runOnMainSync(() -> {
            try {
                ((android.view.View) avatar.get(dock[0])).performClick();
                android.view.View panel = (android.view.View) picker.get(dock[0]);
                android.view.View jarvis = panel == null ? null : findText(panel, "Jarvis");
                if (jarvis == null) throw new AssertionError("persona picker missing Jarvis");
                jarvis.performClick();
                if (!"jarvis".equals(selectedPersona[0]) || picker.get(dock[0]) != null)
                    throw new AssertionError("persona selection not delivered");
                ((android.view.View) avatar.get(dock[0])).performClick();
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        Thread worker = null;
        try {
            StringBuilder request = new StringBuilder("Review the complete action:\n");
            for (int i = 0; i < 18; i++) request.append("Line ").append(i).append(": example content.\n");
            final String content = request.toString().trim();
            final android.view.View[] oldButton = {null};
            for (String choice : new String[]{"Deny", "Allow"}) {
                final String[] result = {""};
                worker = new Thread(() -> {
                    try { result[0] = String.valueOf(askPrivate.invoke(null, service, content,
                            java.util.Arrays.asList("Allow", "Deny"))); }
                    catch (Exception e) { result[0] = "ERR:" + e; }
                });
                worker.start();
                final boolean[] reviewed = {false};
                final android.view.View[] button = {null};
                long deadline = SystemClock.uptimeMillis() + 8000;
                while (!reviewed[0] && SystemClock.uptimeMillis() < deadline) {
                    runOnMainSync(() -> {
                        try {
                            android.view.View root = (android.view.View) viewField.get(dock[0]);
                            android.view.View label = findText(root, content);
                            button[0] = findText(root, choice);
                            if (!(label instanceof android.widget.TextView) || !(label.getParent() instanceof android.widget.ScrollView)
                                    || button[0] == null || overlayShown.get(null) != null || picker.get(dock[0]) != null) return;
                            android.widget.TextView tv = (android.widget.TextView) label;
                            android.widget.ScrollView scroller = (android.widget.ScrollView) label.getParent();
                            if (tv.getEllipsize() != null || scroller.getHeight() <= 0) return;
                            scroller.fullScroll(android.view.View.FOCUS_DOWN);
                            reviewed[0] = scroller.getScrollY() > 0;
                        } catch (Exception e) { throw new RuntimeException(e); }
                    });
                    if (!reviewed[0]) SystemClock.sleep(50);
                }
                if (!reviewed[0]) throw new AssertionError("dock did not display a complete scrollable approval");
                if (oldButton[0] != null) {
                    runOnMainSync(() -> oldButton[0].performClick());
                    if (pending.invoke(null) == null) throw new AssertionError("stale choice answered a new request");
                }
                runOnMainSync(() -> button[0].performClick());
                oldButton[0] = button[0];
                worker.join(5000);
                if (worker.isAlive() || !choice.equals(result[0])) throw new AssertionError("dock approval result: " + result[0]);
                long clearBy = SystemClock.uptimeMillis() + 3000;
                while (pending.invoke(null) != null && SystemClock.uptimeMillis() < clearBy) SystemClock.sleep(20);
            }
        } finally {
            if (worker != null && worker.isAlive()) { worker.interrupt(); worker.join(3000); }
            runOnMainSync(() -> { try { hide.invoke(dock[0]); } catch (Exception e) { throw new RuntimeException(e); } });
        }
    }

    private void checkNoImaginaryPhoneAction(ClassLoader loader) throws Exception {
        Class<?> serviceType = loader.loadClass("com.termant.app.TermService");
        Method get = serviceType.getDeclaredMethod("get"); get.setAccessible(true);
        Object service = get.invoke(null);
        java.lang.reflect.Field chatField = serviceType.getDeclaredField("chat"); chatField.setAccessible(true);
        Object chat = chatField.get(service);
        Class<?> chatType = loader.loadClass("com.termant.app.Chat");
        Class<?> conversationType = loader.loadClass("com.termant.app.Conversation");
        Constructor<?> make = conversationType.getDeclaredConstructor(chatType, String.class, java.io.File.class);
        make.setAccessible(true);
        Object conversation = make.newInstance(chat, "synthetic-phone-report", null);
        java.lang.reflect.Field guard = conversationType.getDeclaredField("phoneTaskGuard"); guard.setAccessible(true);
        guard.setBoolean(conversation, true);
        Class<?> messageType = loader.loadClass("com.termant.app.Chat$Message");
        Constructor<?> makeMessage = messageType.getDeclaredConstructor(); makeMessage.setAccessible(true);
        Object message = makeMessage.newInstance();
        java.lang.reflect.Field text = messageType.getDeclaredField("text"); text.setAccessible(true);
        java.lang.reflect.Field failed = messageType.getDeclaredField("failed"); failed.setAccessible(true);
        Method apply = conversationType.getDeclaredMethod("apply", messageType, String.class, Integer.class);
        apply.setAccessible(true);
        String fiction = "@@TERMANT-RUN@@\nExecuting: Opening Instagram and returning.\n";
        apply.invoke(conversation, message, fiction, null);
        if (!"".equals(text.get(message))) throw new AssertionError("speculative phone action was streamed");
        apply.invoke(conversation, message, fiction, Integer.valueOf(0));
        if (!failed.getBoolean(message) || String.valueOf(text.get(message)).contains("Executing:"))
            throw new AssertionError("model fiction was presented as a completed phone action");
        java.lang.reflect.Field calls = conversationType.getDeclaredField("ran"); calls.setAccessible(true);
        @SuppressWarnings("unchecked") java.util.List<String> observed = (java.util.List<String>) calls.get(conversation);
        observed.add("phone app Instagram");
        apply.invoke(conversation, message, "@@TERMANT-RUN@@\nThe phone tool was attempted.\n", Integer.valueOf(0));
        if (failed.getBoolean(message) || !String.valueOf(text.get(message)).contains("attempted"))
            throw new AssertionError("observed phone-tool attempt was hidden");
        guard.setBoolean(conversation, false);
        Object limited = makeMessage.newInstance();
        String retry = "@@TERMANT-RUN@@\n> build · model\n$ python fetch.py\nlocalStorage.setItem('x','y');\n"
                + "> build · model\n! retrying (attempt 2): Rate limit exceeded. Please retry in 54s\n";
        apply.invoke(conversation, limited, retry, Integer.valueOf(75));
        String report = String.valueOf(text.get(limited));
        if (!failed.getBoolean(limited) || !report.toLowerCase(java.util.Locale.ROOT).contains("rate limit")
                || report.contains("localStorage") || report.toLowerCase(java.util.Locale.ROOT).contains("internet"))
            throw new AssertionError("quota failure shown as a network failure or leaked tool output: " + report);
    }

    private void checkAskResolution(ClassLoader loader) throws Exception {
        Class<?> ask = loader.loadClass("com.termant.app.Ask");
        Class<?> question = loader.loadClass("com.termant.app.Ask$Question");
        Constructor<?> ctor = question.getDeclaredConstructor(String.class, java.util.List.class); ctor.setAccessible(true);
        Method answer = ask.getDeclaredMethod("answer", question, String.class); answer.setAccessible(true);
        Method close = ask.getDeclaredMethod("close", question); close.setAccessible(true);
        java.lang.reflect.Field value = question.getDeclaredField("answer"); value.setAccessible(true);
        Object cancelled = ctor.newInstance("fixture", java.util.Arrays.asList("Allow", "Deny"));
        close.invoke(null, cancelled);
        answer.invoke(null, cancelled, "Allow");
        if (value.get(cancelled) != null) throw new AssertionError("cancelled approval changed to allow");
        Object denied = ctor.newInstance("fixture", java.util.Arrays.asList("Allow", "Deny"));
        answer.invoke(null, denied, "Deny");
        answer.invoke(null, denied, "Allow");
        if (!"Deny".equals(value.get(denied))) throw new AssertionError("approval answer changed twice");
    }

    private void checkWakeAndNoCapsule(ClassLoader loader) throws Exception {
        Class<?> wake = loader.loadClass("com.termant.app.Wake");
        Method norm = wake.getDeclaredMethod("norm", String.class); norm.setAccessible(true);
        Method tail = wake.getDeclaredMethod("tailAfter", String.class, int.class); tail.setAccessible(true);
        java.lang.reflect.Field wf = wake.getDeclaredField("WAKE"); wf.setAccessible(true);
        java.util.regex.Pattern pattern = (java.util.regex.Pattern) wf.get(null);
        for (String[] example : new String[][]{{"हे टर्मेंट नीचे स्क्रॉल करो", "नीचे स्क्रॉल करो"},
                {"Hey Termant open settings", "open settings"}, {"टर्मेंट", ""}}) {
            String normalized = (String) norm.invoke(null, example[0]);
            java.util.regex.Matcher match = pattern.matcher(normalized);
            if (!match.find()) throw new AssertionError("wake word not recognized: " + example[0]);
            String command = (String) tail.invoke(null, example[0], match.end());
            if (!command.equals(example[1])) throw new AssertionError("wake tail: " + command);
        }
        try {
            loader.loadClass("com.termant.app.Capsule");
            throw new AssertionError("legacy top capsule class is still packaged");
        } catch (ClassNotFoundException expected) { }
    }

    /** Separate persona chats preserve legacy messages and never cancel two running jobs. */
    private void checkPersonaChats(ClassLoader loader) throws Exception {
        final android.content.Context target = getTargetContext();
        final String prefsName = "persona_fixture_" + System.nanoTime();
        final java.io.File dir = new java.io.File(target.getCacheDir(), prefsName);
        if (!dir.mkdirs()) throw new AssertionError("cannot create persona test directory");
        android.content.Context isolated = new android.content.ContextWrapper(target) {
            @Override public android.content.Context getApplicationContext() { return this; }
            @Override public java.io.File getFilesDir() { return dir; }
            @Override public android.content.SharedPreferences getSharedPreferences(String name, int mode) {
                return target.getSharedPreferences(prefsName + "_" + name, mode);
            }
        };
        Class<?> chatClass = loader.loadClass("com.termant.app.Chat");
        Class<?> convClass = loader.loadClass("com.termant.app.Conversation");
        Class<?> msgClass = loader.loadClass("com.termant.app.Chat$Message");
        Constructor<?> chatCtor = chatClass.getDeclaredConstructor(android.content.Context.class); chatCtor.setAccessible(true);
        Constructor<?> msgCtor = msgClass.getDeclaredConstructor(); msgCtor.setAccessible(true);
        Method select = chatClass.getDeclaredMethod("selectPersonaChat", String.class); select.setAccessible(true);
        Method onScreen = chatClass.getDeclaredMethod("onScreen"); onScreen.setAccessible(true);
        Method messages = convClass.getDeclaredMethod("messages"); messages.setAccessible(true);
        Method save = convClass.getDeclaredMethod("save"); save.setAccessible(true);
        Class<?> configClass = loader.loadClass("com.termant.app.Config");
        Method getStyle = configClass.getDeclaredMethod("personaStyle", android.content.Context.class, String.class); getStyle.setAccessible(true);
        Method setStyle = configClass.getDeclaredMethod("setPersonaStyle", android.content.Context.class, String.class, String.class); setStyle.setAccessible(true);
        Method summary = chatClass.getDeclaredMethod("personaSummary", String.class); summary.setAccessible(true);
        java.lang.reflect.Field summaryTitle = loader.loadClass("com.termant.app.Chat$Summary").getDeclaredField("title"); summaryTitle.setAccessible(true);
        java.lang.reflect.Field summaries = chatClass.getDeclaredField("personaSummaries"); summaries.setAccessible(true);
        Method taskHistory = chatClass.getDeclaredMethod("taskHistory"); taskHistory.setAccessible(true);
        Method openTask = chatClass.getDeclaredMethod("openTask", String.class); openTask.setAccessible(true);
        Class<?> taskClass = loader.loadClass("com.termant.app.Chat$TaskSummary");
        java.lang.reflect.Field state = taskClass.getDeclaredField("state"); state.setAccessible(true);
        java.lang.reflect.Field awaiting = taskClass.getDeclaredField("awaitingApproval"); awaiting.setAccessible(true);
        java.lang.reflect.Field taskState = msgClass.getDeclaredField("taskState"); taskState.setAccessible(true);
        java.lang.reflect.Field approval = msgClass.getDeclaredField("approve"); approval.setAccessible(true);
        java.lang.reflect.Field steps = msgClass.getDeclaredField("steps"); steps.setAccessible(true);
        Method id = convClass.getDeclaredMethod("id"); id.setAccessible(true);
        java.lang.reflect.Field body = msgClass.getDeclaredField("text"); body.setAccessible(true);
        java.lang.reflect.Field user = msgClass.getDeclaredField("user"); user.setAccessible(true);
        java.lang.reflect.Field timestamp = msgClass.getDeclaredField("createdAt"); timestamp.setAccessible(true);
        java.lang.reflect.Field quoteText = msgClass.getDeclaredField("quoteText"); quoteText.setAccessible(true);
        java.lang.reflect.Field quoteAuthor = msgClass.getDeclaredField("quoteAuthor"); quoteAuthor.setAccessible(true);
        Class<?> customClass = loader.loadClass("com.termant.app.CustomAgents");
        Method addCustom = customClass.getDeclaredMethod("add", android.content.Context.class, String.class, String.class); addCustom.setAccessible(true);
        Method customName = customClass.getDeclaredMethod("name", android.content.Context.class, String.class); customName.setAccessible(true);
        java.lang.reflect.Field busy = convClass.getDeclaredField("busy"); busy.setAccessible(true);
        java.lang.reflect.Field parked = chatClass.getDeclaredField("parked"); parked.setAccessible(true);
        final Throwable[] failure = {null};
        try {
            try (java.io.FileOutputStream legacy = new java.io.FileOutputStream(new java.io.File(dir, "chat.json"))) {
                legacy.write("{\"id\":\"c12345\",\"messages\":[{\"user\":true,\"text\":\"legacy chat\"}]}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            runOnMainSync(() -> {
                try {
                    Object chat = chatCtor.newInstance(isolated);
                    setStyle.invoke(null, isolated, "friday", "  Be concise  ");
                    if (!"Be concise".equals(getStyle.invoke(null, isolated, "friday"))
                            || !"".equals(getStyle.invoke(null, isolated, "ultron")))
                        throw new AssertionError("persona styles were not isolated");
                    Object main = onScreen.invoke(chat);
                    String mainId = String.valueOf(id.invoke(main));
                    if (!"c12345".equals(mainId)) throw new AssertionError("legacy chat not migrated");
                    if (timestamp.getLong(((java.util.List) messages.invoke(main)).get(0)) != 0L)
                        throw new AssertionError("legacy message acquired an invented timestamp");
                    if (!(Boolean) select.invoke(chat, "friday")) throw new AssertionError("Friday not opened");
                    Object friday = onScreen.invoke(chat);
                    if (mainId.equals(id.invoke(friday)) || !((java.util.List) messages.invoke(friday)).isEmpty())
                        throw new AssertionError("Friday reused the legacy chat");
                    Object fm = msgCtor.newInstance(); body.set(fm, "Friday only"); user.setBoolean(fm, true);
                    if (timestamp.getLong(fm) <= 0) throw new AssertionError("new message lacks a timestamp");
                    timestamp.setLong(fm, 1700000000123L);
                    quoteText.set(fm, "earlier assistant text"); quoteAuthor.set(fm, "Assistant");
                    ((java.util.List) messages.invoke(friday)).add(fm);
                    Object interrupted = msgCtor.newInstance(); body.set(interrupted, "partial work");
                    taskState.set(interrupted, "running"); ((java.util.List) steps.get(interrupted)).add("Inspecting");
                    ((java.util.List) messages.invoke(friday)).add(interrupted);
                    Object pending = msgCtor.newInstance(); body.set(pending, "Please review");
                    taskState.set(pending, "approval"); approval.set(pending, "rm example.txt");
                    ((java.util.List) messages.invoke(friday)).add(pending); save.invoke(friday);
                    if (!"Please review".equals(summaryTitle.get(summary.invoke(chat, "friday"))))
                        throw new AssertionError("live summary missing");
                    java.util.Map cached = (java.util.Map) summaries.get(chat);
                    Object cachedEntry = cached.get(String.valueOf(id.invoke(friday)));
                    summary.invoke(chat, "friday");
                    if (cachedEntry == null || cachedEntry != cached.get(String.valueOf(id.invoke(friday))))
                        throw new AssertionError("summary not cached");
                    body.set(pending, "Changed live");
                    if (!"Changed live".equals(summaryTitle.get(summary.invoke(chat, "friday"))))
                        throw new AssertionError("live summary stale");
                    save.invoke(friday);
                    if (cached.containsKey(String.valueOf(id.invoke(friday))))
                        throw new AssertionError("archive summary not invalidated on save");
                    body.set(pending, "Please review"); save.invoke(friday);
                    java.util.List tasks = (java.util.List) taskHistory.invoke(chat);
                    boolean sawInterrupted = false, sawApproval = false;
                    for (Object t : tasks) {
                        if (String.valueOf(state.get(t)).startsWith("Interrupted")) sawInterrupted = true;
                        if (awaiting.getBoolean(t)) sawApproval = true;
                    }
                    if (!sawInterrupted || !sawApproval) throw new AssertionError("saved task states missing");
                    if (!(Boolean) select.invoke(chat, "ultron")) throw new AssertionError("Ultron not opened");
                    String ultronId = String.valueOf(id.invoke(onScreen.invoke(chat)));
                    if (!(Boolean) select.invoke(chat, "")) throw new AssertionError("Termant not reopened");
                    Object reopened = onScreen.invoke(chat);
                    if (!mainId.equals(id.invoke(reopened)) || !"legacy chat".equals(body.get(((java.util.List) messages.invoke(reopened)).get(0))))
                        throw new AssertionError("legacy messages changed");
                    if (!(Boolean) select.invoke(chat, "friday")) throw new AssertionError("Friday not reopened");
                    friday = onScreen.invoke(chat);
                    if (!"Friday only".equals(body.get(((java.util.List) messages.invoke(friday)).get(0))))
                        throw new AssertionError("Friday history was not restored");
                    Object other = parked.get(chat);
                    busy.setBoolean(friday, true); busy.setBoolean(other, true);
                    if ((Boolean) select.invoke(chat, "miss_minute")) throw new AssertionError("third persona replaced a busy task");
                    if ((Boolean) openTask.invoke(chat, ultronId)) throw new AssertionError("opening history replaced a busy task");
                    if (!busy.getBoolean(friday) || !busy.getBoolean(other)) throw new AssertionError("running task was stopped");
                    busy.setBoolean(friday, false); busy.setBoolean(other, false);
                    Object restarted = chatCtor.newInstance(isolated);
                    if (!"Be concise".equals(getStyle.invoke(null, isolated, "friday")))
                        throw new AssertionError("persona style did not persist");
                    if (!(Boolean) select.invoke(restarted, "friday")) throw new AssertionError("Friday not restored after restart");
                    Object restored = onScreen.invoke(restarted);
                    if (!"Friday only".equals(body.get(((java.util.List) messages.invoke(restored)).get(0))))
                        throw new AssertionError("persona history did not persist");
                    if (timestamp.getLong(((java.util.List) messages.invoke(restored)).get(0)) != 1700000000123L)
                        throw new AssertionError("message timestamp did not persist");
                    Object restoredFirst = ((java.util.List) messages.invoke(restored)).get(0);
                    if (!"earlier assistant text".equals(quoteText.get(restoredFirst)) || !"Assistant".equals(quoteAuthor.get(restoredFirst)))
                        throw new AssertionError("quoted reply did not persist");
                    String customId = (String) addCustom.invoke(null, isolated, "Research helper", "Be concise");
                    if (!customId.matches("custom_[a-f0-9]{32}") || !"Research helper".equals(customName.invoke(null, isolated, customId))
                            || !"Be concise".equals(getStyle.invoke(null, isolated, customId)))
                        throw new AssertionError("custom agent creation or style failed");
                    if (!(Boolean) select.invoke(restarted, customId)) throw new AssertionError("custom agent chat did not open");
                    String customChatId = String.valueOf(id.invoke(onScreen.invoke(restarted)));
                    if (customChatId.equals(mainId) || customChatId.equals(ultronId)) throw new AssertionError("custom agent reused another chat");
                    if (!(Boolean) openTask.invoke(restarted, customChatId)) throw new AssertionError("custom agent task did not reopen");
                    if (!"interrupted".equals(taskState.get(((java.util.List) messages.invoke(restored)).get(1))))
                        throw new AssertionError("running task was not marked interrupted after restart");
                    boolean pendingRestored = false;
                    for (Object t : (java.util.List) taskHistory.invoke(restarted)) pendingRestored |= awaiting.getBoolean(t);
                    if (!pendingRestored) throw new AssertionError("pending command approval not restored");
                } catch (Throwable e) { failure[0] = e; }
            });
            if (failure[0] != null) throw new AssertionError("persona chats", failure[0]);
        } finally {
            target.deleteSharedPreferences(prefsName + "_termant");
            target.deleteSharedPreferences(prefsName + "_termant_custom_agents");
            deleteFixtureFiles(dir);
        }
    }
    private static void deleteFixtureFiles(java.io.File f) {
        java.io.File[] children = f.listFiles();
        if (children != null) for (java.io.File child : children) deleteFixtureFiles(child);
        f.delete();
    }

    /** Isolated navigation/filter and manual-browser guard tests; no real website or credentials. */
    private void checkHomeAndBrowser(ClassLoader loader) throws Exception {
        android.content.Context target = getTargetContext();
        String name = "home_fixture_" + System.nanoTime();
        java.io.File dir = new java.io.File(target.getCacheDir(), name);
        if (!dir.mkdirs()) throw new AssertionError("fixture directory");
        android.content.Context isolated = new android.content.ContextWrapper(target) {
            @Override public android.content.Context getApplicationContext() { return this; }
            @Override public java.io.File getFilesDir() { return dir; }
            @Override public android.content.SharedPreferences getSharedPreferences(String key, int mode) {
                return target.getSharedPreferences(name + "_" + key, mode);
            }
        };
        Class<?> browser = loader.loadClass("com.termant.app.ChatBrowser");
        Method valid = browser.getDeclaredMethod("validUrl", String.class); valid.setAccessible(true);
        for (String url : new String[]{"http://example.com", "file:///secret", "javascript:alert(1)", "https://user:pass@example.com/"})
            if ((Boolean) valid.invoke(null, url)) throw new AssertionError("unsafe browser URL accepted");
        if (!(Boolean) valid.invoke(null, "https://example.com/path")) throw new AssertionError("HTTPS rejected");
        Class<?> chatClass = loader.loadClass("com.termant.app.Chat");
        Constructor<?> chatCtor = chatClass.getDeclaredConstructor(android.content.Context.class); chatCtor.setAccessible(true);
        Method select = chatClass.getDeclaredMethod("selectPersonaChat", String.class); select.setAccessible(true);
        Method current = chatClass.getDeclaredMethod("onScreen"); current.setAccessible(true);
        Method clearPersona = chatClass.getDeclaredMethod("clearPersona", String.class); clearPersona.setAccessible(true);
        Class<?> conv = loader.loadClass("com.termant.app.Conversation");
        java.lang.reflect.Field busy = conv.getDeclaredField("busy"); busy.setAccessible(true);
        Class<?> msg = loader.loadClass("com.termant.app.Chat$Message");
        Constructor<?> msgCtor = msg.getDeclaredConstructor(); msgCtor.setAccessible(true);
        java.lang.reflect.Field msgText = msg.getDeclaredField("text"); msgText.setAccessible(true);
        java.lang.reflect.Field unread = msg.getDeclaredField("unread"); unread.setAccessible(true);
        Method messages = conv.getDeclaredMethod("messages"); messages.setAccessible(true);
        Method complete = conv.getDeclaredMethod("markCompletedUnread", msg); complete.setAccessible(true);
        Method markRead = conv.getDeclaredMethod("markRead"); markRead.setAccessible(true);
        Method save = conv.getDeclaredMethod("save"); save.setAccessible(true);
        Method summary = chatClass.getDeclaredMethod("personaSummary", String.class); summary.setAccessible(true);
        java.lang.reflect.Field summaryUnread = loader.loadClass("com.termant.app.Chat$Summary").getDeclaredField("unread"); summaryUnread.setAccessible(true);
        Class<?> home = loader.loadClass("com.termant.app.HomeView"), host = loader.loadClass("com.termant.app.HomeView$Host");
        Constructor<?> homeCtor = home.getDeclaredConstructor(android.content.Context.class, host); homeCtor.setAccessible(true);
        Method bind = home.getDeclaredMethod("bind", chatClass); bind.setAccessible(true);
        java.lang.reflect.Field filters = home.getDeclaredField("filters"); filters.setAccessible(true);
        java.lang.reflect.Field body = home.getDeclaredField("body"); body.setAccessible(true);
        java.lang.reflect.Field activeFilter = home.getDeclaredField("filter"); activeFilter.setAccessible(true);
        java.lang.reflect.Field homeTab = home.getDeclaredField("tab"); homeTab.setAccessible(true);
        java.lang.reflect.Field scrollField = home.getDeclaredField("scroll"); scrollField.setAccessible(true);
        Class<?> config = loader.loadClass("com.termant.app.Config");
        Method mute = config.getDeclaredMethod("setPersonaVoiceMuted", android.content.Context.class, String.class, boolean.class); mute.setAccessible(true);
        Method muted = config.getDeclaredMethod("personaVoiceMuted", android.content.Context.class, String.class); muted.setAccessible(true);
        final Throwable[] failure = {null};
        try {
            runOnMainSync(() -> {
                try {
                    Object chat = chatCtor.newInstance(isolated);
                    select.invoke(chat, "friday"); Object friday = current.invoke(chat);
                    Object reply = msgCtor.newInstance(); msgText.set(reply, "Synthetic finished reply");
                    ((java.util.List) messages.invoke(friday)).add(reply);
                    complete.invoke(friday, reply); save.invoke(friday);
                    if (!unread.getBoolean(reply) || !summaryUnread.getBoolean(summary.invoke(chat, "friday")))
                        throw new AssertionError("background reply not marked unread");
                    Object restored = chatCtor.newInstance(isolated);
                    select.invoke(restored, "friday"); Object restoredFriday = current.invoke(restored);
                    Object restoredReply = ((java.util.List) messages.invoke(restoredFriday)).get(0);
                    if (!unread.getBoolean(restoredReply) || !summaryUnread.getBoolean(summary.invoke(restored, "friday")))
                        throw new AssertionError("unread reply did not survive reload");
                    markRead.invoke(restoredFriday);
                    if (unread.getBoolean(restoredReply) || summaryUnread.getBoolean(summary.invoke(restored, "friday")))
                        throw new AssertionError("opening chat did not clear unread");
                    Object again = chatCtor.newInstance(isolated); select.invoke(again, "friday");
                    if (unread.getBoolean(((java.util.List) messages.invoke(current.invoke(again))).get(0)))
                        throw new AssertionError("read state did not persist");
                    busy.setBoolean(friday, true);
                    if ((Boolean) clearPersona.invoke(chat, "friday") || !busy.getBoolean(friday)) throw new AssertionError("cleared active task");
                    Object hostObj = Proxy.newProxyInstance(loader, new Class<?>[]{host}, (p, m, a) -> null);
                    Object view = homeCtor.newInstance(isolated, hostObj); bind.invoke(view, chat);
                    android.widget.LinearLayout chips = (android.widget.LinearLayout) filters.get(view);
                    if (chips.getChildCount() != 3) throw new AssertionError("filter chips missing");
                    chips.getChildAt(1).performClick();
                    if (activeFilter.getInt(view) != 1 || ((android.widget.LinearLayout) body.get(view)).getChildCount() != 1)
                        throw new AssertionError("running filter missed active persona");
                    chips.getChildAt(2).performClick();
                    if (activeFilter.getInt(view) != 2) throw new AssertionError("approval filter");
                    android.view.View root = (android.view.View) view;
                    root.measure(android.view.View.MeasureSpec.makeMeasureSpec(1000, android.view.View.MeasureSpec.EXACTLY),
                            android.view.View.MeasureSpec.makeMeasureSpec(1600, android.view.View.MeasureSpec.EXACTLY));
                    root.layout(0, 0, 1000, 1600);
                    android.view.View scroll = (android.view.View) scrollField.get(view);
                    swipeFixture(scroll, 850, 150);
                    if (homeTab.getInt(view) != 1) throw new AssertionError("swipe to tasks failed");
                    swipeFixture(scroll, 150, 850);
                    if (homeTab.getInt(view) != 0) throw new AssertionError("swipe to chats failed");
                    mute.invoke(null, isolated, "friday", true);
                    if (!(Boolean) muted.invoke(null, isolated, "friday") || (Boolean) muted.invoke(null, isolated, "jarvis"))
                        throw new AssertionError("persona mute not isolated");
                    busy.setBoolean(friday, false);
                    select.invoke(chat, "ultron"); Object ultron = current.invoke(chat); busy.setBoolean(ultron, true);
                    select.invoke(chat, "friday");
                    if (!(Boolean) clearPersona.invoke(chat, "friday") || !busy.getBoolean(ultron))
                        throw new AssertionError("clear stopped another persona");
                    busy.setBoolean(ultron, false);
                } catch (Throwable e) { failure[0] = e; }
            });
            if (failure[0] != null) throw new AssertionError("home/browser", failure[0]);
        } finally {
            target.deleteSharedPreferences(name + "_termant"); target.deleteSharedPreferences(name + "_termant_home");
            deleteFixtureFiles(dir);
        }
    }

    /** Synthetic view dispatch, not a substitute for physical-device gesture testing. */
    private static void swipeFixture(android.view.View view, float from, float to) {
        long now = android.os.SystemClock.uptimeMillis(); float y = Math.max(20, view.getHeight() / 2f);
        android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, from, y, 0);
        android.view.MotionEvent move = android.view.MotionEvent.obtain(now, now + 40, android.view.MotionEvent.ACTION_MOVE, to, y, 0);
        android.view.MotionEvent up = android.view.MotionEvent.obtain(now, now + 80, android.view.MotionEvent.ACTION_UP, to, y, 0);
        try { view.dispatchTouchEvent(down); view.dispatchTouchEvent(move); view.dispatchTouchEvent(up); }
        finally { down.recycle(); move.recycle(); up.recycle(); }
    }

    /** Exercise a real Android WebView with local synthetic HTML, without an external site or credentials. */
    private void checkManualBrowserSession(ClassLoader loader) throws Exception {
        android.content.Context target = getTargetContext();
        String name = "browser_fixture_" + System.nanoTime();
        java.io.File dir = new java.io.File(target.getCacheDir(), name);
        if (!dir.mkdirs()) throw new AssertionError("browser fixture directory");
        android.content.Context isolated = new android.content.ContextWrapper(target) {
            @Override public android.content.Context getApplicationContext() { return this; }
            @Override public java.io.File getFilesDir() { return dir; }
            @Override public android.content.SharedPreferences getSharedPreferences(String key, int mode) {
                return target.getSharedPreferences(name + "_" + key, mode);
            }
        };
        Class<?> chat = loader.loadClass("com.termant.app.Chat");
        Class<?> message = loader.loadClass("com.termant.app.Chat$Message");
        Class<?> browser = loader.loadClass("com.termant.app.ChatBrowser");
        Constructor<?> chatCtor = chat.getDeclaredConstructor(android.content.Context.class); chatCtor.setAccessible(true);
        Constructor<?> msgCtor = message.getDeclaredConstructor(); msgCtor.setAccessible(true);
        Constructor<?> browserCtor = browser.getDeclaredConstructor(chat, message, String.class); browserCtor.setAccessible(true);
        Method normalize = browser.getDeclaredMethod("normalizeUrl", String.class); normalize.setAccessible(true);
        if (!"https://example.com/path".equals(normalize.invoke(null, "example.com/path")))
            throw new AssertionError("bare address not normalized");
        for (String unsafe : new String[]{"http://example.com", "javascript:alert(1)", "https://u:p@example.com/", "file:///data/secret", "example.com/a b"})
            if (!"".equals(normalize.invoke(null, unsafe))) throw new AssertionError("unsafe address accepted");
        java.lang.reflect.Field current = browser.getDeclaredField("current"); current.setAccessible(true);
        java.lang.reflect.Field web = browser.getDeclaredField("web"); web.setAccessible(true);
        Method stop = browser.getDeclaredMethod("stop"); stop.setAccessible(true);
        Object[] session = {null}; Activity[] activity = {null};
        try {
            runOnMainSync(() -> {
                try {
                    if (current.get(null) != null) throw new AssertionError("unexpected browser session");
                    session[0] = browserCtor.newInstance(chatCtor.newInstance(isolated), msgCtor.newInstance(), "about:blank");
                    current.set(null, session[0]);
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            android.content.Intent intent = new android.content.Intent();
            intent.setClassName(target, "com.termant.app.BrowserTakeoverActivity");
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            activity[0] = startActivitySync(intent);
            android.webkit.WebView first = (android.webkit.WebView) web.get(session[0]);
            if (first == null) throw new AssertionError("WebView not created");
            runOnMainSync(() -> first.loadDataWithBaseURL("https://fixture.invalid/",
                    "<!doctype html><html><body><button id='fixture'>fixture-browser-ready</button>"
                    + "<input placeholder='Name' value='synthetic-private-value'><input type='hidden' value='synthetic-hidden-value'>"
                    + "</body></html>",
                    "text/html", "UTF-8", null));
            assertBrowserDom(first);
            assertBrowserPolicy(target, first);
            runOnMainSync(() -> activity[0].finish()); waitForIdleSync();
            activity[0] = startActivitySync(intent);
            if (web.get(session[0]) != first) throw new AssertionError("reopen replaced WebView session");
            assertBrowserDom(first);
        } finally {
            runOnMainSync(() -> {
                try {
                    if (session[0] != null) stop.invoke(session[0]);
                    if (activity[0] != null) activity[0].finish();
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            waitForIdleSync();
            target.deleteSharedPreferences(name + "_termant"); deleteFixtureFiles(dir);
        }
    }
    /** Same-version preview upgrades must replace stale managed helpers, without touching user files. */
    private void checkGuestRefresh(ClassLoader loader) throws Exception {
        android.content.Context target = getTargetContext();
        java.io.File dir = new java.io.File(target.getCacheDir(), "guest_refresh_" + System.nanoTime());
        if (!dir.mkdirs()) throw new AssertionError("guest refresh directory");
        android.content.Context isolated = new android.content.ContextWrapper(target) {
            @Override public android.content.Context getApplicationContext() { return this; }
            @Override public java.io.File getFilesDir() { return dir; }
        };
        Class<?> ubuntu = loader.loadClass("com.termant.app.Ubuntu");
        Method refresh = ubuntu.getDeclaredMethod("refreshFiles", android.content.Context.class); refresh.setAccessible(true);
        java.io.File mark = new java.io.File(dir, "guest-refreshed");
        java.io.File phone = new java.io.File(dir, "rootfs/usr/local/bin/phone");
        java.io.File user = new java.io.File(dir, "rootfs/root/personal-note");
        try {
            user.getParentFile().mkdirs();
            java.nio.file.Files.write(user.toPath(), "keep".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            int version = target.getPackageManager().getPackageInfo(target.getPackageName(), 0).versionCode;
            java.nio.file.Files.write(mark.toPath(), ("guest " + version + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            refresh.invoke(null, isolated);
            String fresh = new String(java.nio.file.Files.readAllBytes(phone.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            if (!fresh.contains("set -- browser")) throw new AssertionError("stale guest phone not refreshed");
            String stamped = new String(java.nio.file.Files.readAllBytes(mark.toPath()), java.nio.charset.StandardCharsets.UTF_8).trim();
            if (!stamped.matches("guest " + version + " [0-9]+")) throw new AssertionError("missing APK update time in refresh mark");
            java.nio.file.Files.write(phone.toPath(), "unchanged".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            refresh.invoke(null, isolated);
            if (!"unchanged".equals(new String(java.nio.file.Files.readAllBytes(phone.toPath()), java.nio.charset.StandardCharsets.UTF_8)))
                throw new AssertionError("unchanged APK refreshed again");
            java.nio.file.Files.write(mark.toPath(), ("guest " + version + " 0\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            refresh.invoke(null, isolated);
            fresh = new String(java.nio.file.Files.readAllBytes(phone.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            if (!fresh.contains("set -- browser")) throw new AssertionError("same-version update did not refresh helpers");
            if (!"keep".equals(new String(java.nio.file.Files.readAllBytes(user.toPath()), java.nio.charset.StandardCharsets.UTF_8)))
                throw new AssertionError("guest refresh touched user file");
        } finally { deleteFixtureFiles(dir); }
    }

    private void checkAgentBrowser(ClassLoader loader) throws Exception {
        android.content.Context target = getTargetContext();
        String name = "agent_browser_fixture_" + System.nanoTime();
        java.io.File dir = new java.io.File(target.getCacheDir(), name);
        if (!dir.mkdirs()) throw new AssertionError("agent browser directory");
        android.content.Context isolated = new android.content.ContextWrapper(target) {
            @Override public android.content.Context getApplicationContext() { return this; }
            @Override public java.io.File getFilesDir() { return dir; }
            @Override public android.content.SharedPreferences getSharedPreferences(String key, int mode) {
                return target.getSharedPreferences(name + "_" + key, mode);
            }
        };
        Class<?> chat = loader.loadClass("com.termant.app.Chat"), conv = loader.loadClass("com.termant.app.Conversation");
        Class<?> browser = loader.loadClass("com.termant.app.ChatBrowser"), agent = loader.loadClass("com.termant.app.BrowserAgent");
        Class<?> serviceType = loader.loadClass("com.termant.app.TermService"), msg = loader.loadClass("com.termant.app.Chat$Message");
        Class<?> callback = loader.loadClass("com.termant.app.BrowserAgent$Result");
        Constructor<?> ctor = chat.getDeclaredConstructor(android.content.Context.class); ctor.setAccessible(true);
        Method getService = serviceType.getDeclaredMethod("get"); getService.setAccessible(true); Object service = getService.invoke(null);
        Method getConv = chat.getDeclaredMethod("onScreen"); getConv.setAccessible(true);
        Method getId = conv.getDeclaredMethod("id"); getId.setAccessible(true);
        Method getMessages = conv.getDeclaredMethod("messages"); getMessages.setAccessible(true);
        Constructor<?> messageCtor = msg.getDeclaredConstructor(); messageCtor.setAccessible(true);
        Method register = agent.getDeclaredMethod("register", String.class, String.class, chat); register.setAccessible(true);
        Method unregister = agent.getDeclaredMethod("unregister", String.class); unregister.setAccessible(true);
        Method command = browser.getDeclaredMethod("agentCommand", serviceType, chat, String.class, String.class, java.util.List.class, callback); command.setAccessible(true);
        Method decide = browser.getDeclaredMethod("decide", msg, boolean.class); decide.setAccessible(true);
        Method pending = browser.getDeclaredMethod("approvalPending", msg); pending.setAccessible(true);
        Method prompt = browser.getDeclaredMethod("approvalPrompt", msg); prompt.setAccessible(true);
        Method cancel = browser.getDeclaredMethod("cancelRequest", String.class, String.class); cancel.setAccessible(true);
        Method stop = browser.getDeclaredMethod("stopAll"); stop.setAccessible(true);
        java.lang.reflect.Field busy = conv.getDeclaredField("busy"); busy.setAccessible(true);
        java.lang.reflect.Field current = browser.getDeclaredField("current"); current.setAccessible(true);
        java.lang.reflect.Field webField = browser.getDeclaredField("web"); webField.setAccessible(true);
        java.lang.reflect.Field message = browser.getDeclaredField("message"); message.setAccessible(true);
        java.lang.reflect.Field serviceChat = serviceType.getDeclaredField("chat"); serviceChat.setAccessible(true);
        String turn = "synthetic-browser-turn"; Object[] state = new Object[2]; Object[] savedChat = new Object[1];
        try {
            runOnMainSync(() -> {
                try {
                    savedChat[0] = serviceChat.get(service);
                    state[0] = ctor.newInstance(isolated); state[1] = getConv.invoke(state[0]);
                    serviceChat.set(service, state[0]);
                    ((java.util.List) getMessages.invoke(state[1])).add(messageCtor.newInstance());
                    busy.setBoolean(state[1], true); register.invoke(null, turn, getId.invoke(state[1]), state[0]);
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            String owner = String.valueOf(getId.invoke(state[1]));
            String staleHelper = callBrowserBridge(service, "browser", "open", "https://fixture.invalid/initial");
            if (!staleHelper.contains("out of date")) throw new AssertionError("old helper not diagnosed: " + staleHelper);
            if (!callBrowserBridge(service, "browser", "read").contains("out of date")) throw new AssertionError("old read helper not diagnosed");
            String wrongTurn = callBrowserBridge(service, "browser", "unknown-turn", "open", "https://fixture.invalid/initial");
            if (!wrongTurn.contains("unavailable")) throw new AssertionError("unknown owner was not refused");
            String opened = callBrowserBridge(service, "browser", turn, "open", "https://fixture.invalid/initial");
            if (!opened.contains("opened")) throw new AssertionError("agent browser did not open: " + opened);
            Object session = current.get(null); android.webkit.WebView web = (android.webkit.WebView) webField.get(session);
            Object card = message.get(session);
            loadAgentBrowserFixture(web);
            awaitAgentBrowserIdle(browser, session);
            String read = callBrowserBridge(service, "browser", turn, "read");
            if (!read.startsWith("{")) throw new AssertionError("agent page unreadable after page finished: " + read);
            org.json.JSONObject snapshot = new org.json.JSONObject(read);
            if (!"READY".equals(snapshot.optString("status"))) throw new AssertionError("agent page not ready: " + read);
            long until;
            if (snapshot.toString().contains("synthetic-private-value")) throw new AssertionError("input value leaked");
            int id = snapshot.getJSONArray("elements").getJSONObject(0).getInt("id");
            String generation = Long.toString(snapshot.getLong("pageGeneration"));
            int inputId = snapshot.getJSONArray("elements").getJSONObject(1).getInt("id");
            final String typeGeneration = generation;
            java.util.concurrent.FutureTask<String> cancelledType = new java.util.concurrent.FutureTask<>(
                    () -> callBrowser(command, callback, service, state[0], owner, turn, "type", String.valueOf(inputId), "Visible sample", typeGeneration));
            new Thread(cancelledType, "browser-cancel-type-test").start();
            waitBrowserApproval(pending, card);
            final String[] promptText = {""};
            runOnMainSync(() -> { try { promptText[0] = String.valueOf(prompt.invoke(null, card)); } catch (Exception e) { throw new RuntimeException(e); } });
            if (!promptText[0].contains("Visible sample") || !promptText[0].contains("Name")) throw new AssertionError("approval must show text and target");
            String busyTurn = "concurrent-browser-turn";
            runOnMainSync(() -> { try { register.invoke(null, busyTurn, owner, state[0]); } catch (Exception e) { throw new RuntimeException(e); } });
            String busyReply = callBrowser(command, callback, service, state[0], owner, busyTurn, "read");
            if (!busyReply.contains("busy")) throw new AssertionError("concurrent task not rejected");
            runOnMainSync(() -> { try { unregister.invoke(null, busyTurn); cancel.invoke(null, owner, turn); decide.invoke(null, card, true); } catch (Exception e) { throw new RuntimeException(e); } });
            if (!cancelledType.get(10, java.util.concurrent.TimeUnit.SECONDS).contains("cancelled")) throw new AssertionError("cancel not returned");
            if (!evalBrowser(web, "document.querySelector('input').value").contains("synthetic-private-value")) throw new AssertionError("cancelled typing ran");
            snapshot = new org.json.JSONObject(callBrowser(command, callback, service, state[0], owner, turn, "read"));
            generation = Long.toString(snapshot.getLong("pageGeneration"));
            final String deniedGeneration = generation;
            java.util.concurrent.FutureTask<String> deniedCall = new java.util.concurrent.FutureTask<>(
                    () -> callBrowserBridge(service, "browser", turn, "click", String.valueOf(id), deniedGeneration));
            new Thread(deniedCall, "browser-deny-test").start();
            waitBrowserApproval(pending, card);
            if (evalBrowser(web, "document.body.dataset.clicked || ''").contains("yes")) throw new AssertionError("click ran before allow");
            runOnMainSync(() -> { try { decide.invoke(null, card, false); } catch (Exception e) { throw new RuntimeException(e); } });
            if (!deniedCall.get(10, java.util.concurrent.TimeUnit.SECONDS).contains("denied")) throw new AssertionError("deny not returned to caller");
            if (evalBrowser(web, "document.body.dataset.clicked || ''").contains("yes")) throw new AssertionError("denied click ran");
            String stale = callBrowser(command, callback, service, state[0], owner, turn, "click", String.valueOf(id), generation);
            if (!stale.contains("stale")) throw new AssertionError("stale snapshot accepted");
            String other = callBrowser(command, callback, service, state[0], "another-conversation", turn, "read");
            if (!other.contains("busy")) throw new AssertionError("other owner was not rejected");
            snapshot = new org.json.JSONObject(callBrowser(command, callback, service, state[0], owner, turn, "read"));
            generation = Long.toString(snapshot.getLong("pageGeneration"));
            final String allowedGeneration = generation;
            java.util.concurrent.FutureTask<String> allowedCall = new java.util.concurrent.FutureTask<>(
                    () -> callBrowserBridge(service, "browser", turn, "click", String.valueOf(id), allowedGeneration));
            new Thread(allowedCall, "browser-allow-test").start();
            waitBrowserApproval(pending, card);
            runOnMainSync(() -> { try { decide.invoke(null, card, true); } catch (Exception e) { throw new RuntimeException(e); } });
            if (!allowedCall.get(10, java.util.concurrent.TimeUnit.SECONDS).contains("after approval")) throw new AssertionError("allow not returned to caller");
            until = SystemClock.uptimeMillis() + 8000;
            while (SystemClock.uptimeMillis() < until && !evalBrowser(web, "document.body.dataset.clicked || ''").contains("yes")) SystemClock.sleep(100);
            if (!evalBrowser(web, "document.body.dataset.clicked || ''").contains("yes")) throw new AssertionError("allowed click did not run");
        } finally {
            runOnMainSync(() -> {
                try { stop.invoke(null); unregister.invoke(null, turn); if (state[1] != null) busy.setBoolean(state[1], false); serviceChat.set(service, savedChat[0]); }
                catch (Exception e) { throw new RuntimeException(e); }
            });
            waitForIdleSync(); target.deleteSharedPreferences(name + "_termant"); deleteFixtureFiles(dir);
        }
    }
    /** Wait for the synthetic navigation itself, then for its DOM, without replacing the app's callbacks. */
    private void loadAgentBrowserFixture(android.webkit.WebView web) throws Exception {
        final String fixtureUrl = "https://fixture.invalid/synthetic-agent-page";
        final String html = "<!doctype html><html><body><button id='fixture' aria-label='Next' onclick='document.body.dataset.clicked=&quot;yes&quot;'>fixture-browser-ready</button>"
                + "<input placeholder='Name' value='synthetic-private-value'></body></html>";
        final java.util.concurrent.CountDownLatch finished = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch domReady = new java.util.concurrent.CountDownLatch(1);
        final String[] domResult = {"no DOM result"};
        final StringBuilder events = new StringBuilder(); // synthetic URLs only
        runOnMainSync(() -> {
            android.webkit.WebViewClient delegate = web.getWebViewClient();
            web.setWebViewClient(new android.webkit.WebViewClient() {
                @Override public void onPageStarted(android.webkit.WebView view, String url, android.graphics.Bitmap icon) {
                    events.append("start=").append(url).append("; ");
                    delegate.onPageStarted(view, url, icon);
                }
                @Override public void onPageFinished(android.webkit.WebView view, String url) {
                    events.append("finish=").append(url).append("; ");
                    delegate.onPageFinished(view, url);
                    if (!fixtureUrl.equals(url)) return;
                    finished.countDown();
                    view.evaluateJavascript("document.readyState === 'complete' && !!document.getElementById('fixture')", value -> {
                        domResult[0] = value;
                        domReady.countDown();
                    });
                }
                @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView view, android.webkit.WebResourceRequest request) {
                    return delegate.shouldOverrideUrlLoading(view, request);
                }
                @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView view, String url) {
                    return delegate.shouldOverrideUrlLoading(view, url);
                }
                @Override public android.webkit.WebResourceResponse shouldInterceptRequest(android.webkit.WebView view, android.webkit.WebResourceRequest request) {
                    if (fixtureUrl.equals(request.getUrl().toString())) return fixtureResponse(html);
                    return delegate.shouldInterceptRequest(view, request);
                }
                @Override public android.webkit.WebResourceResponse shouldInterceptRequest(android.webkit.WebView view, String url) {
                    if (fixtureUrl.equals(url)) return fixtureResponse(html);
                    return delegate.shouldInterceptRequest(view, url);
                }
                @Override public void onReceivedError(android.webkit.WebView view, android.webkit.WebResourceRequest request, android.webkit.WebResourceError error) {
                    delegate.onReceivedError(view, request, error);
                }
                @Override public void onReceivedHttpError(android.webkit.WebView view, android.webkit.WebResourceRequest request, android.webkit.WebResourceResponse response) {
                    delegate.onReceivedHttpError(view, request, response);
                }
                @Override public void onReceivedSslError(android.webkit.WebView view, android.webkit.SslErrorHandler handler, android.net.http.SslError error) {
                    delegate.onReceivedSslError(view, handler, error);
                }
                @Override public void onReceivedHttpAuthRequest(android.webkit.WebView view, android.webkit.HttpAuthHandler handler, String host, String realm) {
                    delegate.onReceivedHttpAuthRequest(view, handler, host, realm);
                }
            });
            web.stopLoading();
            // A real navigation is essential: detached WebViews can omit onPageFinished
            // for loadDataWithBaseURL even with a complete synthetic DOM.
            web.loadUrl(fixtureUrl);
        });
        if (!finished.await(20, java.util.concurrent.TimeUnit.SECONDS)) {
            final String[] observed = {""};
            runOnMainSync(() -> observed[0] = events.toString() + " current=" + web.getUrl() + " progress=" + web.getProgress());
            String state = evalBrowser(web, "({url:location.href, state:document.readyState, fixture:!!document.getElementById('fixture')})");
            throw new AssertionError("synthetic browser page did not finish loading: " + observed[0] + " DOM=" + state);
        }
        if (!domReady.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("synthetic browser DOM check did not complete");
        if (!"true".equals(domResult[0])) throw new AssertionError("synthetic browser DOM was not ready: " + domResult[0]);
    }

    private android.webkit.WebResourceResponse fixtureResponse(String html) {
        return new android.webkit.WebResourceResponse("text/html", "UTF-8",
                new java.io.ByteArrayInputStream(html.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    /** onPageFinished also starts the app's asynchronous policy read; wait for that read to finish. */
    private void awaitAgentBrowserIdle(Class<?> browser, Object session) throws Exception {
        java.lang.reflect.Field loading = browser.getDeclaredField("loading"); loading.setAccessible(true);
        java.lang.reflect.Field reading = browser.getDeclaredField("reading"); reading.setAccessible(true);
        java.util.concurrent.CountDownLatch idle = new java.util.concurrent.CountDownLatch(1);
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        final boolean[] cancelled = {false};
        Runnable check = new Runnable() {
            @Override public void run() {
                if (cancelled[0]) return;
                try {
                    if (!loading.getBoolean(session) && !reading.getBoolean(session)) { idle.countDown(); return; }
                } catch (IllegalAccessException e) { throw new RuntimeException(e); }
                main.postDelayed(this, 25);
            }
        };
        main.post(check);
        boolean ready = idle.await(10, java.util.concurrent.TimeUnit.SECONDS);
        runOnMainSync(() -> { cancelled[0] = true; main.removeCallbacks(check); });
        if (!ready) throw new AssertionError("agent browser remained loading or checking after page finished");
    }

    /** Send the same authenticated NUL-framed request as the guest phone wrapper. */
    private String callBrowserBridge(Object service, String... args) throws Exception {
        java.lang.reflect.Field bridgeField = service.getClass().getDeclaredField("bridge"); bridgeField.setAccessible(true);
        Object bridge = bridgeField.get(service);
        java.lang.reflect.Field serverField = bridge.getClass().getDeclaredField("server"); serverField.setAccessible(true);
        java.lang.reflect.Field tokenField = bridge.getClass().getDeclaredField("token"); tokenField.setAccessible(true);
        java.net.ServerSocket server = (java.net.ServerSocket) serverField.get(bridge);
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", server.getLocalPort())) {
            socket.setSoTimeout(15000);
            java.io.OutputStream out = socket.getOutputStream();
            String[] fields = new String[args.length + 2]; fields[0] = (String) tokenField.get(bridge);
            fields[1] = String.valueOf(args.length); System.arraycopy(args, 0, fields, 2, args.length);
            for (String field : fields) { out.write(field.getBytes(java.nio.charset.StandardCharsets.UTF_8)); out.write(0); }
            out.flush();
            java.io.ByteArrayOutputStream answer = new java.io.ByteArrayOutputStream();
            java.io.InputStream in = socket.getInputStream(); byte[] buffer = new byte[1024]; int n;
            while ((n = in.read(buffer)) != -1) answer.write(buffer, 0, n);
            String response = new String(answer.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            int newline = response.indexOf('\n');
            if (newline < 0 || !(response.startsWith("OK\n") || response.startsWith("ERR\n")))
                throw new AssertionError("invalid bridge response");
            return response.substring(newline + 1).trim();
        }
    }

    private void waitBrowserApproval(Method pending, Object card) throws Exception {
        long until = SystemClock.uptimeMillis() + 8000;
        while (SystemClock.uptimeMillis() < until) {
            final boolean[] value = {false};
            runOnMainSync(() -> { try { value[0] = (Boolean) pending.invoke(null, card); } catch (Exception e) { throw new RuntimeException(e); } });
            if (value[0]) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("browser approval did not appear");
    }
    private String callBrowser(Method command, Class<?> callback, Object service, Object chat, String owner, String turn, String... args) throws Exception {
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1); String[] result = {""};
        Object listener = Proxy.newProxyInstance(getTargetContext().getClassLoader(), new Class<?>[]{callback}, (p, m, a) -> {
            if ("done".equals(m.getName())) { result[0] = String.valueOf(a[0]); done.countDown(); }
            if ("active".equals(m.getName())) return true;
            return null;
        });
        runOnMainSync(() -> { try { command.invoke(null, service, chat, owner, turn, java.util.Arrays.asList(args), listener); }
            catch (Exception e) { throw new RuntimeException(e); } });
        if (!done.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("browser command timed out");
        return result[0];
    }

    private void assertBrowserPolicy(android.content.Context context, android.webkit.WebView view) throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.InputStream in = context.getAssets().open("browser/dom-policy.js")) {
            byte[] buf = new byte[4096]; int n;
            while ((n = in.read(buf)) != -1) bytes.write(buf, 0, n);
        }
        String script = new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        String prefix = "(function(){" + script + ";";
        String read = "return window.TermantExperimentalDomPolicy.snapshot(document,window.getComputedStyle.bind(window));})()";
        String ready = evalBrowser(view, prefix + read);
        if (!ready.contains("READY") || !ready.contains("Name") || ready.contains("synthetic-private-value")
                || ready.contains("synthetic-hidden-value")) throw new AssertionError("DOM policy filtering failed");
        String protectedPage = evalBrowser(view, prefix + "var p=document.createElement('input');p.type='password';"
                + "p.value='synthetic-password-value';document.body.appendChild(p);" + read);
        if (!protectedPage.contains("NEEDS_USER") || protectedPage.contains("synthetic-password-value"))
            throw new AssertionError("protected page not blocked");
        evalBrowser(view, "document.querySelector('input[type=password]').remove();true");
        String redacted = evalBrowser(view, prefix + "return window.TermantExperimentalDomPolicy.redactUrl("
                + "'https://example.com/private?code=synthetic-code&x=synthetic-token#fragment');})()");
        if (!redacted.contains("example.com/") || redacted.contains("synthetic-code") || redacted.contains("synthetic-token")
                || redacted.contains("private") || redacted.contains("fragment"))
            throw new AssertionError("URL policy redaction failed");
        String creditCard = evalBrowser(view, prefix + "var p=document.createElement('input');"
                + "p.autocomplete='cc-number';p.value='synthetic-card';document.body.appendChild(p);" + read);
        if (!creditCard.contains("NEEDS_USER") || creditCard.contains("synthetic-card"))
            throw new AssertionError("payment field not blocked");
        evalBrowser(view, "document.querySelector('input[autocomplete=cc-number]').remove();true");
    }
    private String evalBrowser(android.webkit.WebView view, String javascript) throws Exception {
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final String[] value = {""};
        runOnMainSync(() -> view.evaluateJavascript(javascript, result -> { value[0] = result; done.countDown(); }));
        if (!done.await(3, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("WebView script did not respond");
        return value[0] == null ? "" : value[0];
    }
    private void assertBrowserDom(android.webkit.WebView view) throws Exception {
        long until = SystemClock.uptimeMillis() + 12000;
        while (SystemClock.uptimeMillis() < until) {
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            final String[] value = {""};
            runOnMainSync(() -> view.evaluateJavascript("document.getElementById('fixture') && document.getElementById('fixture').textContent", result -> {
                value[0] = result; done.countDown();
            }));
            if (!done.await(3, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("WebView script did not respond");
            if (value[0] != null && value[0].contains("fixture-browser-ready")) return;
            SystemClock.sleep(150);
        }
        throw new AssertionError("synthetic browser page did not load");
    }

    /** Tests the installed renderer and consent path; never runs shortcut commands. */
    private void checkDynamicChatUi(ClassLoader loader) throws Exception {
        android.content.Context c = getTargetContext();
        android.content.SharedPreferences prefs = c.getSharedPreferences("termant_dynamic_ui", 0);
        final java.util.Map<String, ?> old = prefs.getAll();
        Class<?> ui = loader.loadClass("com.termant.app.DynamicUi");
        Method validate = ui.getDeclaredMethod("validate", String.class); validate.setAccessible(true);
        Method set = ui.getDeclaredMethod("set", android.content.Context.class, String.class); set.setAccessible(true);
        Method undo = ui.getDeclaredMethod("undo", android.content.Context.class); undo.setAccessible(true);
        Method reset = ui.getDeclaredMethod("reset", android.content.Context.class); reset.setAccessible(true);
        Method current = ui.getDeclaredMethod("current", android.content.Context.class); current.setAccessible(true);
        String valid = "{\"title\":\"My Chat\",\"hint\":\"Ask here\",\"body_sp\":18,"
                + "\"background\":\"#101820\",\"bubble\":\"#A0BEEE\",\"density\":\"compact\",\"bubble_side\":\"left\",\"show\":{\"call\":false},"
                + "\"shortcuts\":[{\"id\":\"timer\",\"label\":\"Timer\",\"prompt\":\"Set a timer\"}]}";
        try {
            prefs.edit().clear().commit();
            validate.invoke(null, valid);
            String[] invalid = {"{\"native_code\":\"bad\"}", "{\"body_sp\":99}", "{\"background\":\"#ffffff\"}",
                    "{\"show\":{\"settings\":false}}", "{\"density\":\"unknown\"}",
                    "{\"shortcuts\":[{\"id\":\"xx\",\"label\":\"X\",\"prompt\":\"A\",\"command\":\"rm\"}]}"};
            for (String value : invalid) {
                try { validate.invoke(null, value); throw new AssertionError("invalid UI config accepted: " + value); }
                catch (java.lang.reflect.InvocationTargetException expected) { }
            }
            Class<?> serviceType = loader.loadClass("com.termant.app.TermService");
            Method get = serviceType.getDeclaredMethod("get"); get.setAccessible(true);
            Object service = get.invoke(null);
            if (service == null) throw new AssertionError("service missing for UI consent");
            Method command = ui.getDeclaredMethod("command", serviceType, java.util.List.class); command.setAccessible(true);
            String refused = runUiConsent(loader, command, service, valid, "Cancel");
            if (!refused.contains("not approved") || !"{}".equals(current.invoke(null, c)))
                throw new AssertionError("cancelled UI change was applied: " + refused);
            String accepted = runUiConsent(loader, command, service, valid, "Apply");
            if (!accepted.contains("updated") || !String.valueOf(current.invoke(null, c)).contains("My Chat"))
                throw new AssertionError("approved UI change missing: " + accepted);
            Class<?> chatView = loader.loadClass("com.termant.app.ChatView");
            Class<?> host = loader.loadClass("com.termant.app.ChatView$Host");
            Constructor<?> ctor = chatView.getDeclaredConstructor(android.content.Context.class, host); ctor.setAccessible(true);
            Method apply = chatView.getDeclaredMethod("applyDynamicUi"); apply.setAccessible(true);
            java.lang.reflect.Field input = chatView.getDeclaredField("input"); input.setAccessible(true);
            java.lang.reflect.Field title = chatView.getDeclaredField("dynamicTitle"); title.setAccessible(true);
            java.lang.reflect.Field call = chatView.getDeclaredField("dynamicCall"); call.setAccessible(true);
            java.lang.reflect.Field shortcuts = chatView.getDeclaredField("dynamicShortcuts"); shortcuts.setAccessible(true);
            java.lang.reflect.Field attached = chatView.getDeclaredField("attached"); attached.setAccessible(true);
            java.lang.reflect.Field compact = chatView.getDeclaredField("dynamicCompact"); compact.setAccessible(true);
            java.lang.reflect.Field bubbleLeft = chatView.getDeclaredField("dynamicBubbleLeft"); bubbleLeft.setAccessible(true);
            Object callback = Proxy.newProxyInstance(loader, new Class<?>[]{host}, (p, m, a) -> {
                if (m.getReturnType() == boolean.class) return false;
                return null;
            });
            final Throwable[] error = {null};
            runOnMainSync(() -> {
                try {
                    Object view = ctor.newInstance(c, callback);
                    android.widget.EditText edit = (android.widget.EditText) input.get(view);
                    edit.setText("existing draft");
                    ((java.util.List) attached.get(view)).add("/root/uploads/fixture.txt");
                    apply.invoke(view);
                    if (!"existing draft".equals(edit.getText().toString())) throw new AssertionError("draft lost");
                    if (((java.util.List) attached.get(view)).size() != 1) throw new AssertionError("attachment lost");
                    if (!"My Chat".contentEquals(((android.widget.TextView) title.get(view)).getText())) throw new AssertionError("title not applied");
                    if (((android.view.View) call.get(view)).getVisibility() != android.view.View.GONE) throw new AssertionError("call visibility");
                    if (((android.widget.LinearLayout) shortcuts.get(view)).getChildCount() != 1) throw new AssertionError("shortcut missing");
                    if (!(Boolean) compact.get(view) || !(Boolean) bubbleLeft.get(view)) throw new AssertionError("layout was not applied");
                } catch (Throwable e) { error[0] = e; }
            });
            if (error[0] != null) throw new AssertionError("renderer: " + error[0]);
            if (!(Boolean) undo.invoke(null, c) || !"{}".equals(current.invoke(null, c))) throw new AssertionError("undo failed");
            if ((Boolean) undo.invoke(null, c)) throw new AssertionError("empty history should not redo");
            set.invoke(null, c, valid);
            reset.invoke(null, c);
            if (!"{}".equals(current.invoke(null, c))) throw new AssertionError("reset failed");
            if (!(Boolean) undo.invoke(null, c) || !String.valueOf(current.invoke(null, c)).contains("My Chat")) throw new AssertionError("reset recovery failed");
            org.json.JSONObject normalized = (org.json.JSONObject) validate.invoke(null,
                    "{\"schemaVersion\":1,\"appTitle\":\"Termant Test\",\"homeTabsOrder\":[\"settings\",\"approvals\",\"tasks\",\"chats\"],\"settingsSectionsOrder\":[\"about\",\"voice\",\"model\",\"phone\",\"privacy\",\"theme\"],\"chatStyle\":{\"fontSize\":100,\"bubbleRadius\":-10}}");
            org.json.JSONObject style = normalized.getJSONObject("chatStyle");
            if (style.getInt("fontSize") != 24 || style.getInt("bubbleRadius") != 0)
                throw new AssertionError("UI size clamps failed");
            String[] invalidNew = {"{\"schemaVersion\":2}", "{\"chatStyle\":{\"fontSize\":\"large\"}}",
                    "{\"chatStyle\":{\"shell\":\"rm\"}}", "{\"homeTabsOrder\":[\"chats\",\"chats\",\"tasks\",\"settings\"]}", "{} trailing"};
            for (String value : invalidNew) {
                try { validate.invoke(null, value); throw new AssertionError("invalid versioned UI accepted"); }
                catch (java.lang.reflect.InvocationTargetException expected) { }
            }
            prefs.edit().clear().commit();
            for (int i = 0; i < 7; i++) set.invoke(null, c, "{\"appTitle\":\"Title " + i + "\"}");
            for (int i = 5; i >= 1; i--) {
                if (!(Boolean) undo.invoke(null, c) || !String.valueOf(current.invoke(null, c)).contains("Title " + i))
                    throw new AssertionError("five-level UI undo failed at " + i);
            }
            if ((Boolean) undo.invoke(null, c)) throw new AssertionError("history must stop after five undos");
        } finally {
            android.content.SharedPreferences.Editor e = prefs.edit().clear();
            for (java.util.Map.Entry<String, ?> v : old.entrySet()) if (v.getValue() instanceof String) e.putString(v.getKey(), (String)v.getValue());
            e.commit();
        }
    }

    /** Inspect the actual chat row, without executing a command or using a model. */
    private void checkSimpleReplyUi(ClassLoader loader) throws Exception {
        Class<?> serviceType = loader.loadClass("com.termant.app.TermService");
        Method get = serviceType.getDeclaredMethod("get"); get.setAccessible(true);
        Object service = get.invoke(null);
        java.lang.reflect.Field chatField = serviceType.getDeclaredField("chat"); chatField.setAccessible(true);
        Object chat = chatField.get(service);
        java.lang.reflect.Field listener = chat.getClass().getDeclaredField("listener"); listener.setAccessible(true);
        Method onScreen = chat.getClass().getDeclaredMethod("onScreen"); onScreen.setAccessible(true);
        Object conversation = onScreen.invoke(chat);
        java.lang.reflect.Field busy = conversation.getClass().getDeclaredField("busy"); busy.setAccessible(true);
        Method messages = conversation.getClass().getDeclaredMethod("messages"); messages.setAccessible(true);
        @SuppressWarnings("unchecked") java.util.List<Object> list = (java.util.List<Object>) messages.invoke(conversation);
        Class<?> msg = loader.loadClass("com.termant.app.Chat$Message");
        Constructor<?> msgCtor = msg.getDeclaredConstructor(); msgCtor.setAccessible(true);
        java.lang.reflect.Field text = msg.getDeclaredField("text"); text.setAccessible(true);
        java.lang.reflect.Field steps = msg.getDeclaredField("steps"); steps.setAccessible(true);
        Class<?> viewType = loader.loadClass("com.termant.app.ChatView");
        Class<?> host = loader.loadClass("com.termant.app.ChatView$Host");
        Constructor<?> viewCtor = viewType.getDeclaredConstructor(android.content.Context.class, host); viewCtor.setAccessible(true);
        java.lang.reflect.Field viewChat = viewType.getDeclaredField("chat"); viewChat.setAccessible(true);
        java.lang.reflect.Field rows = viewType.getDeclaredField("rowTexts"); rows.setAccessible(true);
        java.lang.reflect.Field tick = viewType.getDeclaredField("revealTick"); tick.setAccessible(true);
        Method update = viewType.getDeclaredMethod("onChatChanged"); update.setAccessible(true);
        Method detach = viewType.getDeclaredMethod("detach"); detach.setAccessible(true);
        Object callback = Proxy.newProxyInstance(loader, new Class<?>[]{host}, (p, m, a) -> {
            if (m.getReturnType() == boolean.class) return false;
            return null;
        });
        Object message = msgCtor.newInstance();
        String answer = "नमस्ते यह जवाब धीरे धीरे शब्दों में दिखाई देगा और पूरा रहेगा।";
        text.set(message, answer);
        @SuppressWarnings("unchecked") java.util.List<String> rawSteps = (java.util.List<String>) steps.get(message);
        rawSteps.add("echo secret-technical-command");
        final Throwable[] failure = {null};
        runOnMainSync(() -> {
            Object view = null;
            Object oldListener = null;
            boolean oldBusy = false;
            try {
                oldListener = listener.get(chat);
                oldBusy = busy.getBoolean(conversation);
                busy.setBoolean(conversation, true); list.add(message);
                view = viewCtor.newInstance(getTargetContext(), callback); viewChat.set(view, chat);
                update.invoke(view);
                @SuppressWarnings("unchecked") java.util.List<android.widget.TextView> rowTexts = (java.util.List<android.widget.TextView>) rows.get(view);
                android.widget.TextView reply = rowTexts.get(rowTexts.size() - 1);
                if (reply == null || reply.getText().length() != 0) throw new AssertionError("reply did not start empty");
                ((Runnable) tick.get(view)).run();
                String first = reply.getText().toString();
                if (!first.equals("नमस्ते")) throw new AssertionError("not word by word: " + first);
                if (containsText((android.view.View) view, "secret-technical-command")) throw new AssertionError("raw step displayed");
                busy.setBoolean(conversation, false); update.invoke(view);
                rowTexts = (java.util.List<android.widget.TextView>) rows.get(view);
                reply = rowTexts.get(rowTexts.size() - 1);
                if (!reply.getText().toString().equals(first)) throw new AssertionError("completion skipped reveal");
                for (int i = 0; i < 30; i++) ((Runnable) tick.get(view)).run();
                if (!answer.equals(reply.getText().toString()) || !answer.equals(text.get(message)))
                    throw new AssertionError("final reply or stored text changed");
                if (rawSteps.isEmpty()) throw new AssertionError("task record lost");
            } catch (Throwable e) { failure[0] = e; }
            finally {
                try { if (view != null) detach.invoke(view); listener.set(chat, oldListener); list.remove(message); busy.setBoolean(conversation, oldBusy); }
                catch (Exception e) { failure[0] = e; }
            }
        });
        if (failure[0] != null) throw new AssertionError("simple reply UI", failure[0]);
    }

    private boolean containsText(android.view.View v, String sought) {
        if (v instanceof android.widget.TextView && ((android.widget.TextView) v).getText().toString().contains(sought)) return true;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) if (containsText(group.getChildAt(i), sought)) return true;
        }
        return false;
    }

    private String runUiConsent(ClassLoader loader, Method command, Object service, String json, String answer) throws Exception {
        Class<?> ask = loader.loadClass("com.termant.app.Ask");
        Class<?> question = loader.loadClass("com.termant.app.Ask$Question");
        Method pending = ask.getDeclaredMethod("pending"); pending.setAccessible(true);
        Method reply = ask.getDeclaredMethod("answer", question, String.class); reply.setAccessible(true);
        final String[] result = {""};
        Thread worker = new Thread(() -> {
            try { result[0] = String.valueOf(command.invoke(null, service, java.util.Arrays.asList("ui", "set", json))); }
            catch (java.lang.reflect.InvocationTargetException e) { result[0] = String.valueOf(e.getCause().getMessage()); }
            catch (Exception e) { result[0] = String.valueOf(e); }
        });
        worker.start();
        long deadline = SystemClock.uptimeMillis() + 5000;
        Object pendingQuestion = null;
        while (SystemClock.uptimeMillis() < deadline && (pendingQuestion = pending.invoke(null)) == null) SystemClock.sleep(50);
        if (pendingQuestion == null) { worker.interrupt(); throw new AssertionError("UI approval did not appear: " + result[0]); }
        reply.invoke(null, pendingQuestion, answer);
        worker.join(5000);
        if (worker.isAlive()) { worker.interrupt(); throw new AssertionError("UI consent did not finish"); }
        return result[0];
    }

    /** Fake event feed and provider messages exercise the installed Android retry path. */
    private void checkModelRetry(ClassLoader loader) throws Exception {
        Class<?> conversation = loader.loadClass("com.termant.app.Conversation");
        Class<?> chatType = loader.loadClass("com.termant.app.Chat");
        java.lang.reflect.Field marker = chatType.getDeclaredField("MARKER"); marker.setAccessible(true);
        String prefix = String.valueOf(marker.get(null)) + "\n";
        Method gaveUp = conversation.getDeclaredMethod("modelGaveUp", String.class, int.class, String.class); gaveUp.setAccessible(true);
        if (!(Boolean) gaveUp.invoke(null, prefix + "Error: Model is busy\n", 0, null)) throw new AssertionError("busy error not routed");
        if (!(Boolean) gaveUp.invoke(null, prefix + "Error: HTTP 503\n", 0, null)) throw new AssertionError("503 not routed");
        if ((Boolean) gaveUp.invoke(null, prefix + "An error can mean the model is busy.\n", 0, null)) throw new AssertionError("ordinary answer retried");
        if ((Boolean) gaveUp.invoke(null, prefix + "$ touch file\nError: Model is busy\n", 1, null)) throw new AssertionError("tool work was retried");
        Method recovered = conversation.getDeclaredMethod("successfulAnswerAfterError", String.class, String.class); recovered.setAccessible(true);
        if ((Boolean) recovered.invoke(null, prefix + "> agent · test\nPartial answer\nError: 0 endpoints\nZDR violation\n", "openrouter/test"))
            throw new AssertionError("terminal error mistaken for recovered answer");
        if (!(Boolean) recovered.invoke(null, prefix + "> agent · test\nError: 0 endpoints\n> agent · test\nRecovered answer\n", "openrouter/test"))
            throw new AssertionError("successful retry treated as terminal failure");
        checkModelCooldown(loader);
        Method answer = conversation.getDeclaredMethod("stdoutHasAnswer", String.class); answer.setAccessible(true);
        if ((Boolean) answer.invoke(null, "! retrying (attempt 1)\n")) throw new AssertionError("retry mistaken for answer");
        if (!(Boolean) answer.invoke(null, "\n> agent · test\nHello\n")) throw new AssertionError("answer not detected");

        Class<?> serviceType = loader.loadClass("com.termant.app.TermService");
        Method get = serviceType.getDeclaredMethod("get"); get.setAccessible(true);
        Object service = get.invoke(null);
        if (service == null) throw new AssertionError("TermService unavailable for retry test");
        java.lang.reflect.Field chatField = serviceType.getDeclaredField("chat"); chatField.setAccessible(true);
        Object chat = chatField.get(service);
        Method current = chatType.getDeclaredMethod("onScreen"); current.setAccessible(true);
        Object conv = current.invoke(chat);
        Class<?> msgType = loader.loadClass("com.termant.app.Chat$Message");
        Constructor<?> msgCtor = msgType.getDeclaredConstructor(); msgCtor.setAccessible(true);
        Class<?> watchdog = loader.loadClass("com.termant.app.RetryWatchdog");
        Class<?> clock = loader.loadClass("com.termant.app.RetryWatchdog$Clock");
        java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(1);
        Object clockObj = Proxy.newProxyInstance(loader, new Class<?>[]{clock}, (p, m, args) -> now.get());
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        Constructor<?> watchCtor = watchdog.getDeclaredConstructor(long.class, clock, Runnable.class); watchCtor.setAccessible(true);
        Method close = watchdog.getDeclaredMethod("close"); close.setAccessible(true);
        Class<?> stream = loader.loadClass("com.termant.app.Conversation$Stream");
        Constructor<?> streamCtor = stream.getDeclaredConstructor(conversation, int.class, msgType, watchdog, String.class, java.util.concurrent.atomic.AtomicReference.class); streamCtor.setAccessible(true);
        Method take = stream.getDeclaredMethod("take", String.class); take.setAccessible(true);
        Object w = watchCtor.newInstance(100L, clockObj, (Runnable) calls::incrementAndGet);
        try {
            Object target = streamCtor.newInstance(conv, 0, msgCtor.newInstance(), w, "opencode/test", new java.util.concurrent.atomic.AtomicReference<>());
            take.invoke(target, "data: {\"type\":\"session.retry.scheduled\",\"data\":{\"sessionID\":\"ses_fixture\"}}");
            now.set(200);
            long until = SystemClock.uptimeMillis() + 3000;
            while (calls.get() == 0 && SystemClock.uptimeMillis() < until) SystemClock.sleep(20);
            if (calls.get() != 1) throw new AssertionError("event-only retry did not time out");
        } finally { close.invoke(w); }
        now.set(1); calls.set(0);
        Object refusal = watchCtor.newInstance(9000L, clockObj, (Runnable) calls::incrementAndGet);
        try {
            Object target = streamCtor.newInstance(conv, 0, msgCtor.newInstance(), refusal, "openrouter/test", new java.util.concurrent.atomic.AtomicReference<>());
            take.invoke(target, "data: {\"type\":\"session.execution.failed\",\"data\":{\"sessionID\":\"ses_fixture\",\"error\":{\"type\":\"provider.invalid-request\",\"message\":\"0 endpoints, ZDR violation\"}}}");
            java.lang.reflect.Field issue = stream.getDeclaredField("providerIssue"); issue.setAccessible(true);
            if (!"PRIVACY".equals(String.valueOf(issue.get(target)))) throw new AssertionError("provider event classification");
            java.lang.reflect.Field terminal = stream.getDeclaredField("terminalFailed"); terminal.setAccessible(true);
            if (!terminal.getBoolean(target)) throw new AssertionError("terminal failure not recorded");
            now.set(802);
            long until = SystemClock.uptimeMillis() + 3000;
            while (calls.get() == 0 && SystemClock.uptimeMillis() < until) SystemClock.sleep(20);
            if (calls.get() != 1) throw new AssertionError("provider refusal did not stop after grace");
        } finally { close.invoke(refusal); }
        now.set(1); calls.set(0);
        Object safe = watchCtor.newInstance(100L, clockObj, (Runnable) calls::incrementAndGet);
        try {
            Object target = streamCtor.newInstance(conv, 0, msgCtor.newInstance(), safe, "opencode/test", new java.util.concurrent.atomic.AtomicReference<>());
            take.invoke(target, "data: {\"type\":\"session.retry.scheduled\",\"data\":{\"sessionID\":\"ses_fixture\"}}");
            take.invoke(target, "data: {\"type\":\"session.tool.input.started\",\"data\":{\"sessionID\":\"ses_fixture\",\"id\":\"tool1\",\"name\":\"bash\"}}");
            now.set(200); SystemClock.sleep(250);
            if (calls.get() != 0) throw new AssertionError("tool-start was interrupted/replayed");
        } finally { close.invoke(safe); }
    }

    /** Isolated preferences: no account, provider network, or real user settings. */
    private void checkModelCooldown(ClassLoader loader) throws Exception {
        android.content.Context target = getTargetContext();
        String prefsName = "model_cooldown_fixture_" + System.nanoTime();
        android.content.Context isolated = new android.content.ContextWrapper(target) {
            @Override public android.content.SharedPreferences getSharedPreferences(String name, int mode) {
                return target.getSharedPreferences(prefsName + "_" + name, mode);
            }
        };
        try {
            Class<?> config = loader.loadClass("com.termant.app.Config");
            Method setModel = config.getDeclaredMethod("setModel", android.content.Context.class, String.class); setModel.setAccessible(true);
            Method cool = config.getDeclaredMethod("coolDownModel", android.content.Context.class, String.class); cool.setAccessible(true);
            Method cooldown = config.getDeclaredMethod("modelCooldownUntil", android.content.Context.class, String.class); cooldown.setAccessible(true);
            Method switched = config.getDeclaredMethod("setSwitchedUntil", android.content.Context.class, String.class, long.class); switched.setAccessible(true);
            Method active = config.getDeclaredMethod("activeModel", android.content.Context.class); active.setAccessible(true);
            Method order = config.getDeclaredMethod("order", String.class, boolean.class, java.util.List.class, java.util.List.class,
                    boolean.class, java.util.List.class, boolean.class, java.util.Set.class); order.setAccessible(true);
            String first = "openrouter/a:free", backup = "opencode/gemini-free";
            setModel.invoke(null, isolated, first);
            long before = System.currentTimeMillis();
            long until = (Long) cool.invoke(null, isolated, first);
            if (until - before < 19 * 60_000L || until - before > 21 * 60_000L || (Long) cooldown.invoke(null, isolated, first) != until)
                throw new AssertionError("no-endpoints cooldown duration");
            switched.invoke(null, isolated, backup, until);
            if (!backup.equals(active.invoke(null, isolated))) throw new AssertionError("successful backup not active during cooldown");
            java.util.List<String> chosen = java.util.Arrays.asList("openrouter/b:free", "openrouter/c:free", "openrouter/d:free", "openrouter/e:free", "openrouter/f:free", backup);
            @SuppressWarnings("unchecked") java.util.List<String> ordered = (java.util.List<String>) order.invoke(null, first, true, chosen, chosen,
                    false, java.util.Collections.emptyList(), false, java.util.Collections.emptySet());
            if (!ordered.contains(backup) || ordered.size() > 5) throw new AssertionError("other provider outside attempt cap");
            java.util.Set<String> cooling = new java.util.HashSet<>(chosen); cooling.add(first); cooling.remove(backup);
            @SuppressWarnings("unchecked") java.util.List<String> available = (java.util.List<String>) order.invoke(null, first, true, chosen, chosen,
                    false, java.util.Collections.emptyList(), false, cooling);
            if (!available.equals(java.util.Collections.singletonList(backup))) throw new AssertionError("cooldown hides working backup");
            cooling.add(backup);
            @SuppressWarnings("unchecked") java.util.List<String> none = (java.util.List<String>) order.invoke(null, first, true, chosen, chosen,
                    false, java.util.Collections.emptyList(), false, cooling);
            if (!none.isEmpty()) throw new AssertionError("cooling models should not be automatically retried");
            isolated.getSharedPreferences("termant", 0).edit().putLong("model_cooldown:" + first, System.currentTimeMillis() - 1)
                    .putLong("switched_until", System.currentTimeMillis() - 1).apply();
            if ((Long) cooldown.invoke(null, isolated, first) != 0 || !first.equals(active.invoke(null, isolated)))
                throw new AssertionError("cooldown or temporary backup did not expire");
            cool.invoke(null, isolated, first);
            switched.invoke(null, isolated, backup, until);
            setModel.invoke(null, isolated, first);
            if ((Long) cooldown.invoke(null, isolated, first) != 0 || !first.equals(active.invoke(null, isolated)))
                throw new AssertionError("explicit selection must clear cooldown and previous switch");
        } finally { target.deleteSharedPreferences(prefsName + "_termant"); }
    }

    private void checkHotwordInstall(ClassLoader loader) throws Exception {
        android.content.Context target = getTargetContext();
        java.io.File root = new java.io.File(target.getCacheDir(), "hotword-install-" + System.nanoTime());
        if (!root.mkdirs()) throw new AssertionError("cannot create isolated hotword directory");
        android.content.Context isolated = new android.content.ContextWrapper(target) {
            @Override public java.io.File getFilesDir() { return root; }
        };
        Class<?> model = loader.loadClass("com.termant.app.HotwordModel");
        Method install = model.getDeclaredMethod("install", android.content.Context.class, java.io.InputStream.class); install.setAccessible(true);
        Method verified = model.getDeclaredMethod("verified", android.content.Context.class); verified.setAccessible(true);
        try {
            try (java.io.InputStream bad = new java.io.ByteArrayInputStream(new byte[]{1, 2, 3})) {
                try { install.invoke(null, isolated, bad); throw new AssertionError("bad archive accepted"); }
                catch (java.lang.reflect.InvocationTargetException expected) { }
            }
            if ((Boolean) verified.invoke(null, isolated)) throw new AssertionError("partial model published");
            try (java.io.InputStream good = new java.io.FileInputStream(new java.io.File(target.getFilesDir(), "hotword-kws.tar.bz2"))) {
                install.invoke(null, isolated, good);
            }
            if (!(Boolean) verified.invoke(null, isolated)) throw new AssertionError("installed model not verified");
            checkRecordedHotword(loader, isolated);
            java.io.File tokens = new java.io.File(root, "hotword-gigaspeech-en-v1/tokens.txt");
            try (java.io.FileOutputStream corrupt = new java.io.FileOutputStream(tokens, true)) { corrupt.write(0); }
            if ((Boolean) verified.invoke(null, isolated)) throw new AssertionError("tampering not detected");
            try (java.io.InputStream empty = new java.io.ByteArrayInputStream(new byte[0])) {
                try { install.invoke(null, isolated, empty); throw new AssertionError("existing corrupt model overwritten"); }
                catch (java.lang.reflect.InvocationTargetException expected) { }
            }
            System.out.println("hotword-model-install=PASS (pinned archive; corruption, nonreplacement, recorded KWS)");
        } finally { deleteTestTree(root); new java.io.File(target.getFilesDir(), "hotword-kws.tar.bz2").delete(); new java.io.File(target.getFilesDir(), "hotword-test.pcm").delete(); }
    }
    /** Recorded official keyword, real Android JNI; does not claim live custom-phrase accuracy. */
    private void checkRecordedHotword(ClassLoader loader, android.content.Context isolated) throws Exception {
        java.io.File keywords = new java.io.File(isolated.getFilesDir(), "fixture-keywords.txt");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(keywords)) {
            out.write("▁ L IGHT ▁UP\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        Class<?> wake = loader.loadClass("com.termant.app.OfflineWake");
        Method open = wake.getDeclaredMethod("openSpotter", android.content.Context.class, java.io.File.class); open.setAccessible(true);
        Object spotter = open.invoke(null, isolated, keywords);
        Class<?> spot = spotter.getClass();
        Method create = spot.getMethod("createStream", String.class), ready = null, decode = null, result = null, release = spot.getMethod("release");
        Object stream = create.invoke(spotter, "");
        try {
            Class<?> streamType = stream.getClass();
            ready = spot.getMethod("isReady", streamType); decode = spot.getMethod("decode", streamType); result = spot.getMethod("getResult", streamType);
            Method accept = streamType.getMethod("acceptWaveform", float[].class, int.class);
            byte[] bytes;
            try (java.io.InputStream in = new java.io.FileInputStream(new java.io.File(getTargetContext().getFilesDir(), "hotword-test.pcm"));
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; for (int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n); bytes = out.toByteArray();
            }
            boolean detected = false;
            int samples = bytes.length / 2;
            for (int start = 0; start < samples + 12800; start += 1600) {
                int n = Math.min(1600, samples + 12800 - start); float[] pcm = new float[n];
                for (int i = 0; i < n && start + i < samples; i++) {
                    int pos = (start + i) * 2; pcm[i] = (short)((bytes[pos] & 255) | (bytes[pos+1] << 8)) / 32768f;
                }
                accept.invoke(stream, pcm, 16000);
                while ((Boolean) ready.invoke(spotter, stream)) {
                    decode.invoke(spotter, stream);
                    Object res = result.invoke(spotter, stream);
                    if ("LIGHT UP".equals(res.getClass().getMethod("getKeyword").invoke(res))) detected = true;
                }
            }
            if (!detected) throw new AssertionError("real KWS did not detect recorded LIGHT UP");
        } finally { stream.getClass().getMethod("release").invoke(stream); release.invoke(spotter); keywords.delete(); }
    }

    private static void deleteTestTree(java.io.File file) {
        java.io.File[] children = file.listFiles();
        if (children != null) for (java.io.File child : children) deleteTestTree(child);
        file.delete();
    }

    private void checkSherpaRuntime(ClassLoader loader) throws Exception {
        // JNI and Kotlin classes must load in the installed Android APK. No model/audio used.
        Class.forName("com.k2fsa.sherpa.onnx.OnlineRecognizer", true, loader);
        loader.loadClass("com.k2fsa.sherpa.onnx.OnlineRecognizerConfig").getConstructor().newInstance();
        loader.loadClass("com.k2fsa.sherpa.onnx.OnlineModelConfig").getConstructor().newInstance();
    }

    private boolean checkAndroidNemotron(ClassLoader loader) throws Exception {
        java.io.File ext = getTargetContext().getExternalFilesDir(null);
        if (ext == null) return false;
        java.io.File d = new java.io.File(ext, "nemotron-test");
        java.io.File wav = new java.io.File(d, "sample.pcm");
        if (!wav.isFile()) return false;
        Class<?> transducerType = loader.loadClass("com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig");
        Class<?> modelType = loader.loadClass("com.k2fsa.sherpa.onnx.OnlineModelConfig");
        Class<?> configType = loader.loadClass("com.k2fsa.sherpa.onnx.OnlineRecognizerConfig");
        Class<?> recognizerType = loader.loadClass("com.k2fsa.sherpa.onnx.OnlineRecognizer");
        Class<?> streamType = loader.loadClass("com.k2fsa.sherpa.onnx.OnlineStream");
        Object transducer = transducerType.getConstructor().newInstance();
        transducerType.getMethod("setEncoder", String.class).invoke(transducer, new java.io.File(d, "encoder.int8.onnx").getAbsolutePath());
        transducerType.getMethod("setDecoder", String.class).invoke(transducer, new java.io.File(d, "decoder.int8.onnx").getAbsolutePath());
        transducerType.getMethod("setJoiner", String.class).invoke(transducer, new java.io.File(d, "joiner.int8.onnx").getAbsolutePath());
        Object model = modelType.getConstructor().newInstance();
        modelType.getMethod("setTransducer", transducerType).invoke(model, transducer);
        modelType.getMethod("setTokens", String.class).invoke(model, new java.io.File(d, "tokens.txt").getAbsolutePath());
        modelType.getMethod("setModelType", String.class).invoke(model, "nemo_transducer");
        modelType.getMethod("setNumThreads", int.class).invoke(model, 2);
        Object config = configType.getConstructor().newInstance();
        configType.getMethod("setModelConfig", modelType).invoke(config, model);
        Object recognizer = recognizerType.getConstructor(android.content.res.AssetManager.class, configType).newInstance(null, config);
        Object stream = null;
        try {
            stream = recognizerType.getMethod("createStream", String.class).invoke(recognizer, "");
            streamType.getMethod("setOption", String.class, String.class).invoke(stream, "language", "auto");
            Method accept = streamType.getMethod("acceptWaveform", float[].class, int.class);
            Method ready = recognizerType.getMethod("isReady", streamType);
            Method decode = recognizerType.getMethod("decode", streamType);
            try (java.io.InputStream in = new java.io.FileInputStream(wav)) {
                byte[] bytes = new byte[3200];
                int count;
                while ((count = in.read(bytes)) > 0) {
                    float[] samples = new float[count / 2];
                    for (int i = 0; i < samples.length; i++) {
                        short value = (short) ((bytes[2*i] & 255) | (bytes[2*i+1] << 8));
                        samples[i] = value / 32768f;
                    }
                    accept.invoke(stream, samples, 16000);
                    while ((Boolean) ready.invoke(recognizer, stream)) decode.invoke(recognizer, stream);
                }
            }
            streamType.getMethod("inputFinished").invoke(stream);
            while ((Boolean) ready.invoke(recognizer, stream)) decode.invoke(recognizer, stream);
            Object result = recognizerType.getMethod("getResult", streamType).invoke(recognizer, stream);
            String text = String.valueOf(result.getClass().getMethod("getText").invoke(result)).trim();
            if (text.isEmpty()) throw new AssertionError("Android Nemotron returned no text");
            return true;
        } finally {
            if (stream != null) streamType.getMethod("release").invoke(stream);
            recognizerType.getMethod("release").invoke(recognizer);
        }
    }

    private boolean checkAndroidIndic(ClassLoader loader) throws Exception {
        java.io.File pcm = new java.io.File(getTargetContext().getFilesDir(), "indic-test/sample.pcm");
        if (!pcm.isFile()) return false;
        if (pcm.length() <= 0 || pcm.length() > 2000000 || pcm.length() % 2 != 0)
            throw new AssertionError("invalid Hindi test PCM");
        byte[] bytes = new byte[(int) pcm.length()];
        try (java.io.InputStream in = new java.io.FileInputStream(pcm)) {
            for (int read = 0; read < bytes.length; ) {
                int n = in.read(bytes, read, bytes.length - read);
                if (n < 0) throw new AssertionError("truncated Hindi test PCM");
                read += n;
            }
        }
        short[] audio = new short[bytes.length / 2];
        for (int i = 0; i < audio.length; i++) audio[i] = (short) ((bytes[2*i] & 255) | (bytes[2*i+1] << 8));
        Class<?> factoryType = loader.loadClass("com.termant.app.HindiScreenVoice");
        Constructor<?> constructor = factoryType.getDeclaredConstructor(android.content.Context.class); constructor.setAccessible(true);
        Object factory = constructor.newInstance(getTargetContext());
        Method open = factoryType.getDeclaredMethod("openDecoder"); open.setAccessible(true);
        Object decoder = open.invoke(factory);
        Class<?> decoderType = loader.loadClass("com.termant.app.ScreenVoiceLoop$Decoder");
        Method decode = decoderType.getDeclaredMethod("decode", short[].class); decode.setAccessible(true);
        Method close = decoderType.getDeclaredMethod("close"); close.setAccessible(true);
        try {
            String text = String.valueOf(decode.invoke(decoder, (Object) audio)).trim();
            if (text.length() < 3 || !text.matches("(?s).*[\\u0900-\\u097f].*"))
                throw new AssertionError("Android Hindi model returned no Devanagari text");
            return true;
        } finally {
            java.util.Arrays.fill(audio, (short) 0);
            java.util.Arrays.fill(bytes, (byte) 0);
            close.invoke(decoder);
        }
    }

    private void checkOfflineEngineSelection(ClassLoader loader) throws Exception {
        // Legacy offline preference must not divert the main chat mic.
        Class<?> config = loader.loadClass("com.termant.app.Config");
        Method get = config.getDeclaredMethod("nemotronVoice", android.content.Context.class); get.setAccessible(true);
        Method set = config.getDeclaredMethod("setNemotronVoice", android.content.Context.class, boolean.class); set.setAccessible(true);
        try {
            set.invoke(null, getTargetContext(), true);
            if ((Boolean) get.invoke(null, getTargetContext())) throw new AssertionError("old offline preference re-enabled");
            Class<?> mic = loader.loadClass("com.termant.app.Mic");
            Method create = mic.getDeclaredMethod("create", android.content.Context.class, int.class); create.setAccessible(true);
            Object chosen = create.invoke(null, getTargetContext(), 1000);
            if (!chosen.getClass().getSimpleName().equals("PhoneMic")) throw new AssertionError("old offline engine selected");
        } finally { set.invoke(null, getTargetContext(), false); }
    }

    private void checkLocalRouting(ClassLoader loader) throws Exception {
        Class<?> config = loader.loadClass("com.termant.app.Config");
        Method get = config.getDeclaredMethod("model", android.content.Context.class); get.setAccessible(true);
        Method set = config.getDeclaredMethod("setModel", android.content.Context.class, String.class); set.setAccessible(true);
        Method autoGet = config.getDeclaredMethod("autoSwitch", android.content.Context.class); autoGet.setAccessible(true);
        Method autoSet = config.getDeclaredMethod("setAutoSwitch", android.content.Context.class, boolean.class); autoSet.setAccessible(true);
        Method attempts = config.getDeclaredMethod("attempts", android.content.Context.class); attempts.setAccessible(true);
        android.content.Context c = getTargetContext();
        String old = (String) get.invoke(null, c);
        boolean oldAuto = (Boolean) autoGet.invoke(null, c);
        try {
            set.invoke(null, c, "local/qwen3.5-4b");
            autoSet.invoke(null, c, true);
            java.util.List<?> result = (java.util.List<?>) attempts.invoke(null, c);
            for (Object model : result) if (String.valueOf(model).startsWith("local/"))
                throw new AssertionError("removed local model reappeared: " + result);
        } finally {
            set.invoke(null, c, old);
            autoSet.invoke(null, c, oldAuto);
        }
    }

    private void checkOfflineScreenAction(ClassLoader loader, Object screen) throws Exception {
        // Real Android accessibility path with a synthetic, safe target; no microphone or Vosk.
        Class<?> guardType = loader.loadClass("com.termant.app.ScreenService$PreviewGuard");
        Object guard = Proxy.newProxyInstance(loader, new Class<?>[]{guardType}, (p, m, a) -> true);
        Method tap = screen.getClass().getDeclaredMethod("voiceTap", String.class, String.class, guardType);
        tap.setAccessible(true);
        Method direct = screen.getClass().getDeclaredMethod("tryVoiceNavigation", String.class, guardType);
        direct.setAccessible(true);
        if ((Boolean) direct.invoke(screen, "open Missing fixture item", guard))
            throw new AssertionError("missing target was tapped");
        if ((Boolean) direct.invoke(screen, "open Send", guard))
            throw new AssertionError("unsafe target was tapped");
        Object cancelled = Proxy.newProxyInstance(loader, new Class<?>[]{guardType}, (p, m, a) -> false);
        try { direct.invoke(screen, "open Change screen", cancelled); throw new AssertionError("cancelled direct tap"); }
        catch (java.lang.reflect.InvocationTargetException expected) { }
        // A Hindi session pins the cursor before capturing its screen marker.
        // Exercise the real marker guard during the cursor's move and tap, not
        // merely a guard that always returns true.
        Method pointer = screen.getClass().getDeclaredMethod("voicePointer", boolean.class); pointer.setAccessible(true);
        pointer.invoke(screen, true);
        SystemClock.sleep(600);
        Class<?> hindi = loader.loadClass("com.termant.app.HindiScreenVoice");
        Constructor<?> hindiCtor = hindi.getDeclaredConstructor(android.content.Context.class); hindiCtor.setAccessible(true);
        Object hindiFactory = hindiCtor.newInstance(getTargetContext());
        Method capture = hindi.getDeclaredMethod("captureScreen"); capture.setAccessible(true);
        Class<?> markerType = loader.loadClass("com.termant.app.HindiScreenVoice$Marker");
        Method matches = markerType.getDeclaredMethod("matches", screen.getClass()); matches.setAccessible(true);
        Object marker = null;
        long markerUntil = SystemClock.uptimeMillis() + 6000;
        while (SystemClock.uptimeMillis() < markerUntil) {
            marker = capture.invoke(hindiFactory);
            if (marker != null && (Boolean) matches.invoke(marker, screen)) break;
            marker = null; SystemClock.sleep(150);
        }
        if (marker == null) throw new AssertionError("safe Hindi screen marker unavailable");
        final Object stableMarker = marker;
        Object markerGuard = Proxy.newProxyInstance(loader, new Class<?>[]{guardType},
                (p, m, a) -> matches.invoke(stableMarker, screen));
        if (!(Boolean) direct.invoke(screen, "open Change screen", markerGuard))
            throw new AssertionError("marker-guarded navigation did not tap the fixture");
        long until = SystemClock.uptimeMillis() + 10000;
        boolean changed = false;
        while (SystemClock.uptimeMillis() < until) {
            android.view.accessibility.AccessibilityNodeInfo root = ((android.accessibilityservice.AccessibilityService) screen).getRootInActiveWindow();
            if (root != null && root.findAccessibilityNodeInfosByText("Change screen").isEmpty()) { changed = true; break; }
            SystemClock.sleep(100);
        }
        if (!changed) throw new AssertionError("voice target did not click fixture button");
        if ((Boolean) matches.invoke(marker, screen)) throw new AssertionError("Hindi screen marker survived a screen change");
        pointer.invoke(screen, false);
        try { tap.invoke(screen, "click Send", "Send", guard); throw new AssertionError("unsafe voice target accepted"); }
        catch (java.lang.reflect.InvocationTargetException expected) { }
    }

    private void checkOfflinePlanner(ClassLoader loader, Object screen) throws Exception {
        // Real Android accessibility actions and planner, but scripted model replies: no Qwen weights.
        android.content.Intent i = new android.content.Intent();
        i.setClassName("com.whatsapp", "com.whatsapp.MockWhatsApp");
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        getTargetContext().startActivity(i);
        long until = SystemClock.uptimeMillis() + 10000;
        while (SystemClock.uptimeMillis() < until && !(Boolean) foreground.invoke(screen, "com.whatsapp")) SystemClock.sleep(100);
        if (!(Boolean) foreground.invoke(screen, "com.whatsapp")) throw new AssertionError("mock app did not reopen");
        Class<?> sessionType = loader.loadClass("com.termant.app.OfflineScreenPlanner$Session");
        Class<?> backendType = loader.loadClass("com.termant.app.OfflineScreenPlanner$Backend");
        Class<?> plannerType = loader.loadClass("com.termant.app.OfflineScreenPlanner");
        Constructor<?> ctor = plannerType.getDeclaredConstructor(android.content.Context.class, sessionType, backendType);
        ctor.setAccessible(true);
        Method run = plannerType.getDeclaredMethod("run", String.class); run.setAccessible(true);
        final boolean[] active = {true};
        Object session = Proxy.newProxyInstance(loader, new Class<?>[]{sessionType}, (p, m, args) -> {
            if (m.getName().equals("active")) return active[0];
            return null;
        });
        Object cancelled = Proxy.newProxyInstance(loader, new Class<?>[]{backendType}, (p, m, args) -> {
            active[0] = false;
            return new org.json.JSONObject().put("action", "tap").put("target", "Search");
        });
        Object stoppedPlanner = ctor.newInstance(getTargetContext(), session, cancelled);
        try { run.invoke(stoppedPlanner, "find Tiku"); throw new AssertionError("cancelled planner acted"); }
        catch (java.lang.reflect.InvocationTargetException expected) {
            if (!(expected.getCause() instanceof InterruptedException)) throw expected;
        }
        active[0] = true;
        final int[] step = {0};
        Object scripted = Proxy.newProxyInstance(loader, new Class<?>[]{backendType}, (p, m, args) -> {
            switch (step[0]++) {
                case 0: return new org.json.JSONObject().put("action", "tap").put("target", "Search");
                case 1: return new org.json.JSONObject().put("action", "type").put("target", "Tiku");
                case 2: return new org.json.JSONObject().put("action", "tap").put("target", "Tiku");
                default: return new org.json.JSONObject().put("action", "done");
            }
        });
        Object planner = ctor.newInstance(getTargetContext(), session, scripted);
        String result = String.valueOf(run.invoke(planner, "find Tiku"));
        String text = String.valueOf(describe.invoke(screen, 80));
        if (!result.contains("check the result") || !text.contains("MOCK CHAT OPENED: Tiku"))
            throw new AssertionError("scripted planner failed: " + result + " " + text);
    }

    private void checkCompactTapPlanner(ClassLoader loader, Object screen) throws Exception {
        android.content.Intent i = new android.content.Intent();
        i.setClassName("com.whatsapp", "com.whatsapp.MockWhatsApp");
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        getTargetContext().startActivity(i);
        long until = SystemClock.uptimeMillis() + 10000;
        while (SystemClock.uptimeMillis() < until) {
            if ((Boolean) foreground.invoke(screen, "com.whatsapp") && String.valueOf(describe.invoke(screen, 80)).contains("Search")) break;
            SystemClock.sleep(100);
        }
        Class<?> guardType = loader.loadClass("com.termant.app.ScreenService$PreviewGuard");
        final boolean[] active = {true};
        Object guard = Proxy.newProxyInstance(loader, new Class<?>[]{guardType}, (p, m, a) -> active[0]);
        Class<?> plannerType = loader.loadClass("com.termant.app.SmallTapPlanner");
        Class<?> backendType = loader.loadClass("com.termant.app.SmallTapPlanner$Backend");
        Constructor<?> ctor = plannerType.getDeclaredConstructor(backendType); ctor.setAccessible(true);
        Method run = plannerType.getDeclaredMethod("run", android.content.Context.class, String.class, screen.getClass(), guardType);
        run.setAccessible(true);
        final int[] mode = {0};
        Object backend = Proxy.newProxyInstance(loader, new Class<?>[]{backendType}, (p, m, a) -> {
            org.json.JSONArray items = new org.json.JSONArray(String.valueOf(a[1]));
            if (items.length() > 20) throw new AssertionError("unbounded screen JSON");
            int search = 0;
            for (int n = 0; n < items.length(); n++) {
                org.json.JSONObject item = items.getJSONObject(n);
                if (item.length() != 2 || !item.has("id") || !item.has("label")) throw new AssertionError("unexpected screen data");
                if ("Search".equalsIgnoreCase(item.getString("label"))) search = item.getInt("id");
            }
            if (search == 0) throw new AssertionError("search missing from screen JSON");
            if (mode[0] == 0) return new org.json.JSONObject().put("tap", 999);
            if (mode[0] == 1) return new org.json.JSONObject().put("tap", search).put("extra", "not allowed");
            if (mode[0] == 2) { active[0] = false; return new org.json.JSONObject().put("tap", search); }
            return new org.json.JSONObject().put("tap", search);
        });
        Object planner = ctor.newInstance(backend);
        if ((Boolean) run.invoke(planner, getTargetContext(), "find Tiku", screen, guard)) throw new AssertionError("bad index accepted");
        mode[0] = 1;
        if ((Boolean) run.invoke(planner, getTargetContext(), "find Tiku", screen, guard)) throw new AssertionError("extra action accepted");
        mode[0] = 2;
        if ((Boolean) run.invoke(planner, getTargetContext(), "find Tiku", screen, guard)) throw new AssertionError("cancelled action accepted");
        active[0] = true; mode[0] = 3;
        if ((Boolean) run.invoke(planner, getTargetContext(), "delete Tiku", screen, guard)) throw new AssertionError("dangerous task accepted");
        if (!(Boolean) run.invoke(planner, getTargetContext(), "find Tiku", screen, guard)) throw new AssertionError("safe search was not tapped");
        until = SystemClock.uptimeMillis() + 5000;
        String view = "";
        while (SystemClock.uptimeMillis() < until) {
            view = String.valueOf(describe.invoke(screen, 80));
            if (!view.contains("[button] \"Search\"")) break;
            SystemClock.sleep(100);
        }
        if (view.contains("[button] \"Search\"")) throw new AssertionError("mock search did not open");
    }

    private void checkLocalLoopbackPlanner(ClassLoader loader, Object screen) throws Exception {
        // Exercise the real /health and OpenAI-compatible loopback client against a fake model.
        // Sparse placeholder files satisfy installation checks; no real weights or AI are used.
        android.content.Context c = getTargetContext();
        java.io.File root = new java.io.File(c.getFilesDir(), "rootfs");
        java.io.File weights = new java.io.File(root, "root/models/Huihui-Qwen3.5-4B-abliterated.Q4_K_M.gguf");
        java.io.File server = new java.io.File(root, "opt/llama.cpp/build/bin/llama-server");
        if (weights.exists() || server.exists()) throw new AssertionError("fixture must not overwrite a model");
        Class<?> local = loader.loadClass("com.termant.app.LocalModel");
        java.lang.reflect.Field stateField = local.getDeclaredField("state"); stateField.setAccessible(true);
        int oldState = stateField.getInt(null);
        android.content.SharedPreferences prefs = c.getSharedPreferences("termant", 0);
        int oldPref = prefs.getInt("local_state", 0);
        try {
            if (!weights.getParentFile().mkdirs() && !weights.getParentFile().isDirectory()) throw new AssertionError("model folder");
            if (!server.getParentFile().mkdirs() && !server.getParentFile().isDirectory()) throw new AssertionError("server folder");
            try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(weights, "rw")) { f.setLength(2707514944L); }
            if (!server.createNewFile()) throw new AssertionError("server file");
            stateField.setInt(null, 2);
            prefs.edit().putInt("local_state", 2).commit();
            android.content.Intent i = new android.content.Intent();
            i.setClassName("com.whatsapp", "com.whatsapp.MockWhatsApp");
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
            c.startActivity(i);
            long until = SystemClock.uptimeMillis() + 15000;
            String fresh = "";
            while (SystemClock.uptimeMillis() < until) {
                if ((Boolean) foreground.invoke(screen, "com.whatsapp")) {
                    fresh = String.valueOf(describe.invoke(screen, 80));
                    if (fresh.toLowerCase(java.util.Locale.ROOT).contains("\"search\"") && !fresh.contains("MOCK CHAT OPENED")) break;
                }
                SystemClock.sleep(200);
            }
            if (!fresh.toLowerCase(java.util.Locale.ROOT).contains("\"search\"") || fresh.contains("MOCK CHAT OPENED"))
                throw new AssertionError("mock app did not return to search: " + fresh);
            Class<?> sessionType = loader.loadClass("com.termant.app.OfflineScreenPlanner$Session");
            Class<?> plannerType = loader.loadClass("com.termant.app.OfflineScreenPlanner");
            Object session = Proxy.newProxyInstance(loader, new Class<?>[]{sessionType}, (p, m, args) -> {
                if (m.getName().equals("active")) return true;
                return null;
            });
            Constructor<?> ctor = plannerType.getDeclaredConstructor(android.content.Context.class, sessionType); ctor.setAccessible(true);
            Method run = plannerType.getDeclaredMethod("run", String.class); run.setAccessible(true);
            String result = String.valueOf(run.invoke(ctor.newInstance(c, session), "find Tiku"));
            String screenText = String.valueOf(describe.invoke(screen, 80));
            if (!result.contains("check the result") || !screenText.contains("MOCK CHAT OPENED: Tiku"))
                throw new AssertionError("fake loopback planner failed: " + result + " " + screenText);
        } finally {
            stateField.setInt(null, oldState);
            prefs.edit().putInt("local_state", oldPref).commit();
            weights.delete(); server.delete();
        }
    }

    private void checkReplyAudio(ClassLoader loader) throws Exception {
        Class<?> voice = loader.loadClass("com.termant.app.ReplySpeech");
        Method start = voice.getDeclaredMethod("start", android.content.Context.class, Object.class, String.class, String.class); start.setAccessible(true);
        Method state = voice.getDeclaredMethod("state", Object.class); state.setAccessible(true);
        Method toggle = voice.getDeclaredMethod("toggle", Object.class); toggle.setAccessible(true);
        Method stop = voice.getDeclaredMethod("stop"); stop.setAccessible(true);
        Object message = new Object();
        runOnMainSync(() -> invokeStatic(start, getTargetContext(), message, "fixture voice", "gf"));
        if (!"PROCESSING".equals(String.valueOf(state.invoke(null, message)))) throw new AssertionError("missing preparing state");
        waitState(state, message, "PLAYING", 8000);
        runOnMainSync(() -> invokeStatic(toggle, message));
        waitState(state, message, "PAUSED", 2000);
        SystemClock.sleep(400);
        if (!"PAUSED".equals(String.valueOf(state.invoke(null, message)))) throw new AssertionError("pause did not persist");
        runOnMainSync(() -> invokeStatic(toggle, message));
        waitState(state, message, "PLAYING", 2000);
        waitState(state, message, "IDLE", 8000);
        runOnMainSync(() -> invokeStatic(start, getTargetContext(), message, "fixture voice", "ultron"));
        waitState(state, message, "PLAYING", 8000);
        runOnMainSync(() -> invokeStatic(stop));
        waitState(state, message, "IDLE", 2000);
        // A missing cloud key falls back to the installed mock phone TTS.
        runOnMainSync(() -> invokeStatic(start, getTargetContext(), message, "fixture no key", "gf"));
        waitState(state, message, "PLAYING", 15000);
        runOnMainSync(() -> invokeStatic(toggle, message));
        waitState(state, message, "PAUSED", 2000);
        runOnMainSync(() -> invokeStatic(toggle, message));
        waitState(state, message, "PLAYING", 2000);
        runOnMainSync(() -> invokeStatic(stop));
        waitState(state, message, "IDLE", 2000);
        runOnMainSync(() -> invokeStatic(start, getTargetContext(), message, "fixture error", "gf"));
        waitState(state, message, "IDLE", 8000);
    }

    /** A synthetic spoken turn starts the same reply player once; no live speech input. */
    private void checkAutoSpokenReply(ClassLoader loader) throws Exception {
        Class<?> serviceType = loader.loadClass("com.termant.app.TermService");
        Method get = serviceType.getDeclaredMethod("get"); get.setAccessible(true);
        Object service = get.invoke(null);
        java.lang.reflect.Field chatField = serviceType.getDeclaredField("chat"); chatField.setAccessible(true);
        Object chat = chatField.get(service);
        Class<?> chatType = loader.loadClass("com.termant.app.Chat");
        Method onScreen = chatType.getDeclaredMethod("onScreen"); onScreen.setAccessible(true);
        Object conversation = onScreen.invoke(chat);
        Class<?> convType = loader.loadClass("com.termant.app.Conversation");
        java.lang.reflect.Field busy = convType.getDeclaredField("busy"); busy.setAccessible(true);
        Method messages = convType.getDeclaredMethod("messages"); messages.setAccessible(true);
        Method chatIdMethod = convType.getDeclaredMethod("id"); chatIdMethod.setAccessible(true);
        Object chatId = chatIdMethod.invoke(conversation);
        @SuppressWarnings("unchecked") java.util.List<Object> list = (java.util.List<Object>) messages.invoke(conversation);
        Class<?> msgType = loader.loadClass("com.termant.app.Chat$Message");
        Constructor<?> ctor = msgType.getDeclaredConstructor(); ctor.setAccessible(true);
        java.lang.reflect.Field spoken = msgType.getDeclaredField("spokenRequest"); spoken.setAccessible(true);
        java.lang.reflect.Field text = msgType.getDeclaredField("text"); text.setAccessible(true);
        java.lang.reflect.Field activityVisible = loader.loadClass("com.termant.app.MainActivity").getDeclaredField("onScreen");
        activityVisible.setAccessible(true);
        java.lang.reflect.Field mic = serviceType.getDeclaredField("micHeldByOther"); mic.setAccessible(true);
        java.lang.reflect.Field call = loader.loadClass("com.termant.app.CallActivity").getDeclaredField("callLive"); call.setAccessible(true);
        java.lang.reflect.Field callVisible = loader.loadClass("com.termant.app.CallActivity").getDeclaredField("callScreenVisible"); callVisible.setAccessible(true);
        java.lang.reflect.Field seen = serviceType.getDeclaredField("seenWorking"); seen.setAccessible(true);
        java.lang.reflect.Field read = serviceType.getDeclaredField("readSoFar"); read.setAccessible(true);
        @SuppressWarnings("unchecked") java.util.Map<Object,Object> seenMap = (java.util.Map<Object,Object>) seen.get(service);
        @SuppressWarnings("unchecked") java.util.Map<Object,Object> readMap = (java.util.Map<Object,Object>) read.get(service);
        java.util.Map<Object,Object> oldSeen = new java.util.HashMap<>(seenMap), oldRead = new java.util.HashMap<>(readMap);
        boolean wasBusy = busy.getBoolean(conversation), wasVisible = activityVisible.getBoolean(null);
        boolean oldMic = mic.getBoolean(service), oldCall = call.getBoolean(null), oldCallVisible = callVisible.getBoolean(null);
        Method finished = serviceType.getDeclaredMethod("speakFinished"); finished.setAccessible(true);
        Class<?> speech = loader.loadClass("com.termant.app.ReplySpeech");
        Method state = speech.getDeclaredMethod("state", Object.class); state.setAccessible(true);
        Method stop = speech.getDeclaredMethod("stop"); stop.setAccessible(true);
        Object message = ctor.newInstance(); text.set(message, "नमस्ते hello"); spoken.setBoolean(message, true);
        try {
            runOnMainSync(() -> {
                try {
                    activityVisible.setBoolean(null, true); call.setBoolean(null, false); callVisible.setBoolean(null, false);
                    mic.setBoolean(service, false); list.add(message); readMap.clear(); seenMap.clear();
                    readMap.put(chatId, 100000); // stale index after a chat clear must not suppress voice
                    busy.setBoolean(conversation, true); finished.invoke(service);
                    busy.setBoolean(conversation, false); finished.invoke(service);
                    if (spoken.getBoolean(message) || "IDLE".equals(String.valueOf(state.invoke(null, message))))
                        throw new AssertionError("spoken answer did not start reply playback once");
                    finished.invoke(service);
                    stop.invoke(null);
                } catch (Exception e) { throw new RuntimeException(e); }
            });
        } finally {
            runOnMainSync(() -> {
                try {
                    stop.invoke(null); list.remove(message); busy.setBoolean(conversation, wasBusy);
                    activityVisible.setBoolean(null, wasVisible); mic.setBoolean(service, oldMic);
                    call.setBoolean(null, oldCall); callVisible.setBoolean(null, oldCallVisible);
                    seenMap.clear(); seenMap.putAll(oldSeen); readMap.clear(); readMap.putAll(oldRead);
                } catch (Exception e) { throw new RuntimeException(e); }
            });
        }
    }

    /** Start speech before completion, then stop without replaying a partial response. */
    private void checkStreamingReply(ClassLoader loader) throws Exception {
        Class<?> serviceType = loader.loadClass("com.termant.app.TermService");
        Method get = serviceType.getDeclaredMethod("get"); get.setAccessible(true);
        Object service = get.invoke(null);
        java.lang.reflect.Field chatField = serviceType.getDeclaredField("chat"); chatField.setAccessible(true);
        Object chat = chatField.get(service);
        Method onScreen = chat.getClass().getDeclaredMethod("onScreen"); onScreen.setAccessible(true);
        Object conversation = onScreen.invoke(chat);
        Class<?> conv = conversation.getClass();
        java.lang.reflect.Field busy = conv.getDeclaredField("busy"); busy.setAccessible(true);
        Method messages = conv.getDeclaredMethod("messages"); messages.setAccessible(true);
        @SuppressWarnings("unchecked") java.util.List<Object> list = (java.util.List<Object>) messages.invoke(conversation);
        Class<?> msg = loader.loadClass("com.termant.app.Chat$Message");
        Constructor<?> ctor = msg.getDeclaredConstructor(); ctor.setAccessible(true);
        java.lang.reflect.Field text = msg.getDeclaredField("text"); text.setAccessible(true);
        java.lang.reflect.Field spoken = msg.getDeclaredField("spokenRequest"); spoken.setAccessible(true);
        java.lang.reflect.Field cancelled = msg.getDeclaredField("streamingVoiceCancelled"); cancelled.setAccessible(true);
        java.lang.reflect.Field visible = loader.loadClass("com.termant.app.MainActivity").getDeclaredField("onScreen"); visible.setAccessible(true);
        java.lang.reflect.Field mic = serviceType.getDeclaredField("micHeldByOther"); mic.setAccessible(true);
        Class<?> callType = loader.loadClass("com.termant.app.CallActivity");
        java.lang.reflect.Field call = callType.getDeclaredField("callLive"); call.setAccessible(true);
        java.lang.reflect.Field callVisible = callType.getDeclaredField("callScreenVisible"); callVisible.setAccessible(true);
        java.lang.reflect.Field seen = serviceType.getDeclaredField("seenWorking"); seen.setAccessible(true);
        java.lang.reflect.Field read = serviceType.getDeclaredField("readSoFar"); read.setAccessible(true);
        @SuppressWarnings("unchecked") java.util.Map<Object,Object> seenMap = (java.util.Map<Object,Object>) seen.get(service);
        @SuppressWarnings("unchecked") java.util.Map<Object,Object> readMap = (java.util.Map<Object,Object>) read.get(service);
        java.util.Map<Object,Object> oldSeen = new java.util.HashMap<>(seenMap), oldRead = new java.util.HashMap<>(readMap);
        boolean wasBusy = busy.getBoolean(conversation), wasVisible = visible.getBoolean(null);
        boolean oldMic = mic.getBoolean(service), oldCall = call.getBoolean(null), oldCallVisible = callVisible.getBoolean(null);
        Method observe = serviceType.getDeclaredMethod("speakFinished"); observe.setAccessible(true);
        Method changed = chat.getClass().getDeclaredMethod("changed"); changed.setAccessible(true);
        Class<?> streamer = loader.loadClass("com.termant.app.StreamingReplyVoice");
        java.lang.reflect.Field current = streamer.getDeclaredField("current"); current.setAccessible(true);
        java.lang.reflect.Field submitted = loader.loadClass("com.termant.app.StreamingReplyVoice$Session").getDeclaredField("submitted"); submitted.setAccessible(true);
        Method stop = loader.loadClass("com.termant.app.Speak").getDeclaredMethod("stop"); stop.setAccessible(true);
        Class<?> playback = loader.loadClass("com.termant.app.ReplySpeech");
        Method state = playback.getDeclaredMethod("state", Object.class); state.setAccessible(true);
        Object message = ctor.newInstance();
        try {
            runOnMainSync(() -> {
                try {
                    visible.setBoolean(null, true); call.setBoolean(null, false); callVisible.setBoolean(null, false); mic.setBoolean(service, false);
                    list.add(message); seenMap.clear(); readMap.clear(); busy.setBoolean(conversation, true);
                    spoken.setBoolean(message, true); text.set(message, "Hello there, this is the first sentence."); changed.invoke(chat);
                    if (current.get(null) == null || !busy.getBoolean(conversation))
                        throw new AssertionError("first displayed update did not start streaming while busy");
                    text.set(message, "Hello there, this is the first sentence. More words are still arriving"); changed.invoke(chat);
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            final boolean[] started = {false};
            long until = SystemClock.uptimeMillis() + 15000;
            while (!started[0] && SystemClock.uptimeMillis() < until) {
                runOnMainSync(() -> {
                    try { Object s = current.get(null); started[0] = s != null && submitted.getBoolean(s) && busy.getBoolean(conversation); }
                    catch (Exception e) { throw new RuntimeException(e); }
                });
                if (!started[0]) SystemClock.sleep(100);
            }
            if (!started[0]) throw new AssertionError("speech was not submitted while the reply was still streaming");
            runOnMainSync(() -> {
                try {
                    stop.invoke(null);
                    if (!cancelled.getBoolean(message)) throw new AssertionError("stopped streaming reply not cancelled");
                    text.set(message, "Hello there, this is the first sentence. More words are still arriving and now finished.");
                    observe.invoke(service);
                    busy.setBoolean(conversation, false); observe.invoke(service);
                    if (current.get(null) != null || !"IDLE".equals(String.valueOf(state.invoke(null, message))))
                        throw new AssertionError("stopped streaming reply restarted at completion");
                } catch (Exception e) { throw new RuntimeException(e); }
            });
        } finally {
            runOnMainSync(() -> {
                try {
                    stop.invoke(null); list.remove(message); busy.setBoolean(conversation, wasBusy);
                    visible.setBoolean(null, wasVisible); mic.setBoolean(service, oldMic);
                    call.setBoolean(null, oldCall); callVisible.setBoolean(null, oldCallVisible);
                    seenMap.clear(); seenMap.putAll(oldSeen); readMap.clear(); readMap.putAll(oldRead);
                } catch (Exception e) { throw new RuntimeException(e); }
            });
        }
    }

    /** A tool update, preceding words, and final words enter one queue in order. */
    private void checkSpokenProgress(ClassLoader loader) throws Exception {
        Class<?> serviceType = loader.loadClass("com.termant.app.TermService");
        Method get = serviceType.getDeclaredMethod("get"); get.setAccessible(true);
        Object service = get.invoke(null);
        java.lang.reflect.Field chatField = serviceType.getDeclaredField("chat"); chatField.setAccessible(true);
        Object chat = chatField.get(service);
        Method onScreen = chat.getClass().getDeclaredMethod("onScreen"); onScreen.setAccessible(true);
        Object conversation = onScreen.invoke(chat);
        java.lang.reflect.Field busy = conversation.getClass().getDeclaredField("busy"); busy.setAccessible(true);
        Method messages = conversation.getClass().getDeclaredMethod("messages"); messages.setAccessible(true);
        @SuppressWarnings("unchecked") java.util.List<Object> list = (java.util.List<Object>) messages.invoke(conversation);
        Class<?> msg = loader.loadClass("com.termant.app.Chat$Message");
        Constructor<?> ctor = msg.getDeclaredConstructor(); ctor.setAccessible(true);
        java.lang.reflect.Field text = msg.getDeclaredField("text"); text.setAccessible(true);
        java.lang.reflect.Field spoken = msg.getDeclaredField("spokenRequest"); spoken.setAccessible(true);
        java.lang.reflect.Field progress = msg.getDeclaredField("progress"); progress.setAccessible(true);
        java.lang.reflect.Field visible = loader.loadClass("com.termant.app.MainActivity").getDeclaredField("onScreen"); visible.setAccessible(true);
        java.lang.reflect.Field mic = serviceType.getDeclaredField("micHeldByOther"); mic.setAccessible(true);
        Class<?> callType = loader.loadClass("com.termant.app.CallActivity");
        java.lang.reflect.Field call = callType.getDeclaredField("callLive"); call.setAccessible(true);
        java.lang.reflect.Field callVisible = callType.getDeclaredField("callScreenVisible"); callVisible.setAccessible(true);
        java.lang.reflect.Field seen = serviceType.getDeclaredField("seenWorking"); seen.setAccessible(true);
        java.lang.reflect.Field read = serviceType.getDeclaredField("readSoFar"); read.setAccessible(true);
        @SuppressWarnings("unchecked") java.util.Map<Object,Object> seenMap = (java.util.Map<Object,Object>) seen.get(service);
        @SuppressWarnings("unchecked") java.util.Map<Object,Object> readMap = (java.util.Map<Object,Object>) read.get(service);
        java.util.Map<Object,Object> oldSeen = new java.util.HashMap<>(seenMap), oldRead = new java.util.HashMap<>(readMap);
        boolean oldBusy = busy.getBoolean(conversation), oldVisible = visible.getBoolean(null), oldMic = mic.getBoolean(service);
        boolean oldCall = call.getBoolean(null), oldCallVisible = callVisible.getBoolean(null);
        Method observe = serviceType.getDeclaredMethod("speakFinished"); observe.setAccessible(true);
        Method stop = loader.loadClass("com.termant.app.Speak").getDeclaredMethod("stop"); stop.setAccessible(true);
        Class<?> stream = loader.loadClass("com.termant.app.StreamingReplyVoice");
        java.lang.reflect.Field current = stream.getDeclaredField("current"); current.setAccessible(true);
        java.lang.reflect.Field pending = loader.loadClass("com.termant.app.StreamingReplyVoice$Session").getDeclaredField("pending"); pending.setAccessible(true);
        Object message = ctor.newInstance();
        final Throwable[] error = {null};
        runOnMainSync(() -> {
            try {
                visible.setBoolean(null, true); call.setBoolean(null, false); callVisible.setBoolean(null, false); mic.setBoolean(service, false);
                list.add(message); seenMap.clear(); readMap.clear(); busy.setBoolean(conversation, true); spoken.setBoolean(message, true);
                @SuppressWarnings("unchecked") java.util.List<String> updates = (java.util.List<String>) progress.get(message);
                updates.add("Searching the web"); observe.invoke(service);
                Object session = current.get(null);
                if (session != null) throw new AssertionError("activity labels started voice");
                text.set(message, "Ruko, main check kar rahi hoon. "); observe.invoke(service);
                session = current.get(null);
                if (session == null) throw new AssertionError("answer did not start voice");
                updates.add("Looking at the result"); observe.invoke(service); observe.invoke(service);
                text.set(message, "Ruko, main check kar rahi hoon. \n\nYeh raha jawab.");
                busy.setBoolean(conversation, false); observe.invoke(service);
                @SuppressWarnings("unchecked") java.util.List<String> queued = (java.util.List<String>) pending.get(session);
                java.util.List<String> expected = java.util.Arrays.asList("Ruko, main check kar rahi hoon.", "Yeh raha jawab.");
                if (!queued.equals(expected)) throw new AssertionError("ordered queue: " + queued);
            } catch (Throwable e) { error[0] = e; }
            finally {
                try {
                    stop.invoke(null); list.remove(message); busy.setBoolean(conversation, oldBusy);
                    visible.setBoolean(null, oldVisible); mic.setBoolean(service, oldMic);
                    call.setBoolean(null, oldCall); callVisible.setBoolean(null, oldCallVisible);
                    seenMap.clear(); seenMap.putAll(oldSeen); readMap.clear(); readMap.putAll(oldRead);
                } catch (Exception e) { error[0] = e; }
            }
        });
        if (error[0] != null) throw new AssertionError("spoken progress", error[0]);
    }

    /** Real Supertonic JNI and model on the emulator; fixed text, no cloud. */
    private void checkAndroidOfflineReply(ClassLoader loader) throws Exception {
        Class<?> model = loader.loadClass("com.termant.app.OfflineReplyModel");
        Method install = model.getDeclaredMethod("install", android.content.Context.class, java.io.InputStream.class);
        install.setAccessible(true);
        try {
            install.invoke(null, getTargetContext(), new java.io.ByteArrayInputStream(new byte[]{1, 2, 3}));
            throw new AssertionError("corrupt reply archive was accepted");
        } catch (java.lang.reflect.InvocationTargetException expected) {
            if (!(expected.getCause() instanceof java.io.IOException)) throw expected;
        }
        java.io.File[] afterBad = getTargetContext().getFilesDir().listFiles();
        if (afterBad != null) for (java.io.File f : afterBad)
            if (f.getName().startsWith("reply-model-")) throw new AssertionError("failed model download left staging files");
        java.io.File archive = new java.io.File(getTargetContext().getFilesDir(), "model.tar.bz2");
        try (java.io.InputStream in = new java.io.FileInputStream(archive)) {
            install.invoke(null, getTargetContext(), in);
        } finally {
            if (!archive.delete()) throw new AssertionError("test archive cleanup failed");
        }
        Class<?> type = loader.loadClass("com.termant.app.OfflineReplyVoice");
        Class<?> guard = loader.loadClass("com.termant.app.OfflineReplyVoice$Guard");
        Method synthesize = type.getDeclaredMethod("synthesize", android.content.Context.class, String.class, String.class, guard);
        synthesize.setAccessible(true);
        Object cancelled = Proxy.newProxyInstance(loader, new Class<?>[]{guard}, (p, m, a) -> false);
        try {
            synthesize.invoke(null, getTargetContext(), "नमस्ते", "gf", cancelled);
            throw new AssertionError("cancelled offline voice ran");
        } catch (java.lang.reflect.InvocationTargetException expected) {
            if (!(expected.getCause() instanceof InterruptedException)) throw expected;
        }
        Object current = Proxy.newProxyInstance(loader, new Class<?>[]{guard}, (p, m, a) -> true);
        Method prewarm = type.getDeclaredMethod("prewarm", android.content.Context.class); prewarm.setAccessible(true);
        Method evict = type.getDeclaredMethod("evict"); evict.setAccessible(true);
        java.lang.reflect.Field cached = type.getDeclaredField("cached"); cached.setAccessible(true);
        java.io.File file = null;
        try {
            prewarm.invoke(null, getTargetContext());
            long until = SystemClock.uptimeMillis() + 180000;
            while (cached.get(null) == null && SystemClock.uptimeMillis() < until) SystemClock.sleep(100);
            Object warm = cached.get(null);
            if (warm == null) throw new AssertionError("Supertonic did not preload");
            file = (java.io.File) synthesize.invoke(null, getTargetContext(), "नमस्ते, आपका message तैयार है।", "gf", current);
            if (cached.get(null) != warm) throw new AssertionError("synthesis did not reuse preloaded Supertonic");
            if (file.length() <= 1024) throw new AssertionError("offline reply audio empty");
            try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
                byte[] header = new byte[12];
                if (in.read(header) != header.length || header[0] != 'R' || header[1] != 'I' || header[2] != 'F' || header[3] != 'F' || header[8] != 'W')
                    throw new AssertionError("offline reply is not WAV");
            }
            // The first real Supertonic phrase must play before the reply finishes.
            checkStreamingSupertonic(loader);
            // Exercise the actual Listen playback path, including pause/resume.
            // The unique persona also lets the host assert no fake-cloud request.
            Class<?> speech = loader.loadClass("com.termant.app.ReplySpeech");
            Method start = speech.getDeclaredMethod("start", android.content.Context.class, Object.class, String.class, String.class); start.setAccessible(true);
            Method state = speech.getDeclaredMethod("state", Object.class); state.setAccessible(true);
            Method toggle = speech.getDeclaredMethod("toggle", Object.class); toggle.setAccessible(true);
            Method stop = speech.getDeclaredMethod("stop"); stop.setAccessible(true);
            Object message = new Object();
            runOnMainSync(() -> invokeStatic(start, getTargetContext(), message, "नमस्ते, आपका message तैयार है।", "manager"));
            waitState(state, message, "PLAYING", 180000);
            runOnMainSync(() -> invokeStatic(toggle, message));
            waitState(state, message, "PAUSED", 2000);
            runOnMainSync(() -> invokeStatic(toggle, message));
            waitState(state, message, "PLAYING", 2000);
            runOnMainSync(() -> invokeStatic(stop));
            waitState(state, message, "IDLE", 2000);
            android.util.Log.i("Termant", "android offline reply real model PASS (synthetic mixed-script text)");
        } finally {
            evict.invoke(null);
            long until = SystemClock.uptimeMillis() + 180000;
            while (cached.get(null) != null && SystemClock.uptimeMillis() < until) SystemClock.sleep(100);
            if (cached.get(null) != null) throw new AssertionError("Supertonic cache survived eviction");
            if (file != null) file.delete();
            java.io.File dir = new java.io.File(getTargetContext().getFilesDir(), "reply-supertonic-3-int8");
            java.io.File[] files = dir.listFiles();
            if (files != null) for (java.io.File f : files) if (!f.delete()) throw new AssertionError("model cleanup failed");
            if (!dir.delete()) throw new AssertionError("model directory cleanup failed");
        }
    }

    /** Real model/JNI, synthetic text. No network, microphone, or voice-quality claim. */
    private void checkStreamingSupertonic(ClassLoader loader) throws Exception {
        Class<?> voice = loader.loadClass("com.termant.app.StreamingReplyVoice");
        Class<?> sessionType = loader.loadClass("com.termant.app.StreamingReplyVoice$Session");
        Class<?> msgType = loader.loadClass("com.termant.app.Chat$Message");
        Constructor<?> make = msgType.getDeclaredConstructor(); make.setAccessible(true);
        java.lang.reflect.Field persona = msgType.getDeclaredField("persona"); persona.setAccessible(true);
        java.lang.reflect.Field cancelled = msgType.getDeclaredField("streamingVoiceCancelled"); cancelled.setAccessible(true);
        java.lang.reflect.Field current = voice.getDeclaredField("current"); current.setAccessible(true);
        java.lang.reflect.Field offline = sessionType.getDeclaredField("offlineMode"); offline.setAccessible(true);
        java.lang.reflect.Field failed = sessionType.getDeclaredField("failed"); failed.setAccessible(true);
        java.lang.reflect.Field played = sessionType.getDeclaredField("offlinePlayed"); played.setAccessible(true);
        java.lang.reflect.Field worker = sessionType.getDeclaredField("offlineWorker"); worker.setAccessible(true);
        Method start = voice.getDeclaredMethod("start", android.content.Context.class, msgType, boolean.class); start.setAccessible(true);
        Method add = voice.getDeclaredMethod("add", msgType, java.util.List.class); add.setAccessible(true);
        Method finish = voice.getDeclaredMethod("finish", msgType, String.class); finish.setAccessible(true);
        Method stop = voice.getDeclaredMethod("stop"); stop.setAccessible(true);
        Object message = make.newInstance(); persona.set(message, "manager");
        final Object[] session = {null};
        try {
            runOnMainSync(() -> {
                try {
                    start.invoke(null, getTargetContext(), message, true);
                    session[0] = current.get(null);
                    if (session[0] == null || !offline.getBoolean(session[0])) throw new AssertionError("installed Supertonic not selected");
                    add.invoke(null, message, java.util.Arrays.asList("नमस्ते, यह पहला वाक्य है।"));
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            final boolean[] firstPlayed = {false}, broken = {false};
            long deadline = SystemClock.uptimeMillis() + 180000;
            while (!firstPlayed[0] && !broken[0] && SystemClock.uptimeMillis() < deadline) {
                runOnMainSync(() -> {
                    try {
                        broken[0] = current.get(null) != session[0] || failed.getBoolean(session[0]);
                        firstPlayed[0] = played.getInt(session[0]) >= 1;
                    } catch (Exception e) { throw new RuntimeException(e); }
                });
                if (!firstPlayed[0] && !broken[0]) SystemClock.sleep(100);
            }
            if (!firstPlayed[0]) throw new AssertionError("Supertonic did not start before final text");
            runOnMainSync(() -> {
                try {
                    add.invoke(null, message, java.util.Arrays.asList("यह दूसरा वाक्य है।"));
                    finish.invoke(null, message, "नमस्ते, यह पहला वाक्य है। यह दूसरा वाक्य है।");
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            final boolean[] done = {false};
            deadline = SystemClock.uptimeMillis() + 180000;
            while (!done[0] && SystemClock.uptimeMillis() < deadline) {
                runOnMainSync(() -> {
                    try { done[0] = current.get(null) != session[0]; }
                    catch (Exception e) { throw new RuntimeException(e); }
                });
                if (!done[0]) SystemClock.sleep(100);
            }
            if (!done[0] || played.getInt(session[0]) != 2 || cancelled.getBoolean(message))
                throw new AssertionError("Supertonic phrase queue did not finish in two parts");
            // An early stop invalidates the worker and must not resurrect playback.
            Object stopped = make.newInstance(); persona.set(stopped, "manager");
            runOnMainSync(() -> {
                try {
                    start.invoke(null, getTargetContext(), stopped, true);
                    session[0] = current.get(null);
                    add.invoke(null, stopped, java.util.Arrays.asList("यह रोका हुआ वाक्य है।"));
                    stop.invoke(null);
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            Thread running = (Thread) worker.get(session[0]);
            if (running != null) running.join(180000);
            if ((running != null && running.isAlive()) || !cancelled.getBoolean(stopped) || current.get(null) != null)
                throw new AssertionError("stopped Supertonic worker survived");
            // A replacement cancels its predecessor; late callbacks for the old
            // message cannot enqueue into or finish the new session.
            Object oldMessage = make.newInstance(); persona.set(oldMessage, "manager");
            Object newMessage = make.newInstance(); persona.set(newMessage, "manager");
            runOnMainSync(() -> {
                try {
                    start.invoke(null, getTargetContext(), oldMessage, true);
                    Object oldSession = current.get(null);
                    start.invoke(null, getTargetContext(), newMessage, true);
                    Object replacement = current.get(null);
                    if (replacement == null || replacement == oldSession || !cancelled.getBoolean(oldMessage))
                        throw new AssertionError("prior session was not replaced and cancelled");
                    add.invoke(null, oldMessage, java.util.Arrays.asList("late old message"));
                    finish.invoke(null, oldMessage, "late old message");
                    if (current.get(null) != replacement) throw new AssertionError("old callback affected replacement");
                    stop.invoke(null);
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            android.util.Log.i("Termant", "streaming Supertonic real model PASS (synthetic phrases)");
        } finally { runOnMainSync(() -> invokeStatic(stop)); }
    }

    private void waitState(Method state, Object message, String want, long millis) throws Exception {
        long until = SystemClock.uptimeMillis() + millis;
        String actual = "";
        do {
            actual = String.valueOf(state.invoke(null, message));
            if (want.equals(actual)) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError("wanted " + want + " but was " + actual);
    }

    private void invokeStatic(Method m, Object... args) {
        try { m.invoke(null, args); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private void invoke(Method m, Object... args) {
        try { m.invoke(preview, args); } catch (Exception e) { throw new RuntimeException(e); }
    }
}
