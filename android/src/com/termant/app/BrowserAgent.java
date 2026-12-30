package com.termant.app;

import android.os.Handler;
import android.os.Looper;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Best-effort single-user routing only: turn IDs are not an OS security boundary. */
final class BrowserAgent {
    private static final class Owner {
        final String id; final Chat chat;
        Owner(String id, Chat chat) { this.id = id; this.chat = chat; }
    }
    private static final Map<String, Owner> TURNS = new ConcurrentHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    static void register(String turn, String id, Chat chat) { TURNS.put(turn, new Owner(id, chat)); }
    static void unregister(String turn) { if (turn != null) TURNS.remove(turn); }
    static boolean active(String turn, String id, Chat chat) {
        Owner owner = TURNS.get(turn);
        return owner != null && owner.chat == chat && owner.id.equals(id);
    }
    interface Result {
        void done(String text);
        default boolean active() { return true; }
    }
    static String command(TermService service, List<String> args) throws Exception {
        if (args.size() < 2) throw new PhoneBridge.Refused("Usage: phone browser open|read|click|type|scroll|back|stop");
        String turn = args.get(1);
        // Old guest helpers sent the action directly and omitted the turn.
        // Refuse rather than guessing an owner (even for a single live task).
        if ("open".equals(turn) || "read".equals(turn) || "click".equals(turn)
                || "type".equals(turn) || "scroll".equals(turn) || "back".equals(turn) || "stop".equals(turn))
            throw new PhoneBridge.Refused("Browser helper is out of date. Reopen Termant after updating the app.");
        if (args.size() < 3) throw new PhoneBridge.Refused("Usage: phone browser open|read|click|type|scroll|back|stop");
        Owner owner = TURNS.get(turn);
        if (owner == null || owner.chat != service.chat) throw new PhoneBridge.Refused("Browser task is unavailable or finished.");
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean waiting = new AtomicBoolean(true);
        String[] response = {"Browser request timed out."};
        MAIN.post(() -> {
            if (!waiting.get()) return;
            if (!active(turn, owner.id, owner.chat)) { response[0] = "Browser task is unavailable or finished."; done.countDown(); return; }
            Conversation task = owner.chat.liveConversation(owner.id);
            if (task == null || !task.isBusy()) { response[0] = "Browser task is unavailable or finished."; done.countDown(); return; }
            try {
                ChatBrowser.agentCommand(service, owner.chat, owner.id, turn, args.subList(2, args.size()), new Result() {
                    @Override public void done(String text) {
                        if (waiting.getAndSet(false)) { response[0] = text; done.countDown(); }
                    }
                    @Override public boolean active() { return waiting.get(); }
                });
            } catch (Exception e) {
                if (waiting.getAndSet(false)) { response[0] = "Browser action refused."; done.countDown(); }
            }
        });
        try {
            if (!done.await(180, TimeUnit.SECONDS)) {
                waiting.set(false);
                MAIN.post(() -> ChatBrowser.cancelRequest(owner.id, turn));
            }
        } catch (InterruptedException e) {
            waiting.set(false);
            MAIN.post(() -> ChatBrowser.cancelRequest(owner.id, turn));
            Thread.currentThread().interrupt();
            throw new PhoneBridge.Refused("Browser request cancelled.");
        }
        return response[0];
    }
}
