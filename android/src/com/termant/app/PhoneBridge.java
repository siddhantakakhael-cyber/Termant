package com.termant.app;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ContentUris;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.provider.MediaStore;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.telephony.SmsManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.provider.AlarmClock;
import android.speech.tts.TextToSpeech;
import android.system.Os;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lets programs inside Ubuntu (the `phone` command, and through it the AI
 * agent) use phone features: alarms, notifications, speech, flashlight...
 *
 * Listens on a loopback port. Each request must start with a random token
 * that is stored only inside the app's private Ubuntu files, so other apps on
 * the phone cannot use it.
 */
final class PhoneBridge {
    private static final String HELP =
            "Control the phone from Ubuntu.\n\n"
                    + "  phone alarm HH:MM [label]   set an alarm (24-hour time, or 7am / 7:30pm)\n"
                    + "  phone timer N[s|m|h] [label] ring after a delay, e.g. 10m\n"
                    + "  phone ring [label]          ring loudly now until stopped\n"
                    + "  phone stop                  stop ringing\n"
                    + "  phone notify TITLE [TEXT]   show a notification\n"
                    + "  phone say TEXT              speak aloud (with ElevenLabs when keys are saved: phone voice)\n"
                    + "  phone play FILE             play a sound file\n"
                    + "  phone voice                 the ElevenLabs keys; they take turns when one is used up\n"
                    + "  phone toast TEXT            show a short message\n"
                    + "  phone vibrate [MS]          vibrate (default 400)\n"
                    + "  phone torch on|off          flashlight\n"
                    + "  phone battery               charge level\n"
                    + "  phone clipboard get|set TEXT\n"
                    + "  phone open URL              open a link\n"
                    + "  phone browser open|read|click|type|scroll|back|stop  in-chat browser (click requires user approval)\n"
                    + "  phone ask QUESTION [CHOICE...]   ask the user and wait: with choices they pick one, without they type;\n"
                    + "                              shown over whatever app is on screen; prints the answer\n"
                    + "  phone app NAME              open an app by its name (phone apps lists them)\n"
                    + "  phone screen                what is on the screen now, as a numbered list\n"
                    + "  phone screen ocr            the same, and reads a picture of the screen too (for games, drawings, photos)\n"
                    + "  phone look FILE             what is in a photo and where: the scene, each thing with its place, the writing\n"
                    + "  phone look last             the same for the newest picture on the phone (camera, screenshot, download)\n"
                    + "  phone look                  the same for what the screen shows now (a photo in the gallery, a video, a game)\n"
                    + "  phone draw \"WHAT\"           a picture made from words, free (draw help); shown in the chat\n"
                    + "  phone gallery FILE          put a copy of a picture into the phone's gallery (Pictures/Termant)\n"
                    + "  phone tap N | TEXT | X Y    tap item N of that list, the item with these words, or a point\n"
                    + "  phone type TEXT             type into the text box that has the cursor\n"
                    + "  phone swipe up|down|left|right   up shows what is further below\n"
                    + "  phone key back|home|recents|notifications|enter|copy|paste\n"
                    + "                              (copy and paste work on the text box that has the cursor; Android 13+)\n"
                    + "  phone seq \"tap 3\" \"type hi\" \"key enter\"   several steps in one go; the screen is\n"
                    + "                              read once, after them all (for steps that do not depend on the screen)\n"
                    + "                              (screen, tap, type, swipe, key and seq need Screen control: Termant Settings)\n"
                    + "  phone wifi on|off           Wi-Fi\n"
                    + "  phone volume 0-100          media volume\n"
                    + "  phone sms NUMBER TEXT       send a text message (costs what an SMS costs); the\n"
                    + "                              user is always asked first; max 400 characters\n"
                    + "  phone wa NUMBER|NAME TEXT   a WhatsApp message, ready in WhatsApp for the user to\n"
                    + "                              press send (the user is the one who sends)\n"
                    + "  phone call NUMBER|NAME      the dialer with that number ready; the user presses the\n"
                    + "                              green button (the call goes out from this phone's SIM)\n"
                    + "  phone ui_apply 'JSON'       apply a validated, approved UI configuration\n"
                    + "  phone ui ...                configure reversible chat UI and draft shortcuts (phone ui help)\n"
                    + "  phone rule ...              automation: run a command when something happens (phone rule help)\n"
                    + "  phone care ...              write to the user first, now or later (phone care help)\n"
                    + "  phone job TASK              the agent does TASK by itself now and reports as a notification\n"
                    + "                              (for rules: phone rule add at 02:00 -- phone job \"...\")\n"
                    + "  phone notifications [N]     the phone's newest notifications (allow | clear)\n"
                    + "  phone wake on|off           keep running with the screen off\n"
                    + "  phone theme NAME            change the app look: dark | light | ember | ultron\n"
                    + "  phone info                  phone model and Android version\n";

    /** A picture file sent for `phone look` is at most this big. */
    private static final int MOST_PICTURE_BYTES = 32 * 1024 * 1024;

    private final TermService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String token;
    private ServerSocket server;
    private TextToSpeech tts;
    private boolean ttsReady;
    private int notificationId = 100;

    PhoneBridge(TermService service) {
        this.service = service;
        byte[] raw = new byte[16];
        new SecureRandom().nextBytes(raw);
        StringBuilder hex = new StringBuilder();
        for (byte b : raw) hex.append(String.format("%02x", b));
        token = hex.toString();
    }

    void start() {
        try {
            server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        } catch (IOException e) {
            android.util.Log.e("Termant", "phone bridge could not start", e);
            return;
        }
        publish();
        new Thread("termant-bridge") {
            @Override
            public void run() {
                while (!server.isClosed()) {
                    try {
                        final Socket client = server.accept();
                        new Thread("termant-bridge-request") {
                            @Override
                            public void run() {
                                serve(client);
                            }
                        }.start();
                    } catch (IOException e) {
                        break;
                    }
                }
            }
        }.start();
    }

    void stop() {
        try {
            if (server != null) server.close();
        } catch (IOException e) {
            // already closed
        }
        if (tts != null) tts.shutdown();
    }

    /** Tells Ubuntu where the bridge is. Called again once Ubuntu is installed. */
    void publish() {
        if (server == null || !Ubuntu.isInstalled(service)) return;
        try {
            File f = new File(Ubuntu.rootfs(service), "etc/termant/bridge");
            Installer.write(f, server.getLocalPort() + " " + token + "\n");
            Os.chmod(f.getPath(), 0600);
        } catch (Exception e) {
            android.util.Log.e("Termant", "phone bridge could not publish", e);
        }
    }

    // ------------------------------------------------------------ protocol

    /** Request: NUL-terminated token, argument count, arguments. Reply: "OK" or "ERR" line, then text. */
    private void serve(Socket client) {
        try (Socket c = client) {
            c.setSoTimeout(15000);
            InputStream in = c.getInputStream();
            String given = field(in);
            int count = Integer.parseInt(field(in));
            if (!token.equals(given) || count < 1 || count > 64) return;
            List<String> args = new ArrayList<>();
            for (int i = 0; i < count; i++) args.add(field(in));
            // "look - NAME SIZE": the bytes of a picture file in Ubuntu follow
            // "play - NAME SIZE": the bytes of a sound file follow in the same way
            // "gallery - NAME SIZE": and those of a picture for the phone's gallery
            boolean picture = count == 4 && ("look".equals(args.get(0)) || "play".equals(args.get(0))
                    || "gallery".equals(args.get(0))) && "-".equals(args.get(1));
            int size = picture ? Integer.parseInt(args.get(3)) : 0;
            if (picture && (size < 1 || size > MOST_PICTURE_BYTES)) return;

            String status = "OK", text;
            try {
                if (picture) {
                    byte[] sent = new byte[size];
                    for (int got = 0; got < size; ) {
                        int n = in.read(sent, got, size - got);
                        if (n < 0) throw new IOException("short request");
                        got += n;
                    }
                    if ("gallery".equals(args.get(0))) {
                        String[] saved = Gallery.save(service, args.get(2), sent);
                        // the second line is the picture's address on the phone (the chat opens and shares it by that)
                        text = "A copy is in the phone's gallery: " + saved[0] + (saved[1].isEmpty() ? "" : "\n" + saved[1]);
                    } else {
                        text = "play".equals(args.get(0)) ? play(args.get(2), sent) : look(args.get(2), sent);
                    }
                } else if (mayAwaitApproval(args.get(0))) {
                    // A cancelled/timed-out caller must not leave an approval
                    // that can execute later after its socket is gone.
                    try (ClientLiveness ignored = new ClientLiveness(c, in, Thread.currentThread())) {
                        text = run(args);
                    }
                } else {
                    text = run(args);
                }
            } catch (OutOfMemoryError e) {
                status = "ERR";
                text = "phone: the phone has too little free memory for this";
            } catch (Refused e) {
                status = "ERR";
                text = e.getMessage();
            } catch (Exception e) {
                status = "ERR";
                text = "phone: " + e;
            }
            if (!text.isEmpty() && !text.endsWith("\n")) text += "\n";
            OutputStream out = c.getOutputStream();
            out.write((status + "\n" + text).getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Exception e) {
            // broken request: nothing to answer
        }
    }

    private static boolean mayAwaitApproval(String command) {
        return "tap".equals(command) || "key".equals(command) || "seq".equals(command)
                || "sms".equals(command) || "sms-ask".equals(command)
                || "ui".equals(command) || "ask".equals(command) || "browser".equals(command);
    }

    private static String field(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        while (true) {
            int ch = in.read();
            if (ch < 0) throw new IOException("short request");
            if (ch == 0) break;
            if (b.size() > 100000) throw new IOException("request too long");
            b.write(ch);
        }
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    static final class Refused extends Exception {
        Refused(String message) {
            super(message);
        }
    }

    private interface Action {
        String run() throws Exception;
    }

    /** Runs on the main thread and waits for the result. */
    private String onMain(final Action action) throws Exception {
        final Object[] result = new Object[1];
        final CountDownLatch done = new CountDownLatch(1);
        main.post(new Runnable() {
            @Override
            public void run() {
                try {
                    result[0] = action.run();
                } catch (Exception e) {
                    result[0] = e;
                }
                done.countDown();
            }
        });
        if (!done.await(10, TimeUnit.SECONDS)) throw new Refused("phone: the app did not answer");
        if (result[0] instanceof Exception) throw (Exception) result[0];
        return (String) result[0];
    }

    private static String rest(List<String> args, int from) {
        StringBuilder b = new StringBuilder();
        for (int i = from; i < args.size(); i++) {
            if (b.length() > 0) b.append(' ');
            b.append(args.get(i));
        }
        return b.toString().trim();
    }

    // ------------------------------------------------------------ commands

    private String run(final List<String> args) throws Exception {
        String command = args.get(0);
        switch (command) {
            case "help":
            case "--help":
            case "-h":
                return HELP;
            case "browser":
                return BrowserAgent.command(service, args);
            case "alarm":
                return alarm(args);
            case "timer":
                return timer(args);
            case "ring": {
                final String label = rest(args, 1);
                return onMain(new Action() {
                    @Override
                    public String run() {
                        service.startRinging(label.isEmpty() ? "Alarm" : label);
                        return "Ringing. Stop with: phone stop";
                    }
                });
            }
            case "stop":
                return onMain(new Action() {
                    @Override
                    public String run() {
                        service.stopRinging();
                        return "Stopped.";
                    }
                });
            case "notify":
                return notifyUser(args);
            case "say":
                return say(rest(args, 1));
            case "toast": {
                final String text = rest(args, 1);
                if (text.isEmpty()) throw new Refused("usage: phone toast TEXT");
                return onMain(new Action() {
                    @Override
                    public String run() {
                        Toast.makeText(service, text, Toast.LENGTH_LONG).show();
                        return "";
                    }
                });
            }
            case "vibrate": {
                long ms = 400;
                if (args.size() > 1) {
                    try {
                        ms = Math.max(1, Math.min(10000, Long.parseLong(args.get(1))));
                    } catch (NumberFormatException e) {
                        throw new Refused("usage: phone vibrate [MILLISECONDS]");
                    }
                }
                Vibrator v = (Vibrator) service.getSystemService(Context.VIBRATOR_SERVICE);
                if (v == null || !v.hasVibrator()) throw new Refused("This phone cannot vibrate.");
                v.vibrate(ms);
                return "";
            }
            case "torch":
                return torch(args);
            case "ui_apply":
                if (args.size() != 2) throw new Refused("usage: phone ui_apply 'JSON'");
                return DynamicUi.command(service, java.util.Arrays.asList("ui", "set", args.get(1)));
            case "ui":
                // UI changes may require the user's answer; never block the main thread.
                return DynamicUi.command(service, args);
            case "rule":
                return onMain(new Action() {
                    @Override
                    public String run() throws Exception {
                        return service.rules.command(args);
                    }
                });
            case "care":
                return onMain(new Action() {
                    @Override
                    public String run() throws Exception {
                        return service.care.command(args);
                    }
                });
            case "job":
                return onMain(new Action() {
                    @Override
                    public String run() throws Exception {
                        return service.care.job(rest(args, 1));
                    }
                });
            case "notifications":
                return NotifyListener.command(service, args);
            case "wifi":
                return wifi(args);
            case "volume":
                return volume(args);
            case "sms":
            case "sms-ask":
                // the agent sends it: the user says yes on the screen first (the `phone` script picks this)
                return sms(args);
            case "theme": {
                String name = args.size() > 1 ? args.get(1).toLowerCase() : "";
                if (!name.equals("dark") && !name.equals("light")
                        && !name.equals("ember") && !name.equals("ultron")) {
                    return "theme is " + Theme.currentName(service)
                            + " (dark | light | ember | ultron)";
                }
                Theme.set(service, name);
                return "theme set to " + name + " (reopen the app to see it)";
            }
            case "battery":
                return battery();
            case "clipboard":
                return clipboard(args);
            case "open":
                return open(rest(args, 1));
            case "wa":
                return wa(args);
            case "call":
                return call(args);
            case "ask":
                return Ask.ask(service, args.size() > 1 ? args.get(1) : "",
                        args.size() > 2 ? args.subList(2, args.size()) : new ArrayList<String>());
            case "apps":
                return ScreenService.apps(service);
            case "app": {
                // Android lets an app open others only while it is on screen, or with screen control on
                ScreenService screen = ScreenService.get();
                if (screen == null && !MainActivity.isOnScreen()) {
                    throw new Refused("Android only allows opening apps while Termant is on screen, "
                            + "or with Screen control turned on (Termant \u2192 Settings).");
                }
                String[] opened = ScreenService.openApp(screen != null ? screen : service, rest(args, 1));
                if (screen == null) return opened[0];
                screen.waitForApp(opened[1], 8000);
                return opened[0] + after(screen, 0);
            }
            case "screen": {
                String how = args.size() > 1 ? args.get(1) : "";
                if (!how.isEmpty() && !how.equals("ocr")) throw new Refused("usage: phone screen [ocr]");
                return screen().describe(250, how.equals("ocr") ? ScreenService.PICTURE : ScreenService.PICTURE_IF_NEEDED);
            }
            case "look": {
                if (args.size() == 1) {
                    try {
                        return screen().look();
                    } catch (IOException e) {
                        throw new Refused("phone look: " + e.getMessage());
                    }
                }
                if (args.size() == 2 && args.get(1).equals("last")) {
                    String[] name = new String[1];
                    byte[] file = newest(name);
                    return look(name[0] + ", the newest on the phone", file);
                }
                throw new Refused("usage: phone look [FILE | last]");
            }
            case "tap": {
                ScreenService screen = screen();
                int before = screen.screenHash();
                return screen.tap(args.subList(1, args.size())) + after(screen, 900, before);
            }
            case "type": {
                ScreenService screen = screen();
                int before = screen.screenHash();
                return screen.type(rest(args, 1)) + after(screen, 400, before);
            }
            case "swipe": {
                ScreenService screen = screen();
                int before = screen.screenHash();
                return screen.swipe(args.size() > 1 ? args.get(1) : "") + after(screen, 700, before);
            }
            case "key": {
                ScreenService screen = screen();
                int before = screen.screenHash();
                return screen.key(args.size() > 1 ? args.get(1) : "") + after(screen, 900, before);
            }
            case "find": {
                // Straight to the item with these words, without reading the whole screen first.
                ScreenService screen = screen();
                String want = rest(args, 1).trim();
                if (want.isEmpty()) throw new Refused("usage: phone find WORDS");
                android.view.accessibility.AccessibilityNodeInfo node = screen.findNode(want);
                if (node == null) {
                    return "Nothing on the screen says \"" + want + "\". Look with: phone screen";
                }
                android.graphics.Rect r = new android.graphics.Rect();
                node.getBoundsInScreen(r);
                CharSequence said = node.getText() != null ? node.getText() : node.getContentDescription();
                String words = said == null ? "" : said.toString().trim();
                return "Found \"" + (words.length() > 80 ? words.substring(0, 79) + "…" : words) + "\" at "
                        + r.centerX() + "," + r.centerY() + " (tap it with: phone tap " + r.centerX() + " " + r.centerY() + ")";
            }
            case "seq": {
                // Several screen steps in one go, for the steps that do not depend on
                // what the screen says: the screen is read once, after them all.
                ScreenService screen = screen();
                if (args.size() < 2) {
                    throw new Refused("usage: phone seq \"tap 3\" \"type hello\" \"key enter\"");
                }
                StringBuilder told = new StringBuilder();
                for (int i = 1; i < args.size(); i++) {
                    String[] toks = args.get(i).trim().split("\\s+");
                    List<String> rest = new ArrayList<String>();
                    for (int j = 1; j < toks.length; j++) rest.add(toks[j]);
                    StringBuilder joined = new StringBuilder();
                    for (String t : rest) joined.append(joined.length() == 0 ? "" : " ").append(t);
                    if (told.length() > 0) told.append(", ");
                    told.append(toks[0]);
                    if (joined.length() > 0) told.append(" ").append(joined);
                    if (toks[0].equals("tap")) screen.tap(rest);
                    else if (toks[0].equals("type")) screen.type(joined.toString());
                    else if (toks[0].equals("swipe")) screen.swipe(joined.toString());
                    else if (toks[0].equals("key")) screen.key(joined.toString());
                    else throw new Refused("phone seq: the step '" + toks[0]
                            + "' is not known (tap, type, swipe, key)");
                    // Let the step settle before the next one: a back pressed while the
                    // notification shade is still opening would close nothing. The screen
                    // itself says when it has stopped moving.
                    screen.settle(700);
                }
                return "In one go: " + told + after(screen, 900);
            }
            case "wake": {
                final String mode = args.size() > 1 ? args.get(1) : "";
                if (!mode.equals("on") && !mode.equals("off")) throw new Refused("usage: phone wake on|off");
                return onMain(new Action() {
                    @Override
                    public String run() {
                        service.setWakeLock(mode.equals("on"));
                        return mode.equals("on")
                                ? "The phone will keep running programs with the screen off."
                                : "Normal power saving is back on.";
                    }
                });
            }
            case "info":
                return Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE;
            default:
                throw new Refused("phone: unknown command '" + command + "'. See: phone help");
        }
    }

    /** Accepts 7, 07:00, 7.30, 7am, 7:30pm, 19:05. Returns {hour, minute}. */
    static int[] parseTime(String s) {
        Matcher m = Pattern.compile("(?i)^(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm)?$").matcher(s.trim());
        if (!m.matches()) return null;
        int hour = Integer.parseInt(m.group(1));
        int minute = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        String half = m.group(3);
        if (half != null) {
            if (hour < 1 || hour > 12) return null;
            hour = hour % 12 + (half.equalsIgnoreCase("pm") ? 12 : 0);
        }
        if (hour > 23 || minute > 59) return null;
        return new int[]{hour, minute};
    }

    private String alarm(List<String> args) throws Exception {
        final int[] time = args.size() > 1 ? parseTime(args.get(1)) : null;
        if (time == null) throw new Refused("usage: phone alarm HH:MM [label]   (for example: phone alarm 07:00 Wake up)");
        final String label = rest(args, 2).isEmpty() ? "Alarm" : rest(args, 2);
        final String shown = String.format(Locale.US, "%02d:%02d", time[0], time[1]);

        return onMain(new Action() {
            @Override
            public String run() {
                // Preferred: the phone's own Clock app, so the alarm shows up
                // where the user expects it. Android only lets an app do that
                // while it is on screen.
                if (MainActivity.isOnScreen()) {
                    Intent i = new Intent(AlarmClock.ACTION_SET_ALARM)
                            .putExtra(AlarmClock.EXTRA_HOUR, time[0])
                            .putExtra(AlarmClock.EXTRA_MINUTES, time[1])
                            .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (i.resolveActivity(service.getPackageManager()) != null) {
                        try {
                            service.startActivity(i);
                            android.util.Log.i("Termant", "alarm " + shown + " sent to the Clock app");
                            return "Alarm set for " + shown + " in the phone's Clock app (\"" + label + "\").";
                        } catch (Exception e) {
                            // fall through to Termant's own alarm
                        }
                    }
                }
                Calendar when = Calendar.getInstance();
                when.set(Calendar.HOUR_OF_DAY, time[0]);
                when.set(Calendar.MINUTE, time[1]);
                when.set(Calendar.SECOND, 0);
                when.set(Calendar.MILLISECOND, 0);
                if (when.getTimeInMillis() <= System.currentTimeMillis()) when.add(Calendar.DAY_OF_YEAR, 1);
                schedule(when.getTimeInMillis(), label);
                return "Alarm set for " + new SimpleDateFormat("EEE HH:mm", Locale.US).format(when.getTime())
                        + " in Termant (\"" + label + "\"). Termant will ring; do not force-stop the app.";
            }
        });
    }

    private String timer(List<String> args) throws Exception {
        Matcher m = args.size() > 1
                ? Pattern.compile("(?i)^(\\d+)\\s*(s|m|h)?$").matcher(args.get(1)) : null;
        if (m == null || !m.matches()) throw new Refused("usage: phone timer N[s|m|h] [label]   (for example: phone timer 10m Tea)");
        long n = Long.parseLong(m.group(1));
        String unit = m.group(2) == null ? "s" : m.group(2).toLowerCase(Locale.US);
        final long seconds = unit.equals("h") ? n * 3600 : unit.equals("m") ? n * 60 : n;
        if (seconds < 1 || seconds > 7 * 24 * 3600) throw new Refused("phone timer: between 1 second and 7 days");
        final String label = rest(args, 2).isEmpty() ? "Timer" : rest(args, 2);
        return onMain(new Action() {
            @Override
            public String run() {
                long at = System.currentTimeMillis() + seconds * 1000;
                schedule(at, label);
                return "Timer set: Termant rings at "
                        + new SimpleDateFormat("HH:mm:ss", Locale.US).format(at) + " (\"" + label + "\").";
            }
        });
    }

    /** Termant's own alarm: Android wakes the phone at the time and the service rings. */
    private void schedule(long at, String label) {
        int immutable = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        Intent ring = new Intent(service, TermService.class)
                .setAction(TermService.ACTION_RING)
                .setData(Uri.parse("termant://alarm/" + at))
                .putExtra(TermService.EXTRA_LABEL, label);
        PendingIntent fire = Build.VERSION.SDK_INT >= 26
                ? PendingIntent.getForegroundService(service, 0, ring, PendingIntent.FLAG_UPDATE_CURRENT | immutable)
                : PendingIntent.getService(service, 0, ring, PendingIntent.FLAG_UPDATE_CURRENT | immutable);
        PendingIntent show = PendingIntent.getActivity(service, 0,
                new Intent(service, MainActivity.class), immutable);
        AlarmManager am = (AlarmManager) service.getSystemService(Context.ALARM_SERVICE);
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), fire);
        android.util.Log.i("Termant", "own alarm scheduled for " + at);
    }

    private String notifyUser(List<String> args) throws Exception {
        if (args.size() < 2) throw new Refused("usage: phone notify TITLE [TEXT]");
        NotificationManager nm = service.getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(
                    "agent", "Messages from Ubuntu", NotificationManager.IMPORTANCE_HIGH));
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(service, "agent") : new Notification.Builder(service);
        int immutable = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        b.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(args.get(1))
                .setContentText(rest(args, 2))
                .setStyle(new Notification.BigTextStyle().bigText(rest(args, 2)))
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(service, 0,
                        new Intent(service, MainActivity.class), immutable));
        nm.notify(notificationId++, b.build());
        return "";
    }

    private android.media.MediaPlayer player;

    /** Plays a sound file that Ubuntu sent along (speech made by ElevenLabs, or any sound the agent has). */
    private synchronized String play(String name, byte[] sound) throws Exception {
        File file = new File(service.getCacheDir(), "termant-sound");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
            out.write(sound);
        }
        if (player != null) {
            try {
                player.release();
            } catch (Exception e) {
                // it had ended already
            }
            player = null;
        }
        android.media.MediaPlayer p = new android.media.MediaPlayer();
        int ms;
        try {
            p.setDataSource(file.getPath());
            p.prepare();
            ms = p.getDuration();
            p.start();
        } catch (Exception e) {
            p.release();
            throw new Refused("phone play: the phone cannot play this as a sound: " + name);
        }
        player = p;
        return "Playing " + name + (ms > 0 ? " (" + Math.max(1, (ms + 500) / 1000) + " s)" : "");
    }

    private synchronized String say(final String text) throws Exception {
        if (text.isEmpty()) throw new Refused("usage: phone say TEXT");
        if (tts == null) {
            final CountDownLatch ready = new CountDownLatch(1);
            tts = new TextToSpeech(service, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    ttsReady = status == TextToSpeech.SUCCESS;
                    ready.countDown();
                }
            });
            ready.await(10, TimeUnit.SECONDS);
        }
        if (!ttsReady) {
            tts = null;
            throw new Refused("This phone has no text-to-speech voice installed.");
        }
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, "termant");
        return "";
    }

    private String torch(List<String> args) throws Exception {
        String mode = args.size() > 1 ? args.get(1) : "";
        if (!mode.equals("on") && !mode.equals("off")) throw new Refused("usage: phone torch on|off");
        CameraManager cm = (CameraManager) service.getSystemService(Context.CAMERA_SERVICE);
        for (String id : cm.getCameraIdList()) {
            Boolean flash = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            if (flash != null && flash) {
                cm.setTorchMode(id, mode.equals("on"));
                return "Flashlight " + mode + ".";
            }
        }
        throw new Refused("This phone has no flashlight.");
    }

    private String wifi(List<String> args) throws Exception {
        String mode = args.size() > 1 ? args.get(1) : "";
        if (!mode.equals("on") && !mode.equals("off")) throw new Refused("usage: phone wifi on|off");
        WifiManager wm = (WifiManager) service.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        boolean done;
        try {
            done = wm != null && wm.setWifiEnabled(mode.equals("on"));
        } catch (Exception e) {
            done = false;
        }
        if (!done) throw new Refused("This phone does not let apps switch Wi-Fi. Switch it in the phone's settings.");
        return "Wi-Fi " + mode + ".";
    }

    private String volume(List<String> args) throws Exception {
        int percent;
        try {
            percent = Integer.parseInt(args.size() > 1 ? args.get(1) : "");
        } catch (NumberFormatException e) {
            percent = -1;
        }
        if (percent < 0 || percent > 100) throw new Refused("usage: phone volume 0-100");
        AudioManager am = (AudioManager) service.getSystemService(Context.AUDIO_SERVICE);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * percent / 100f), 0);
        } catch (SecurityException e) {
            throw new Refused("The phone is in Do Not Disturb mode and refused to change the volume.");
        }
        return "Media volume " + percent + "%.";
    }

    private String sms(List<String> args) throws Exception {
        String number = args.size() > 1 ? args.get(1) : "";
        String text = rest(args, 2);
        if (!number.matches("\\+?[0-9][0-9 -]{2,18}") || text.isEmpty()) {
            throw new Refused("usage: phone sms NUMBER TEXT   (for example: phone sms +919876543210 Ghar pahunch gaya)");
        }
        if (text.length() > 400)
            throw new Refused("SMS is too long to show in full for approval (400 characters maximum). It was not sent.");
        if (service.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    MainActivity.askForSms();
                }
            });
            throw new Refused("Termant is not allowed to send SMS yet. The phone is asking the user now "
                    + "(or: Settings > Automation > Allow SMS). Ask the user to allow it, then try again.");
        }
        List<String> choices = new ArrayList<>();
        choices.add("Haan, bhejo");
        choices.add("Nahi");
        String answer = Ask.askPrivate(service, "SMS bhejna hai " + number + " ko?\n\n" + text, choices);
        if (!"Haan, bhejo".equals(answer.trim())) {
            android.util.Log.i("Termant", "sms not sent: the user said no");
            throw new Refused("The user did not say yes, so the SMS was NOT sent. Do not try again; "
                    + "tell the user it was not sent.");
        }
        if (Thread.currentThread().isInterrupted())
            throw new Refused("The request was cancelled; the SMS was not sent.");
        SmsManager sm = SmsManager.getDefault();
        sm.sendMultipartTextMessage(number.replaceAll("[ -]", ""), null, sm.divideMessage(text), null, null);
        android.util.Log.i("Termant", "sms handed to the phone");
        return "SMS handed to the phone for sending to " + number + ".";
    }

    /**
     * A WhatsApp message: the app opens WhatsApp with the message already written,
     * and the user presses send. The agent never sends it — the send is the user's
     * own, on the user's own screen. Works with a number, or with a contact's name
     * when the phone allows the app to read its contacts.
     */
    private String wa(final List<String> args) throws Exception {
        String to = args.size() > 1 ? args.get(1) : "";
        String text = rest(args, 2);
        if (to.isEmpty() || text.isEmpty()) {
            throw new Refused("usage: phone wa NUMBER-or-NAME MESSAGE   (for example: phone wa Maa Kal aana hai)");
        }
        // Opening an app's screen only works while Termant is on screen, or with
        // screen control on — the same gate as `phone app`: the user must be there to press send
        if (!MainActivity.isOnScreen() && ScreenService.get() == null) {
            throw new Refused("WhatsApp can be opened only while Termant is on screen, or with Screen control "
                    + "on. There has to be somebody there to press send. Tell the user what is waiting, so "
                    + "they can open the chat.");
        }
        final String number = phoneNumberOf(to);
        try {
            service.getPackageManager().getPackageInfo("com.whatsapp", 0);
        } catch (Exception e) {
            throw new Refused("WhatsApp is not installed on this phone. Use `phone sms` for a text message "
                    + "instead, or tell the user WhatsApp is missing.");
        }
        onMain(new Action() {
            @Override
            public String run() throws Exception {
                String url = "https://wa.me/" + number + "?text=" + java.net.URLEncoder.encode(text, "UTF-8");
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                i.setPackage("com.whatsapp");
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                service.startActivity(i);
                return "";
            }
        });
        android.util.Log.i("Termant", "whatsapp draft opened for " + number);
        return "WhatsApp is open with the message written for " + number + ". The user only has to press send.";
    }

    /**
     * A phone call from this phone's SIM: the dialer is opened with the number
     * ready, and the user presses the green button. The call is the user's own.
     */
    private String call(final List<String> args) throws Exception {
        String to = args.size() > 1 ? args.get(1) : "";
        if (to.isEmpty()) {
            throw new Refused("usage: phone call NUMBER-or-NAME   (for example: phone call +919876543210)");
        }
        if (!MainActivity.isOnScreen() && ScreenService.get() == null) {
            throw new Refused("The dialer can be opened only while Termant is on screen, or with Screen "
                    + "control on. There has to be somebody there to press the green button.");
        }
        final String number = phoneNumberOf(to);
        onMain(new Action() {
            @Override
            public String run() throws Exception {
                Intent i = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + number));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                service.startActivity(i);
                return "";
            }
        });
        android.util.Log.i("Termant", "dialer opened for " + number);
        return "The dialer is open with " + number + " ready. The user presses the green button and the call goes out from this phone's SIM.";
    }

    /**
     * A number as given; a name, looked up in the phone's contacts when the
     * user has allowed that. Returns the number with no spaces.
     */
    private String phoneNumberOf(String to) throws Exception {
        String t = to.trim();
        if (t.matches("\\+?[0-9][0-9 -]{2,18}")) return t.replaceAll("[ -]", "");
        if (service.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    MainActivity.askForContacts();
                }
            });
            throw new Refused("Termant is not allowed to read the phone's contacts yet, so it cannot find "
                    + "\"" + t + "\" by name. The phone is asking the user now. Ask the user to allow it and "
                    + "try again — or take the number instead.");
        }
        try (Cursor c = service.getContentResolver().query(
                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER,
                        android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME},
                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ? OR "
                        + android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER + " LIKE ?",
                new String[]{"%" + t + "%", "%" + t.replaceAll("[ -]", "") + "%"}, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    String n = c.getString(0);
                    if (n != null && n.matches("\\+?[0-9][0-9 -]{2,18}")) return n.replaceAll("[ -]", "");
                }
            }
        } catch (Exception e) {
            android.util.Log.e("Termant", "contacts: " + e);
        }
        throw new Refused("No contact named \"" + t + "\" was found on this phone. Take the number instead.");
    }

    private String battery() {
        Intent i = service.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return "unknown";
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
        return (level * 100 / Math.max(1, scale)) + "% " + (charging ? "charging" : "not charging");
    }

    private String clipboard(final List<String> args) throws Exception {
        final String mode = args.size() > 1 ? args.get(1) : "";
        if (!mode.equals("get") && !(mode.equals("set") && args.size() > 2)) {
            throw new Refused("usage: phone clipboard get | phone clipboard set TEXT");
        }
        return onMain(new Action() {
            @Override
            public String run() {
                ClipboardManager cm = (ClipboardManager) service.getSystemService(Context.CLIPBOARD_SERVICE);
                if (mode.equals("set")) {
                    cm.setPrimaryClip(ClipData.newPlainText("Termant", rest(args, 2)));
                    return "";
                }
                ClipData clip = cm.getPrimaryClip();
                if (clip == null || clip.getItemCount() == 0) return "";
                CharSequence text = clip.getItemAt(0).coerceToText(service);
                return text == null ? "" : text.toString();
            }
        });
    }

    // ------------------------------------------------------------ what is in a picture

    /** What Mirage sees in a picture file (its bytes): the scene, the things and where they are, the writing. */
    private String look(String name, byte[] file) throws Refused {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(file, 0, file.length, o);
        int w = o.outWidth, h = o.outHeight;
        if (w < 8 || h < 8) {
            throw new Refused("phone look: " + name + " is not a picture Android can open (JPEG, PNG, WebP, GIF, BMP; HEIC on newer phones)");
        }
        // the model looks at a small picture anyway: a big photo is opened at a half, a quarter... of its size
        o = new BitmapFactory.Options();
        o.inSampleSize = 1;
        while (Math.max(w, h) / (o.inSampleSize * 2) >= 1024) o.inSampleSize *= 2;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap picture;
        try {
            picture = BitmapFactory.decodeByteArray(file, 0, file.length, o);
        } catch (OutOfMemoryError e) {
            picture = null;
        }
        if (picture == null) throw new Refused("phone look: " + name + " could not be opened");
        // a photo is stored as the camera was held; turn it the way it is looked at
        int turn = 0;
        try {
            int held = new ExifInterface(new ByteArrayInputStream(file))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            turn = held == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : held == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                    : held == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
        } catch (Exception e) {
            // no such note in the file
        }
        try {
            if (turn != 0) {
                Matrix m = new Matrix();
                m.postRotate(turn);
                Bitmap turned = Bitmap.createBitmap(picture, 0, 0, picture.getWidth(), picture.getHeight(), m, true);
                if (turned != picture) picture.recycle();
                picture = turned;
                if (turn != 180) {
                    int t = w;
                    w = h;
                    h = t;
                }
            }
            long[] ms = new long[1];
            org.json.JSONObject answer = Mirage.see(service, picture, ms);
            return Look.text(answer, w, h, "Picture " + clip(name, 80), ms[0], "phone", " (in the picture's own pixels)");
        } catch (IOException e) {
            throw new Refused("phone look: " + e.getMessage());
        } finally {
            picture.recycle();
        }
    }

    private static String clip(String s, int limit) {
        return s.length() > limit ? s.substring(0, limit) : s;
    }

    /** The newest picture in the phone's gallery: its bytes, and its name in name[0]. */
    private byte[] newest(String[] name) throws Refused {
        if (!Ubuntu.hasStorageAccess(service)) {
            throw new Refused("phone look last: Termant may not read the phone's pictures yet. In Termant open the menu and"
                    + " choose \"Allow phone storage (/sdcard)\", then try again.");
        }
        try (Cursor c = service.getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME}, null, null,
                MediaStore.Images.Media.DATE_ADDED + " DESC, " + MediaStore.Images.Media._ID + " DESC")) {
            if (c == null || !c.moveToFirst()) throw new Refused("phone look last: there is no picture on the phone");
            Uri picture = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
            name[0] = c.getString(1) == null ? "picture" : c.getString(1);
            try (InputStream in = service.getContentResolver().openInputStream(picture)) {
                if (in == null) throw new IOException("it cannot be opened");
                ByteArrayOutputStream all = new ByteArrayOutputStream();
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    all.write(buf, 0, n);
                    if (all.size() > MOST_PICTURE_BYTES) throw new IOException("it is bigger than 32 MB");
                }
                return all.toByteArray();
            }
        } catch (Refused e) {
            throw e;
        } catch (Exception e) {
            throw new Refused("phone look last: the newest picture could not be read: " + e.getMessage());
        }
    }

    private static ScreenService screen() throws Refused {
        ScreenService screen = ScreenService.get();
        if (screen == null) throw new Refused(ScreenService.OFF);
        return screen;
    }

    /** What the screen shows once an action has had time to take effect, so the agent need not ask. */
    private static String after(ScreenService screen, long ms) throws InterruptedException {
        long start = android.os.SystemClock.uptimeMillis();
        String status = screen.settle(ms);
        long remaining = Math.max(0, ms - (android.os.SystemClock.uptimeMillis() - start));
        return afterDescription(screen, remaining, status);
    }

    private static String after(ScreenService screen, long ms, int before) throws InterruptedException {
        long start = android.os.SystemClock.uptimeMillis();
        String status = screen.settleAfter(before, ms);
        long remaining = Math.max(0, ms - (android.os.SystemClock.uptimeMillis() - start));
        return afterDescription(screen, remaining, status);
    }

    private static String afterDescription(ScreenService screen, long ms, String status) throws InterruptedException {
        // A transition can briefly expose an empty accessibility tree. Wait for
        // a later event within the remaining budget; never repeat the gesture.
        long deadline = android.os.SystemClock.uptimeMillis() + ms;
        String description;
        while (true) {
            long generation = screen.screenEventGeneration();
            description = screen.describe(80);
            if (!description.contains("(nothing readable here;")
                    || !screen.awaitScreenEvent(generation, deadline)) break;
        }
        return "\nThe screen now (" + status + "):\n" + description;
    }

    private String open(final String url) throws Exception {
        if (url.isEmpty()) throw new Refused("usage: phone open URL");
        if (!MainActivity.isOnScreen()) {
            throw new Refused("Android only allows opening things while Termant is on screen.");
        }
        final Uri uri = Uri.parse(url.contains(":") ? url : "https://" + url);
        if ("file".equals(uri.getScheme()) || "content".equals(uri.getScheme())) {
            throw new Refused("phone open: only links can be opened, not files.");
        }
        return onMain(new Action() {
            @Override
            public String run() throws Exception {
                try {
                    service.startActivity(new Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception e) {
                    throw new Refused("No app on this phone can open " + uri);
                }
                return "Opened " + uri;
            }
        });
    }
}
