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

    @Override public void onCreate(Bundle b) { super.onCreate(b); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            ClassLoader loader = getTargetContext().getClassLoader();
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
            runOnMainSync(() -> invoke(finish, 1, "व्हाट्सएप पे टिकू को मैसेज करो"));
            runOnMainSync(() -> invoke(cancel));
            result.putString("stream", "\npreview=PASS (synthetic partials; mock WhatsApp; no message sent)\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable e) {
            result.putString("stream", "\npreview=FAIL " + e + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void invoke(Method m, Object... args) {
        try { m.invoke(preview, args); } catch (Exception e) { throw new RuntimeException(e); }
    }
}
