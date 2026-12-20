package com.termant.app;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Settings: model, workspace, the user's own API keys, and the automation rules. */
final class SettingsView extends LinearLayout implements Rules.Listener {
    private final ScrollView scroll;
    interface Host {
        void onCloseSettings();

        void onOpenTerminal();

        void onPickModel();

        /** The user picks the chat persona (none, girlfriend, employee, secretary, manager). */
        void onPickPersona();

        void onPickWorkspace();

        void onAskSms();

        void onOpenArena();

        void onPickBackups();

        /** The language or the theme was changed: every screen has to be built again. */
        void onLookChanged();

        /** The model that runs on the phone itself: download it, go on with it, or take it away. */
        void onLocalModel();

        /** The one-tap cleaner: apt's shelf and the scratch of finished jobs. */
        void onCleanUbuntu();

        /** Opens Android's Accessibility settings, where Screen control is turned on. */
        void onOpenScreenSettings();

        void onOpenLink(String url);

        /** Opens Android's "display over other apps" page for Termant. */
        void onOpenOverlaySettings();

        /** Waits for the words "hey Termant", or stops waiting. */
        void onToggleWake();
    }

    private final int BG = Theme.bg(), SURFACE = Theme.surface(),
            SURFACE_HIGH = Theme.surfaceHigh(), TEXT = Theme.text(), MUTED = Theme.muted(),
            ACCENT = Theme.accent(), ERROR = Theme.error();

    private final Host host;
    private final float density;
    private final LinearLayout content;
    private android.widget.ImageView backBtn;
    private TextView barTitle;
    /** The settings open on one of two pages: all of it, or the API and the models. */
    private boolean apiPage;
    private Rules rules;

    /** What the last one-tap cleaning took back, until the settings close and come back. */
    private String cleanResult = null;

    void setCleanResult(String what) {
        cleanResult = what;
        if (isShown()) refresh();
    }

    SettingsView(Context context, Host host) {
        super(context);
        this.host = host;
        density = getResources().getDisplayMetrics().density;
        setOrientation(VERTICAL);
        setBackgroundColor(BG);

        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(6), dp(8), dp(6));
        backBtn = Ui.iconButton(context, R.drawable.ic_back,
                context.getString(R.string.chat_back_description), TEXT, 40, 22);
        backBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (apiPage) {
                    apiPage = false;
                    refresh();
                    toTop();
                } else {
                    SettingsView.this.host.onCloseSettings();
                }
            }
        });
        bar.addView(backBtn, new LayoutParams(dp(40), dp(40)));
        barTitle = new TextView(context);
        barTitle.setText(R.string.settings);
        barTitle.setTextColor(TEXT);
        barTitle.setTextSize(Ui.TITLE);
        barTitle.setTypeface(Ui.medium());
        barTitle.setPadding(dp(8), 0, 0, 0);
        bar.addView(barTitle);
        addView(bar);

        content = new LinearLayout(context);
        content.setOrientation(VERTICAL);
        content.setPadding(dp(14), 0, dp(14), dp(24));
        scroll = new ScrollView(context);
        scroll.addView(content);
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
    }

    void attach(Rules rules) {
        this.rules = rules;
        rules.setListener(this);
        refresh();
    }

    void detach() {
        if (rules != null) rules.setListener(null);
        rules = null;
    }

    @Override
    public void onRulesChanged() {
        refresh();
    }

    /** Settings open at their start, not where they were left the last time. */
    void toTop() {
        scroll.scrollTo(0, 0);
    }

    /** Settings always reopen on the main page, never on the API & Models screen. */
    void resetPage() {
        apiPage = false;
    }

    void refresh() {
        final Context c = getContext();
        content.removeAllViews();
        if (apiPage) {
            barTitle.setText(R.string.api_models_title);
            drawApiPage(c);
            return;
        }
        barTitle.setText(R.string.settings);

        heading(R.string.settings_intelligence, 0);
        row(c.getString(R.string.api_models_title), apiModelsValue(c), null,
                new OnClickListener() { @Override public void onClick(View v) {
                    apiPage = true; refresh(); toTop();
                }});
        final boolean hindi = Lang.HINDI.equals(Lang.current(c));
        row(c.getString(R.string.lang_title), c.getString(hindi ? R.string.lang_hindi : R.string.lang_english),
                null, new OnClickListener() { @Override public void onClick(View v) {
                    Lang.set(c, hindi ? Lang.ENGLISH : Lang.HINDI); host.onLookChanged();
                }});
        heading(R.string.settings_execution, 0);
        row(c.getString(R.string.settings_ubuntu), c.getString(R.string.settings_ubuntu_value), null,
                new OnClickListener() { @Override public void onClick(View v) { host.onOpenTerminal(); }});
        final boolean quickScreenOn = ScreenService.isOn(c);
        row(c.getString(R.string.screen_title), c.getString(quickScreenOn ? R.string.on : R.string.off),
                c.getString(R.string.screen_note), new OnClickListener() { @Override public void onClick(View v) {
                    askScreenControl(quickScreenOn);
                }});
        heading(R.string.settings_safety, 0);
        final boolean quickCapsule = Config.capsule(c);
        row(c.getString(R.string.capsule_title), c.getString(quickCapsule ? R.string.on : R.string.off),
                c.getString(R.string.capsule_short_note), new OnClickListener() { @Override public void onClick(View v) {
                    Config.setCapsule(c, !quickCapsule); refresh();
                }});
        final boolean quickApprovals = Config.approvals(c);
        row(c.getString(R.string.approvals_title), c.getString(quickApprovals ? R.string.on : R.string.off),
                c.getString(R.string.approvals_short_note), new OnClickListener() { @Override public void onClick(View v) {
                    Config.setApprovals(c, !quickApprovals); refresh();
                }});
        heading(R.string.settings_agent, 0);
        row(c.getString(R.string.persona_title),
                personaName(c, Config.persona(c)), c.getString(R.string.persona_note),
                new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        host.onPickPersona();
                    }
                });
        row(c.getString(R.string.workspace_title), Config.workspaceName(c),
                c.getString(R.string.settings_workspace_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        host.onPickWorkspace();
                    }
                });
        // after the workspace row: the emulator test reads the first screenful
        // of Settings, and this row must not push the workspace one off it
        row(c.getString(R.string.user_name_title),
                Config.userName(c).isEmpty() ? "\u2014" : Config.userName(c),
                c.getString(R.string.user_name_note),
                new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        editUserName();
                    }
                });
        if (Config.autoSwitch(c)) {
            int chosen = Config.chosenBackups(c).size();
            row(c.getString(R.string.backups_title),
                    chosen == 0 ? c.getString(R.string.backups_all_free) : String.valueOf(chosen),
                    c.getString(R.string.backups_note), new OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            host.onPickBackups();
                        }
                    });
            row(c.getString(R.string.keys_free_title),
                    c.getString(Config.keysOnFreeLimit(c) ? R.string.on : R.string.off),
                    c.getString(R.string.keys_free_note), new OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            Config.setKeysOnFreeLimit(c, !Config.keysOnFreeLimit(c));
                            refresh();
                        }
                    });
        }
        final String fastMode = Config.fast(c);
        row(c.getString(R.string.fast_title),
                c.getString(fastMode.equals("on") ? R.string.fast_on : fastMode.equals("off") ? R.string.fast_off : R.string.fast_auto),
                c.getString(R.string.fast_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Config.setFast(c, fastMode.equals("auto") ? "on" : fastMode.equals("on") ? "off" : "auto");
                        refresh();
                    }
                });
        // How long the agent's engine waits for the next message before it goes to sleep.
        final int idle = Config.serverIdleMin(c);
        row(c.getString(R.string.idle_title), idle + " " + c.getString(R.string.idle_unit),
                c.getString(R.string.idle_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Config.setServerIdleMin(c, nextIdle(idle));
                        refresh();
                    }
                });
        row(c.getString(R.string.arena_title), "\u2197", c.getString(R.string.arena_note), new OnClickListener() {
            @Override
            public void onClick(View v) {
                host.onOpenArena();
            }
        });
        row(c.getString(R.string.wake_title),
                c.getString(Config.wakeWord(c) ? R.string.on : R.string.off),
                c.getString(R.string.wake_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        host.onToggleWake();
                        refresh();
                    }
                });
        // Vosk: the model first, then the switch on it
        row(c.getString(R.string.offline_title), offlineValue(c),
                c.getString(R.string.offline_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        int now = VoskVoice.state(c);
                        if (now == VoskVoice.READY) {
                            Config.setOfflineVoice(c, !Config.offlineVoice(c));
                        } else if (now == VoskVoice.NONE) {
                            VoskVoice.download(c);
                        }
                        refresh();
                    }
                });

        row(c.getString(R.string.nemotron_title), nemotronValue(c),
                c.getString(R.string.nemotron_note), new OnClickListener() {
                    @Override public void onClick(View v) {
                        if (NemotronModel.installed(c)) {
                            Config.setNemotronVoice(c, !Config.nemotronVoice(c));
                            TermService running = TermService.get();
                            if (running != null) running.speechEngineChanged();
                        } else if (!NemotronModel.downloading()) NemotronModel.download(c);
                        refresh();
                    }
                });

        heading(R.string.settings_voice, 0);
        // there is one voice: the line's own Gemini voice; the row says who speaks
        row(c.getString(R.string.voice_title), c.getString(R.string.voice_gemini),
                c.getString(R.string.voice_note), null);
        final float rate = Config.ttsRate(c);
        row(c.getString(R.string.speed_title), String.format(java.util.Locale.ROOT, "%.1fx", rate),
                c.getString(R.string.speed_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        float next = rate + 0.1f;
                        if (next > 1.5f) next = 0.8f;
                        Config.setTtsRate(c, Math.round(next * 10) / 10f);
                        refresh();
                    }
                });
        row(c.getString(R.string.speak_title), c.getString(Config.speakReplies(c) ? R.string.on : R.string.off),
                c.getString(R.string.speak_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Config.setSpeakReplies(c, !Config.speakReplies(c));
                        refresh();
                    }
                });

        heading(R.string.settings_local, R.string.settings_local_note);
        row(c.getString(R.string.local_title), localValue(c),
                c.getString(R.string.local_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        host.onLocalModel();
                    }
                });
        // How much of the earlier chat the phone's model keeps in front of it.
        final int ctx = Config.localCtx(c);
        row(c.getString(R.string.ctx_title), String.valueOf(ctx),
                c.getString(R.string.ctx_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Config.setLocalCtx(c, nextCtx(ctx));
                        refresh();
                    }
                });
        // The one-tap cleaner: what apt and the finished jobs left behind.
        row(c.getString(R.string.clean_title),
                cleanResult == null ? c.getString(R.string.clean_new) : cleanResult,
                c.getString(R.string.clean_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        host.onCleanUbuntu();
                    }
                });

        heading(R.string.settings_tools, R.string.settings_tools_note);
        final Map<String, String> keys = Config.keys(c);
        final String account = Config.githubUser(c);
        row(c.getString(R.string.github_title),
                account.isEmpty() ? c.getString(R.string.github_off)
                        : account.equals("?") ? c.getString(R.string.github_unchecked) : "@" + account,
                c.getString(R.string.github_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        editGithub(!account.isEmpty());
                    }
                });
        row(c.getString(R.string.search_title), c.getString(Config.webSearch(c) ? R.string.on : R.string.off),
                c.getString(R.string.search_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Config.setWebSearch(c, !Config.webSearch(c));
                        Config.writeOpencodeConfig(c);
                        refresh();
                    }
                });
        if (Config.webSearch(c)) {
            for (final String[] service : Config.SEARCH_KEYS) {
                final String key = keys.get(service[1]);
                row(c.getString(R.string.search_key, service[0]),
                        key == null ? c.getString(R.string.search_key_none) : mask(key), null, new OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                editKey(new String[]{c.getString(R.string.search_key, service[0]), service[1]},
                                        key != null);
                            }
                        });
            }
        }
        final boolean screenOn = ScreenService.isOn(c);
        row(c.getString(R.string.screen_title), c.getString(screenOn ? R.string.on : R.string.off),
                c.getString(R.string.screen_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        askScreenControl(screenOn);
                    }
                });
        if (screenOn) {
            // The apps whose screens the agent must never read, by package name.
            row(c.getString(R.string.screen_blocked_title),
                    String.valueOf(Config.screenBlocked(c).size()),
                    c.getString(R.string.screen_blocked_note), new OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            editScreenBlocked();
                        }
                    });
        }

        // The card over other apps: Screen control brings it along; without, Android has to allow it.
        final boolean overApps = Overlay.allowed(c);
        row(c.getString(R.string.overlay_title),
                c.getString(overApps ? R.string.on : screenOn ? R.string.overlay_with_screen : R.string.off),
                c.getString(R.string.overlay_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        host.onOpenOverlaySettings();
                    }
                });

        // The pill in the status bar, over any app: what the agent is doing right now.
        final boolean capsuleOn = Config.capsule(c);
        row(c.getString(R.string.capsule_title), c.getString(capsuleOn ? R.string.on : R.string.off),
                c.getString(R.string.capsule_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Config.setCapsule(c, !capsuleOn);
                        refresh();
                    }
                });
        // A command that destroys things waits for the tap: Allow or Deny.
        final boolean approvalsOn = Config.approvals(c);
        row(c.getString(R.string.approvals_title), c.getString(approvalsOn ? R.string.on : R.string.off),
                c.getString(R.string.approvals_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Config.setApprovals(c, !approvalsOn);
                        refresh();
                    }
                });

        heading(R.string.mcp_title, R.string.mcp_note);
        Map<String, String> servers = Config.mcpServers(c);
        if (servers.isEmpty()) {
            TextView none = new TextView(c);
            none.setText(R.string.mcp_none);
            none.setTextColor(MUTED);
            none.setTextSize(15);
            none.setPadding(dp(4), dp(4), 0, dp(4));
            content.addView(none);
        }
        for (final Map.Entry<String, String> e : servers.entrySet()) {
            content.addView(mcpCard(e.getKey(), e.getValue()), cardSize());
        }
        row(c.getString(R.string.mcp_add), "+", null, new OnClickListener() {
            @Override
            public void onClick(View v) {
                addMcpServer(null, null);
            }
        });

        heading(R.string.settings_rules, R.string.settings_rules_note);
        if (rules == null || rules.rules.isEmpty()) {
            TextView none = new TextView(c);
            none.setText(R.string.rules_none);
            none.setTextColor(MUTED);
            none.setTextSize(15);
            none.setPadding(dp(4), dp(4), 0, dp(4));
            content.addView(none);
        } else {
            for (Rules.Rule r : rules.rules) content.addView(ruleCard(r), cardSize());
        }
        if (c.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED
                && c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            row(c.getString(R.string.sms_allow), "", c.getString(R.string.sms_note), new OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.onAskSms();
                }
            });
        }

        // The agent writes first: at these times of day, and when it planned to come back to something.
        heading(R.string.settings_care, R.string.settings_care_note);
        final TermService running = TermService.get();
        final Care care = running == null ? null : running.care;
        final boolean caring = Care.on(c);
        row(c.getString(R.string.care_title), c.getString(caring ? R.string.on : R.string.off), null,
                new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (care != null) care.setOn(!caring);
                        refresh();
                    }
                });
        if (caring && care != null) {
            String times = Care.timesText(c).trim().replace(" ", ", ");
            row(c.getString(R.string.care_times), times.isEmpty() ? c.getString(R.string.care_times_none) : times,
                    c.getString(R.string.care_times_note), new OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            editCareTimes(care);
                        }
                    });
            row(c.getString(R.string.care_now), "", c.getString(R.string.care_now_note), new OnClickListener() {
                @Override
                public void onClick(View v) {
                    Toast.makeText(c, care.now() ? R.string.care_now_started : R.string.care_now_busy,
                            Toast.LENGTH_LONG).show();
                }
            });
            List<Care.FollowUp> planned = care.planned();
            if (!planned.isEmpty()) label(R.string.care_planned);
            for (final Care.FollowUp f : planned) {
                content.addView(learnedCard(f.topic, Care.when(f.when), null, c.getString(R.string.care_drop, f.id), new Runnable() {
                    @Override
                    public void run() {
                        if (care.followUps.contains(f)) care.remove(f);
                        refresh();
                    }
                }), cardSize());
            }
        }

        // What the agent keeps across chats: its notes and the tools it made.
        heading(R.string.settings_learn, R.string.settings_learn_note);
        final boolean learning = Learned.on(c);
        row(c.getString(R.string.learn_title), c.getString(learning ? R.string.on : R.string.off), null,
                new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        try {
                            Learned.setOn(c, !learning);
                        } catch (Exception e) {
                            Toast.makeText(c, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
                        }
                        refresh();
                    }
                });
        label(R.string.learn_notes);
        final List<String> notes = Learned.notes(c);
        final List<String[]> entries = Learned.entries(c);
        if (notes.isEmpty()) label(R.string.learn_notes_none);
        for (int i = 0; i < entries.size(); i++) {
            final int at = i;
            final String when = notedOn(entries.get(i)[0]);
            content.addView(learnedCard(entries.get(i)[1], null,
                    when == null ? null : c.getString(R.string.learn_when, when),
                    c.getString(R.string.learn_forget, i + 1), new Runnable() {
                @Override
                public void run() {
                    try {
                        // only if the list is still the one shown: the agent may have changed it meanwhile
                        if (Learned.notes(c).equals(notes)) Learned.forget(c, at);
                    } catch (Exception e) {
                        Toast.makeText(c, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
                    }
                    refresh();
                }
            }), cardSize());
        }
        label(R.string.learn_tools);
        List<String[]> tools = Learned.tools(c);
        if (tools.isEmpty()) label(R.string.learn_tools_none);
        for (final String[] tool : tools) {
            content.addView(learnedCard(tool[1], tool[0], null, c.getString(R.string.learn_drop, tool[0]), new Runnable() {
                @Override
                public void run() {
                    try {
                        Learned.drop(c, tool[0]);
                    } catch (Exception e) {
                        Toast.makeText(c, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
                    }
                    refresh();
                }
            }), cardSize());
        }
    }

    /** The sub-screen: which model answers, the keys behind it, and how the line falls over. */
    private void drawApiPage(final Context c) {
        // how the line is doing: a saved key means the paid API, else the free line
        LinearLayout status = new LinearLayout(c);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setPadding(dp(14), dp(10), dp(14), dp(10));
        status.setBackground(rounded(SURFACE, 14));
        View dot = new View(c);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(Config.hasModelKey(c) ? ACCENT : MUTED);
        dot.setBackground(g);
        status.addView(dot, new LayoutParams(dp(8), dp(8)));
        TextView s = new TextView(c);
        boolean paid = Config.hasModelKey(c);
        s.setText(c.getString(paid ? R.string.api_status_paid : R.string.api_status_free,
                Config.restarts(c)));
        s.setTextColor(TEXT);
        s.setTextSize(15);
        s.setSingleLine(true);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        s.setPadding(dp(10), 0, 0, 0);
        status.addView(s, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        content.addView(status, cardSize());

        heading(R.string.settings_agent, 0);
        row(c.getString(R.string.model_title), modelText(c), c.getString(R.string.settings_model_note),
                new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        host.onPickModel();
                    }
                });

        heading(R.string.settings_keys, R.string.settings_keys_note);
        final Map<String, String> keys = Config.keys(c);
        for (final String[] provider : Config.PROVIDERS) {
            final String key = keys.get(provider[1]);
            row(provider[0], key == null ? c.getString(R.string.key_not_set) : mask(key), null,
                    new OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            editKey(provider, key != null);
                        }
                    },
                    new OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            testKey(provider);
                        }
                    });
        }

        heading(R.string.settings_fallback, R.string.settings_fallback_note);
        row(c.getString(R.string.switch_title), c.getString(Config.autoSwitch(c) ? R.string.on : R.string.off),
                c.getString(R.string.switch_note), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Config.setAutoSwitch(c, !Config.autoSwitch(c));
                        refresh();
                        toTop();
                    }
                });
        // How long one failing model may wait before the line moves to the next.
        {
            final int[] steps = {3, 5, 9, 15, 30};
            final int cur = (int) (Config.retryTimeoutMs(c) / 1000);
            int found = 0;
            for (int i = 0; i < steps.length; i++) if (steps[i] <= cur) found = i;
            final int idx = found;
            row(c.getString(R.string.retry_timeout_title), cur + " s",
                    c.getString(R.string.retry_timeout_note), new OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            int next = steps[(idx + 1) % steps.length];
                            Config.setRetryTimeoutSeconds(c, next);
                            refresh();
                            toTop();
                        }
                    });
        }
        if (Config.autoSwitch(c)) {
            int chosen = Config.chosenBackups(c).size();
            row(c.getString(R.string.backups_title),
                    chosen == 0 ? c.getString(R.string.backups_all_free) : String.valueOf(chosen),
                    c.getString(R.string.backups_note), new OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            host.onPickBackups();
                        }
                    });
            row(c.getString(R.string.keys_free_title),
                    c.getString(Config.keysOnFreeLimit(c) ? R.string.on : R.string.off),
                    c.getString(R.string.keys_free_note), new OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            Config.setKeysOnFreeLimit(c, !Config.keysOnFreeLimit(c));
                            refresh();
                            toTop();
                        }
                    });
        }
    }

    /** What the API & Models row says on the main page: the model, and whether the failover is on. */
    private String apiModelsValue(Context c) {
        String base = modelText(c);
        if (Config.autoSwitch(c)) base += " · " + getContext().getString(R.string.switch_on_short);
        else base += " · " + getContext().getString(R.string.switch_off_short);
        return base;
    }

    /** A small line of text inside a section. */
    private void label(int text) {
        TextView t = new TextView(getContext());
        t.setText(text);
        t.setTextColor(MUTED);
        t.setTextSize(13);
        t.setPadding(dp(4), dp(10), dp(4), dp(2));
        content.addView(t);
    }

    /**
     * One thing the agent learned: its text, the command name for a tool, the day
     * a note was kept, and a button that removes it.
     */
    private View learnedCard(String text, String command, String when, String removeLabel, final Runnable remove) {
        Context c = getContext();
        LinearLayout card = new LinearLayout(c);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(10), dp(6), dp(10));
        card.setBackground(rounded(SURFACE, 14));

        LinearLayout lines = new LinearLayout(c);
        lines.setOrientation(VERTICAL);
        if (when != null) {
            TextView day = new TextView(c);
            day.setText(when);
            day.setTextColor(MUTED);
            day.setTextSize(12);
            lines.addView(day);
        }
        if (command != null) {
            TextView name = new TextView(c);
            name.setText(command);
            name.setTypeface(Typeface.MONOSPACE);
            name.setTextColor(TEXT);
            name.setTextSize(15);
            lines.addView(name);
        }
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(command == null ? TEXT : MUTED);
        t.setTextSize(command == null ? 15 : 13);
        lines.addView(t);
        card.addView(lines, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        android.widget.ImageView delete = Ui.iconButton(c, R.drawable.ic_close, removeLabel, MUTED, 40, 18);
        delete.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                remove.run();
            }
        });
        card.addView(delete, new LayoutParams(dp(40), dp(40)));
        return card;
    }

    /** The day a note was kept, as the card shows it; null when the line is not a day. */
    private static String notedOn(String day) {
        if (day == null || day.isEmpty()) return null;
        try {
            String[] parts = day.split("-");
            if (parts.length != 3) return null;
            java.util.Calendar at = java.util.Calendar.getInstance();
            at.clear();
            at.set(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]) - 1, Integer.parseInt(parts[2]));
            return new SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(at.getTime());
        } catch (Exception e) {
            return null;
        }
    }

    /** The name the agent may call the user; the capsule's full view shows it too. */
    private void editUserName() {
        final Context c = getContext();
        final EditText box = new EditText(c);
        box.setSingleLine(true);
        box.setText(Config.userName(c));
        box.setSelection(box.length());
        FrameLayout wrap = new FrameLayout(c);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(box);
        new AlertDialog.Builder(c)
                .setTitle(R.string.user_name_title)
                .setView(wrap)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Config.setUserName(c, box.getText().toString());
                        refresh();
                    }
                })
                .show();
    }

    private void editCareTimes(final Care care) {
        final Context c = getContext();
        final EditText box = new EditText(c);
        box.setHint(R.string.care_times_hint);
        box.setSingleLine(true);
        box.setText(Care.timesText(c).trim().replace(" ", ", "));
        box.setSelection(box.length());
        FrameLayout wrap = new FrameLayout(c);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(box);
        new AlertDialog.Builder(c)
                .setTitle(R.string.care_times)
                .setMessage(R.string.care_times_help)
                .setView(wrap)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (!care.setTimes(box.getText().toString())) {
                            Toast.makeText(c, R.string.care_times_wrong, Toast.LENGTH_LONG).show();
                        }
                        refresh();
                    }
                })
                .show();
    }

    private static String modelText(Context c) {
        String m = Config.model(c);
        String active = Config.activeModel(c);
        if (!active.equals(m)) return c.getString(R.string.model_switched_now, active);
        return m.isEmpty() ? c.getString(R.string.model_auto_long) : m;
    }

    private static String mask(String key) {
        return "\u2022\u2022\u2022\u2022 " + (key.length() > 8 ? key.substring(key.length() - 4) : "");
    }

    /** The next stand-by length, tapped around the circle: 5, 10, 15, 30, 60, 120 minutes. */
    private static int nextIdle(int m) {
        int[] options = {5, 10, 15, 30, 60, 120};
        for (int o : options)
            if (m <= o) return o == 120 ? 5 : o;
        return 5;
    }

    /** The next context size, tapped around the presets, from the small and quick to the long. */
    private static int nextCtx(int v) {
        int[] presets = Config.LOCAL_CTX;
        for (int k : presets)
            if (v <= k) return k == presets[presets.length - 1] ? presets[0] : k;
        return presets[0];
    }

    /** The apps whose screens the agent must never read: one package name per line. */
    private void editScreenBlocked() {
        final Context c = getContext();
        final EditText box = new EditText(c);
        box.setHint(R.string.screen_blocked_hint);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        StringBuilder all = new StringBuilder();
        for (String p : Config.screenBlocked(c))
            all.append(all.length() > 0 ? "\n" : "").append(p);
        box.setText(all);
        box.setHorizontallyScrolling(false);
        FrameLayout wrap = new FrameLayout(c);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(c)
                .setTitle(R.string.screen_blocked_title)
                .setView(wrap)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.screen_blocked_reset, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        // The list the app came with: the banks and the password keepers.
                        StringBuilder d = new StringBuilder();
                        for (String p : Config.DEFAULT_SCREEN_BLOCKED)
                            d.append(d.length() > 0 ? "\n" : "").append(p);
                        box.setText(d);
                    }
                })
                .setPositiveButton(R.string.save, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        List<String> out = new ArrayList<String>();
                        for (String line : box.getText().toString().split("\n")) {
                            String p = line.trim();
                            if (!p.isEmpty() && !out.contains(p)) out.add(p);
                        }
                        Config.setScreenBlocked(c, out);
                        refresh();
                    }
                });
        b.show();
    }

    private void editKey(final String[] provider, boolean exists) {
        final Context c = getContext();
        final EditText box = new EditText(c);
        box.setHint(R.string.key_hint);
        box.setSingleLine(true);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        FrameLayout wrap = new FrameLayout(c);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(c)
                .setTitle(provider[0])
                .setView(wrap)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String value = box.getText().toString().trim();
                        if (value.isEmpty()) return;
                        saveKey(provider[1], value);
                    }
                });
        if (exists) {
            b.setNeutralButton(R.string.key_remove, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    saveKey(provider[1], "");
                }
            });
        }
        b.show();
    }

    /** Screen-agent shortcut from the chat menu; Android still requires explicit consent. */
    void showScreenControl() {
        askScreenControl(ScreenService.isOn(getContext()));
    }

    /** Explains screen control before sending the user to Android's settings, where it is turned on or off. */
    private void askScreenControl(boolean on) {
        final Context c = getContext();
        AlertDialog.Builder b = new AlertDialog.Builder(c)
                .setTitle(R.string.screen_title)
                .setMessage(on ? R.string.screen_on_text : R.string.screen_ask_text)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.screen_open, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        host.onOpenScreenSettings();
                    }
                });
        if (on && ScreenService.get() != null) {
            b.setNeutralButton(R.string.screen_stop, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    ScreenService running = ScreenService.get();
                    if (running != null) running.turnOff();
                    postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            refresh();
                        }
                    }, 400);
                }
            });
        }
        b.show();
    }

    private static final String GITHUB_TOKEN_PAGE =
            "https://github.com/settings/tokens/new?description=Termant&scopes=repo,workflow,gist,read:org";

    private void editGithub(boolean connected) {
        final Context c = getContext();
        final EditText box = new EditText(c);
        box.setHint(R.string.github_hint);
        box.setSingleLine(true);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout wrap = new LinearLayout(c);
        wrap.setOrientation(VERTICAL);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        TextView how = new TextView(c);
        how.setText(R.string.github_how);
        how.setTextColor(MUTED);
        how.setTextSize(14);
        wrap.addView(how);
        TextView link = new TextView(c);
        link.setText(R.string.github_make);
        link.setTextColor(ACCENT);
        link.setTextSize(15);
        link.setTypeface(Typeface.DEFAULT_BOLD);
        link.setPadding(0, dp(10), 0, dp(6));
        link.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                host.onOpenLink(GITHUB_TOKEN_PAGE);
            }
        });
        wrap.addView(link);
        wrap.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(c)
                .setTitle(R.string.github_title)
                .setView(wrap)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String token = box.getText().toString().trim();
                        if (!token.isEmpty()) checkGithub(token);
                    }
                });
        if (connected) {
            b.setNeutralButton(R.string.github_remove, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    saveGithub("", "", "", R.string.github_removed);
                }
            });
        }
        b.show();
    }

    /** Asks GitHub whose token this is, so that a mistyped one is noticed now and not at the first push. */
    private void checkGithub(final String token) {
        final Context c = getContext();
        if (!token.matches("[\\x21-\\x7e]+") || token.contains("'")) {
            Toast.makeText(c, R.string.key_bad, Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(c, R.string.github_checking, Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                int code = 0;
                String login = "", email = "";
                java.net.HttpURLConnection http = null;
                try {
                    http = (java.net.HttpURLConnection) new java.net.URL("https://api.github.com/user").openConnection();
                    http.setConnectTimeout(12000);
                    http.setReadTimeout(12000);
                    http.setRequestProperty("Authorization", "Bearer " + token);
                    http.setRequestProperty("Accept", "application/vnd.github+json");
                    http.setRequestProperty("User-Agent", "Termant");
                    code = http.getResponseCode();
                    if (code == 200) {
                        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                        try (java.io.InputStream in = http.getInputStream()) {
                            byte[] buf = new byte[4096];
                            int n;
                            while ((n = in.read(buf)) > 0 && out.size() < 200000) out.write(buf, 0, n);
                        }
                        org.json.JSONObject user = new org.json.JSONObject(out.toString("UTF-8"));
                        login = user.optString("login", "");
                        if (!login.matches("[A-Za-z0-9-]+")) login = "";
                        long id = user.optLong("id", 0);
                        if (!login.isEmpty()) email = (id > 0 ? id + "+" : "") + login + "@users.noreply.github.com";
                    }
                } catch (Exception e) {
                    code = 0; // no internet: keep the token, unchecked
                } finally {
                    if (http != null) http.disconnect();
                }
                final int result = code;
                final String who = login, mail = email;
                post(new Runnable() {
                    @Override
                    public void run() {
                        android.util.Log.i("Termant", "github: token check gave " + result);
                        if (result == 401) {
                            Toast.makeText(c, R.string.github_rejected, Toast.LENGTH_LONG).show();
                        } else if (who.isEmpty()) {
                            saveGithub(token, "", "", R.string.github_saved_unchecked);
                        } else {
                            saveGithub(token, who, mail, 0);
                            Toast.makeText(c, c.getString(R.string.github_saved, who), Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "github-check").start();
    }

    private void saveGithub(String token, String login, String email, int message) {
        Context c = getContext();
        try {
            if (!Config.setGithub(c, token, login, email)) {
                Toast.makeText(c, R.string.key_bad, Toast.LENGTH_LONG).show();
                return;
            }
            if (message != 0) Toast.makeText(c, message, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(c, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    private void saveKey(String name, String value) {
        Context c = getContext();
        try {
            if (!Config.setKey(c, name, value)) {
                Toast.makeText(c, R.string.key_bad, Toast.LENGTH_LONG).show();
                return;
            }
            Config.writeOpencodeConfig(c); // a search key changes which search service is used
            if (!value.isEmpty()) Toast.makeText(c, R.string.key_saved, Toast.LENGTH_LONG).show();
            // A model key brings new models: fetch the list now, so that auto-switch can move
            // to them — and the kept server, which was started with the old keys, goes and
            // comes back with what was saved now, without a Force Stop.
            boolean modelKey = false;
            for (String[] provider : Config.PROVIDERS) modelKey |= provider[1].equals(name);
            final TermService service = TermService.get();
            if (modelKey && service != null && service.chat != null) {
                new Thread("keys-changed") {
                    @Override
                    public void run() {
                        service.chat.dropServer();
                        service.chat.keepServer();
                        if (!value.isEmpty()) service.chat.refreshModels();
                    }
                }.start();
            }
        } catch (Exception e) {
            Toast.makeText(c, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    /**
     * Ask the service whether the key works: one light GET, no PRoot, no cost.
     * The answer says what it says — a wrong key, an unaccepted policy, a spent
     * quota, or a service that cannot be reached.
     */
    private void testKey(final String[] provider) {
        final Context c = getContext();
        final String key = Config.keys(c).get(provider[1]);
        if (key == null || key.isEmpty()) {
            Toast.makeText(c, R.string.key_test_none, Toast.LENGTH_LONG).show();
            return;
        }
        final String[] check = Config.keyCheck(provider[1]);
        final AlertDialog wait = new AlertDialog.Builder(c)
                .setTitle(R.string.key_test_title)
                .setMessage(R.string.key_test_working)
                .setCancelable(false)
                .show();
        new Thread("key-test") {
            @Override
            public void run() {
                final String[] result = askKey(check, key);
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        final int code = Integer.parseInt(result[0]);
                        final String detail = result[1];
                        try {
                            wait.dismiss();
                        } catch (Exception e) {
                            // the dialog is gone with the settings
                        }
                        String say;
                        if (code == -1) say = c.getString(R.string.key_test_net, provider[0], detail);
                        else if (code == 200) say = c.getString(R.string.key_test_ok, provider[0]);
                        else if (code == 401) say = c.getString(R.string.key_test_401, provider[0]);
                        else if (code == 403) say = "OPENROUTER_API_KEY".equals(provider[1])
                                ? c.getString(R.string.key_test_403_or) : c.getString(R.string.key_test_403, provider[0]);
                        else if (code == 402) say = c.getString(R.string.key_test_402, provider[0]);
                        else if (code == 429) say = c.getString(R.string.key_test_429);
                        else say = c.getString(R.string.key_test_other, code, provider[0], detail);
                        try {
                            new AlertDialog.Builder(c).setTitle(R.string.key_test_title)
                                    .setMessage(say)
                                    .setPositiveButton(R.string.close, null)
                                    .show();
                        } catch (Exception e) {
                            // the settings went away while the answer was on its way
                        }
                    }
                });
            }
        }.start();
    }

    /** The one light GET: what the service answered, and the words it used. {code, detail}. */
    private static String[] askKey(String[] check, String key) {
        int code = -1;
        String detail = "";
        try {
            java.net.HttpURLConnection con = (java.net.HttpURLConnection)
                    new java.net.URL(check[1].equals("query") ? check[0] + "?key=" + key : check[0]).openConnection();
            con.setRequestMethod("GET");
            con.setConnectTimeout(15000);
            con.setReadTimeout(25000);
            if (check[1].equals("anthropic")) {
                con.setRequestProperty("x-api-key", key);
                con.setRequestProperty("anthropic-version", "2023-06-01");
            } else if (check[1].equals("bearer")) {
                con.setRequestProperty("Authorization", "Bearer " + key);
            }
            code = con.getResponseCode();
            if (code >= 400 && con.getErrorStream() != null) {
                java.io.InputStream bad = con.getErrorStream();
                java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[256];
                int n;
                while ((n = bad.read(buf)) > 0) all.write(buf, 0, n);
                detail = new String(all.toByteArray(), java.nio.charset.StandardCharsets.UTF_8).trim();
                if (detail.length() > 200) detail = detail.substring(0, 199) + "…";
            }
        } catch (Exception e) {
            code = -1;
            detail = e.getMessage() == null ? e.toString() : e.getMessage();
        }
        return new String[]{String.valueOf(code), detail};
    }

    private void addMcpServer(final String existingName, final String existingCommand) {
        final Context c = getContext();
        LinearLayout wrap = new LinearLayout(c);
        wrap.setOrientation(VERTICAL);
        wrap.setPadding(dp(12), dp(8), dp(12), 0);
        final EditText nameBox = new EditText(c);
        nameBox.setHint(R.string.mcp_name_hint);
        nameBox.setSingleLine(true);
        if (existingName != null) nameBox.setText(existingName);
        final EditText cmdBox = new EditText(c);
        cmdBox.setHint(R.string.mcp_command_hint);
        cmdBox.setSingleLine(true);
        if (existingCommand != null) cmdBox.setText(existingCommand);
        wrap.addView(nameBox);
        wrap.addView(cmdBox);
        new AlertDialog.Builder(c)
                .setTitle(existingName == null ? R.string.mcp_add : R.string.mcp_edit)
                .setView(wrap)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String name = nameBox.getText().toString().trim();
                        String command = cmdBox.getText().toString().trim();
                        if (name.isEmpty() || command.isEmpty()) {
                            Toast.makeText(c, R.string.mcp_bad, Toast.LENGTH_LONG).show();
                            return;
                        }
                        Map<String, String> servers = new LinkedHashMap<>(Config.mcpServers(c));
                        if (existingName != null && !existingName.equals(name)) servers.remove(existingName);
                        servers.put(name, command);
                        Config.setMcpServers(c, servers);
                        Config.writeOpencodeConfig(c);
                        refresh();
                        Toast.makeText(c, R.string.mcp_saved, Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    private View mcpCard(final String name, final String command) {
        final Context c = getContext();
        LinearLayout card = new LinearLayout(c);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(12), dp(6), dp(12));
        card.setBackground(rounded(SURFACE, 14));

        LinearLayout text = new LinearLayout(c);
        text.setOrientation(VERTICAL);
        TextView n = new TextView(c);
        n.setText(name);
        n.setTextColor(TEXT);
        n.setTextSize(16);
        text.addView(n);
        TextView cmd = new TextView(c);
        cmd.setText(command);
        cmd.setTypeface(Typeface.MONOSPACE);
        cmd.setTextColor(MUTED);
        cmd.setTextSize(12);
        cmd.setMaxLines(2);
        cmd.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.addView(cmd);
        card.addView(text, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        android.widget.ImageView delete = Ui.iconButton(c, R.drawable.ic_close, c.getString(R.string.mcp_remove), MUTED, 40, 18);
        delete.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                Map<String, String> servers = new LinkedHashMap<>(Config.mcpServers(c));
                servers.remove(name);
                Config.setMcpServers(c, servers);
                Config.writeOpencodeConfig(c);
                refresh();
                Toast.makeText(c, R.string.mcp_saved, Toast.LENGTH_LONG).show();
            }
        });
        card.addView(delete, new LayoutParams(dp(40), dp(40)));
        return card;
    }

    // ------------------------------------------------------------ pieces

    /** What the row says right now: not there, working (which step, how far), or in use. */
    /** The offline speech row: the download's state, or the switch on the model. */
    private String nemotronValue(Context c) {
        if (NemotronModel.downloading()) return c.getString(R.string.offline_downloading) + " " + NemotronModel.percent() + "%";
        if (NemotronModel.installed(c)) return c.getString(Config.nemotronVoice(c) ? R.string.on : R.string.off);
        return c.getString(NemotronModel.error() == null ? R.string.offline_not : R.string.offline_error);
    }

    private String offlineValue(Context c) {
        switch (VoskVoice.state(c)) {
            case VoskVoice.DOWNLOADING:
                return VoskVoice.progressText(c);
            case VoskVoice.READY:
                return c.getString(Config.offlineVoice(c) ? R.string.on : R.string.off);
            default:
                return VoskVoice.error() == null
                        ? c.getString(R.string.offline_not)
                        : c.getString(R.string.offline_error);
        }
    }

    private String localValue(Context c) {
        switch (LocalModel.state(c)) {
            case LocalModel.READY:
                return Config.model(c).equals(Config.LOCAL_MODEL_ID)
                        ? c.getString(R.string.local_in_use) : c.getString(R.string.local_ready);
            case LocalModel.INSTALLING:
                return LocalModel.installRunning()
                        ? LocalModel.progressText(c) : c.getString(R.string.local_continue);
            default:
                return c.getString(R.string.local_download);
        }
    }

    /** The picture that stands before the title of a part of the settings. */
    private static int headingIcon(int title) {
        if (title == R.string.settings_look) return R.drawable.ic_theme;
        if (title == R.string.settings_agent) return R.drawable.ic_sparkle;
        if (title == R.string.settings_voice) return R.drawable.ic_mic;
        if (title == R.string.settings_local) return R.drawable.ic_download;
        if (title == R.string.settings_tools) return R.drawable.ic_globe;
        if (title == R.string.settings_keys) return R.drawable.ic_key;
        if (title == R.string.mcp_title) return R.drawable.ic_plug;
        if (title == R.string.settings_rules) return R.drawable.ic_bolt;
        if (title == R.string.settings_care) return R.drawable.ic_heart;
        if (title == R.string.settings_learn) return R.drawable.ic_bulb;
        return R.drawable.ic_settings;
    }

    private void heading(int title, int note) {
        Context c = getContext();
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(TEXT);
        t.setTextSize(Ui.BODY);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(4), dp(22), 0, dp(4));
        t.setTextColor(MUTED);
        t.setTextSize(Ui.LABEL);
        t.setAllCaps(true);
        content.addView(t);
        if (note != 0) {
            TextView n = new TextView(c);
            n.setText(note);
            n.setTextColor(MUTED);
            n.setTextSize(Ui.SMALL);
            n.setLineSpacing(dp(1), 1);
            n.setPadding(dp(4), 0, dp(4), dp(6));
            content.addView(n);
        }
    }

    private LayoutParams cardSize() {
        LayoutParams size = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(6);
        return size;
    }

    /**
     * One setting: its name, what it is set to, and a line about it. "On" and
     * "Off" are shown as a small badge, everything else as words with an arrow.
     */

    /** The persona's name as the settings row shows it. */
    private static String personaName(Context c, String persona) {
        return c.getString(Chat.personaLabelRes(persona, true));
    }

    private void row(String title, String value, String note, OnClickListener click) {
        row(title, value, note, click, null);
    }

    /** The same, with a small button of its own on the row (a key's Test, say). */
    private void row(String title, String value, String note, OnClickListener click, OnClickListener extra) {
        Context c = getContext();
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(VERTICAL);
        card.setPadding(dp(16), dp(12), dp(12), dp(12));
        card.setBackground(Ui.cardButton(c, Ui.R_ROW));
        card.setContentDescription(title);
        card.setOnClickListener(click);

        LinearLayout line = new LinearLayout(c);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(TEXT);
        t.setTextSize(Ui.BODY);
        line.addView(t, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        boolean on = value.equals(c.getString(R.string.on)), off = value.equals(c.getString(R.string.off));
        int mark = "\u2197".equals(value) ? R.drawable.ic_external
                : "+".equals(value) ? R.drawable.ic_plus : R.drawable.ic_chevron_right;
        boolean words = !value.isEmpty() && !"\u2197".equals(value) && !"+".equals(value);
        if (words) {
            TextView v = new TextView(c);
            v.setText(value);
            v.setSingleLine(true);
            v.setEllipsize(android.text.TextUtils.TruncateAt.START);
            v.setGravity(Gravity.END);
            v.setMaxWidth(dp(120));
            LayoutParams size = new LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            size.leftMargin = dp(10);
            if (on || off) {
                v.setTextSize(Ui.CAPTION);
                v.setTypeface(Ui.medium());
                v.setTextColor(on ? ACCENT : MUTED);
                v.setPadding(dp(9), dp(2), dp(9), dp(3));
                v.setBackground(Ui.rounded(c, on ? Theme.accentSoft() : SURFACE_HIGH, 10));
                size.rightMargin = dp(4);
            } else {
                v.setTextSize(Ui.SMALL);
                v.setTextColor(MUTED);
            }
            if (on || off) {
                Switch toggle = new Switch(c);
                toggle.setChecked(on);
                toggle.setClickable(false);
                toggle.setFocusable(false);
                toggle.setThumbTintList(ColorStateList.valueOf(0xfff7f8fb));
                toggle.setTrackTintList(new ColorStateList(
                        new int[][]{{android.R.attr.state_checked}, {}},
                        new int[]{ACCENT, SURFACE_HIGH}));
                line.addView(toggle, size);
            } else {
                line.addView(v, size);
            }
        }
        if (extra != null) {
            TextView b = new TextView(c);
            b.setText(R.string.key_test_btn);
            b.setTextColor(ACCENT);
            b.setTextSize(Ui.SMALL);
            b.setTypeface(Ui.medium());
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(10), dp(5), dp(10), dp(5));
            b.setBackground(Ui.rounded(c, SURFACE_HIGH, 10));
            b.setOnClickListener(extra);
            LayoutParams bSize = new LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bSize.leftMargin = dp(8);
            line.addView(b, bSize);
        }
        if (!on && !off) {
            LayoutParams markSize = new LayoutParams(dp(16), dp(16));
            markSize.leftMargin = dp(4);
            line.addView(Ui.image(c, mark, MUTED), markSize);
        }
        card.addView(line);
        if (note != null) {
            TextView n = new TextView(c);
            n.setText(note);
            n.setTextColor(MUTED);
            n.setTextSize(Ui.SMALL);
            n.setLineSpacing(dp(1), 1);
            n.setPadding(0, dp(3), dp(4), 0);
            card.addView(n);
        }
        content.addView(card, cardSize());
    }

    private View ruleCard(final Rules.Rule r) {
        Context c = getContext();
        LinearLayout card = new LinearLayout(c);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(12), dp(6), dp(12));
        card.setBackground(rounded(SURFACE, 14));

        LinearLayout text = new LinearLayout(c);
        text.setOrientation(VERTICAL);
        TextView when = new TextView(c);
        when.setText(Rules.describe(r.trigger));
        when.setTextColor(TEXT);
        when.setTextSize(16);
        text.addView(when);
        TextView what = new TextView(c);
        what.setText(r.command);
        what.setTypeface(Typeface.MONOSPACE);
        what.setTextColor(MUTED);
        what.setTextSize(12);
        what.setMaxLines(3);
        what.setPadding(0, dp(3), 0, dp(3));
        text.addView(what);
        TextView last = new TextView(c);
        if (r.lastRun == 0) {
            last.setText(R.string.rule_never);
        } else {
            String at = new SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(r.lastRun);
            last.setText(c.getString(r.lastExit == 0 ? R.string.rule_last_ok : R.string.rule_last_failed, at));
        }
        last.setTextColor(r.lastRun != 0 && r.lastExit != 0 ? ERROR : MUTED);
        last.setTextSize(12);
        text.addView(last);
        card.addView(text, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        Switch on = new Switch(c);
        on.setChecked(r.enabled);
        on.setContentDescription(Rules.describe(r.trigger));
        on.setThumbTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}}, new int[]{ACCENT, MUTED}));
        on.setTrackTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}}, new int[]{(ACCENT & 0x00ffffff) | 0x73000000, SURFACE_HIGH}));
        on.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean checked) {
                if (rules != null && checked != r.enabled) rules.setEnabled(r, checked);
            }
        });
        card.addView(on);

        android.widget.ImageView delete = Ui.iconButton(c, R.drawable.ic_close, c.getString(R.string.rule_delete), MUTED, 40, 18);
        delete.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (rules != null) rules.remove(r);
            }
        });
        card.addView(delete, new LayoutParams(dp(40), dp(40)));
        return card;
    }

    private Drawable rounded(int color, float radiusDp) {
        // a card: the surface colour with a hairline around it
        if (color == SURFACE) return Ui.card(getContext(), radiusDp);
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private Drawable pressable(int color, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(Theme.ripple()),
                rounded(color, radiusDp), rounded(0xffffffff, radiusDp));
    }

    private int dp(float value) {
        return Math.round(value * density);
    }
}
