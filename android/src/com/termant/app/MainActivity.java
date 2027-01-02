package com.termant.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;

import java.util.List;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.termux.terminal.TerminalSession;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

/** The screen: first-run setup, then the terminal with session tabs and an extra-keys row. */
public class MainActivity extends Activity
        implements ServiceConnection, TermService.Screen, Installer.Listener, TerminalViewClient {

    private static final int REQUEST_STORAGE = 1;
    private static final int REQUEST_VOICE = 2;
    private static final int REQUEST_SMS = 3;
    private static final int REQUEST_MIC = 4;
    private static final int REQUEST_CALL_MIC = 7;
    private static final int REQUEST_ATTACH = 5;
    private static final int REQUEST_CONTACTS = 6;
    private static final int REQUEST_WALLPAPER = 8;
    /** The biggest file the chat takes with a message. */
    private static final long ATTACH_LIMIT = 200L * 1024 * 1024;
    private String pendingSharedText = "";
    private final java.util.ArrayList<android.net.Uri> pendingSharedImages = new java.util.ArrayList<>();


    // Colours come from Theme (dark/light). These methods keep old call sites working.
    static int bg() {
        return Theme.bg();
    }

    static int surface() {
        return Theme.surface();
    }

    static int surfaceHigh() {
        return Theme.surfaceHigh();
    }

    static int text() {
        return Theme.text();
    }

    static int muted() {
        return Theme.muted();
    }

    static int accent() {
        return Theme.accent();
    }

    static int onAccent() {
        return Theme.onAccent();
    }

    static int error() {
        return Theme.error();
    }

    static int keyText() {
        return Theme.keyText();
    }

    private static volatile boolean onScreen;

    /** Android only lets an app open other apps (Clock, browser) while it is visible. */
    static boolean isOnScreen() {
        return onScreen;
    }

    private boolean resumedForRead;
    private View selectedPanel;
    /** A reply is read only while its chat is actually the focused, unlocked foreground panel. */
    static boolean readingChat(Chat chat) {
        MainActivity a = visible;
        if (a == null || !a.resumedForRead || a.service == null || a.service.chat != chat
                || a.selectedPanel != a.chatPanel || !a.hasWindowFocus()) return false;
        android.app.KeyguardManager lock = (android.app.KeyguardManager) a.getSystemService(Context.KEYGUARD_SERVICE);
        return lock != null && !lock.isKeyguardLocked();
    }

    private void markVisibleChatRead() {
        if (service != null && readingChat(service.chat)) service.chat.markCurrentRead();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) markVisibleChatRead();
    }

    /** Refresh only the configurable chat surface; keep draft, attachments and running tasks. */
    static void dynamicUiChanged() {
        MainActivity activity = visible;
        if (activity != null) activity.runOnUiThread(() -> {
            if (visible != activity) return;
            if (activity.chatPanel != null) activity.chatPanel.applyDynamicUi();
            if (activity.homePanel != null) activity.homePanel.applyDynamicUi();
            if (activity.settingsPanel != null) activity.settingsPanel.refresh();
        });
    }

    private SharedPreferences prefs;
    private TermService service;
    private TerminalSession current;
    /** The chat a tapped notification points at, until the service is bound to open it. */
    private String openChat = "";

    private View setupPanel;
    private TextView setupStatus, setupError;
    private ProgressBar setupBar;
    private Button retryButton;

    private View terminalPanel;
    private ChatView chatPanel;
    private HomeView homePanel;
    private boolean useHome, homeOnReady, settingsFromHome;
    private VoiceView voicePanel;
    private SettingsView settingsPanel;
    /** The two faces of the app: the chat, and the voice. The terminal and the settings open from the chat. */
    private LinearLayout segment;
    private LinearLayout segmentWrap;
    private TextView segChat, segVoice;

    /** The tabs above the panels: chat, contacts, calls. */

    /** The Call button asked for the mic permission; the answer may still start a call. */
    private boolean callWanted;
    private Runnable localModelWatcher;
    /** The offline model's download says something: the settings row follows it. */
    private Runnable speechModelWatcher;
    private int lastLocalState;
    private static MainActivity visible;
    private TerminalView terminal;
    private LinearLayout tabs;
    private View askBar, keyRows;
    private EditText askInput;
    private TextView ctrlKey, altKey;
    private android.widget.ImageView askMic;
    /** Dictation: the listener, where its words go, and what was in the box before. */
    private Voice voice;
    private boolean voiceInChat;
    private boolean voiceInVoicePanel;
    private boolean voiceWanted; // the ear the user left open: it re-opens after every sentence and pause
    private boolean startOfflineScreenAfterPermission;
    private boolean screenHindiRequested;
    private String voiceBefore = "";
    private boolean ctrl, alt;
    private int fontSize, minFont, maxFont;

    // ------------------------------------------------------------ lifecycle

    /** Set while the screens are rebuilt after a change of language or theme, to land in Settings again. */
    private static boolean backToSettings;

    /** Set when an external surface asks for Settings: land there once the screen is up. */
    private static boolean openSettingsOnce;

    /** Opens Termant on its Settings screen from another surface. */
    static void openSettings(Context c) {
        openSettingsOnce = true;
        try {
            c.startActivity(new Intent(c, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } catch (Exception e) {
            openSettingsOnce = false;
        }
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Lang.wrap(base));
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("screen_voice_permission_pending", startOfflineScreenAfterPermission);
        state.putBoolean("screen_voice_hindi", screenHindiRequested);
        state.putBoolean("use_persona_home", useHome);
        state.putBoolean("home_visible", homePanel != null && homePanel.getVisibility() == View.VISIBLE);
        state.putBoolean("settings_from_home", settingsFromHome);
        state.putString("pending_shared_text", pendingSharedText);
        state.putParcelableArrayList("pending_shared_images", pendingSharedImages);
    }

    @Override
    protected void onCreate(Bundle state) {
        Theme.apply(this);
        setTheme(Theme.isLight() ? R.style.AppTheme_Light : R.style.AppTheme);
        getWindow().setStatusBarColor(Theme.bg());
        getWindow().setNavigationBarColor(Theme.bg());
        super.onCreate(state);
        if (state != null) {
            startOfflineScreenAfterPermission = state.getBoolean("screen_voice_permission_pending", false);
            screenHindiRequested = state.getBoolean("screen_voice_hindi", false);
            useHome = state.getBoolean("use_persona_home", false);
            homeOnReady = state.getBoolean("home_visible", false);
            settingsFromHome = state.getBoolean("settings_from_home", false);
            pendingSharedText = state.getString("pending_shared_text", "");
            java.util.ArrayList<android.net.Uri> restored = state.getParcelableArrayList("pending_shared_images");
            if (restored != null) pendingSharedImages.addAll(restored);
        } else {
            Intent opening = getIntent();
            homeOnReady = opening != null && Intent.ACTION_MAIN.equals(opening.getAction())
                    && opening.hasCategory(Intent.CATEGORY_LAUNCHER);
            useHome = homeOnReady;
        }
        if (Theme.isLight() && Build.VERSION.SDK_INT >= 26) {
            // dark icons in the navigation bar too; the status bar's come from the style
            View decor = getWindow().getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        prefs = getSharedPreferences("termant", MODE_PRIVATE);

        // Fast start: wake the voice line in the background as soon as the
        // app opens, so the first spoken answer does not wait for it.
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Gvoice.of(MainActivity.this).ensureRunning();
                } catch (Exception e) {
                    // the line will wake when it is first needed
                }
            }
        }, "termant-warm").start();

        float density = getResources().getDisplayMetrics().density;
        minFont = (int) (5 * density);
        maxFont = (int) (40 * density);
        fontSize = Math.max(minFont, Math.min(maxFont, prefs.getInt("font", (int) (12 * density))));

        // the two faces stand under one toggle; the terminal and the settings
        // open from the chat, the way the people and the calls once had tabs
        LinearLayout rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);
        rootView.setFitsSystemWindows(true);
        rootView.addView(buildSegment());
        FrameLayout panels = new FrameLayout(this);
        rootView.addView(panels, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        terminalPanel = buildTerminalPanel();
        setupPanel = buildSetupPanel();
        chatPanel = new ChatView(this, new ChatView.Host() {
            @Override public void onChats() { useHome = true; showHome(); }
            @Override
            public void onOpenTerminal() {
                showTerminal();
            }

            @Override
            public void onVoiceToggle() {
                MainActivity.this.onVoiceToggle();
            }

            @Override
            public void onSettings() {
                showSettings();
            }

            @Override
            public void onScreenAgent() {
                screenVoiceDialog();
            }

            @Override
            public void onOpenBrowser() {
                openBrowser();
            }

            @Override
            public void onPickWorkspace() {
                pickWorkspace();
            }

            @Override
            public void onPickModel() {
                pickModel(false);
            }

            @Override
            public void onOpenArena() {
                openArena();
            }

            @Override
            public void onAttach() {
                pickAttachment();
            }

            @Override
            public void onCall() {
                startCall();
            }

        });
        homePanel = new HomeView(this, new HomeView.Host() {
            @Override public void openPersona(String persona) {
                if (service == null) return;
                if (!service.chat.selectPersonaChat(persona)) {
                    Toast.makeText(MainActivity.this, "Two tasks are already running. Wait for one to finish before opening another chat.", Toast.LENGTH_LONG).show();
                    return;
                }
                chatPanel.setMessengerMode(true);
                showChat();
            }
            @Override public void callPersona(String persona) {
                if (service == null || !service.chat.selectPersonaChat(persona)) {
                    Toast.makeText(MainActivity.this, "Cannot switch personas while two tasks are running.", Toast.LENGTH_LONG).show();
                    return;
                }
                startCall();
            }
            @Override public void openConversation(String id) {
                if (service == null) return;
                if (!service.chat.openTask(id)) {
                    Toast.makeText(MainActivity.this, "Two tasks are running, or that chat is no longer available.", Toast.LENGTH_LONG).show();
                    return;
                }
                chatPanel.setMessengerMode(true);
                showChat();
            }
            @Override public void openSettings() { settingsFromHome = true; showSettings(); }
            @Override public void openHistory() { showChat(); chatPanel.post(() -> chatPanel.showHistory()); }
            @Override public void openTerminal() { showTerminal(); }
            @Override public void showQuestion() { syncQuestion(); }
        });
        settingsPanel = new SettingsView(this, new SettingsView.Host() {
            @Override
            public void onOpenTerminal() { showTerminal(); }

            @Override
            public void onCloseSettings() {
                if (settingsFromHome) showHome(); else showChat();
            }

            @Override
            public void onPickModel() {
                pickModel(false);
            }

            @Override
            public void onPickPersona() {
                pickPersona();
            }

            @Override
            public void onPickWorkspace() {
                pickWorkspace();
            }

            @Override
            public void onAskSms() {
                askForSms();
            }

            @Override
            public void onOpenArena() {
                openArena();
            }

            @Override
            public void onPickBackups() {
                pickBackups(false);
            }

            @Override public void onWallpaperChanged() {
                if (chatPanel != null) chatPanel.applyWallpaper();
            }
            @Override public void onPickWallpaper() {
                try {
                    Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    pick.addCategory(Intent.CATEGORY_OPENABLE); pick.setType("image/*");
                    pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    startActivityForResult(pick, REQUEST_WALLPAPER);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, R.string.wallpaper_pick_failed, Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onLookChanged() {
                backToSettings = true;
                if (service != null) {
                    service.refreshNotification();
                    service.recolorTerminals();
                }
                recreate();
            }

            @Override
            public void onOpenScreenSettings() {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, R.string.screen_no_settings, Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onOpenOverlaySettings() {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, R.string.overlay_no_settings, Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onToggleWake() {
                if (service != null) service.setWakeWord(!Config.wakeWord(MainActivity.this));
            }

            @Override
            public void onOpenLink(String url) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, url, Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onLocalModel() {
                localModelDialog();
            }

            @Override
            public void onCleanUbuntu() {
                cleanUbuntu();
            }
        });
        voicePanel = new VoiceView(this, new VoiceView.Host() {
            @Override
            public void onSettings() {
                showSettings();
            }

            @Override
            public void onMic() {
                onVoiceToggle();
            }

            @Override
            public void onOpenChat() {
                showChat();
            }
        });
        // The install and the model report on a worker thread; the settings row follows them
        lastLocalState = LocalModel.state(this);
        localModelWatcher = new Runnable() {
            @Override
            public void run() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        int now = LocalModel.state(MainActivity.this);
                        // the OpenCode server kept from a message before does not know the model;
                        // once the model comes (or goes), the next message takes a fresh one
                        if (now != lastLocalState && (now == LocalModel.READY || lastLocalState == LocalModel.READY)
                                && service != null) service.chat.dropServer();
                        lastLocalState = now;
                        if (settingsPanel != null && settingsPanel.isShown()) settingsPanel.refresh();
                    }
                });
            }
        };
        LocalModel.addListener(localModelWatcher);
        // Model state may refresh the settings row.
        speechModelWatcher = new Runnable() {
            @Override
            public void run() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (settingsPanel != null && settingsPanel.isShown()) settingsPanel.refresh();
                    }
                });
            }
        };

        // One face for the app: the chat, with the voice a tap away. The terminal and
        // the settings open from the chat; the people and the calls once had tabs,
        // and the tabs are gone now.
        settingsPanel.setVisibility(View.GONE);
        panels.addView(chatPanel, match());
        panels.addView(homePanel, match());
        panels.addView(voicePanel, match());
        panels.addView(settingsPanel, match());
        panels.addView(terminalPanel, match());
        panels.addView(setupPanel, match());
        chatPanel.setVisibility(View.GONE);
        homePanel.setVisibility(View.GONE);
        voicePanel.setVisibility(View.GONE);
        terminalPanel.setVisibility(View.GONE);
        setupPanel.setVisibility(View.GONE);
        setContentView(rootView);
        showChat();
        // Only a fresh launcher opening gets the intro. Notification/call returns
        // and theme or configuration recreations must never obscure the task.
        Intent launch = getIntent();
        if (state == null && launch != null && Intent.ACTION_MAIN.equals(launch.getAction())
                && launch.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            FrameLayout contentRoot = findViewById(android.R.id.content);
            contentRoot.addView(new IntroView(this), match());
        }
        applyKeepScreenOn();

        Intent intent = new Intent(this, TermService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
        else startService(intent);
        if (!bindService(intent, this, 0)) {
            throw new IllegalStateException("Cannot bind terminal service");
        }
        noteOpenChat(getIntent()); // a notification may have opened the app, to a chat behind the screen
        noteShare(getIntent());
    }

    @Override
    protected void onStart() {
        super.onStart();
        onScreen = true;
        visible = this;
        if (chatPanel != null) chatPanel.refreshCallBanner();
        if (homePanel != null) homePanel.refresh();
        // back from Android's settings: Screen control may have been turned on or off there
        if (settingsPanel != null) settingsPanel.refresh();
        TermService.pokeSurfaces(); // the card over other apps goes away, a waiting question comes here
        if (service != null) {
            service.screenVoiceForegroundChanged(true);
        }
        finishOpenChat();
        // a surface asked for Settings while Termant was behind: land there
        if (openSettingsOnce && service != null) {
            openSettingsOnce = false;
            showSettings();
        }
        // the screen slept with the ear open: it opens again
        if (voiceWanted && Voice.available(this)
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (voice == null || !voice.isListening()) listen();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumedForRead = true;
        markVisibleChatRead();
        if (chatPanel != null) { chatPanel.refreshCallBanner(); chatPanel.deliverSharedAttachments(); }
        TermService.pokeSurfaces(); // a private request can reappear after unlock
    }

    @Override protected void onPause() {
        resumedForRead = false;
        super.onPause();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        if ("auto".equals(Theme.currentName(this))) {
            boolean light = (config.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    != android.content.res.Configuration.UI_MODE_NIGHT_YES;
            if (light != Theme.isLight()) recreate();
        }
    }

    @Override
    public void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        noteOpenChat(intent);
        noteShare(intent);
        if (service != null && Ubuntu.isInstalled(this)) applyPendingShare();
        // A launcher intent can also come from phone app Termant while a task
        // is running. Returning to an existing activity must preserve the
        // visible terminal/chat and its focus rather than replace it with home.
    }

    /** A tapped notification may name the chat its question is in (see Care.EXTRA_OPEN_CHAT). */
    private void noteOpenChat(Intent intent) {
        if (intent == null) return;
        openChat = intent.getStringExtra(Care.EXTRA_OPEN_CHAT);
        if (openChat == null) openChat = "";
        intent.removeExtra(Care.EXTRA_OPEN_CHAT);
    }

    /** Brings the chat a notification pointed at to the screen, once the service is bound. */
    private void finishOpenChat() {
        if (openChat.isEmpty() || service == null) return;
        String want = openChat;
        openChat = "";
        if (want.equals(service.chat.id())) return;
        service.chat.open(want);
    }

    @Override
    protected void onStop() {
        TermService running = TermService.get();
        if (running != null) running.cancelStreamingVoice();
        if (voice != null) voice.cancel(); // never listen from the background
        onScreen = false;
        if (visible == this) visible = null;
        if (service != null) service.screenVoiceForegroundChanged(false);
        TermService.pokeSurfaces(); // the agent's work and questions now show over the other app
        super.onStop();
    }

    // ------------------------------------------------------------ a question from the agent

    private android.app.AlertDialog questionDialog;
    private Ask.Question questionShown;

    /** Shows the question that is waiting (or takes an answered one away) if Termant is on screen. */
    static void showQuestion() {
        MainActivity here = visible;
        if (here != null) here.syncQuestion();
    }

    private void syncQuestion() {
        final Ask.Question q = Ask.pending();
        android.app.KeyguardManager lock = (android.app.KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (q != null && q.privateApproval && (lock == null || lock.isKeyguardLocked())) {
            if (questionDialog != null) {
                questionDialog.setOnCancelListener(null); questionDialog.dismiss(); questionDialog = null;
            }
            questionShown = null;
            return;
        }
        if (q == questionShown && (q == null || questionDialog != null)) return;
        if (questionDialog != null) {
            questionDialog.setOnCancelListener(null);
            questionDialog.dismiss();
            questionDialog = null;
        }
        questionShown = q;
        if (q == null || isFinishing()) return;

        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this);
        Context c = b.getContext();
        float density = getResources().getDisplayMetrics().density;
        int gap = Math.round(8 * density);
        android.widget.LinearLayout box = new android.widget.LinearLayout(c);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(3 * gap, gap, 3 * gap, 0);
        TextView text = new TextView(c);
        text.setText(q.text);
        text.setTextSize(16);
        text.setPadding(0, 0, 0, gap);
        box.addView(text);
        for (final String choice : q.choices) {
            android.widget.Button option = new android.widget.Button(c);
            option.setText(choice);
            option.setAllCaps(false);
            option.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ask.answer(q, choice);
                }
            });
            box.addView(option);
        }
        final android.widget.EditText input = new android.widget.EditText(c);
        input.setHint(q.choices.isEmpty() ? R.string.answer_hint : R.string.ask_write);
        input.setMaxLines(3);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        box.addView(input);
        android.widget.ScrollView scroll = new android.widget.ScrollView(c);
        scroll.addView(box);
        b.setTitle(R.string.ask_from)
                .setView(scroll)
                .setPositiveButton(R.string.ask_send, null)
                .setNegativeButton(R.string.ask_close, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        Ask.close(q);
                    }
                })
                .setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(android.content.DialogInterface dialog) {
                        Ask.close(q);
                    }
                });
        questionDialog = b.create();
        questionDialog.setCanceledOnTouchOutside(false);
        questionDialog.show();
        // "Send" keeps the dialog open while the box is empty
        questionDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ask.answer(q, input.getText().toString());
            }
        });
        android.util.Log.i("Termant", "ask: shown in Termant");
    }

    @Override
    protected void onDestroy() {
        if (questionDialog != null) {
            questionDialog.setOnCancelListener(null);
            questionDialog.dismiss();
            questionDialog = null;
        }
        if (voice != null) voice.destroy();
        if (localModelWatcher != null) LocalModel.removeListener(localModelWatcher);
        if (speechModelWatcher != null) {
            NemotronModel.removeListener(speechModelWatcher);
        }
        Installer.detach(this);
        chatPanel.detach();
        settingsPanel.detach();
        if (service != null) {
            service.setScreen(null);
            service = null;
        }
        try {
            unbindService(this);
        } catch (IllegalArgumentException e) {
            // not bound
        }
        super.onDestroy();
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        service = ((TermService.LocalBinder) binder).service();
        service.setScreen(this);
        finishOpenChat(); // the notification may have pointed at a chat while the service was unbound
        service.screenVoiceForegroundChanged(true);
        if (Ubuntu.isInstalled(this) && !Installer.isRunning()) {
            showReady();
        } else {
            startInstall();
        }
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        service = null;
        finish();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // A previously focused terminal or IME can otherwise consume BACK
        // before it reaches Activity.onBackPressed on some Android versions.
        // Dialogs have their own window and continue to handle their own Back.
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && settingsPanel != null
                && settingsPanel.isShown() && settingsPanel.hasDetailPage()) {
            if (event.getAction() == KeyEvent.ACTION_UP) settingsPanel.navigateBack();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (settingsPanel.getVisibility() == View.VISIBLE && settingsPanel.navigateBack()) return;
        if (settingsPanel.getVisibility() == View.VISIBLE && settingsFromHome) { showHome(); return; }
        if (terminalPanel.getVisibility() == View.VISIBLE || settingsPanel.getVisibility() == View.VISIBLE) {
            showChat();
            return;
        }
        if (useHome && chatPanel.getVisibility() == View.VISIBLE) { showHome(); return; }
        // Leave without ending the sessions; the notification brings them back.
        moveTaskToBack(true);
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private Drawable rounded(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    /** Rounded shape that shows a touch ripple. */
    private Drawable pressable(int color, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(Theme.ripple()),
                rounded(color, radiusDp), rounded(0xffffffff, radiusDp));
    }

    private int dp(float value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }

    /**
     * The panels change with a short cross-fade: the new one rises gently into place
     * while every other panel sinks away. A panel that is already on screen is
     * untouched, so showing the same place twice is as quiet as it was.
     */
    private void swapPanel(final View in) {
        selectedPanel = in;
        markVisibleChatRead();
        for (View v : new View[]{setupPanel, chatPanel, homePanel, voicePanel, terminalPanel, settingsPanel}) {
            if (v == in || v.getVisibility() != View.VISIBLE) continue;
            if (v.getAlpha() < 1f) {
                v.animate().cancel();
                v.setVisibility(View.GONE);
                v.setAlpha(1f);
                v.setTranslationY(0f);
            } else {
                final View out = v; // the loop's variable may not cross into the runnable
                out.animate().alpha(0f).setDuration(140)
                        .withEndAction(new Runnable() {
                            @Override
                            public void run() {
                                out.setVisibility(View.GONE);
                                out.setAlpha(1f);
                            }
                        }).start();
            }
        }
        if (in.getVisibility() == View.VISIBLE) {
            in.animate().cancel(); // a fade-out may still be pending on it
            in.setAlpha(1f);
            in.setTranslationY(0f);
            return;
        }
        in.setAlpha(0f);
        in.setTranslationY(dp(10));
        in.setVisibility(View.VISIBLE);
        in.animate().alpha(1f).translationY(0f).setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    // ------------------------------------------------------------ the two faces

    /** The toggle over the panels: the chat and the voice, one tap from each other. */
    private View buildSegment() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        wrap.setPadding(dp(10), dp(4), dp(10), 0);
        wrap.setVisibility(View.GONE);
        segmentWrap = wrap;

        segment = new LinearLayout(this);
        segment.setGravity(Gravity.CENTER_VERTICAL);
        segment.setBackground(Ui.card(this, 22));
        segment.setPadding(dp(4), dp(4), dp(4), dp(4));
        segChat = new TextView(this);
        segChat.setText(R.string.tab_chat);
        segChat.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showChat();
            }
        });
        Ui.leading(segChat, R.drawable.ic_chat, muted(), 13, 5);
        segVoice = new TextView(this);
        segVoice.setText(R.string.voice_title);
        segVoice.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showVoice();
            }
        });
        Ui.leading(segVoice, R.drawable.ic_mic, muted(), 13, 5);
        for (TextView b : new TextView[]{segChat, segVoice}) {
            b.setTextSize(Ui.LABEL);
            b.setTypeface(Ui.medium());
            b.setSingleLine(true);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(8), dp(4), dp(8), dp(4));
            b.setFocusable(true);
        }
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        segment.addView(segChat, half);
        segment.addView(segVoice, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        wrap.addView(segment, new LinearLayout.LayoutParams(dp(230), ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    /** Which face is lit under the toggle. */
    private void styleSegment(boolean chat) {
        segChat.setBackground(pressable(chat ? accent() : 0x00000000, 18));
        segChat.setTextColor(chat ? onAccent() : muted());
        segVoice.setBackground(pressable(chat ? 0x00000000 : accent(), 18));
        segVoice.setTextColor(chat ? muted() : onAccent());
    }

    // ------------------------------------------------------------ first-run setup

    private View buildSetupPanel() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(28), dp(40), dp(28), dp(32));

        box.addView(Ui.badge(this, R.drawable.ic_terminal, 60, 30), new LinearLayout.LayoutParams(dp(60), dp(60)));

        TextView title = new TextView(this);
        title.setText(R.string.setup_title);
        title.setTextSize(Ui.DISPLAY);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(-0.01f);
        title.setTextColor(text());
        title.setPadding(0, dp(22), 0, 0);
        box.addView(title);

        // what is happening now, and how far it is
        LinearLayout state = new LinearLayout(this);
        state.setOrientation(LinearLayout.VERTICAL);
        state.setPadding(dp(16), dp(14), dp(16), dp(14));
        state.setBackground(Ui.card(this, Ui.R_CARD));

        setupStatus = new TextView(this);
        setupStatus.setTextSize(Ui.BODY);
        setupStatus.setTypeface(Ui.medium());
        setupStatus.setTextColor(text());
        state.addView(setupStatus);

        setupBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        setupBar.setMax(100);
        setupBar.setProgressTintList(ColorStateList.valueOf(accent()));
        setupBar.setIndeterminateTintList(ColorStateList.valueOf(accent()));
        setupBar.setProgressBackgroundTintList(ColorStateList.valueOf(Theme.outline()));
        LinearLayout.LayoutParams barSize = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barSize.topMargin = dp(8);
        state.addView(setupBar, barSize);

        setupError = new TextView(this);
        setupError.setTextSize(Ui.SMALL);
        setupError.setTextColor(error());
        setupError.setLineSpacing(dp(2), 1);
        setupError.setPadding(0, dp(8), 0, 0);
        setupError.setTextIsSelectable(true);
        setupError.setVisibility(View.GONE);
        state.addView(setupError);

        LinearLayout.LayoutParams stateSize = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stateSize.topMargin = dp(22);
        box.addView(state, stateSize);

        retryButton = new Button(this);
        retryButton.setText(R.string.retry);
        retryButton.setAllCaps(false);
        retryButton.setTextSize(Ui.BODY);
        retryButton.setTypeface(Ui.medium());
        retryButton.setTextColor(onAccent());
        retryButton.setStateListAnimator(null);
        retryButton.setBackground(pressable(accent(), 25));
        retryButton.setVisibility(View.GONE);
        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startInstall();
            }
        });
        LinearLayout.LayoutParams retrySize = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        retrySize.topMargin = dp(14);
        box.addView(retryButton, retrySize);

        TextView note = new TextView(this);
        note.setText(R.string.setup_note);
        note.setTextSize(Ui.SMALL);
        note.setTextColor(muted());
        note.setLineSpacing(dp(2), 1);
        note.setPadding(dp(2), dp(18), dp(2), 0);
        box.addView(note);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(bg());
        scroll.addView(box);
        return scroll;
    }

    private void startInstall() {
        swapPanel(setupPanel);
        setupError.setVisibility(View.GONE);
        retryButton.setVisibility(View.GONE);
        setupBar.setVisibility(View.VISIBLE);
        setupBar.setIndeterminate(true);
        setupStatus.setText(R.string.step_find);
        hideKeyboard();
        Installer.start(this, this);
    }

    @Override
    public void onInstallProgress(String status, int percent) {
        setupStatus.setText(status);
        setupBar.setIndeterminate(percent < 0);
        if (percent >= 0) setupBar.setProgress(percent);
    }

    @Override
    public void onInstallDone() {
        if (service == null) return;
        showReady();
    }

    @Override
    public void onInstallError(String message) {
        setupStatus.setText(R.string.setup_failed);
        setupBar.setVisibility(View.GONE);
        setupError.setText(message);
        setupError.setVisibility(View.VISIBLE);
        retryButton.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------ terminal screen

    private View buildTerminalPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(bg());

        // top bar: session tabs, AI, new session, menu
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(6), dp(4), dp(6));
        tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.addView(tabs);
        bar.addView(tabScroll, new LinearLayout.LayoutParams(0, dp(36), 1));

        TextView ai = label(getString(R.string.chat_back), getString(R.string.chat_back_description));
        ai.setTextSize(Ui.SMALL);
        ai.setTypeface(Ui.medium());
        ai.setTextColor(onAccent());
        ai.setBackground(pressable(accent(), 18));
        ai.setPadding(dp(12), 0, dp(14), 0);
        Ui.leading(ai, R.drawable.ic_sparkle, onAccent(), 14, 6);
        ai.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showChat();
            }
        });
        LinearLayout.LayoutParams aiSize = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        aiSize.leftMargin = dp(6);
        bar.addView(ai, aiSize);

        android.widget.ImageView plus = Ui.iconButton(this, R.drawable.ic_plus, getString(R.string.menu_new),
                keyText(), 38, 20);
        plus.setFocusable(false);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                newSession();
            }
        });
        LinearLayout.LayoutParams plusSize = new LinearLayout.LayoutParams(dp(38), dp(38));
        plusSize.leftMargin = dp(2);
        bar.addView(plus, plusSize);

        final android.widget.ImageView more = Ui.iconButton(this, R.drawable.ic_more, "Menu", keyText(), 38, 20);
        more.setFocusable(false);
        more.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMenu(more);
            }
        });
        bar.addView(more, new LinearLayout.LayoutParams(dp(38), dp(38)));
        panel.addView(bar);

        terminal = new TerminalView(this, null);
        terminal.setTerminalViewClient(this);
        terminal.setTextSize(fontSize);
        terminal.setTypeface(Typeface.MONOSPACE);
        terminal.setFocusable(true);
        terminal.setFocusableInTouchMode(true);
        terminal.setBackgroundColor(Theme.terminalBg());
        FrameLayout terminalFrame = new FrameLayout(this);
        terminalFrame.setPadding(dp(6), 0, dp(6), 0);
        terminalFrame.addView(terminal, match());
        panel.addView(terminalFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        askBar = buildAskBar();
        askBar.setVisibility(View.GONE);
        panel.addView(askBar);

        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(3), dp(2), dp(3), dp(4));
        rows.addView(buildKeyRow(new Object[][]{
                {"ESC", KeyEvent.KEYCODE_ESCAPE}, {"/", "/"}, {"-", "-"},
                {"HOME", KeyEvent.KEYCODE_MOVE_HOME}, {"\u2191", KeyEvent.KEYCODE_DPAD_UP},
                {"END", KeyEvent.KEYCODE_MOVE_END}, {"PGUP", KeyEvent.KEYCODE_PAGE_UP}}));
        rows.addView(buildKeyRow(new Object[][]{
                {"TAB", KeyEvent.KEYCODE_TAB}, {"CTRL", "ctrl"}, {"ALT", "alt"},
                {"\u2190", KeyEvent.KEYCODE_DPAD_LEFT}, {"\u2193", KeyEvent.KEYCODE_DPAD_DOWN},
                {"\u2192", KeyEvent.KEYCODE_DPAD_RIGHT}, {"PGDN", KeyEvent.KEYCODE_PAGE_DOWN}}));
        keyRows = rows;
        panel.addView(rows);
        return panel;
    }

    /** Plain-language box for the agent: a normal text field, so any keyboard, language or voice typing works. */
    private View buildAskBar() {
        LinearLayout pill = new LinearLayout(this);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(Ui.card(this, 24));
        pill.setPadding(dp(16), dp(3), dp(4), dp(3));

        askInput = new EditText(this);
        askInput.setHint(R.string.ask_hint);
        askInput.setHintTextColor(muted());
        askInput.setTextColor(text());
        askInput.setTextSize(15);
        askInput.setBackground(null);
        askInput.setPadding(0, dp(10), 0, dp(10));
        askInput.setMaxLines(4);
        askInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        askInput.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        askInput.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean focused) {
                // The extra keys are for the terminal; hide them while writing a request.
                keyRows.setVisibility(focused ? View.GONE : View.VISIBLE);
            }
        });
        pill.addView(askInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        askMic = Ui.iconButton(this, R.drawable.ic_mic, getString(R.string.ask_voice), muted(), 40, 21);
        askMic.setFocusable(false);
        askMic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startVoice();
            }
        });
        pill.addView(askMic, new LinearLayout.LayoutParams(dp(40), dp(40)));

        android.widget.ImageView send = Ui.iconButton(this, R.drawable.ic_arrow_up, getString(R.string.ask_send),
                onAccent(), 40, 21);
        send.setFocusable(false);
        send.setBackground(pressable(accent(), 20));
        send.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendToAgent(askInput.getText().toString());
            }
        });
        pill.addView(send, new LinearLayout.LayoutParams(dp(40), dp(40)));

        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(8), dp(4), dp(8), dp(4));
        wrap.addView(pill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    private void sendToAgent(String text) {
        final String request = text.trim();
        final TerminalSession session = current;
        if (request.isEmpty() || session == null || !session.isRunning() || session.getEmulator() == null) return;
        askInput.setText("");
        session.getEmulator().paste(request.replace('\n', ' '));
        // Enter goes separately, after the agent's input box has taken the text.
        terminal.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (session.isRunning()) session.write("\r");
            }
        }, 200);
    }

    /**
     * The ear at the bottom of the chat: a tap opens it and it keeps listening —
     * every finished sentence goes to the agent, every pause opens the ear again.
     * A tap while it is open closes it.
     */
    private void onVoiceToggle() {
        if (Speak.speaking()) {
            // a tap while the voice speaks: the voice stops, and the ear opens — speak now
            Speak.stop();
            if (voice != null && voice.isListening()) return; // the ear is already open
            openEar(false);
            return;
        }
        if (voiceWanted || (voice != null && voice.isListening())) {
            voiceWanted = false;
            if (voice != null) voice.stop();
            return;
        }
        openEar(false);
    }

    /** Separate screen-only mode. Never starts from the chat microphone button. */
    private void screenVoiceDialog() {
        if (service != null && service.offlineScreenOn()) {
            service.stopOfflineScreen();
            Toast.makeText(this, R.string.screen_voice_stopped, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle(R.string.screen_agent_title)
                .setMessage(R.string.screen_voice_consent)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.screen_voice_enable, (dialog, which) -> prepareScreenVoice(true))
                .show();
    }

    private void prepareScreenVoice(boolean hindi) {
        screenHindiRequested = hindi;
        if (service == null) { Toast.makeText(this, R.string.screen_voice_not_ready, Toast.LENGTH_LONG).show(); return; }
        if (ScreenService.get() == null) {
            Toast.makeText(this, R.string.screen_voice_accessibility, Toast.LENGTH_LONG).show();
            showSettings(); settingsPanel.showScreenControl(); return;
        }
        if (!ScreenVoiceOverlay.permitted(this)) {
            Toast.makeText(this, R.string.screen_voice_overlay, Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName())));
            } catch (Exception e) { Toast.makeText(this, R.string.overlay_no_settings, Toast.LENGTH_LONG).show(); }
            return;
        }
        if (hindi && !IndicModelManager.present(this)) {
            if (IndicModelManager.downloading()) {
                String progress = getString(R.string.screen_hindi_downloading) + " " + IndicModelManager.percent() + "%";
                if (IndicModelManager.cancelling()) progress = getString(R.string.screen_hindi_cancelling);
                new AlertDialog.Builder(this).setTitle(R.string.screen_hindi_title).setMessage(progress)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.screen_hindi_cancel_download, (dialog, which) -> IndicModelManager.cancel())
                        .show();
                return;
            }
            new AlertDialog.Builder(this).setTitle(R.string.screen_hindi_title)
                    .setMessage(R.string.screen_hindi_note)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.screen_voice_download, (dialog, which) -> {
                        IndicModelManager.download(this);
                        Toast.makeText(this, R.string.screen_hindi_downloading, Toast.LENGTH_LONG).show();
                    }).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startOfflineScreenAfterPermission = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_MIC);
            return;
        }
        startOfflineScreen();
    }

    private void startOfflineScreen() {
        if (!SmallScreenModel.ready(this) && !SmallScreenModel.installing()) {
            new AlertDialog.Builder(this).setTitle(R.string.screen_small_title)
                    .setMessage(R.string.screen_small_note)
                    .setNegativeButton(R.string.screen_small_direct, (dialog, which) -> startScreenVoiceNow())
                    .setPositiveButton(R.string.screen_voice_download, (dialog, which) -> {
                        if (SmallScreenModel.install(this, null)) {
                            Toast.makeText(this, R.string.screen_small_installing, Toast.LENGTH_LONG).show();
                            startScreenVoiceNow();
                        } else Toast.makeText(this, R.string.screen_small_failed, Toast.LENGTH_LONG).show();
                    }).show();
            return;
        }
        startScreenVoiceNow();
    }

    private void startScreenVoiceNow() {
        voiceWanted = false;
        if (voice != null && voice.isListening()) voice.cancel();
        if (service == null || !service.startOfflineScreen(screenHindiRequested))
            Toast.makeText(this, R.string.offline_screen_failed, Toast.LENGTH_LONG).show();
    }

    /**
     * The ask bar's mic, on the terminal: one listening, and the words go into
     * the box to be checked before they are sent.
     */
    private void startVoice() {
        if (voice != null && voice.isListening()) {
            voiceWanted = false; // a tap on this mic closes the ear, whatever had opened it
            voice.stop();
            return;
        }
        openEar(false);
    }

    private void openEar(boolean keepListening) {
        if (!Voice.available(this)) {
            voiceWindow();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // the ask is only a pause: the ear the user left open opens after the answer
            voiceWanted = keepListening;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_MIC);
            return;
        }
        voiceWanted = keepListening;
        listen();
    }

    private void listen() {
        if (service != null) service.pauseWake(); // the wake word must not hear this speech
        voiceInChat = chatPanel.getVisibility() == View.VISIBLE;
        voiceInVoicePanel = voicePanel != null && voicePanel.getVisibility() == View.VISIBLE;
        voiceBefore = voiceInChat || voiceInVoicePanel ? "" : askInput.getText().toString().trim();
        if (voice == null) {
            voice = new Voice(this, new Voice.Listener() {
                @Override
                public void onListening(boolean listening) {
                    if (!listening && service != null) service.resumeWake();
                    chatPanel.setListening(listening && voiceInChat);
                    if (voicePanel != null) voicePanel.setListening(listening && voiceInVoicePanel);
                    boolean here = listening && !voiceInChat && !voiceInVoicePanel;
                    askMic.setBackground(pressable(here ? accent() : 0x00000000, 20));
                    askMic.setImageDrawable(Ui.icon(MainActivity.this, R.drawable.ic_mic, here ? onAccent() : muted()));
                    askMic.setContentDescription(getString(here ? R.string.voice_stop : R.string.ask_voice));
                    askInput.setHint(here ? R.string.voice_listening : R.string.ask_hint);
                }

                @Override
                public void onHeard(String text, boolean last) {
                    if (!last) {
                        // the words still coming: the box shows them as they come
                        String words = voiceBefore.isEmpty() ? text : voiceBefore + " " + text;
                        if (voiceInVoicePanel) voicePanel.setHeard(words);
                        else if (voiceInChat) chatPanel.setHandsFreeWords(words);
                        else heard(words);
                        return;
                    }
                    if (voiceInChat) chatPanel.sendSpoken(text);
                    else if (voiceInVoicePanel && service != null) {
                        // the words go to the agent; the answer comes spoken
                        voicePanel.setHeard("");
                        service.chat.sendSpoken(text);
                    }
                    else heard(voiceBefore.isEmpty() ? text : voiceBefore + " " + text);
                    keepEarOpen();
                }

                @Override
                public void onProblem(int message, String detail) {
                    android.util.Log.i("Termant", "voice: " + (message == 0 ? "using the speech window, " : "") + detail);
                    if (message == R.string.voice_nothing) {
                        keepEarOpen();
                        Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    voiceWanted = false;
                    if (message == 0) voiceWindow();
                    else Toast.makeText(MainActivity.this, getString(message, detail), Toast.LENGTH_LONG).show();
                }
            });
        }
        voice.start();
    }

    /**
     * The ear the user left open: it opens again after a sentence or a pause,
     * while the app is on the screen.
     */
    private void keepEarOpen() {
        if (!voiceWanted || !onScreen) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (voiceWanted && onScreen && voice != null && !voice.isListening() && !isFinishing()) {
                    voiceInChat = chatPanel.getVisibility() == View.VISIBLE;
                    voiceInVoicePanel = voicePanel != null && voicePanel.getVisibility() == View.VISIBLE;
                    voiceBefore = voiceInChat || voiceInVoicePanel ? "" : askInput.getText().toString().trim();
                    voice.start();
                }
            }
        });
    }

    /** The speech service's own window; its result arrives in onActivityResult. */
    private void voiceWindow() {

        try {
            Intent request = Voice.request(this).setPackage("com.google.android.googlequicksearchbox");
            startActivityForResult(request, REQUEST_VOICE);
        } catch (Exception e) {
            Toast.makeText(this, R.string.voice_missing, Toast.LENGTH_LONG).show();
        }
    }

    /** Shown in the box first, so a misheard request can be fixed before sending. */
    private void heard(String text) {
        if (voiceInChat) {
            chatPanel.setDraft(text);
            return;
        }
        askInput.setText(text);
        askInput.setSelection(askInput.length());
        askInput.requestFocus();
    }

    /** Consume a share once; the sender's temporary content grants stay with this activity. */
    private void noteShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String mime = intent.getType();
        if (mime == null || !("text/plain".equalsIgnoreCase(mime) || mime.toLowerCase(java.util.Locale.ROOT).startsWith("image/"))) return;
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text != null && text.length() > 0) {
            String addition = text.toString();
            if (addition.length() > 100_000) addition = addition.substring(0, 100_000);
            pendingSharedText = pendingSharedText.isEmpty() ? addition : pendingSharedText + "\n" + addition;
            if (pendingSharedText.length() > 100_000) pendingSharedText = pendingSharedText.substring(0, 100_000);
        }
        if (mime.toLowerCase(java.util.Locale.ROOT).startsWith("image/")) {
            try {
                android.os.Parcelable stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (stream instanceof android.net.Uri) addSharedImage((android.net.Uri) stream);
                android.content.ClipData clip = intent.getClipData();
                if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) addSharedImage(clip.getItemAt(i).getUri());
            } catch (RuntimeException e) {
                android.util.Log.w("Termant", "share: invalid image payload");
            }
        }
        intent.setAction(null); // never append the same share again on recreation
    }

    private void addSharedImage(android.net.Uri uri) {
        if (uri == null || !"content".equalsIgnoreCase(uri.getScheme()) || pendingSharedImages.size() >= 10
                || pendingSharedImages.contains(uri)) return;
        pendingSharedImages.add(uri);
    }

    /** Text is a draft, not a sent message. Images are copied with the existing size cap. */
    private void applyPendingShare() {
        if (service == null || chatPanel == null || !Ubuntu.isInstalled(this)
                || (pendingSharedText.isEmpty() && pendingSharedImages.isEmpty())) return;
        final String targetChat = service.chat.id();
        showChat();
        if (!pendingSharedText.isEmpty()) {
            String existing = chatPanel.draft();
            chatPanel.setDraft(existing.isEmpty() ? pendingSharedText : existing + "\n" + pendingSharedText);
            pendingSharedText = "";
        }
        final java.util.List<android.net.Uri> images = new java.util.ArrayList<>(pendingSharedImages);
        pendingSharedImages.clear();
        if (images.isEmpty()) return;
        final Context app = getApplicationContext();
        new Thread(() -> {
            for (android.net.Uri uri : images) {
                String path = null;
                try {
                    String actual = app.getContentResolver().getType(uri);
                    if (actual == null || actual.toLowerCase(java.util.Locale.ROOT).startsWith("image/"))
                        path = copyIntoUbuntu(app, uri);
                } catch (Exception e) { android.util.Log.w("Termant", "share: image unavailable"); }
                if (path != null) ShareInbox.add(app, targetChat, path);
                final boolean ok = path != null;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (ok) chatPanel.deliverSharedAttachments();
                    else Toast.makeText(MainActivity.this, R.string.attach_failed, Toast.LENGTH_LONG).show();
                });
            }
        }, "share-attach").start();
    }

    /** Lets the user pick pictures or files (any kind) to send with the next message. */
    private void pickAttachment() {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
        pick.setType("*/*");
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(Intent.createChooser(pick, getString(R.string.attach_file)), REQUEST_ATTACH);
        } catch (Exception e) {
            Toast.makeText(this, R.string.attach_failed, Toast.LENGTH_LONG).show();
        }
    }

    /**
     * Copies what the user picked into Ubuntu's /root/uploads, where the agent can read it,
     * and hangs each file on the message being written.
     */
    private void takeAttachments(Intent data) {
        final java.util.List<android.net.Uri> picked = new java.util.ArrayList<>();
        android.content.ClipData many = data.getClipData();
        if (many != null) {
            for (int i = 0; i < many.getItemCount() && picked.size() < 10; i++) {
                if (many.getItemAt(i).getUri() != null) picked.add(many.getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            picked.add(data.getData());
        }
        if (picked.isEmpty()) return;
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (final android.net.Uri uri : picked) {
                    String path = null;
                    try {
                        path = copyIntoUbuntu(app, uri);
                    } catch (Exception e) {
                        android.util.Log.w("Termant", "attach: " + e);
                    }
                    final String made = path;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (made == null) {
                                Toast.makeText(MainActivity.this, R.string.attach_failed, Toast.LENGTH_LONG).show();
                            } else {
                                chatPanel.addAttachment(made);
                            }
                        }
                    });
                }
            }
        }, "attach").start();
    }

    /** The path inside Ubuntu of a copy of the picked file, or null when it is too big or cannot be read. */
    private static synchronized String copyIntoUbuntu(Context c, android.net.Uri uri) throws Exception {
        String name = null;
        try (android.database.Cursor row = c.getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (row != null && row.moveToFirst()) name = row.getString(0);
        } catch (Exception e) {
            // some pickers give no name: the last part of the address does
        }
        if (name == null || name.trim().isEmpty()) name = uri.getLastPathSegment();
        if (name == null) name = "file";
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]+", "_");
        while (name.startsWith(".") || name.startsWith("-")) name = name.substring(1);
        if (name.isEmpty()) name = "file";
        if (name.length() > 80) name = name.substring(name.length() - 80);
        java.io.File folder = new java.io.File(Ubuntu.rootfs(c), "root/uploads");
        if (!folder.isDirectory() && !folder.mkdirs()) return null;
        java.io.File target = new java.io.File(folder, name);
        for (int n = 2; target.exists() && n < 1000; n++) target = new java.io.File(folder, n + "-" + name);
        long total = 0;
        boolean whole = false;
        try (java.io.InputStream in = c.getContentResolver().openInputStream(uri);
             java.io.OutputStream out = new java.io.FileOutputStream(target)) {
            if (in == null) return null;
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) > 0) {
                total += n;
                if (total > ATTACH_LIMIT) break;
                out.write(buffer, 0, n);
            }
            whole = total > 0 && total <= ATTACH_LIMIT;
        } finally {
            if (!whole) target.delete();
        }
        if (!whole) return null;
        android.util.Log.i("Termant", "attach: copied " + total + " bytes");
        return "/root/uploads/" + target.getName();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQUEST_WALLPAPER) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                android.net.Uri uri = data.getData();
                try {
                    if ((data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) throw new SecurityException("Read access not granted");
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    if (!ChatWallpaper.setGallery(this, uri)) throw new SecurityException("Unsupported URI");
                    if (chatPanel != null) chatPanel.applyWallpaper();
                    if (settingsPanel != null) settingsPanel.refresh();
                } catch (Exception e) { Toast.makeText(this, R.string.wallpaper_pick_failed, Toast.LENGTH_LONG).show(); }
            }
            return;
        }
        if (request == REQUEST_ATTACH) {
            if (result == RESULT_OK && data != null) takeAttachments(data);
            return;
        }
        if (request != REQUEST_VOICE || result != RESULT_OK || data == null) return;
        java.util.ArrayList<String> heard = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (heard == null || heard.isEmpty()) return;
        voiceInChat = chatPanel.getVisibility() == View.VISIBLE;
        voiceInVoicePanel = voicePanel != null && voicePanel.getVisibility() == View.VISIBLE;
        if (voiceInChat) chatPanel.sendSpoken(heard.get(0));
        else if (voiceInVoicePanel && service != null && !service.chat.isBusy()) service.chat.sendSpoken(heard.get(0));
        else heard(heard.get(0));
    }

    private TextView label(String text, String description) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setContentDescription(description);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(keyText());
        v.setClickable(true);
        v.setFocusable(false);
        v.setSingleLine(true);
        return v;
    }

    private View buildKeyRow(Object[][] keys) {
        LinearLayout row = new LinearLayout(this);
        for (final Object[] key : keys) {
            final TextView v = label((String) key[0], (String) key[0]);
            v.setTextSize(11.5f);
            v.setTypeface(Ui.medium());
            v.setLetterSpacing(0.03f);
            v.setBackground(Ui.chip(this, surface(), 9));
            if ("ctrl".equals(key[1])) ctrlKey = v;
            if ("alt".equals(key[1])) altKey = v;
            v.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    onExtraKey(key[1]);
                }
            });
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(36), 1);
            size.setMargins(dp(2.5f), dp(2.5f), dp(2.5f), dp(2.5f));
            row.addView(v, size);
        }
        return row;
    }

    private void onExtraKey(Object key) {
        if ("ctrl".equals(key)) {
            ctrl = !ctrl;
            showModifiers();
            return;
        }
        if ("alt".equals(key)) {
            alt = !alt;
            showModifiers();
            return;
        }
        if (current == null || !current.isRunning()) return;
        if (key instanceof String) {
            boolean c = readControlKey(), a = readAltKey();
            terminal.inputCodePoint(((String) key).codePointAt(0), c, a);
        } else {
            int code = (Integer) key;
            // The view reads and clears the sticky CTRL/ALT state itself.
            terminal.onKeyDown(code, new KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, 0, 0));
            terminal.onKeyUp(code, new KeyEvent(0, 0, KeyEvent.ACTION_UP, code, 0, 0));
        }
    }

    private void showModifiers() {
        ctrlKey.setTextColor(ctrl ? onAccent() : keyText());
        ctrlKey.setBackground(ctrl ? pressable(accent(), 9) : Ui.chip(this, surface(), 9));
        altKey.setTextColor(alt ? onAccent() : keyText());
        altKey.setBackground(alt ? pressable(accent(), 9) : Ui.chip(this, surface(), 9));
    }

    /** Ubuntu is installed: bring its helper files up to date and show the chat (or the terminal, if that was open). */
    private void showReady() {
        try {
            Ubuntu.prepareHost(this);
            Ubuntu.refreshFiles(this);
        } catch (Exception e) {
            Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
        }
        service.onUbuntuReady();
        chatPanel.attach(service.chat);
        homePanel.bind(service.chat);
        voicePanel.attach(service.chat);
        settingsPanel.attach(service.rules);
        if (pendingSharedText.isEmpty() && pendingSharedImages.isEmpty()) prewarmCallMic();
        if (segmentWrap != null) {
            // Chat and voice tabs are intentionally hidden; the call opens from chat.
            segmentWrap.setVisibility(View.GONE);
            styleSegment(true);
        }
        if (service.terminalShown) showTerminal();
        else if (homeOnReady) { homeOnReady = false; showHome(); }
        else showChat();
        if (backToSettings) {
            backToSettings = false;
            showSettings();
        }
        if (openSettingsOnce) {
            openSettingsOnce = false;
            showSettings();
        }
        applyPendingShare();
    }

    private void showHome() {
        if (homePanel == null) return;
        leaveVoice();
        if (service != null) { service.terminalShown = false; homePanel.bind(service.chat); }
        hideKeyboard();
        settingsFromHome = false;
        useHome = true;
        homePanel.refresh();
        swapPanel(homePanel);
    }

    private void showChat() {
        OfflineReplyVoice.prewarm(this);
        settingsFromHome = false;
        leaveVoice();
        if (service != null) service.terminalShown = false;
        hideKeyboard();
        chatPanel.refreshChips();
        styleSegment(true);
        swapPanel(chatPanel);
    }

    /** The voice face: the ear, the personas, and the talk as it happens. */
    private void showVoice() {
        OfflineReplyVoice.prewarm(this);
        hideKeyboard();
        styleSegment(false);
        if (service != null) voicePanel.attach(service.chat);
        swapPanel(voicePanel);
    }

    /** The ear belongs to the voice face: leaving it closes the ear. */
    private void leaveVoice() {
        if (voicePanel == null || voicePanel.getVisibility() != View.VISIBLE) return;
        voiceInVoicePanel = false;
        voiceWanted = false;
        if (voice != null) voice.stop();
    }

    private void showSettings() {
        leaveVoice();
        hideKeyboard();
        settingsPanel.resetPage();
        settingsPanel.refresh();
        settingsPanel.toTop();
        swapPanel(settingsPanel);
    }

    /** The user's real browser, not the privileged call WebView. */
    private void openBrowser() {
        try {
            startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER));
        } catch (Exception e) {
            Toast.makeText(this, R.string.browser_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    /** Opens the Arena.ai website in the phone's browser; signing in happens there. */
    private void openArena() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://arena.ai/")));
        } catch (Exception e) {
            Toast.makeText(this, R.string.arena_no_browser, Toast.LENGTH_LONG).show();
        }
    }

    /** Asks Android for permission to send text messages, if the app is on screen. */
    static void askForSms() {
        if (visible != null) {
            visible.requestPermissions(new String[]{Manifest.permission.SEND_SMS}, REQUEST_SMS);
        }
    }

    /** Asks Android for permission to read the contacts, if the app is on screen. */
    static void askForContacts() {
        if (visible != null) {
            visible.requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQUEST_CONTACTS);
        }
    }

    private void settingsChanged() {
        chatPanel.refreshChips();
        settingsPanel.refresh();
    }

    // ------------------------------------------------------------ workspace and model

    private void pickWorkspace() {
        final List<String> folders = Config.workspaces(this);
        String[] names = new String[folders.size() + 1];
        int current = -1;
        for (int i = 0; i < folders.size(); i++) {
            String f = folders.get(i);
            names[i] = f.equals("/sdcard") ? getString(R.string.workspace_storage)
                    : f.startsWith("/root/") ? "~/" + f.substring(6) : f;
            if (f.equals(Config.workspace(this))) current = i;
        }
        names[folders.size()] = getString(R.string.workspace_new);
        new AlertDialog.Builder(this)
                .setTitle(R.string.workspace_title)
                .setSingleChoiceItems(names, current, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.dismiss();
                        if (which == folders.size()) newWorkspace();
                        else useWorkspace(folders.get(which));
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** The chat persona: Termant as usual, or one of the named voices. */
    private void pickPersona() {
        final String[] ids = Chat.PERSONAS;
        final String[] names = new String[ids.length];
        for (int i = 0; i < ids.length; i++) names[i] = getString(Chat.personaLabelRes(ids[i], true));
        int current = 0;
        for (int i = 0; i < ids.length; i++)
            if (ids[i].equals(Config.persona(this))) current = i;
        new AlertDialog.Builder(this)
                .setTitle(R.string.persona_title)
                .setSingleChoiceItems(names, current, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.dismiss();
                        Config.setPersona(MainActivity.this, ids[which]);
                        settingsPanel.refresh();
                        // the who of the replies changes with the speaker
                        chatPanel.refreshChips();
                        chatPanel.onChatChanged();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void newWorkspace() {
        final EditText box = new EditText(this);
        box.setHint(R.string.workspace_new_hint);
        box.setSingleLine(true);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(box);
        new AlertDialog.Builder(this)
                .setTitle(R.string.workspace_title)
                .setView(wrap)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String name = box.getText().toString().trim();
                        if (!name.matches("[A-Za-z0-9_][A-Za-z0-9._-]{0,40}")) {
                            Toast.makeText(MainActivity.this, R.string.workspace_bad_name, Toast.LENGTH_LONG).show();
                            return;
                        }
                        new java.io.File(Ubuntu.rootfs(MainActivity.this), "root/" + name).mkdirs();
                        useWorkspace("/root/" + name);
                    }
                })
                .show();
    }

    private void useWorkspace(String path) {
        if (!path.equals(Config.workspace(this))) {
            Config.setWorkspace(this, path);
            // OpenCode keeps conversations per folder, so the next message starts a new one
            if (service != null) service.chat.startOver();
        }
        settingsChanged();
    }

    private void pickModel(boolean reloaded) {
        if (service == null) return;
        final List<String> models = Config.cachedModels(this);
        final boolean hasLocal = false;
        if (models.isEmpty() && !reloaded && !hasLocal) {
            loadModels();
            return;
        }
        String[] names = new String[models.size() + 2 + (hasLocal ? 1 : 0)];
        names[0] = getString(R.string.model_auto_long);
        int current = Config.model(this).isEmpty() ? 0 : -1;
        for (int i = 0; i < models.size(); i++) {
            names[i + 1] = models.get(i);
            if (models.get(i).equals(Config.model(this))) current = i + 1;
        }
        int localAt = -1;
        if (hasLocal) {
            localAt = models.size() + 1;
            names[localAt] = getString(R.string.model_local);
            if (Config.LOCAL_MODEL_ID.equals(Config.model(this))) current = localAt;
        }
        names[names.length - 1] = getString(R.string.model_refresh);
        final int refreshAt = names.length - 1;
        final int localAtHere = localAt;
        new AlertDialog.Builder(this)
                .setTitle(R.string.model_title)
                .setSingleChoiceItems(names, current, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.dismiss();
                        if (which == refreshAt) {
                            loadModels();
                            return;
                        }
                        String pick = which == 0 ? "" : (which == localAtHere ? Config.LOCAL_MODEL_ID : models.get(which - 1));
                        Config.setModel(MainActivity.this, pick);
                        settingsChanged();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** The model that runs on the phone itself: download it, watch it work, use it, take it away. */
    /** The download starts, with its own words when it cannot. */
    private void startLocalDownload() {
        if (!Ubuntu.rootfs(this).exists()) {
            Toast.makeText(this, R.string.local_needs_ubuntu, Toast.LENGTH_LONG).show();
            return;
        }
        if (!LocalModel.hasRoom(this)) {
            Toast.makeText(this, R.string.local_no_room, Toast.LENGTH_LONG).show();
        } else if (!LocalModel.start(this)) {
            Toast.makeText(this, R.string.local_install_failed_short, Toast.LENGTH_LONG).show();
        }
    }

    private void localModelDialog() {
        int s = LocalModel.state(this);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(R.string.local_title);
        if (s == LocalModel.READY && !LocalModel.isReady(this)) {
            b.setMessage(R.string.local_repair_msg);
            b.setPositiveButton(R.string.local_continue, (d, w) -> startLocalDownload());
            b.setNeutralButton(R.string.local_remove, (d, w) -> confirmLocalRemove());
        } else if (s == LocalModel.READY) {
            b.setMessage(R.string.local_ready_msg);
            b.setPositiveButton(R.string.local_use, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    Config.setModel(MainActivity.this, Config.LOCAL_MODEL_ID);
                    settingsChanged();
                }
            });
            b.setNeutralButton(R.string.local_remove, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    confirmLocalRemove();
                }
            });
        } else if (s == LocalModel.INSTALLING && LocalModel.installRunning()) {
            b.setMessage(LocalModel.progressText(this));
            b.setNeutralButton(R.string.local_cancel_install, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    LocalModel.cancelInstall();
                }
            });
        } else if (s == LocalModel.INSTALLING) {
            // the phone went to sleep or the app closed in the middle of it; the script goes on from there
            b.setMessage(LocalModel.installFailed(this)
                    ? getString(R.string.local_install_failed, LocalModel.progressText(this))
                    : getString(R.string.local_paused));
            b.setNeutralButton(R.string.local_remove, (d, w) -> confirmLocalRemove());
            b.setPositiveButton(R.string.local_continue, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    startLocalDownload();
                }
            });
        } else {
            b.setMessage(R.string.local_none_msg);
            b.setPositiveButton(R.string.local_download_btn, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    startLocalDownload();
                }
            });
        }
        b.setNegativeButton(R.string.cancel, null).show();
    }

    private boolean ubuntuCleaning;

    /** The one-tap cleaner: apt's shelf, its index and the finished jobs' scratch, one go. */
    private void cleanUbuntu() {
        if (ubuntuCleaning) return;
        ubuntuCleaning = true;
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.clean_title)
                .setMessage(R.string.clean_working)
                .setCancelable(false)
                .show();
        new Thread("ubuntu-clean") {
            @Override
            public void run() {
                final String[] freed = { null }; // one word, decided in the try, read on the screen
                try {
                    long kb = Ubuntu.cleanUbuntu(MainActivity.this);
                    freed[0] = kb >= 1024 * 1024
                            ? String.format(java.util.Locale.ROOT, "%.1f GB", kb / 1024.0 / 1024.0)
                            : (kb / 1024) + " MB";
                } catch (Exception e) {
                    // the cleaner could not finish; the screen will say the clean failed
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        ubuntuCleaning = false;
                        try {
                            dialog.dismiss();
                        } catch (Exception e) {
                            // the dialog is gone with the activity; the clean is done
                        }
                        if (freed[0] != null) {
                            settingsPanel.setCleanResult(freed[0]);
                            Toast.makeText(MainActivity.this, getString(R.string.clean_freed, freed[0]),
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(MainActivity.this, R.string.clean_failed, Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }.start();
    }

    private void confirmLocalRemove() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.local_remove)
                .setMessage(R.string.local_remove_msg)
                .setPositiveButton(R.string.local_remove, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        if (Config.model(MainActivity.this).equals(Config.LOCAL_MODEL_ID)) {
                            Config.setModel(MainActivity.this, "");
                        }
                        LocalModel.remove(MainActivity.this);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** Which models auto-switch may move to, in the order of the list. */
    private void pickBackups(boolean reloaded) {
        if (service == null) return;
        final List<String> models = Config.cachedModels(this);
        for (java.util.Iterator<String> it = models.iterator(); it.hasNext();) if (!Config.isFree(it.next())) it.remove();
        if (models.isEmpty()) {
            if (reloaded) return;
            Toast.makeText(this, R.string.model_loading, Toast.LENGTH_SHORT).show();
            service.chat.loadModels(new Chat.ModelsCallback() {
                @Override
                public void onModels(List<String> found) {
                    if (isFinishing() || isDestroyed()) return;
                    if (found == null) {
                        Toast.makeText(MainActivity.this, R.string.model_not_ready, Toast.LENGTH_LONG).show();
                    }
                    pickBackups(true);
                }
            });
            return;
        }
        List<String> chosen = Config.chosenBackups(this);
        final boolean[] ticked = new boolean[models.size()];
        for (int i = 0; i < ticked.length; i++) ticked[i] = chosen.contains(models.get(i));
        new AlertDialog.Builder(this)
                .setTitle(R.string.backups_title)
                .setMultiChoiceItems(models.toArray(new String[0]), ticked,
                        new DialogInterface.OnMultiChoiceClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which, boolean isChecked) {
                                ticked[which] = isChecked;
                            }
                        })
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        List<String> picked = new java.util.ArrayList<>();
                        for (int i = 0; i < ticked.length; i++) if (ticked[i]) picked.add(models.get(i));
                        Config.setBackups(MainActivity.this, picked);
                        settingsChanged();
                    }
                })
                .show();
    }

    private void loadModels() {
        Toast.makeText(this, R.string.model_loading, Toast.LENGTH_SHORT).show();
        service.chat.loadModels(new Chat.ModelsCallback() {
            @Override
            public void onModels(List<String> found) {
                if (isFinishing() || isDestroyed()) return;
                if (found == null) {
                    boolean downloaded = new java.io.File(Ubuntu.rootfs(MainActivity.this),
                            "root/.opencode/bin/opencode").exists();
                    Toast.makeText(MainActivity.this,
                            downloaded ? R.string.model_failed : R.string.model_not_ready, Toast.LENGTH_LONG).show();
                }
                pickModel(true);
            }
        });
    }

    private void showTerminal() {
        if (service == null) return;
        leaveVoice();
        styleSegment(true); // the terminal is the chat's own hands
        service.terminalShown = true;
        swapPanel(terminalPanel);
        if (service.sessions.isEmpty()) {
            service.createSession();
        }
        TerminalSession wanted = service.sessions.contains(current)
                ? current : service.sessions.get(service.sessions.size() - 1);
        select(wanted);
        terminal.requestFocus();
        showKeyboard();
    }

    private void select(TerminalSession session) {
        current = session;
        terminal.attachSession(session);
        terminal.onScreenUpdated();
        rebuildTabs();
        boolean agent = service != null && service.agentSessions.contains(session);
        askBar.setVisibility(agent ? View.VISIBLE : View.GONE);
        if (!agent) {
            keyRows.setVisibility(View.VISIBLE);
            terminal.requestFocus();
        }
    }

    private void newSession() {
        openSession(false);
    }

    private void openAgent() {
        openSession(true);
    }

    private void openSession(boolean agent) {
        if (service == null) return;
        TerminalSession s = agent
                ? service.createSession(Ubuntu.agentCommand(this))
                : service.createSession();
        if (s != null && agent) service.agentSessions.add(s);
        if (s == null) {
            Toast.makeText(this, R.string.max_sessions, Toast.LENGTH_SHORT).show();
            return;
        }
        select(s);
    }

    private void closeSession(TerminalSession session) {
        if (service == null || session == null) return;
        service.removeSession(session);
        if (service.sessions.isEmpty()) {
            // the last tab is closed: back to the chat, the app keeps running
            current = null;
            showChat();
            return;
        }
        if (session == current) select(service.sessions.get(service.sessions.size() - 1));
    }

    private void rebuildTabs() {
        tabs.removeAllViews();
        if (service == null) return;
        int i = 0;
        for (final TerminalSession s : service.sessions) {
            i++;
            boolean agent = service.agentSessions.contains(s);
            String title = s.getTitle();
            String name = agent ? "Agent" : (title == null || title.isEmpty()) ? "Ubuntu" : title;
            String text = i + "  " + name;
            if (text.length() > 20) text = text.substring(0, 19) + "\u2026";
            TextView tab = label(text, text);
            tab.setTextSize(Ui.SMALL);
            tab.setPadding(dp(13), 0, dp(14), 0);
            if (agent) Ui.leading(tab, R.drawable.ic_sparkle, accent(), 13, 6);
            if (s == current) {
                tab.setTextColor(text());
                tab.setTypeface(Ui.medium());
                tab.setBackground(Ui.chip(this, surfaceHigh(), 18));
            } else {
                tab.setTextColor(muted());
                tab.setBackground(pressable(0x00000000, 18));
            }
            tab.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    select(s);
                }
            });
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
            size.rightMargin = dp(4);
            tabs.addView(tab, size);
            if (s == current) {
                // keep the open tab in view when there are more tabs than fit
                final View shown = tab;
                tabs.post(new Runnable() {
                    @Override
                    public void run() {
                        shown.requestRectangleOnScreen(
                                new android.graphics.Rect(0, 0, shown.getWidth(), shown.getHeight()), false);
                    }
                });
            }
        }
    }

    // ------------------------------------------------------------ menu

    private void showMenu(View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        Menu m = popup.getMenu();
        m.add(0, 1, 0, R.string.menu_new);
        m.add(0, 10, 0, R.string.menu_agent);
        m.add(0, 2, 0, R.string.menu_close);
        m.add(0, 3, 0, R.string.menu_paste);
        m.add(0, 4, 0, R.string.menu_reset);
        m.add(0, 5, 0, R.string.menu_keep_on).setCheckable(true).setChecked(prefs.getBoolean("keep_on", false));
        m.add(0, 6, 0, R.string.menu_wake).setCheckable(true)
                .setChecked(service != null && service.hasWakeLock());
        if (!Ubuntu.hasStorageAccess(this)) m.add(0, 7, 0, R.string.menu_storage);
        m.add(0, 8, 0, R.string.menu_reinstall);
        m.add(0, 9, 0, R.string.menu_about);
        popup.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem item) {
                onMenu(item.getItemId());
                return true;
            }
        });
        popup.show();
    }

    private void onMenu(int id) {
        switch (id) {
            case 1:
                newSession();
                break;
            case 2:
                closeSession(current);
                break;
            case 3:
                if (service != null && current != null) service.onPasteTextFromClipboard(current);
                break;
            case 4:
                if (current != null && current.getEmulator() != null) {
                    current.reset();
                    terminal.onScreenUpdated();
                }
                break;
            case 5:
                prefs.edit().putBoolean("keep_on", !prefs.getBoolean("keep_on", false)).apply();
                applyKeepScreenOn();
                break;
            case 6:
                if (service != null) service.setWakeLock(!service.hasWakeLock());
                break;
            case 7:
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE);
                break;
            case 8:
                confirmReinstall();
                break;
            case 9:
                showAbout();
                break;
            case 10:
                openAgent();
                break;
            default:
                break;
        }
    }

    private void applyKeepScreenOn() {
        if (prefs.getBoolean("keep_on", false)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request == REQUEST_SMS) {
            settingsPanel.refresh();
            return;
        }
        if (request == REQUEST_CONTACTS) {
            settingsPanel.refresh();
            return;
        }
        if (request == REQUEST_MIC) {
            if (startOfflineScreenAfterPermission) {
                startOfflineScreenAfterPermission = false;
                if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startOfflineScreen();
                else Toast.makeText(this, R.string.voice_denied, Toast.LENGTH_LONG).show();
                return;
            }
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                // the ask was only a pause; the ear the user left open opens now
                openEar(voiceWanted);
            } else {
                voiceWanted = false;
                Toast.makeText(this, R.string.voice_denied, Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (request == REQUEST_CALL_MIC) {
            // the call's own ask: a granted mic starts the wanted call, and the
            // pre-warm ask (callWanted false) starts nothing
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                if (callWanted) {
                    callWanted = false;
                    openCallScreen();
                }
            } else {
                callWanted = false;
                Toast.makeText(this, R.string.gvoice_mic_denied, Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (request != REQUEST_STORAGE) return;
        boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        Toast.makeText(this, ok ? R.string.storage_granted : R.string.storage_denied, Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------ the voice call

    private boolean callOpening;
    /** The Call button: the permission, then the server inside Ubuntu, then the call. */
    private void startCall() {
        if (CallActivity.isCallLive()) { CallActivity.returnToCall(this); return; }
        if (callOpening) return;
        if (Config.persona(this).startsWith("custom_"))
            Toast.makeText(this, "Voice call uses Termant's default persona for custom agents.", Toast.LENGTH_LONG).show();
        if (!Ubuntu.isInstalled(this)) {
            Toast.makeText(this, R.string.gvoice_no_ubuntu, Toast.LENGTH_LONG).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            callWanted = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_CALL_MIC);
            return;
        }
        openCallScreen();
    }

    /** Brings the gvoice server up inside Ubuntu (on a worker) and goes to the call. */
    private void openCallScreen() {
        if (callOpening) return;
        callOpening = true;
        new Thread("gvoice-open") {
            @Override
            public void run() {
                boolean ok = Gvoice.of(MainActivity.this).ensureRunning();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        callOpening = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (CallActivity.isCallLive()) { CallActivity.returnToCall(MainActivity.this); return; }
                        if (ok) CallActivity.open(MainActivity.this, Gvoice.of(MainActivity.this).callUrl());
                        else Toast.makeText(MainActivity.this, R.string.gvoice_no_server, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }.start();
    }

    /**
     * The call's mic, asked before the first call and only once: the answer
     * does not start anything. The Call button asks again (and starts the
     * call) if it is still missing when it is pressed.
     */
    private void prewarmCallMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return;
        SharedPreferences p = getSharedPreferences("termant", MODE_PRIVATE);
        if (p.getBoolean("call_mic_asked", false)) return;
        p.edit().putBoolean("call_mic_asked", true).apply();
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_CALL_MIC);
    }

    private void confirmReinstall() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.reinstall_title)
                .setMessage(R.string.reinstall_text)
                .setPositiveButton(R.string.reinstall_confirm, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (service == null) return;
                        service.killAll();
                        service.chat.stopAll();
                        service.terminalShown = false;
                        current = null;
                        Ubuntu.marker(MainActivity.this).delete();
                        rebuildTabs();
                        startInstall();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showAbout() {
        String version = "";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            // keep empty
        }
        new AlertDialog.Builder(this)
                .setMessage(getString(R.string.about_text, version))
                .setPositiveButton(R.string.close, null)
                .show();
    }

    private void showKeyboard() {
        terminal.post(new Runnable() {
            @Override
            public void run() {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                imm.showSoftInput(terminal, 0);
            }
        });
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(getWindow().getDecorView().getWindowToken(), 0);
    }

    // ------------------------------------------------------------ TermService.Screen

    @Override
    public void onSessionTextChanged(TerminalSession session) {
        if (session == current) terminal.onScreenUpdated();
    }

    @Override
    public void onSessionListChanged() {
        rebuildTabs();
    }

    @Override
    public void onSessionExited(TerminalSession session) {
        // A clean "exit" closes the tab; after a failure the message stays
        // until Enter is pressed, so it can be read.
        if (session.getExitStatus() == 0) closeSession(session);
        else if (session == current) terminal.onScreenUpdated();
    }

    @Override
    public void onExitRequested() {
        finish();
    }

    // ------------------------------------------------------------ TerminalViewClient

    @Override
    public float onScale(float scale) {
        if (scale < 0.9f || scale > 1.1f) {
            int step = Math.max(1, dp(1));
            fontSize = Math.max(minFont, Math.min(maxFont, fontSize + (scale > 1 ? step : -step)));
            terminal.setTextSize(fontSize);
            prefs.edit().putInt("font", fontSize).apply();
            return 1.0f;
        }
        return scale;
    }

    @Override
    public void onSingleTapUp(MotionEvent e) {
        terminal.requestFocus();
        showKeyboard();
    }

    @Override
    public boolean shouldBackButtonBeMappedToEscape() {
        return false;
    }

    @Override
    public boolean shouldEnforceCharBasedInput() {
        // Keyboards with word prediction otherwise rewrite what was typed.
        return true;
    }

    @Override
    public boolean shouldUseCtrlSpaceWorkaround() {
        return false;
    }

    @Override
    public boolean isTerminalViewSelected() {
        return true;
    }

    @Override
    public void copyModeChanged(boolean copyMode) {
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession session) {
        if (keyCode == KeyEvent.KEYCODE_ENTER && session != null && !session.isRunning()) {
            closeSession(session);
            return true;
        }
        return false;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent e) {
        return false;
    }

    @Override
    public boolean onLongPress(MotionEvent event) {
        return false;
    }

    @Override
    public boolean readControlKey() {
        boolean was = ctrl;
        if (was) {
            ctrl = false;
            showModifiers();
        }
        return was;
    }

    @Override
    public boolean readAltKey() {
        boolean was = alt;
        if (was) {
            alt = false;
            showModifiers();
        }
        return was;
    }

    @Override
    public boolean readShiftKey() {
        return false;
    }

    @Override
    public boolean readFnKey() {
        return false;
    }

    @Override
    public boolean onCodePoint(int codePoint, boolean ctrlDown, TerminalSession session) {
        return false;
    }

    @Override
    public void onEmulatorSet() {
        terminal.setTerminalCursorBlinkerRate(600);
        terminal.setTerminalCursorBlinkerState(true, true);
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
