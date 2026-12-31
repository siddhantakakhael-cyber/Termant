package com.whatsapp;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** TEST ONLY: a fake application, no network and no message-sending capability. */
public final class MockWhatsApp extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (getIntent().getBooleanExtra("fixture_chat_approval", false)) {
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            TextView stateText = new TextView(this);
            stateText.setText("MOCK CHAT LIST");
            page.addView(stateText);
            Button chat = new Button(this);
            chat.setText("Open chat");
            page.addView(chat);
            EditText draft = new EditText(this);
            draft.setHint("Message");
            draft.setVisibility(View.GONE);
            page.addView(draft);
            Button send = new Button(this);
            send.setText("Send");
            send.setVisibility(View.GONE);
            send.setOnClickListener(v -> stateText.setText("MOCK MESSAGE SENT"));
            page.addView(send);
            chat.setOnClickListener(v -> {
                stateText.setText("MOCK CHAT OPEN");
                chat.setVisibility(View.GONE);
                draft.setVisibility(View.VISIBLE);
                send.setVisibility(View.VISIBLE);
                draft.requestFocus();
            });
            getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            setContentView(page);
            return;
        }
        if (getIntent().getBooleanExtra("fixture_enter_gate", false)) {
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            TextView stateText = new TextView(this);
            stateText.setText("ENTER FIXTURE READY");
            page.addView(stateText);
            if (getIntent().getBooleanExtra("fixture_serious_enter", false)) {
                TextView warning = new TextView(this);
                warning.setText("Send payment");
                page.addView(warning);
            }
            EditText field = new EditText(this);
            field.setSingleLine(true);
            field.setHint(getIntent().getBooleanExtra("fixture_message_enter", false) ? "Message" : "Search the web");
            field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
            field.setOnEditorActionListener((v, action, event) -> {
                stateText.setText("MOCK ENTER PERFORMED");
                return true;
            });
            page.addView(field);
            getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            setContentView(page);
            field.requestFocus();
            return;
        }
        if (getIntent().getBooleanExtra("fixture_routine_gate", false)) {
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            // Common accessibility layout: clickable parent and clickable child.
            page.setClickable(true);
            TextView stateText = new TextView(this);
            stateText.setText("ROUTINE READY");
            page.addView(stateText);
            Button next = new Button(this);
            next.setText("Next");
            next.setOnClickListener(v -> stateText.setText("ROUTINE NEXT"));
            page.addView(next);
            EditText input = new EditText(this);
            input.setSingleLine(true); input.setHint("Routine input");
            page.addView(input);
            setContentView(page);
            return;
        }
        if (getIntent().getBooleanExtra("fixture_action_gate", false)) {
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            TextView stateText = new TextView(this);
            stateText.setText("GATE READY");
            page.addView(stateText);
            Button risk = new Button(this);
            risk.setText("Delete account");
            risk.setOnClickListener(v -> stateText.setText("GATE DELETED (mock only)"));
            page.addView(risk);
            Button mismatch = new Button(this);
            mismatch.setText("Open");
            mismatch.setContentDescription("Delete account");
            mismatch.setOnClickListener(v -> stateText.setText("GATE MISMATCH (mock only)"));
            page.addView(mismatch);
            Button change = new Button(this);
            change.setText("Change state");
            change.setOnClickListener(v -> stateText.setText("GATE CHANGED"));
            page.addView(change);
            Button generic = new Button(this);
            generic.setText("Next");
            generic.setOnClickListener(v -> stateText.setText("GATE NEXT"));
            page.addView(generic);
            setContentView(page);
            return;
        }
        if (getIntent().getBooleanExtra("fixture_slow_screen", false)) {
            final boolean keepOldScreen = getIntent().getBooleanExtra("fixture_keep_old_screen", false);
            final LinearLayout loading = new LinearLayout(this);
            loading.setOrientation(LinearLayout.VERTICAL);
            Button start = new Button(this);
            start.setText(keepOldScreen ? "LATE TRANSITION" : "SLOW TRANSITION");
            loading.addView(start);
            start.setOnClickListener(v -> {
                if (!keepOldScreen) loading.removeAllViews();
                loading.postDelayed(() -> {
                    loading.removeAllViews();
                    TextView done = new TextView(this);
                    done.setText("DELAYED SCREEN READY");
                    loading.addView(done);
                }, 500);
            });
            setContentView(loading);
            return;
        }
        final LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(18, 24, 18, 24);
        page.setBackgroundColor(Color.WHITE);
        TextView title = new TextView(this);
        title.setText("MOCK WHATSAPP — TEST ONLY"); title.setTextSize(18); title.setTextColor(Color.BLACK);
        page.addView(title);
        Button search = new Button(this);
        search.setText("Search"); search.setContentDescription("Search"); page.addView(search);
        final EditText field = new EditText(this);
        field.setHint("Search contacts"); field.setSingleLine(); field.setVisibility(View.GONE); page.addView(field);
        final Button tiku = new Button(this);
        tiku.setText("Tiku"); tiku.setVisibility(View.GONE); page.addView(tiku);
        search.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            v.setVisibility(View.GONE); field.setVisibility(View.VISIBLE); field.requestFocus();
        }});
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int n) { }
            @Override public void onTextChanged(CharSequence s, int a, int before, int count) {
                tiku.setVisibility("tiku".equalsIgnoreCase(s.toString().trim()) ? View.VISIBLE : View.GONE);
            }
            @Override public void afterTextChanged(Editable e) { }
        });
        tiku.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            page.removeAllViews();
            TextView opened = new TextView(MockWhatsApp.this);
            opened.setText("MOCK CHAT OPENED: Tiku — no message sent"); opened.setTextSize(20); opened.setTextColor(Color.BLACK);
            page.addView(opened);
            Button change = new Button(MockWhatsApp.this);
            change.setText("Change screen"); page.addView(change);
            change.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                v.setVisibility(View.GONE);
                EditText first = new EditText(MockWhatsApp.this); first.setHint("First field"); page.addView(first);
                EditText second = new EditText(MockWhatsApp.this); second.setHint("Second field"); page.addView(second);
                page.setFocusableInTouchMode(true); page.requestFocus();
            }});
        }});
        setContentView(page);
    }
}
