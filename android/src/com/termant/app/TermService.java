package com.termant.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;

/**
 * Owns the terminal sessions. Running as a foreground service keeps shells and
 * whatever runs in them alive while the app is in the background.
 */
public class TermService extends Service implements TerminalSessionClient {
    static final String ACTION_EXIT = "com.termant.app.EXIT";
    static final String ACTION_RING = "com.termant.app.RING";
    static final String ACTION_RULE = "com.termant.app.RULE";
    static final String ACTION_BOOT = "com.termant.app.BOOT";
    static final String ACTION_CARE = "com.termant.app.CARE";
    static final String ACTION_CARE_REPLY = "com.termant.app.CARE_REPLY";
    static final String ACTION_STOP_RING = "com.termant.app.STOP_RING";
    static final String ACTION_STOP_HANDSFREE = "com.termant.app.STOP_HANDSFREE";
    static final String ACTION_PRIVATE_APPROVAL = "com.termant.app.PRIVATE_APPROVAL";
    static final String EXTRA_LABEL = "label";
    private static final String ALARM_CHANNEL = "alarm";
    private static final int ALARM_NOTIFICATION_ID = 2;
    private static final long RING_LIMIT_MS = 5 * 60 * 1000;
    static final int MAX_SESSIONS = 8;
    private static final String CHANNEL = "sessions";
    private static final int NOTIFICATION_ID = 1;
    private static final String CALL_CHANNEL = "call";
    private static final int CALL_RING_ID = 6;
    private static final int WAKE_ARMED_ID = 4;

    /** The visible screen, if any. */
    interface Screen {
        void onSessionTextChanged(TerminalSession session);

        void onSessionListChanged();

        void onSessionExited(TerminalSession session);

        void onExitRequested();
    }

    class LocalBinder extends Binder {
        TermService service() {
            return TermService.this;
        }
    }

    final List<TerminalSession> sessions = new ArrayList<>();
    /** Sessions that were opened as AI agent tabs. */
    final Set<TerminalSession> agentSessions = new HashSet<>();
    /** The chat with the agent; lives here so a reply keeps arriving while the screen is closed. */
    Chat chat;
    /** Whether the terminal, not the chat, was the screen last shown. */
    boolean terminalShown;
    /** Automation rules; they keep running as long as this service does. */
    Rules rules;
    /** Check-ins the agent starts by itself. */
    Care care;
    /** Waits for "hey Termant" so a task can be given by voice; lives as long as this does. */
    private Wake wake;
    private OfflineScreenAgent offlineScreen;
    private boolean micHeldByOther;
    private boolean replyVoiceActive;
    /** Why the wake word has given up, to show in the notification, or empty. */
    private String wakeDetail = "";
    private long wakeTestUntil;
    private PhoneBridge bridge;
    /** The last reply each chat has read aloud, so a change is never read twice. */
    private final java.util.Map<String, Integer> readSoFar = new java.util.HashMap<>();
    /** When each chat was last seen working, so only a reply that just finished is read. */
    private final java.util.Map<String, Long> seenWorking = new java.util.HashMap<>();
    private Chat.Message streamingMessage;
    private StreamingReplyBuffer streamingBuffer;
    private boolean streamingStarted;
    private int streamingProgress;
    private MediaPlayer ringer;
    private boolean screenOff;
    private final android.content.BroadcastReceiver screenState = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            screenOff = Intent.ACTION_SCREEN_OFF.equals(intent.getAction());
            if (screenOff) Overlay.hide();
            surfacesChanged();
        }
    };
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ringTimeout = new Runnable() {
        @Override
        public void run() {
            stopRinging();
        }
    };
    private final IBinder binder = new LocalBinder();
    private Screen screen;
    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        Theme.apply(this);
        applyTerminalColors();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL, Lang.of(this).getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
        startForeground(NOTIFICATION_ID, buildNotification());
        chat = new Chat(this);
        ModelCatalogJob.schedule(this);
        chat.setWatcher(new Runnable() {
            @Override
            public void run() {
                surfacesChanged();
                TermantWidget.push(TermService.this);
                // Conversation text/progress updates call Chat.changed() on
                // the main thread, including while the conversation is busy.
                speakFinished();
            }
        });
        instance = this;
        PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
        screenOff = power == null || !power.isInteractive();
        android.content.IntentFilter screenFilter = new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
        screenFilter.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screenState, screenFilter);
        rules = new Rules(this);
        rules.start();
        care = new Care(this);
        care.start();
        bridge = new PhoneBridge(this);
        bridge.start();
        // The voice call's line, warm before the first call: a call must not
        // wait 20 seconds for its server. The watch stays with the service,
        // so a ring finds the phone whether the app is in front or behind.
        prewarmGvoice();
        prewarmAgent();
        gvoiceWatch();
        wake = new Wake(this, new Wake.Sink() {
            @Override public boolean onWakeDetected(String persona) {
                long deadline = wakeTestUntil;
                wakeTestUntil = 0;
                if (deadline == 0 || android.os.SystemClock.elapsedRealtime() > deadline) return false;
                android.widget.Toast.makeText(TermService.this, "Wake detected: " + persona.replace('_', ' ') + " (test only; no command sent)", android.widget.Toast.LENGTH_LONG).show();
                return true;
            }
            @Override
            public void onCommand(String text, String persona) {
                handler.post(() -> {
                    if (chat == null) return;
                    String selected = "termant".equals(persona) ? "" : persona;
                    if (!persona.isEmpty() && (!chat.selectPersonaChat(selected) || chat.isBusy())) {
                        android.widget.Toast.makeText(TermService.this, "That persona is busy; command not sent.", android.widget.Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (chat.isBusy()) {
                        android.widget.Toast.makeText(TermService.this, "This conversation is busy; command not sent.", android.widget.Toast.LENGTH_LONG).show();
                        return;
                    }
                    chat.sendSpoken(text);
                });
            }

            @Override
            public void onArmed(boolean armed) {
                if (armed) {
                    getSystemService(NotificationManager.class).notify(WAKE_ARMED_ID, armedNotification());
                } else {
                    getSystemService(NotificationManager.class).cancel(WAKE_ARMED_ID);
                }
            }

            @Override
            public void onProblem(String detail) {
                wakeDetail = detail;
                Config.setWakeWord(TermService.this, false);
                refreshNotification();
            }
        });
        if (Config.wakeWord(this)) wake.start();
        offlineScreen = new OfflineScreenAgent(this);
    }

    boolean offlineScreenOn() { return offlineScreen != null && offlineScreen.isOn(); }
    boolean startOfflineScreen(boolean hindi) {
        if (micHeldByOther || replyVoiceActive) return false;
        return offlineScreen != null && offlineScreen.start(hindi);
    }
    void stopOfflineScreen() { if (offlineScreen != null) offlineScreen.stop(); }

    void handsFreeStarted() { if (wake != null) wake.suspend(true); }
    void handsFreeStopped() { if (wake != null && !micHeldByOther && !replyVoiceActive && !offlineScreenOn()) wake.suspend(false); }

    /** Settings: wait for "hey Termant" in the background, or stop waiting. */
    void setWakeWord(boolean on) {
        if (wake == null) return;
        if (on == wake.isOn()) {
            Config.setWakeWord(this, on);
            return;
        }
        wakeDetail = "";
        Config.setWakeWord(this, on);
        if (on) {
            wake.start(offlineScreenOn() || replyVoiceActive || micHeldByOther || CallActivity.blocksAgentVoice());
        } else {
            wake.stop();
            getSystemService(NotificationManager.class).cancel(WAKE_ARMED_ID);
        }
        refreshNotification();
    }

    /** The next wake is consumed as a test; it can never dispatch a task. */
    boolean testOfflineWake() {
        if (wake == null || !wake.isOn() || !Config.offlineWake(this) || micHeldByOther || replyVoiceActive || offlineScreenOn()) return false;
        wakeTestUntil = android.os.SystemClock.elapsedRealtime() + 30_000;
        return true;
    }

    /** A changed speech engine takes effect on the next wake-word session. */
    void speechEngineChanged() {
        if (wake == null || !wake.isOn()) return;
        wake.destroy();
        wake.start(micHeldByOther || replyVoiceActive || offlineScreenOn() || CallActivity.blocksAgentVoice());
    }

    /** The app's own microphone button is listening now, so the wake word must be quiet. */
    void pauseWake() {
        cancelStreamingVoice();
        micHeldByOther = true;
        if (wake != null) wake.suspend(true);
        if (offlineScreen != null) offlineScreen.suspend(true);
    }

    void resumeWake() {
        micHeldByOther = false;
        resumeWhenSafe();
    }

    /** Reply synthesis/playback holds wake and screen listening independently of the call mic. */
    void setReplyVoiceActive(boolean active) {
        if (replyVoiceActive == active) return;
        replyVoiceActive = active;
        if (active) {
            if (wake != null) wake.suspend(true);
            if (offlineScreen != null) offlineScreen.suspend(true);
        } else resumeWhenSafe();
    }

    private void resumeWhenSafe() {
        if (micHeldByOther || replyVoiceActive) return;
        if (offlineScreenOn()) {
            if (wake != null) wake.suspend(true);
            offlineScreen.suspend(MainActivity.isOnScreen());
        } else if (wake != null) wake.suspend(false);
    }

    /** Chat and screen-only listening must never own the mic at the same time. */
    void screenVoiceForegroundChanged(boolean foreground) {
        if (offlineScreenOn()) offlineScreen.suspend(foreground || micHeldByOther || replyVoiceActive);
    }

    /** Shown for a moment when the wake word is heard: now the task is wanted. */
    private Notification armedNotification() {
        int immutable = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent open = PendingIntent.getActivity(this, 4,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), immutable);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(Lang.of(this).getString(R.string.app_name))
                .setContentText(Lang.of(this).getString(R.string.wake_armed))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(15 * 1000);
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH);
        return b.build();
    }

    /** Terminal palette matching the app's theme (dark or light). */
    static void applyTerminalColors() {
        boolean light = Theme.isLight();
        // On a light background "white" has to be a grey that can be read, as in other light terminals.
        String[] ansi = light ? new String[]{
                "#24292f", "#cf222e", "#116329", "#9a6700", "#0969da", "#8250df", "#1b7c83", "#6e7781",
                "#57606a", "#a40e26", "#1a7f37", "#7d4e00", "#218bff", "#a475f9", "#3192aa", "#8c959f"}
                : new String[]{
                "#484f58", "#ff7b72", "#3fb950", "#d29922", "#58a6ff", "#bc8cff", "#39c5cf", "#b1bac4",
                "#6e7681", "#ffa198", "#56d364", "#e3b341", "#79c0ff", "#d2a8ff", "#56d4dd", "#f0f6fc"};
        java.util.Properties p = new java.util.Properties();
        p.setProperty("foreground", light ? "#24292f" : "#e6edf3");
        p.setProperty("background", light ? "#f6f8fa" : "#0d1117");
        p.setProperty("cursor", light ? "#d25a2e" : "#ff7a45");
        for (int i = 0; i < ansi.length; i++) p.setProperty("color" + i, ansi[i]);
        com.termux.terminal.TerminalColors.COLOR_SCHEME.updateWith(p);
    }

    /** The theme was changed: terminals that are already open take the new colours too. */
    void recolorTerminals() {
        applyTerminalColors();
        for (TerminalSession s : sessions) {
            if (s.getEmulator() != null) s.getEmulator().mColors.reset();
        }
    }

    /** Called when Ubuntu has just been (re)installed. */
    void onUbuntuReady() {
        if (bridge != null) bridge.publish();
        prewarmGvoice(); // Ubuntu may have just arrived: the line waits no longer
        prewarmAgent(); // and the kept server with it
    }

    /**
     * The kept OpenCode server, warm before the first message: an answer that
     * starts soon after the app does must not pay for the server's start. The
     * local model never takes this server, so it is not warmed for it.
     */
    private void prewarmAgent() {
        new Thread("agent-prewarm") {
            @Override
            public void run() {
                if (!Ubuntu.isInstalled(TermService.this)) return;
                if (Config.activeModel(TermService.this).startsWith("local/")) return;
                try {
                    if (chat != null) chat.keepServer();
                } catch (Exception e) {
                    // then the first message pays for the start, as before
                }
            }
        }.start();
    }

    /** The gvoice server inside Ubuntu, on a worker: the first call must not wait for it. */
    private void prewarmGvoice() {
        new Thread("gvoice-prewarm") {
            @Override
            public void run() {
                if (Ubuntu.isInstalled(TermService.this)) {
                    Gvoice.of(TermService.this).ensureRunning();
                }
            }
        }.start();
    }

    /**
     * The line's watch, for the life of the service: a ring while the app is
     * in front takes the phone to the call screen; a ring while it is behind
     * is the notification, and the notification's button is the pickup.
     */
    private void gvoiceWatch() {
        Gvoice.of(this).startWatching(new Gvoice.Watch() {
            @Override
            public void onIncoming(String stamp) {
                if (MainActivity.isOnScreen()) {
                    try {
                        CallActivity.open(TermService.this, Gvoice.of(TermService.this).ringUrl(stamp));
                    } catch (Exception e) {
                        // a ring must never kill the assistant
                        android.util.Log.e("Termant", "the call screen would not open", e);
                    }
                } else {
                    ringNotification(Gvoice.of(TermService.this).ringUrl(stamp));
                }
            }

            @Override
            public void onQuiet() {
                getSystemService(NotificationManager.class).cancel(CALL_RING_ID);
            }
        });
    }

    /** A ring while the app is behind: the notification is the ring, its button the pickup. */
    private void ringNotification(String url) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CALL_CHANNEL, Lang.of(this).getString(R.string.call_channel), NotificationManager.IMPORTANCE_HIGH);
            channel.setShowBadge(false);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CALL_CHANNEL) : new Notification.Builder(this);
        b.setContentTitle(getString(R.string.call_ring_title))
                .setContentText(getString(R.string.call_ring_text))
                .setSmallIcon(R.drawable.ic_notification)
                .setOngoing(true)
                .setContentIntent(callPendingIntent(url))
                // its own group, so the system's auto-grouping (which folds every
                // ungrouped notification of the app together) leaves it alone: a
                // ring must show its pickup button, not hide inside a summary
                .setGroup(CALL_CHANNEL);
        b.addAction(new Notification.Action.Builder(null, getString(R.string.call_pickup), callPendingIntent(url)).build());
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH);
        getSystemService(NotificationManager.class).notify(CALL_RING_ID, b.build());
    }

    /** The tap that takes the phone from the notification to the ringing call. */
    private PendingIntent callPendingIntent(String url) {
        Intent i = new Intent(this, CallActivity.class);
        i.putExtra(CallActivity.EXTRA_URL, url);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(this, url.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_EXIT.equals(action)) {
            exit();
        } else if (ACTION_RING.equals(action)) {
            String label = intent.getStringExtra(EXTRA_LABEL);
            startRinging(label == null ? "Alarm" : label);
        } else if (ACTION_STOP_RING.equals(action)) {
            stopRinging();
        } else if (ACTION_STOP_HANDSFREE.equals(action)) {
            stopOfflineScreen();
        } else if (ACTION_PRIVATE_APPROVAL.equals(action)) {
            Ask.Question q = Ask.pending();
            android.app.KeyguardManager lock = (android.app.KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            // Notifications can truncate the request. Their action can only cancel,
            // never approve; even an older action with a choice extra fails closed.
            if (q != null && q.privateApproval && lock != null && !lock.isKeyguardLocked()
                    && q.nonce.equals(intent.getStringExtra("question"))) Ask.close(q);
        } else if (ACTION_RULE.equals(action) && intent.getData() != null) {
            try {
                rules.onAlarm(Integer.parseInt(intent.getData().getLastPathSegment()));
            } catch (NumberFormatException e) {
                // not one of ours
            }
        } else if (ACTION_BOOT.equals(action)) {
            rules.fire("boot");
        } else if (ACTION_CARE.equals(action) && intent.getData() != null) {
            care.onAlarm(intent.getData());
        } else if (ACTION_CARE_REPLY.equals(action)) {
            care.onReply(intent);
        }
        // Restarted by Android if it is ever killed, so rules keep working.
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if ((level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                && level <= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                || level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            OfflineReplyVoice.evict();
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        OfflineReplyVoice.evict();
    }

    @Override
    public void onDestroy() {
        cancelStreamingVoice();
        OfflineReplyVoice.evict();
        instance = null;
        try { unregisterReceiver(screenState); } catch (Exception ignored) { }
        handler.removeCallbacks(surfaces);
        Ask.close(Ask.pending());
        Overlay.hide();
        killAll();
        setWakeLock(false);
        stopRinging();
        rules.stop();
        Gvoice.of(this).destroy(); // the line, its server and its wake lock go with the service
        if (bridge != null) bridge.stop();
        if (offlineScreen != null) offlineScreen.stop();
        LocalModel.shutdown();
        if (wake != null) wake.destroy();
        ChatBrowser.stopAll();
        super.onDestroy();
    }

    void setScreen(Screen s) {
        screen = s;
    }

    // ------------------------------------------------------------ over other apps

    private static volatile TermService instance;
    private static final String QUESTION_CHANNEL = "questions";
    private static final String APPROVAL_CHANNEL = "screen_approvals";
    private static final int QUESTION_NOTIFICATION_ID = 3;
    private Ask.Question notified;
    private final Runnable surfaces = new Runnable() {
        @Override
        public void run() {
            // Use one bottom surface: the live dock when present, otherwise the
            // task/approval overlay. Keep consent on the unchanged target screen.
            Ask.Question q = Ask.pending();
            android.app.KeyguardManager keyguard = (android.app.KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            boolean unlocked = !screenOff && keyguard != null && !keyguard.isKeyguardLocked();
            LiveCallDock.syncStatus(chat);
            boolean inDock = LiveCallDock.syncApproval(unlocked ? q : null);
            boolean taskStatus = q == null && chat.isBusy() && !chat.quiet() && !LiveCallDock.isShown();
            if (unlocked && !inDock && ((q != null && q.privateApproval) || taskStatus))
                Overlay.sync(TermService.this);
            else Overlay.hide();
            if (!chat.isBusy()) Overlay.resetBusy();
            MainActivity.showQuestion();
            notifyQuestion();
            if (care != null) care.sync();
        }
    };

    /** The running service, or null. */
    static TermService get() {
        return instance;
    }

    /**
     * Something changed that decides what is shown where: the agent started
     * or finished, it has a question, Termant came to the screen or left it,
     * or Screen control was turned on or off. May be called from any thread.
     */
    void surfacesChanged() {
        handler.removeCallbacks(surfaces);
        handler.post(surfaces);
    }

    static void pokeSurfaces() {
        TermService running = instance;
        if (running != null) running.surfacesChanged();
    }

    /** Cancel without allowing later snapshots or completion to restart the same reply. */
    void cancelStreamingVoice() {
        if (streamingMessage != null) streamingMessage.streamingVoiceCancelled = true;
        streamingMessage = null; streamingBuffer = null; streamingStarted = false; streamingProgress = 0;
        StreamingReplyVoice.stop();
    }

    private boolean voiceLocationAllowed(Chat.Message message, boolean explicitVoice) {
        boolean foreground = MainActivity.isOnScreen();
        if (foreground || !explicitVoice) return foreground;
        ScreenService screen = ScreenService.get();
        boolean protectedScreen = screen == null || screen.isScreenBlocked();
        return SpokenReplyPolicy.visibleOrScreenTask(false, true,
                message != null && message.spokenScreenTask, protectedScreen);
    }

    /** An unavailable phone engine falls back only if no streaming audio was submitted. */
    void streamingVoiceFallback(Chat.Message m, String text, boolean spoken) {
        if (chat == null || chat.onScreen().lastMessage() != m || chat.isBusy() || m.streamingVoiceCancelled
                || Config.personaVoiceMuted(this, m.persona)
                || !SpokenReplyPolicy.allowed(true, voiceLocationAllowed(m, spoken), CallActivity.blocksAgentVoice(),
                        micHeldByOther, m.user, m.failed, !m.approve.isEmpty(), text)) return;
        if (spoken) ReplySpeech.start(this, m, text, m.persona);
        else Speak.speak(this, text);
    }

    /** Speak stable visible chunks during a reply, without repeating them after completion. */
    void speakFinished() {
        Conversation c = chat.onScreen();
        Chat.Message m = c.lastMessage();
        if (c.isBusy()) {
            seenWorking.put(c.id(), System.currentTimeMillis());
            boolean wantsVoice = m != null && !Config.personaVoiceMuted(this, m.persona)
                    && (m.spokenRequest || Config.speakReplies(this));
            boolean locationAllowed = m != null && voiceLocationAllowed(m, m.spokenRequest);
            String available = m == null ? "" : m.text;
            boolean allowed = m != null && SpokenReplyPolicy.allowed(wantsVoice, locationAllowed,
                    CallActivity.blocksAgentVoice(), micHeldByOther, m.user, m.failed,
                    !m.approve.isEmpty(), available);
            if (!allowed || m.streamingVoiceCancelled) {
                if (streamingMessage != null && (streamingMessage != m || !wantsVoice || !locationAllowed
                        || CallActivity.blocksAgentVoice() || micHeldByOther || (m != null && (m.failed || !m.approve.isEmpty()
                        || (streamingStarted && m.text.trim().isEmpty())))))
                    cancelStreamingVoice();
                return;
            }
            if (streamingMessage != m) {
                Speak.stop();
                streamingMessage = m; streamingBuffer = new StreamingReplyBuffer(); streamingStarted = false; streamingProgress = 0;
            }
            // Lease the prewarmed model, or load it in the background if it
            // was not ready, while the rest of the reply is still arriving.
            if (!streamingStarted && OfflineReplyModel.present(this)) {
                StreamingReplyVoice.start(this, m, m.spokenRequest);
                streamingStarted = true;
            }
            java.util.List<String> pieces = streamingBuffer.update(m.text, false);
            if (streamingBuffer.changed()) { cancelStreamingVoice(); return; }
            if (!pieces.isEmpty()) {
                if (!streamingStarted) {
                    StreamingReplyVoice.start(this, m, m.spokenRequest);
                    streamingStarted = true;
                }
                StreamingReplyVoice.add(m, pieces);
            }
            return;
        }
        Long working = seenWorking.remove(c.id());
        if (working == null || System.currentTimeMillis() - working > 10 * 60_000L || m == null) return;
        boolean spoken = m.spokenRequest;
        m.spokenRequest = false;
        boolean safePhoneWarning = spoken && m.spokenScreenTask && m.failed
                && m.text.equals(Lang.of(this).getString(R.string.chat_phone_unverified));
        if (Config.personaVoiceMuted(this, m.persona) || (!spoken && !Config.speakReplies(this)) || m.user || (m.failed && !safePhoneWarning) || !m.approve.isEmpty()
                || m.text.trim().isEmpty() || m.streamingVoiceCancelled) {
            if (streamingMessage == m) cancelStreamingVoice();
            return;
        }
        if (spoken && !SpokenReplyPolicy.allowed(true, voiceLocationAllowed(m, true), CallActivity.blocksAgentVoice(),
                micHeldByOther, m.user, m.failed && !safePhoneWarning, !m.approve.isEmpty(), m.text)) {
            if (streamingMessage == m) cancelStreamingVoice();
            return;
        }
        Integer read = readSoFar.get(c.id());
        if (!spoken && !streamingStarted && read != null && read >= c.messages().size() - 1) {
            if (streamingMessage == m) cancelStreamingVoice();
            return;
        }
        readSoFar.put(c.id(), c.messages().size() - 1);
        if (streamingMessage == m && streamingStarted && StreamingReplyVoice.owns(m)) {
            java.util.List<String> remaining = streamingBuffer.update(m.text, true);
            if (streamingBuffer.changed()) { cancelStreamingVoice(); return; }
            StreamingReplyVoice.add(m, remaining);
            streamingMessage = null; streamingBuffer = null; streamingStarted = false; streamingProgress = 0;
            StreamingReplyVoice.finish(m, m.text);
            return;
        }
        streamingMessage = null; streamingBuffer = null; streamingStarted = false; streamingProgress = 0;
        if (spoken) ReplySpeech.start(this, m, m.text, m.persona);
        else Speak.speak(this, m.text);
    }

    /** A question nobody can see (Termant not on screen, no card over other apps) becomes a notification. */
    private void notifyQuestion() {
        Ask.Question q = Ask.pending();
        NotificationManager nm = getSystemService(NotificationManager.class);
        boolean unseen = q != null && !MainActivity.isOnScreen() && !Overlay.isShown();
        if (!unseen) {
            if (notified != null) nm.cancel(QUESTION_NOTIFICATION_ID);
            notified = null;
            return;
        }
        if (q == notified) return;
        notified = q;
        Context words = Lang.of(this);
        String channel = q.privateApproval ? APPROVAL_CHANNEL : QUESTION_CHANNEL;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(channel, words.getString(R.string.ask_channel),
                    q.privateApproval ? NotificationManager.IMPORTANCE_LOW : NotificationManager.IMPORTANCE_HIGH));
        }
        int immutable = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent open = PendingIntent.getActivity(this, 3,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), immutable);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, channel) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(words.getString(R.string.ask_notification))
                .setContentText(q.privateApproval ? words.getString(R.string.ask_private_notification) : q.text)
                .setStyle(new Notification.BigTextStyle().bigText(
                        q.privateApproval ? words.getString(R.string.ask_private_notification) : q.text))
                .setContentIntent(open)
                .setAutoCancel(true);
        if (q.privateApproval) b.setVisibility(Notification.VISIBILITY_SECRET);
        if (q.privateApproval) {
            Intent cancel = new Intent(this, TermService.class).setAction(ACTION_PRIVATE_APPROVAL)
                    .setData(Uri.parse("termant://approval/" + q.nonce + "/cancel"))
                    .putExtra("question", q.nonce);
            PendingIntent dismiss = PendingIntent.getService(this, 0, cancel,
                    immutable | PendingIntent.FLAG_ONE_SHOT);
            b.addAction(new Notification.Action.Builder(R.drawable.ic_notification,
                    words.getString(R.string.ask_close), dismiss).build());
        }
        if (Build.VERSION.SDK_INT < 26) b.setPriority(q.privateApproval ? Notification.PRIORITY_LOW : Notification.PRIORITY_HIGH);
        nm.notify(QUESTION_NOTIFICATION_ID, b.build());
        android.util.Log.i("Termant", "ask: shown as a notification");
    }

    // ------------------------------------------------------------ sessions

    TerminalSession createSession() {
        return createSession(Ubuntu.shellCommand(this));
    }

    TerminalSession createSession(String[] command) {
        if (sessions.size() >= MAX_SESSIONS) return null;
        TerminalSession session = new TerminalSession(
                Ubuntu.proot(this).getPath(),
                getFilesDir().getPath(),
                command,
                Ubuntu.hostEnvironment(this),
                5000,
                this);
        sessions.add(session);
        changed();
        return session;
    }

    void removeSession(TerminalSession session) {
        session.finishIfRunning();
        sessions.remove(session);
        agentSessions.remove(session);
        changed();
    }

    void killAll() {
        for (TerminalSession s : sessions) s.finishIfRunning();
        sessions.clear();
        agentSessions.clear();
    }

    /** Stops everything: sessions, notification, service and the screen. */
    void exit() {
        killAll();
        chat.stopAll(); // the task on screen and the one running behind it
        setWakeLock(false);
        stopRinging();
        if (screen != null) screen.onExitRequested();
        stopForeground(true);
        stopSelf();
    }

    /** Writes the notification again, in the language just chosen in Settings. */
    void refreshNotification() {
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, buildNotification());
    }

    private void changed() {
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, buildNotification());
        if (screen != null) screen.onSessionListChanged();
    }

    // ------------------------------------------------------------ ringing

    /** Plays the phone's alarm sound in a loop, with a notification to stop it. */
    void startRinging(String label) {
        stopRinging();
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    ALARM_CHANNEL, "Alarms", NotificationManager.IMPORTANCE_HIGH);
            channel.setSound(null, null); // the sound is played below, on the alarm volume
            nm.createNotificationChannel(channel);
        }
        int immutable = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, TermService.class).setAction(ACTION_STOP_RING), immutable);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), immutable);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, ALARM_CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(label)
                .setContentText(Lang.of(this).getString(R.string.alarm_ringing))
                .setCategory(Notification.CATEGORY_ALARM)
                .setOngoing(true)
                .setContentIntent(stop)
                .setFullScreenIntent(open, true)
                .addAction(new Notification.Action.Builder(null, Lang.of(this).getString(R.string.alarm_stop), stop).build());
        nm.notify(ALARM_NOTIFICATION_ID, b.build());

        Uri sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (sound == null) sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        if (sound == null) sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        try {
            MediaPlayer player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            player.setDataSource(this, sound);
            player.setLooping(true);
            player.prepare();
            player.start();
            ringer = player;
        } catch (Exception e) {
            android.util.Log.e("Termant", "cannot play the alarm sound", e);
        }
        Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (v != null && v.hasVibrator()) v.vibrate(new long[]{0, 600, 400}, 0);
        android.util.Log.i("Termant", "ringing: " + label);
        handler.postDelayed(ringTimeout, RING_LIMIT_MS);
    }

    void stopRinging() {
        handler.removeCallbacks(ringTimeout);
        if (ringer != null) {
            try {
                ringer.stop();
            } catch (Exception e) {
                // not playing
            }
            ringer.release();
            ringer = null;
        }
        Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (v != null) v.cancel();
        getSystemService(NotificationManager.class).cancel(ALARM_NOTIFICATION_ID);
    }

    boolean hasWakeLock() {
        return wakeLock != null;
    }

    /** Stops Android from pausing the processor while the screen is off. */
    void setWakeLock(boolean on) {
        if (on == (wakeLock != null)) return;
        if (on) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "termant:sessions");
            wakeLock.acquire();
        } else {
            wakeLock.release();
            wakeLock = null;
        }
    }

    private Notification buildNotification() {
        int immutable = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), immutable);
        PendingIntent exit = PendingIntent.getService(this, 1,
                new Intent(this, TermService.class).setAction(ACTION_EXIT), immutable);

        int count = sessions.size();
        String text = count == 0 ? Lang.of(this).getString(R.string.notification_text_none) : count == 1
                ? Lang.of(this).getString(R.string.notification_text_one)
                : Lang.of(this).getString(R.string.notification_text_many, count);
        if (IndicModelManager.downloading()) {
            text += " · " + Lang.of(this).getString(R.string.screen_hindi_notification, IndicModelManager.percent());
        }
        if (offlineScreenOn()) {
            text = text + " · " + Lang.of(this).getString(offlineScreen.isPaused()
                    ? R.string.offline_screen_paused : R.string.offline_screen_notification)
                    + " · " + offlineScreen.queued();
        } else if (wake != null && wake.isOn()) {
            text = text + " · " + Lang.of(this).getString(R.string.notification_wake);
        } else if (!wakeDetail.isEmpty()) {
            text = text + " · " + Lang.of(this).getString(R.string.notification_wake_off, wakeDetail);
        }

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(Lang.of(this).getString(R.string.app_name))
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .addAction(new Notification.Action.Builder(null, Lang.of(this).getString(R.string.notification_exit), exit).build());
        if (offlineScreenOn()) {
            PendingIntent stopMic = PendingIntent.getService(this, 9,
                    new Intent(this, TermService.class).setAction(ACTION_STOP_HANDSFREE), immutable);
            b.addAction(new Notification.Action.Builder(null, Lang.of(this).getString(R.string.voice_stop), stopMic).build());
        }
        return b.build();
    }

    // ------------------------------------------------------------ TerminalSessionClient

    @Override
    public void onTextChanged(TerminalSession session) {
        if (screen != null) screen.onSessionTextChanged(session);
    }

    @Override
    public void onTitleChanged(TerminalSession session) {
        if (screen != null) screen.onSessionListChanged();
    }

    @Override
    public void onSessionFinished(TerminalSession session) {
        if (screen != null) {
            screen.onSessionExited(session);
        } else if (session.getExitStatus() == 0) {
            sessions.remove(session);
            agentSessions.remove(session);
            changed();
        }
    }

    @Override
    public void onCopyTextToClipboard(TerminalSession session, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("Termant", text));
    }

    @Override
    public void onPasteTextFromClipboard(TerminalSession session) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        CharSequence text = clip.getItemAt(0).coerceToText(this);
        if (text != null && text.length() > 0 && session.getEmulator() != null) {
            session.getEmulator().paste(text.toString());
        }
    }

    @Override
    public void onBell(TerminalSession session) {
    }

    @Override
    public void onColorsChanged(TerminalSession session) {
    }

    @Override
    public void onTerminalCursorStateChange(boolean state) {
    }

    @Override
    public Integer getTerminalCursorStyle() {
        return null;
    }

    @Override
    public void logError(String tag, String message) {
        android.util.Log.e(tag, message);
    }

    @Override
    public void logWarn(String tag, String message) {
        android.util.Log.w(tag, message);
    }

    @Override
    public void logInfo(String tag, String message) {
    }

    @Override
    public void logDebug(String tag, String message) {
    }

    @Override
    public void logVerbose(String tag, String message) {
    }

    @Override
    public void logStackTraceWithMessage(String tag, String message, Exception e) {
        android.util.Log.e(tag, message, e);
    }

    @Override
    public void logStackTrace(String tag, Exception e) {
        android.util.Log.e(tag, "error", e);
    }
}
