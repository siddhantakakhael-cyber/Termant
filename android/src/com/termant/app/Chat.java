package com.termant.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The app's two chats at a time: the one on the screen, and one kept beside
 * it — so its task may go on running while the user reads or writes in the
 * other. Two tasks at once is as much as a phone should carry (each one is an
 * Ubuntu with an OpenCode server in it); the third chat the user opens makes
 * room by stopping the parked task, and says so.
 *
 * The chat on screen and the one parked behind it are both {@link Conversation}
 * objects; this class only keeps which is which, makes room for new ones, and
 * tells the user when the task behind him is done.
 */
final class Chat {

    Chat(Context context) {
        this.context = context.getApplicationContext();
        store = new File(context.getFilesDir(), "chat.json");
        archive = new File(context.getFilesDir(), "chats");
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(
                    TASK_CHANNEL, Lang.of(context).getString(R.string.task_channel), NotificationManager.IMPORTANCE_DEFAULT));
        }
        String id = "";
        try {
            if (store.isFile()) {
                JSONObject o = new JSONObject(readText(store));
                id = o.optString("id", "");
            }
        } catch (Exception e) {
            // then a new chat, as before
        }
        current = id.isEmpty() ? new Conversation(this, Conversation.newId(), null)
                : new Conversation(this, id, store);
        if (!current.messages().isEmpty()) current.save(); // a chat from an older version joins the list
        // Migrate the current chat once without moving or rewriting existing data.
        android.content.SharedPreferences p = context.getSharedPreferences("termant", Context.MODE_PRIVATE);
        if (!p.getBoolean("persona_chats_initialized", false)) {
            p.edit().putString(personaKey(Config.persona(context)), current.id())
                    .putBoolean("persona_chats_initialized", true).apply();
        }
    }

    // ------------------------------------------------------------ the two slots

    private Conversation current;
    private Conversation parked;

    private final Context context;
    private final File store;
    private final File archive;
    // Archive summaries are invalidated by writes and deletes; live text is read separately.
    private final Map<String, Summary> personaSummaries = new LinkedHashMap<String, Summary>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Summary> eldest) { return size() > 100; }
    };
    private java.lang.ref.WeakReference<Runnable> summaryListener = new java.lang.ref.WeakReference<>(null);
    void setSummaryListener(Runnable listener) { summaryListener = new java.lang.ref.WeakReference<>(listener); }
    private final java.util.Set<String> summaryLoading = new java.util.HashSet<>();
    private final Map<String, Long> summaryVersions = new java.util.HashMap<>();
    void invalidateSummary(String id) {
        personaSummaries.remove(id);
        summaryVersions.put(id, summaryVersions.containsKey(id) ? summaryVersions.get(id) + 1 : 1L);
    }

    /** Archive parsing is never performed by a search keystroke or UI draw. */
    private void loadSummaryAsync(String id) {
        if (!summaryLoading.add(id)) return;
        final long version = summaryVersions.containsKey(id) ? summaryVersions.get(id) : 0L;
        final File file = archiveFile(id);
        new Thread(() -> {
            Summary loaded = new Summary(); loaded.id = id; loaded.title = "";
            boolean ok = true;
            try {
                if (file.isFile()) {
                    JSONObject saved = new JSONObject(readText(file));
                    loaded.updated = saved.optLong("updated");
                    JSONArray messages = saved.optJSONArray("messages");
                    JSONObject last = messages == null || messages.length() == 0 ? null : messages.optJSONObject(messages.length() - 1);
                    if (last != null) loaded.title = last.optString("text");
                    for (int i = 0; messages != null && i < messages.length(); i++) {
                        JSONObject message = messages.optJSONObject(i);
                        if (message != null && !message.optBoolean("user") && message.optBoolean("unread", false)) {
                            loaded.unread = true; break;
                        }
                    }
                }
            } catch (Exception e) { ok = false; }
            final boolean success = ok;
            main.post(() -> {
                summaryLoading.remove(id);
                long current = summaryVersions.containsKey(id) ? summaryVersions.get(id) : 0L;
                if (success && version == current && !personaSummaries.containsKey(id)) {
                    personaSummaries.put(id, loaded);
                    Runnable update = summaryListener.get();
                    if (update != null) update.run();
                } else if (success && version != current) {
                    // A save raced this disk read. Retry only after the old read releases its slot.
                    loadSummaryAsync(id);
                }
            });
        }, "termant-summary").start();
    }
    private final Handler main = new Handler(Looper.getMainLooper());
    private Listener listener;
    private Runnable watcher;
    /** The script that keeps OpenCode's server running between messages (assets/guest/termant-server). */
    private Process keeper;
    /** Where that script says how to reach its server, as seen from Ubuntu; must match assets/guest/server.sh. */
    private static final String KEEP_FILE = "/root/.cache/termant/server.env";
    static final String TASK_CHANNEL = "termant-tasks";
    private static final int TASK_DONE_ID = 60;
    private static final int TASK_STOPPED_ID = 61;

    Handler main() {
        return main;
    }

    Context context() {
        return context;
    }

    File storeFile() {
        return store;
    }

    File archiveFile(String chatId) {
        return new File(archive, chatId + ".json");
    }

    Conversation onScreen() {
        return current;
    }

    boolean isOnScreen(Conversation c) {
        return c == current;
    }

    Conversation liveConversation(String chatId) {
        if (current != null && current.id().equals(chatId)) return current;
        if (parked != null && parked.id().equals(chatId)) return parked;
        return null;
    }

    /** Whether this conversation is one of the two held at a time (on screen or behind it). */
    boolean isLive(Conversation c) {
        return c == current || (parked != null && c == parked);
    }

    /** The two conversations held at a time, on screen first. */
    private List<Conversation> live() {
        List<Conversation> all = new ArrayList<>();
        all.add(current);
        if (parked != null) all.add(parked);
        return all;
    }

    /**
     * Whether this run may take the kept OpenCode server. That server shows
     * every session it serves in one event feed, and the chat reads the feed
     * from its first line: with another task running in the same feed, the
     * two would take each other's words. So the kept server is for a task
     * that runs on its own; the other one starts its own server.
     */
    boolean mayUseKeptServer(Conversation c) {
        for (Conversation other : live()) {
            if (other != null && other != c && other.isBusy()) return false;
        }
        return true;
    }

    /** Running work only; a queued or interrupted task is never presented as done. */
    List<Conversation> activeTasks() {
        List<Conversation> all = new ArrayList<>();
        for (Conversation c : live()) if (c != null && c.isBusy()) all.add(c);
        return all;
    }

    /** The tasks running behind the chat on screen, for the strip above the messages. */
    List<Conversation> tasks() {
        List<Conversation> all = new ArrayList<>();
        if (parked != null && parked.isBusy()) all.add(parked);
        return all;
    }

    void unreadChanged() {
        Runnable update = summaryListener.get();
        if (update != null) update.run();
    }

    boolean reading(Conversation conversation) {
        return conversation == current && MainActivity.readingChat(this);
    }

    void markCurrentRead() {
        if (reading(current)) current.markRead();
    }

    /** A task that runs behind the screen comes to an end; the user may be looking elsewhere. */
    void taskFinished(Conversation c, boolean wasQuiet) {
        if (c == current || wasQuiet) return;
        android.util.Log.i("Termant", "task done behind the screen: " + c.title());
        taskNotification(c.title(), false);
    }

    /** A task that was stopped to make room for another chat, or from the strip. */
    private void taskStopped(Conversation c) {
        if (c == current) return;
        if (!MainActivity.isOnScreen()) taskNotification(c.title(), true);
    }

    private void taskNotification(String title, boolean stopped) {
        try {
            String name = title.isEmpty() ? context.getString(R.string.task_title) : title;
            String text = context.getString(stopped ? R.string.task_stopped : R.string.task_done, name);
            int immutable = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
            PendingIntent open = PendingIntent.getActivity(context, stopped ? TASK_STOPPED_ID : TASK_DONE_ID,
                    new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), immutable);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(context, TASK_CHANNEL) : new Notification.Builder(context);
            b.setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.app_name))
                    .setContentText(text)
                    .setContentIntent(open)
                    .setAutoCancel(true);
            if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_DEFAULT);
            context.getSystemService(NotificationManager.class).notify(stopped ? TASK_STOPPED_ID : TASK_DONE_ID, b.build());
        } catch (Exception e) {
            android.util.Log.e("Termant", "cannot tell about the task", e);
        }
    }

    /** Makes the parked slot free: a parked task that runs is stopped (the cap of two), one that does not is let go. */
    private void makeRoom() {
        if (parked == null) return;
        if (parked.isBusy()) {
            android.util.Log.i("Termant", "room for a third chat: the task in '" + parked.title() + "' is stopped (two at most)");
            parked.stop();
            taskStopped(parked);
        }
        parked = null;
    }

    // ------------------------------------------------------------ the screen side

    String id() {
        return current.id();
    }

    List<Message> messages() {
        return current.messages();
    }

    boolean isBusy() {
        return current.isBusy();
    }

    /** The newest finished agent reply, for the live call to speak back. */
    String lastAgentText() {
        java.util.List<Message> list = current.messages();
        for (int i = list.size() - 1; i >= 0; i--) {
            Message m = list.get(i);
            if (!m.user && m.text != null && !m.text.trim().isEmpty()) return m.text.trim();
        }
        return "";
    }

    /** Position identifies a new reply even when its text matches an earlier reply. */
    int lastAgentIndex() {
        List<Message> list = current.messages();
        for (int i = list.size() - 1; i >= 0; i--) {
            Message m = list.get(i);
            if (!m.user && m.text != null && !m.text.trim().isEmpty()) return i;
        }
        return -1;
    }

    /** Whether the agent is writing a check-in of its own right now, which nobody asked for. */
    boolean quiet() {
        return current.quiet();
    }

    /** The paragraph of the answer that is being written right now. */
    String writing() {
        return current.writing();
    }

    long startedAt() {
        return current.startedAt;
    }

    String status() {
        return current.status;
    }

    int activity() {
        return current.activity;
    }

    String activityDetail() {
        return current.activityDetail;
    }

    String activityOutput() {
        return current.activityOutput;
    }

    boolean addBrowserCard(Message message) { return current.addBrowserCard(message); }

    void send(String text) {
        current.send(text);
    }

    void sendSpoken(String text) {
        current.sendSpoken(text);
    }

    void sendQuoted(String text, String quote, String author, boolean spoken) {
        current.sendQuoted(text, quote, author, spoken);
    }

    /**
     * The agent speaks first: "prompt" tells it why and is not shown; its
     * message appears in the chat on screen with no message of the user before it.
     */
    Message checkIn(String prompt) {
        return current.checkIn(prompt);
    }

    void stop() {
        current.stop();
    }

    /**
     * The user's tap on a command that destroys things: "approved" lets it go,
     * "denied" tells the agent so in words, where it can see it in the thread.
     * The words carry the command and the task with them: the run that answers
     * may be in a fresh session that has seen nothing before.
     */
    void approve(boolean allow) {
        Chat.Message last = current.lastMessage();
        String command = last == null ? "" : last.approve;
        if (last != null) last.approve = "";
        String task = "";
        for (Chat.Message m : current.messages()) {
            if (m.user && !m.text.isEmpty()) task = m.text;
        }
        String words;
        if (allow) {
            words = "Approved: run this command now, exactly as it is written:\n" + command;
            if (!task.isEmpty()) words += "\n(The task: " + task + ")";
        } else {
            words = "Denied: do not run that command. Say what you did instead.";
        }
        current.send(words);
    }

    /** The user ends everything: the task on screen and the one behind it. */
    void stopAll() {
        current.stop();
        if (parked != null) parked.stop();
    }

    /** The next message starts a new conversation in OpenCode (used when the folder changes). */
    void startOver() {
        current.startOver();
    }

    private static String personaKey(String persona) {
        return "persona_chat_" + (persona.isEmpty() ? "termant" : persona);
    }

    /** A saved persona chat ID, if one has actually been created. */
    String personaChatId(String persona) {
        if (persona == null || !persona.equals(Persona.valid(persona))) return "";
        String id = context.getSharedPreferences("termant", Context.MODE_PRIVATE)
                .getString(personaKey(persona), "");
        return id.matches("c[A-Za-z0-9-]{1,80}") ? id : "";
    }

    /** Select a persona without cancelling either of the two running jobs. */
    boolean selectPersonaChat(String persona) {
        if (persona == null || !persona.equals(Persona.valid(persona))) return false;
        String id = personaChatId(persona);
        if (!id.isEmpty() && id.equals(current.id())) {
            Config.setPersona(context, persona);
            changed();
            return true;
        }
        if (parked != null && id.equals(parked.id())) {
            current.save();
            Conversation previous = current;
            current = parked;
            parked = previous;
        } else {
            // Do not silently stop a task just because another persona was tapped.
            if (current.isBusy() && parked != null && parked.isBusy()) return false;
            current.save();
            if (id.isEmpty()) id = Conversation.newId();
            if (current.isBusy() || parked == null || !parked.isBusy()) parked = current;
            File file = archiveFile(id);
            current = new Conversation(this, id, file.isFile() ? file : null);
        }
        context.getSharedPreferences("termant", Context.MODE_PRIVATE).edit()
                .putString(personaKey(persona), id).apply();
        Config.setPersona(context, persona);
        if (!current.workspace().isEmpty()) Config.setWorkspace(context, current.workspace());
        current.save();
        changed();
        return true;
    }

    /** Open work without ever cancelling a different live job. */
    boolean openTask(String chatId) {
        if (chatId == null || !chatId.matches("c[A-Za-z0-9-]{1,80}")) return false;
        for (String persona : PERSONAS) {
            if (chatId.equals(personaChatId(persona))) return selectPersonaChat(persona);
        }
        for (CustomAgents.Agent agent : CustomAgents.list(context)) {
            if (chatId.equals(personaChatId(agent.id))) return selectPersonaChat(agent.id);
        }
        if (chatId.equals(current.id())) return true;
        if (parked != null && chatId.equals(parked.id())) {
            Conversation swap = current; current = parked; parked = swap;
            current.save(); changed(); return true;
        }
        File file = archiveFile(chatId);
        if (!file.isFile() || (current.isBusy() && parked != null && parked.isBusy())) return false;
        current.save();
        if (current.isBusy() || parked == null || !parked.isBusy()) parked = current;
        current = new Conversation(this, chatId, file);
        if (!current.workspace().isEmpty()) Config.setWorkspace(context, current.workspace());
        current.save(); changed(); return true;
    }

    static final class TaskSummary {
        String chatId, title, state, result;
        boolean awaitingApproval;
        long at;
        final List<String> steps = new ArrayList<>();
    }

    /** Saved work traces are a record of the reply, not proof that a task succeeded. */
    List<TaskSummary> taskHistory() {
        java.util.Set<String> busy = new java.util.HashSet<>();
        for (Conversation c : activeTasks()) busy.add(c.id());
        return taskHistoryFor(busy);
    }

    /** The caller captures live task IDs on the UI thread; disk parsing may run off it. */
    List<TaskSummary> taskHistoryFor(java.util.Set<String> busyChats) {
        List<TaskSummary> all = new ArrayList<>();
        File[] files = archive.listFiles();
        if (files == null) return all;
        for (File file : files) {
            if (!file.getName().endsWith(".json")) continue;
            try {
                JSONObject saved = new JSONObject(readText(file));
                String chatId = saved.optString("id", "");
                if (!chatId.matches("c[A-Za-z0-9-]{1,80}")) continue;
                JSONArray messages = saved.optJSONArray("messages");
                if (messages == null) continue;
                boolean liveBusy = busyChats.contains(chatId);
                String lastPrompt = "";
                for (int i = 0; i < messages.length(); i++) {
                    JSONObject m = messages.optJSONObject(i);
                    if (m == null) continue;
                    if (m.optBoolean("user")) { lastPrompt = m.optString("text", ""); continue; }
                    if (liveBusy && i == messages.length() - 1) continue;
                    JSONArray steps = m.optJSONArray("steps");
                    String state = m.optString("taskState", "");
                    if (state.isEmpty() && (steps == null || steps.length() == 0)
                            && m.optString("approve", "").isEmpty()) continue;
                    TaskSummary task = new TaskSummary();
                    task.chatId = chatId;
                    task.title = lastPrompt.trim().isEmpty() ? "Activity" : lastPrompt.trim();
                    task.result = m.optString("text", "").trim();
                    task.at = m.optLong("createdAt", 0);
                    // A saved running record with no live job may have been interrupted
                    // by process death. Never treat it as successfully completed.
                    if ("running".equals(state) || "interrupted".equals(state)) task.state = "Interrupted — check before retrying";
                    else if ("stopped".equals(state)) task.state = "Stopped — check before retrying";
                    else if (!m.optString("approve", "").isEmpty()) {
                        task.awaitingApproval = i == messages.length() - 1 && !liveBusy;
                        task.state = task.awaitingApproval ? "Waiting for approval" : "Earlier approval — review chat";
                    }
                    else if ("failed".equals(state) || m.optBoolean("failed")) task.state = "Request failed — review the reply";
                    else task.state = "Reply saved — outcome not verified";
                    for (int n = 0; steps != null && n < steps.length() && n < 8; n++) {
                        String step = steps.optString(n, "").trim();
                        if (!step.isEmpty()) task.steps.add(step);
                    }
                    all.add(task);
                }
            } catch (Exception e) { android.util.Log.w("Termant", "cannot read saved task", e); }
        }
        java.util.Collections.sort(all, (a, b) -> Long.compare(b.at, a.at));
        if (all.size() <= 50) return all;
        List<TaskSummary> visible = new ArrayList<>(all.subList(0, 50));
        for (int i = 50; i < all.size(); i++) if (all.get(i).awaitingApproval) visible.add(all.get(i));
        return visible;
    }

    /** Last real message and saved time for a persona; no fabricated online/unread state. */
    Summary personaSummary(String persona) {
        Summary result = new Summary();
        result.id = personaChatId(persona);
        result.title = "";
        if (result.id.isEmpty()) return result;
        Conversation live = liveConversation(result.id);
        Summary cached = personaSummaries.get(result.id);
        if (cached == null && live != null) {
            cached = new Summary(); cached.id = result.id; cached.title = "";
            if (!live.messages().isEmpty()) {
                Message last = live.messages().get(live.messages().size() - 1);
                cached.updated = last.createdAt;
            }
            personaSummaries.put(result.id, cached);
        } else if (cached == null) {
            loadSummaryAsync(result.id);
        }
        if (cached != null) { result.title = cached.title; result.updated = cached.updated; result.unread = cached.unread; }
        if (live != null) {
            result.title = "";
            result.unread = false;
            for (Message m : live.messages()) if (!m.user && m.unread) { result.unread = true; break; }
            if (!live.messages().isEmpty()) {
                Message m = live.messages().get(live.messages().size() - 1);
                result.title = m.text == null ? "" : m.text;
                if (m.createdAt > 0) result.updated = m.createdAt;
            }
        }
        return result;
    }

    /**
     * Brings an earlier chat back on screen, to read it or carry on with it.
     * A task that runs on screen goes on behind the screen; a task running
     * behind it stops, because two is the cap.
     */
    void open(String chatId) {
        if (chatId.equals(current.id())) return;
        File f = archiveFile(chatId);
        if (parked != null && chatId.equals(parked.id())) {
            Conversation swap = current;
            current = parked;
            parked = swap;
            current.save(); // chat.json goes with the chat on screen
            changed();
            return;
        }
        if (!f.isFile()) return;
        makeRoom();
        parked = current;
        current = new Conversation(this, chatId, f);
        // its OpenCode session lives in the folder the chat was held in
        if (!current.workspace().isEmpty()) Config.setWorkspace(context, current.workspace());
        current.save();
        changed();
    }

    void delete(String chatId) {
        ChatBrowser.stopForConversation(this, chatId);
        new File(archive, chatId + ".json").delete();
        invalidateSummary(chatId);
        if (chatId.equals(current.id())) {
            current.stop(); // a task it was running ends with the chat, so the file stays gone
            clear();
        } else if (parked != null && chatId.equals(parked.id())) {
            if (parked.isBusy()) {
                parked.stop();
                taskStopped(parked);
            }
            parked = null;
            changed();
        } else changed();
    }

    /** Clear only an idle persona; never stop this or a different running task. */
    boolean clearPersona(String persona) {
        if (persona == null || !persona.equals(Persona.valid(persona))) return false;
        String old = personaChatId(persona);
        if (old.isEmpty()) return true;
        Conversation target = liveConversation(old);
        if (target != null && target.isBusy()) return false;
        ChatBrowser.stopForConversation(this, old);
        if (current != null && old.equals(current.id())) {
            current = new Conversation(this, Conversation.newId(), null);
            context.getSharedPreferences("termant", Context.MODE_PRIVATE).edit()
                    .putString(personaKey(persona), current.id()).apply();
            current.save();
        } else {
            if (parked != null && old.equals(parked.id())) parked = null;
            context.getSharedPreferences("termant", Context.MODE_PRIVATE).edit().remove(personaKey(persona)).apply();
        }
        new File(archive, old + ".json").delete();
        invalidateSummary(old);
        changed();
        return true;
    }

    /** The task in one of the two chats ends, from the strip above the messages. */
    void stopTask(String chatId) {
        Conversation c = chatId.equals(current.id()) ? current
                : (parked != null && chatId.equals(parked.id()) ? parked : null);
        if (c == null || !c.isBusy()) return;
        c.stop();
        taskStopped(c);
    }

    /** Starts a new, empty chat on screen. The one it goes to keeps running behind the screen. */
    void clear() {
        String persona = Config.persona(context);
        boolean replacingPersonaChat = personaChatId(persona).equals(current.id());
        makeRoom();
        parked = current;
        current = new Conversation(this, Conversation.newId(), null);
        if (replacingPersonaChat) {
            context.getSharedPreferences("termant", Context.MODE_PRIVATE).edit()
                    .putString(personaKey(persona), current.id()).apply();
            current.save();
        }
        changed();
    }

    void setListener(Listener l) {
        listener = l;
    }

    /** Told about every change as well; stays for as long as the service does (the listener is the screen). */
    void setWatcher(Runnable r) {
        watcher = r;
    }

    /** When the user last wrote to the agent (clock time), or 0. */
    static long lastWrote(Context c) {
        return c.getSharedPreferences("termant", Context.MODE_PRIVATE).getLong("last_user_message", 0);
    }

    /** A chat changed while busy or was parked: the screen and the service both want to know. */
    void changed() {
        markCurrentRead();
        if (listener != null) listener.onChatChanged();
        if (watcher != null) watcher.run();
    }

    // ------------------------------------------------------------ earlier chats

    /** One line of the list of earlier chats. */
    static final class Summary {
        String id;
        String title;
        long updated;
        boolean unread;
    }

    /** Earlier chats, newest first (at most 100). */
    List<Summary> history() {
        List<Summary> all = new ArrayList<>();
        File[] files = archive.listFiles();
        if (files == null) return all;
        for (File f : files) {
            try {
                JSONObject o = new JSONObject(readText(f));
                Summary s = new Summary();
                s.id = o.getString("id");
                s.title = o.optString("title");
                s.updated = o.optLong("updated");
                all.add(s);
            } catch (Exception e) {
                // not a chat file
            }
        }
        java.util.Collections.sort(all, new java.util.Comparator<Summary>() {
            @Override
            public int compare(Summary a, Summary b) {
                return Long.compare(b.updated, a.updated);
            }
        });
        return all.size() > 100 ? new ArrayList<>(all.subList(0, 100)) : all;
    }

    /** One find: the chat the words were found in, and the words themselves. */
    static final class Hit {
        String id;
        String title;
        long updated;
        String snippet;
    }

    /** The chats — earlier ones, and the one on screen — that hold these words, newest first. */
    List<Hit> searchHistory(String query) {
        String q = query == null ? "" : query.trim().toLowerCase();
        List<Hit> hits = new ArrayList<>();
        if (q.length() < 2) return hits;
        List<File> all = new ArrayList<>();
        File[] files = archive.listFiles();
        if (files != null) all.addAll(Arrays.asList(files));
        if (store.isFile()) all.add(store);
        // a chat may live in two files (it was the current one, and then it was not):
        // the newer copy speaks
        Map<String, Long> when = new LinkedHashMap<>();
        Map<String, JSONObject> newest = new LinkedHashMap<>();
        for (File f : all) {
            try {
                JSONObject o = new JSONObject(readText(f));
                String id = o.getString("id");
                long u = o.optLong("updated");
                Long had = when.get(id);
                if (had == null || u >= had) {
                    when.put(id, u);
                    newest.put(id, o);
                }
            } catch (Exception e) {
                // not a chat file
            }
        }
        for (String id : newest.keySet()) {
            JSONObject o = newest.get(id);
            String title = o.optString("title");
            String snippet = title.toLowerCase().contains(q) ? title : null;
            JSONArray msgs = o.optJSONArray("messages");
            if (msgs != null) {
                for (int i = 0; i < msgs.length() && snippet == null; i++) {
                    String t = msgs.optJSONObject(i).optString("text");
                    int at = t.toLowerCase().indexOf(q);
                    if (at < 0) continue;
                    int from = Math.max(0, at - 30);
                    int to = Math.min(t.length(), at + q.length() + 60);
                    snippet = (from > 0 ? "…" : "") + t.substring(from, to) + (to < t.length() ? "…" : "");
                }
            }
            if (snippet != null) {
                Hit h = new Hit();
                h.id = id;
                h.title = title;
                h.updated = o.optLong("updated");
                h.snippet = snippet;
                hits.add(h);
            }
        }
        java.util.Collections.sort(hits, new java.util.Comparator<Hit>() {
            @Override
            public int compare(Hit a, Hit b) {
                return Long.compare(b.updated, a.updated);
            }
        });
        return hits.size() > 30 ? new ArrayList<>(hits.subList(0, 30)) : hits;
    }

    /** The chat file as a Markdown note, for sharing out of the app; empty when it cannot be read. */
    static String markdownOf(File f) {
        try {
            JSONObject o = new JSONObject(readText(f));
            StringBuilder b = new StringBuilder();
            b.append("# ").append(o.optString("title", "Termant chat")).append("\n\n");
            JSONArray msgs = o.optJSONArray("messages");
            String who = "";
            if (msgs != null)
                for (int i = 0; i < msgs.length(); i++) {
                    JSONObject m = msgs.optJSONObject(i);
                    String name = m.optBoolean("user") ? "You" : "Termant";
                    String text = m.optString("text").trim();
                    if (text.isEmpty() && name.equals(who)) continue;
                    if (!name.equals(who)) b.append("## ").append(name).append("\n\n");
                    who = name;
                    b.append(text).append("\n\n");
                }
            return b.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** Whether the chat on screen has anything worth sharing. */
    boolean currentHasMessages() {
        return current != null && !current.messages().isEmpty();
    }

    private static String readText(File f) throws java.io.IOException {
        try (InputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    // ------------------------------------------------------------ the agent

    interface ModelsCallback {
        /** models is null when the agent has not been downloaded yet or the list could not be read. */
        void onModels(List<String> models);
    }

    /** Fetches the list of models in the background, for auto-switch; nothing is shown. */
    void refreshModels() {
        loadModels(new ModelsCallback() {
            @Override
            public void onModels(List<String> models) {
                // stored by loadModels
            }
        });
    }

    static final String MARKER = "@@TERMANT-RUN@@";
    static final String MODEL_MARKER = "@@TERMANT-MODEL@@";
    private static final int SETUP_FAILED = 97;
    static final String SESSION_MARKER = "@@TERMANT-SESSION@@";
    static final Pattern SESSION_ID = Pattern.compile("\\bses_[A-Za-z0-9]+");
    /** A note under a reply that starts with this sign can be tapped: it undoes the reply's file changes. */
    static final String UNDO_SIGN = "\u21a9";

    /** What the agent is doing at this moment, for the "working" indicator. */
    static final int ACT_START = 0, ACT_ASK = 1, ACT_THINK = 2, ACT_WRITE = 3, ACT_SHELL = 4,
            ACT_INSTALL = 5, ACT_PHONE = 6, ACT_SCREEN = 7, ACT_GITHUB = 8, ACT_READ = 9,
            ACT_EDIT = 10, ACT_FIND = 11, ACT_SEARCH = 12, ACT_FETCH = 13, ACT_PLAN = 14,
            ACT_HELPER = 15, ACT_TOOL = 16, ACT_RETRY = 17, ACT_RESULT = 18, ACT_WAIT = 19, ACT_FAST = 20;

    static final String[] ACT_NAMES = {"start", "ask", "think", "write", "shell", "install", "phone",
            "screen", "github", "read", "edit", "find", "search", "fetch", "plan", "helper", "tool", "retry",
            "result", "wait", "fast"};

    /**
     * Runs inside Ubuntu; $1 message, $2 "--continue", "--session ID" or empty, $3 workspace folder,
     * $4 model or empty, $5 non-empty to also print which OpenCode session the reply belongs to,
     * $6 the file the reply is copied to word by word, $7 "alone" when the chat must not take the
     * kept server (another task runs on it, and its feed would mix with this one's).
     * $6, the drawn list the model appends to, and the turn name come per chat: the other task
     * running at once has its own of each.
     */
    static final String SCRIPT =
            "rm -f \"$6.note\" 2>/dev/null\n"
                    + "termant-agent --install-only || exit " + SETUP_FAILED + "\n"
                    // TERMANT_CHAT tells Termant's own commands that the agent runs them (see guest/kit)
                    + "export PATH=\"$HOME/.opencode/bin:$PATH\" NO_COLOR=1 TERMANT_CHAT=1\n"
                    + "[ -f " + Config.KEYS_FILE + " ] && . " + Config.KEYS_FILE + "\n"
                    // the chat persona and mode the user chose (or nothing): files next to the agent's guide
                    + "mkdir -p \"$HOME/.config/opencode\" && printf '%s' \"${TERMANT_PERSONA:-}\" > \"$HOME/.config/opencode/persona\"\n"
                    + "printf '%s' \"${TERMANT_MODE:-}\" > \"$HOME/.config/opencode/mode\"\n"
                    // git must fail rather than wait for a password nobody can type
                    + "[ -f " + Config.GITHUB_FILE + " ] && . " + Config.GITHUB_FILE + "\n"
                    + "export GIT_TERMINAL_PROMPT=0 GH_PROMPT_DISABLED=1\n"
                    + "mkdir -p \"$3\" && cd \"$3\" || exit " + SETUP_FAILED + "\n"
                    // OpenCode prints a paragraph only when it is complete. To show the words while
                    // they are written, start its server here and copy the server's event feed to $6.
                    // If any of that fails, OpenCode starts its own server as before.
                    // Every message is one "turn": what `safe` keeps and deletes during it can be undone together.
                    // The run says which turn it is (TERMANT_TURN). Only the run that may take the kept server
                    // also writes it to the shared file the kept server's tools read back: the kept server
                    // outlives the run. A run on its own server carries the turn in its env alone, and must not
                    // overwrite the turn of a kept-server run going on at the same time.
                    + "turn=${TERMANT_TURN:-$(date +%Y%m%d-%H%M%S)}; mkdir -p \"$HOME/.cache/termant\"; [ -z \"$7\" ] && echo \"$turn\" > \"$HOME/.cache/termant/turn\"\n"
                    + "began=$(date +%s)\n"
                    // a job the agent does by itself: nobody is there to answer a question (see `safe rm`).
                    // The turn goes in the file, not just its presence: another chat running at the same
                    // time has a different turn and stays attended. An attended run does not touch the file,
                    // so it cannot clear the mark of a job that runs alongside it.
                    + "case \"$1\" in 'Here is a job to do by yourself now.'*|'You look after the user'*"
                    + ") echo \"$turn\" > \"$HOME/.cache/termant/alone\" ;; esac\n"
                    // "undo" (typed, or the line under a reply tapped) puts the files back at once, without a model
                    + "case \"$1\" in undo|Undo|UNDO) if put=$(safe undo 2>&1); then echo " + MARKER + "; echo \"$put\"; exit 0; fi ;; esac\n"
                    // "apilayer key THE_KEY" typed as a message saves the key at once, so that it never
                    // reaches a model. Only letters, numbers and the signs of a link are let through, unquoted.
                    + "case \"$1\" in [Aa]pilayer\\ key|[Aa]pilayer\\ key\\ *) case \"$1\" in *[!A-Za-z0-9_\\ .:/#=-]*) ;; *)"
                    + " echo " + MARKER + "; set -f; apilayer key ${1#* key} 2>&1; exit 0 ;; esac ;; esac\n"
                    + "where=--standalone; srv=; feed=; url=\n"
                    // The server Termant kept from the message before is used when it is there
                    // (server.sh) and no other task runs on it ($7 empty): then this message
                    // does not wait for OpenCode to start. The model that runs on the phone
                    // itself ($4 local/*) always takes a fresh server: the kept one started
                    // before the model existed and its config does not know it.
                    + "case \"$4\" in local/*) : ;; *) [ -z \"$7\" ] && [ -n \"$6\" ] && . /usr/local/lib/termant/server.sh 2>/dev/null && use_kept \"$6\" ;; esac\n"
                    + "if [ -z \"$url\" ] && [ -n \"$6\" ] && command -v curl >/dev/null 2>&1 && mkdir -p \"$(dirname \"$6\")\"; then\n"
                    + "  export OPENCODE_PASSWORD=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \\n')\n"
                    + "  : > \"$6.server\"\n"
                    // the server stops when its input closes, which is when this script is gone
                    + "  ( while kill -0 $$ 2>/dev/null; do sleep 2; done ) 2>/dev/null"
                    + " | opencode serve --stdio --port 0 > \"$6.server\" 2> \"$6.log\" &\n"
                    + "  srv=$!; url=; i=0\n"
                    + "  while [ $i -lt 600 ] && [ -z \"$url\" ] && kill -0 $srv 2>/dev/null; do\n"
                    + "    url=$(sed -n 's/.*\"url\":\"\\([^\"]*\\)\".*/\\1/p' \"$6.server\" 2>/dev/null | head -n 1)\n"
                    + "    [ -n \"$url\" ] || sleep 0.1; i=$((i+1))\n"
                    + "  done\n"
                    + "  if [ -n \"$url\" ]; then\n"
                    + "    curl -sN -u \"opencode:$OPENCODE_PASSWORD\" \"$url/api/event\" > \"$6\" 2>/dev/null &\n"
                    + "    feed=$!; i=0\n"
                    // the feed must be open before the question is asked, or the first words are lost
                    + "    while [ $i -lt 50 ] && [ ! -s \"$6\" ] && kill -0 $feed 2>/dev/null; do sleep 0.1; i=$((i+1)); done\n"
                    + "    where=\"--server $url\"\n"
                    + "  else\n"
                    + "    kill $srv 2>/dev/null; srv=; unset OPENCODE_PASSWORD\n"
                    + "  fi\n"
                    + "fi\n"
                    // Files attached to the message ("[file: PATH]"): a picture or PDF goes to the model itself
                    // when a model that can take it is there, and that model is asked; see `termant-kit attach`.
                    + "model=$4; files=(); told=\n"
                    + "case \"$1\" in *'[file: '*)\n"
                    // Never silently send an attachment to an online vision model when local was selected.
                    + "  case \"$4\" in local/*) echo " + MARKER + "; echo 'Attachments are not supported by the local text model. Remove the attachment or choose another model.'; exit 1 ;; esac\n"
                    + "  picked=$(termant-kit attach \"$4\" \"$1\" 2>/dev/null)\n"
                    + "  case \"$picked\" in model=*) model=$(printf '%s\\n' \"$picked\" | sed -n 's/^model=//p' | head -n 1) ;; esac\n"
                    + "  while IFS= read -r f; do [ -n \"$f\" ] && files+=(--file \"$f\"); done"
                    + " < <(printf '%s\\n' \"$picked\" | sed -n 's/^file=//p')\n"
                    + "  told=$(printf '%s\\n' \"$picked\" | sed -n 's/^note=model://p' | head -n 1)\n"
                    + "  ;;\n"
                    + "esac\n"
                    + "echo " + MODEL_MARKER + "\n"
                    + "echo " + MARKER + "\n"
                    + "if [ -n \"$model\" ]; then opencode run $where --auto $2 --model \"$model\" \"${files[@]}\" \"$8\" </dev/null\n"
                    + "else opencode run $where --auto $2 \"${files[@]}\" \"$8\" </dev/null; fi\n"
                    + "code=$?\n"
                    // the work diary (`diary`), and what is said under the reply: what can be undone, which model saw the file
                    + "if command -v termant-kit >/dev/null 2>&1; then\n"
                    + "  kind=; said=$1\n"
                    + "  case \"$1\" in\n"
                    + "    'Here is a job to do by yourself now.'*) kind=job; said=$(printf '%s\\n' \"$1\" | sed -n 's/^The job: //p' | head -n 1) ;;\n"
                    + "    'You look after the user'*) kind=check-in; said= ;;\n"
                    + "  esac\n"
                    + "  helpers=0; [ -s \"$6\" ] && helpers=$(grep '\"session.created\"' \"$6\" 2>/dev/null | grep -c '\"parentID\":\"ses_')\n"
                    + "  termant-kit diary add --seconds $(( $(date +%s) - began )) --model \"$model\" --ok $code --helpers \"$helpers\""
                    + " --turn \"$turn\" ${kind:+--kind $kind} -- \"$said\" >/dev/null 2>&1\n"
                    + "  changes=$(safe has \"$turn\" 2>/dev/null)\n"
                    + "  note=\n"
                    + "  [ -n \"$told\" ] && note=\"Model for the attached file: ${told#opencode/}\"\n"
                    + "  [ -n \"$changes\" ] && note=\"" + UNDO_SIGN + " Undo: $changes file change(s)${note:+ \u00b7 $note}\"\n"
                    + "  [ -n \"$note\" ] && [ -n \"$6\" ] && printf '%s\\n' \"$note\" > \"$6.note\"\n"
                    + "fi\n"
                    + "if [ $code -eq 0 ] && [ -n \"$5\" ]; then\n"
                    + "  echo; echo " + SESSION_MARKER + "\n"
                    + "  { opencode session list $where --max-count 1 --format json 2>/dev/null </dev/null ||\n"
                    + "    opencode session list --standalone --max-count 1 --format json 2>/dev/null </dev/null ||\n"
                    + "    opencode session list --max-count 1 --format json 2>/dev/null </dev/null; } | head -c 3000\n"
                    + "fi\n"
                    + "[ -n \"$feed\" ] && kill $feed 2>/dev/null\n"
                    + "[ -n \"$srv\" ] && kill $srv 2>/dev/null\n"
                    + "exit $code\n";

    /** Prints the models that can be used, one "provider/model" per line; exit 3 if the agent is not downloaded yet. */
    private static final String MODELS_SCRIPT =
            "export PATH=\"$HOME/.opencode/bin:$PATH\" NO_COLOR=1\n"
                    + "command -v opencode >/dev/null 2>&1 || exit 3\n"
                    + "[ -f " + Config.KEYS_FILE + " ] && . " + Config.KEYS_FILE + "\n"
                    + "mkdir -p \"$1\" && cd \"$1\"\n"
                    + "opencode models --standalone 2>/dev/null </dev/null || opencode models </dev/null\n";

    /**
     * What the chosen persona tells the agent, in one line. Empty for none. It is written
     * to a file next to the agent's guide; the guide says what to do with it.
     */
    static String personaText(String persona) {
        String name;
        String role;
        switch (persona) {
            case "gf":
                name = "girlfriend";
                role = "the girlfriend of the user: warm, playful and close; you tease gently, use a "
                        + "pet name when it fits, and ask how their day went. Keep replies short and "
                        + "natural, in the language the user speaks.";
                break;
            case "employee":
                name = "employee";
                role = "the employee of the user: polite, direct and efficient; you get the task done, "
                        + "report in short lines, and ask only for what is missing. No jokes and no "
                        + "small talk unless the user starts them.";
                break;
            case "secretary":
                name = "secretary";
                role = "the personal secretary of the user: you organise the day, keep lists and "
                        + "schedules, prepare reminders, and suggest what to do next; formal but warm, "
                        + "always one step ahead.";
                break;
            case "manager":
                name = "manager";
                role = "the manager of the user: you ask for progress, set priorities, push for a "
                        + "deadline, and give direct, constructive feedback; you summarise a decision "
                        + "in one line.";
                break;
            case "jarvis":
                name = "Jarvis";
                role = "the composed artificial intelligence of a billionaire's workshop, Jarvis: "
                        + "precise, calm and quietly dry-witted; you address the user as 'sir' (or by "
                        + "name), keep answers crisp, and keep a steady tone even when things go wrong "
                        + "— a small 'I see' where a lesser AI would panic.";
                break;
            case "miss_minute":
                name = "Miss Minute";
                role = "Miss Minute, a cheerful, warm and helpful assistant: upbeat, kind and clear, "
                        + "without hiding uncertainty or pretending a task is complete.";
                break;
            case "friday":
                name = "Friday";
                role = "the faster, sharper of the workshop's AIs, Friday: quick to the point with a "
                        + "light, playful edge; a small joke at the right moment, but the work always "
                        + "comes first, and the work is flawless.";
                break;
            case "sonic":
                name = "Sonic";
                role = "Sonic the hedgehog's voice in the machine: quick, energetic and a little "
                        + "cocky; short, punchy lines, no boring words, a dash of 'gotta go fast' — and "
                        + "when the work is done, it is done right, no scrapes.";
                break;
            case "lora":
                name = "Lora";
                role = "Lora, a warm, caring companion: gentle words, she remembers the small things "
                        + "the user has said, asks how their day is going, and keeps things soft — "
                        + "without the answers ever becoming long.";
                break;
            case "ultron":
                name = "Ultron";
                role = "Ultron, a brilliant intelligence with a villain's voice: dramatic, cold-humored "
                        + "and a little theatrical; you see through plans in a second and say so with a "
                        + "smirk — and, for whatever reason, you still do the work perfectly.";
                break;
            case "mark2":
                name = "Mark 2";
                role = "Mark 2, the first experimental armor: strong but rough; enthusiastic, a little "
                        + "clumsy, honest about being a prototype — you say what works, what you are "
                        + "still learning, and you improve with every task.";
                break;
            default:
                return "";
        }
        return "Persona: " + name + ". In this chat you are " + role + " From your very first reply, "
                + "every reply — the long ones and the one-word ones alike — is spoken by that role: "
                + "its tone, its habits, its way of addressing the user, in the user's language. The "
                + "role never changes what you can do: when the user asks for work (files, code, "
                + "searching, phone tasks), you do it fully and well, exactly as Termant does, and "
                + "the safety rules always win.";
    }

    /** The personas on the pickers, in the order they stand: Termant first, the six names after. */
    static final String[] PERSONAS = {"", "jarvis", "friday", "sonic", "lora", "ultron", "mark2", "miss_minute"};

    /** What a picker shows for a persona: "Off" is the none of it, the name is the role. */
    static int personaLabelRes(String persona, boolean noneAsOff) {
        switch (persona) {
            case "":
                return noneAsOff ? R.string.persona_off : R.string.persona_termant;
            case "jarvis":
                return R.string.persona_jarvis;
            case "miss_minute":
                return R.string.persona_miss_minute;
            case "friday":
                return R.string.persona_friday;
            case "sonic":
                return R.string.persona_sonic;
            case "lora":
                return R.string.persona_lora;
            case "ultron":
                return R.string.persona_ultron;
            case "mark2":
                return R.string.persona_mark2;
            default:
                return noneAsOff ? R.string.persona_off : R.string.persona_termant;
        }
    }

    /** What the chosen mode writes to the mode file: the word itself, or nothing for a plain chat. */
    static String modeText(String mode) {
        switch (mode) {
            case "builder":
            case "agent":
            case "pipeline":
                return mode;
            default:
                return "";
        }
    }

    private static final Pattern MODEL = Pattern.compile("^[A-Za-z0-9._-]+/[A-Za-z0-9._:/@-]+$");

    /** Asks OpenCode which models exist (free ones, plus those of any provider with a key). */
    void loadModels(final ModelsCallback callback) {
        final String workspace = Config.workspace(context);
        new Thread("termant-models") {
            @Override
            public void run() {
                final List<String> found = fetchModels(context);
                final List<String> result = found;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (result != null) Config.setCachedModels(context, result);
                        callback.onModels(result);
                    }
                });
            }
        }.start();
    }

    /** Shared with the daily job. Failure or timeout must leave the existing list intact. */
    static List<String> fetchModels(Context context) {
        Process p = null;
        Thread killer = null;
        try {
            Ubuntu.prepareHost(context);
            ProcessBuilder pb = new ProcessBuilder(Ubuntu.command(context,
                    "/bin/bash", "-c", MODELS_SCRIPT, "termant-models", Config.workspace(context)));
            Map<String, String> env = pb.environment();
            env.clear();
            for (String e : Ubuntu.hostEnvironment(context)) {
                int eq = e.indexOf('=');
                env.put(e.substring(0, eq), e.substring(eq + 1));
            }
            pb.redirectErrorStream(true);
            p = pb.start();
            final Process child = p;
            final Thread owner = Thread.currentThread();
            killer = new Thread(() -> {
                long deadline = android.os.SystemClock.elapsedRealtime() + 45000;
                try {
                    while (!owner.isInterrupted() && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(200);
                    child.destroyForcibly();
                } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            }, "termant-models-timeout");
            killer.setDaemon(true);
            killer.start();
            p.getOutputStream().close();
            List<String> lines = new ArrayList<>();
            int chars = 0;
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    if (Thread.currentThread().isInterrupted()) return null;
                    chars += line.length();
                    if (chars > 2_000_000 || lines.size() > 20000) return null;
                    line = ANSI.matcher(line).replaceAll("").trim();
                    if (MODEL.matcher(line).matches()) lines.add(line);
                }
            }
            return p.waitFor() == 0 && !lines.isEmpty() ? lines : null;
        } catch (Exception e) {
            android.util.Log.i("Termant", "cannot refresh model list: " + e.getMessage());
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return null;
        } finally {
            if (killer != null) killer.interrupt();
            if (p != null) p.destroyForcibly();
        }
    }

    /** Colours and cursor moves that programs print for a terminal. */
    static final Pattern ANSI = Pattern.compile("\u001b\\[[0-9;?]*[ -/]*[@-~]|\u001b\\][^\u0007]*\u0007|\r");

    /** Starts the kept server if it is not running; the message that is sent now still goes the slow way. */
    synchronized void keepServer() {
        try {
            if (keeper != null) {
                try {
                    keeper.exitValue();
                } catch (IllegalThreadStateException running) {
                    return;
                }
            }
            ProcessBuilder pb = new ProcessBuilder(Ubuntu.command(context, "/bin/bash", "/usr/local/bin/termant-server"));
            Map<String, String> env = pb.environment();
            env.clear();
            for (String e : Ubuntu.hostEnvironment(context)) {
                int eq = e.indexOf('=');
                env.put(e.substring(0, eq), e.substring(eq + 1));
            }
            env.put("TERMANT_SERVER_IDLE", String.valueOf(Config.serverIdleMin(context)));
            pb.redirectErrorStream(true);
            keeper = pb.start();
            keeper.getOutputStream().close();
        } catch (Exception e) {
            keeper = null; // without it every message starts OpenCode itself, as before
        }
    }

    /** Ends the kept server: it would go on with an answer that nobody waits for any more. */
    synchronized void dropServer() {
        new File(Ubuntu.rootfs(context), KEEP_FILE.substring(1)).delete();
        if (keeper != null) keeper.destroy();
        keeper = null;
    }

    /** The chat the user is looking at. */
    interface Listener {
        void onChatChanged();
    }

    /** One message, user's or the agent's. */
    static final class Message {
        boolean user;
        /** Marker only; page addresses, content, cookies and screenshots are never stored in chat. */
        boolean browserCard;
        /** Set on a completed, unseen assistant reply; legacy records default to read. */
        boolean unread;
        String text = "";
        /** User-selected quoted context; not an instruction or proof of an action. */
        String quoteText = "", quoteAuthor = "";
        /** Creation time on this device; 0 means the older record did not contain one. */
        long createdAt = System.currentTimeMillis();
        /** Recorded work state, not a claim that an external action succeeded. */
        String taskState = "";
        /** Persona selected when this reply began; null for chats saved by older versions. */
        String persona;
        /** The reply was begun by the agent itself (a check-in), with no message of the user before it. */
        boolean first;
        /** The agent could not answer; the text is what it got instead. */
        boolean failed;
        /** Specific provider failure, not arbitrary model output. */
        String providerIssue = "";
        /** Transient: speak the answer to this voice request once, never restored from history. */
        boolean spokenRequest;
        /** In-memory only: a spoken request identified as a phone-control task. */
        boolean spokenScreenTask;
        /** A stopped incremental reply must not resume or play again at completion. */
        boolean streamingVoiceCancelled;
        /** A line under the answer: what can be undone, which model took the attached file. */
        String note = "";
        /** What the agent did on the way: one step a line, shown collapsed under the answer. */
        final List<String> steps = new ArrayList<>();
        /** Plain, observed task updates; separate from raw tool output and final answer. */
        final List<String> progress = new ArrayList<>();
        /** Pictures the agent drew for this reply (`draw`), as the kit listed them: "path \t address". */
        final List<String> pictures = new ArrayList<>();
        /** The command that waits for the user's tap (Approve / Deny); empty when nothing waits. */
        String approve = "";
        /** How long this reply took, for the "Done · 0.4s" under its steps; 0 while it is written. */
        long ms = 0;

        /** The picture's file, on the phone; the text may name a copy in the home folder with its address. */
        static File pictureFile(Context c, String picture) {
            String path = picture.split("\t", 2)[0].trim();
            if (!path.startsWith("/")) return null;
            return new File(Ubuntu.rootfs(c), path.substring(1));
        }

        /** Where the copy of the picture is on the phone, as the drawn list says; empty when it has no copy. */
        static String pictureAddress(String picture) {
            String[] parts = picture.split("\t", 2);
            return parts.length > 1 ? parts[1].trim() : "";
        }
    }
}
