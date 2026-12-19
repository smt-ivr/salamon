package uk.smti.salamon;

import android.Manifest;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.function.Consumer;

/**
 * The support chat: text, voice recordings, photos, videos and files.
 * A customer talks with the Salamon team; the main manager (peer = a customer's phone) answers that customer.
 */
public class ChatPage extends Page {

    /** Manager mode: the customer being answered (null = the customer's own chat with the team). */
    private final String peer, peerName;

    /** The biggest file this customer may send; the control center sets it (and per-customer exceptions), the server reports it. */
    private long maxBytes = 50L * 1024 * 1024;
    private static final int REQ_FILE = 711, REQ_MIC = 712, REQ_GALLERY = 713, REQ_PHOTO = 714, REQ_VIDEO = 715;
    private static final long MAX_RECORD_MS = 15 * 60 * 1000;

    private ScrollView scroll;
    private LinearLayout list, bar, recBar;
    private TextView typing, empty, uploading, recTime;
    private ImageView sendIcon;
    private EditText input;
    private long lastId = -1;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable poll = () -> {
        load(false);
        schedule();
    };

    // typing indicator for the team ("מקליד/ה…" in the control center)
    private long typingSentAt;

    // voice recording
    private MediaRecorder recorder;
    private File recFile;
    private long recStart;
    private boolean wantRecord;
    private final Runnable recTick = new Runnable() {
        @Override
        public void run() {
            if (recorder == null) return;
            long ms = System.currentTimeMillis() - recStart;
            recTime.setText(ChatMedia.clock(ms));
            if (ms >= MAX_RECORD_MS) {
                finishRecording(true);
                return;
            }
            h.postDelayed(this, 300);
        }
    };

    /** The camera writes here (kept static: the screen may be rebuilt while the camera is open). */
    private static String captureName;

    public ChatPage(android.app.Activity a) {
        this(a, null, null);
    }

    /** The manager's side: a conversation with one customer. */
    public ChatPage(android.app.Activity a, String phone, String name) {
        super(a);
        peer = phone == null || phone.isEmpty() ? null : phone;
        peerName = name == null || name.isEmpty() ? phone : name;
        if (peer != null) maxBytes = 5000L * 1024 * 1024;
    }

    private boolean admin() {
        return peer != null;
    }

    /** The phone of the customer in manager mode (the screen checks it to hide pushes for this chat). */
    public String peer() {
        return peer;
    }

    /** Same call for both sides: the manager's goes to /admin/chat/... with its session and the customer's phone. */
    private void call(String path, JSONObject body, Api.Callback cb) {
        JSONObject b = body == null ? new JSONObject() : body;
        if (!admin()) {
            Api.post(path, b, cb);
            return;
        }
        try {
            b.put("targetPhone", peer);
            b.put("active", true);
        } catch (Exception ignored) { }
        AdminApi.post(path.equals("/chat/file-link") ? path : "/admin" + path, b, cb);
    }

    @Override
    protected View build() {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);

        typing = a instanceof PageActivity && ((PageActivity) a).subtitle != null ? ((PageActivity) a).subtitle : Ui.text(a, "", 12.5f, Ui.TEXT3, 400);

        scroll = new ScrollView(a);
        list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(Ui.dp(a, 8), Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 8));
        empty = Ui.muted(a, "טוען…");
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, Ui.dp(a, 40), 0, 0);
        list.addView(empty, Ui.wide());
        scroll.addView(list);
        col.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        input = Ui.input(a, admin() ? "כתבו תשובה…" : "כתבו הודעה…", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        // the round button: a microphone while the field is empty (tap = record), send once there is text
        bar = Bubbles.inputBar(a, input, v -> {
            if (input.getText().toString().trim().isEmpty()) startRecording();
            else send();
        });
        Bubbles.addFieldIcon(bar, R.drawable.ic_attach, "צירוף תמונה, סרטון או קובץ", v -> attachMenu());
        Bubbles.addFieldIcon(bar, R.drawable.ic_image, "צילום", v -> capture(false));
        View last = bar.getChildAt(bar.getChildCount() - 1);
        if (last instanceof FrameLayout && ((FrameLayout) last).getChildAt(0) instanceof ImageView) sendIcon = (ImageView) ((FrameLayout) last).getChildAt(0);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) { }
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) { }

            @Override
            public void afterTextChanged(Editable s) {
                updateSendIcon();
                onTyping(s.toString().trim().length() > 0);
            }
        });
        updateSendIcon();

        uploading = Ui.text(a, "", 13, Ui.ACCENT, 600);
        uploading.setPadding(Ui.dp(a, 18), Ui.dp(a, 4), Ui.dp(a, 18), 0);
        uploading.setVisibility(View.GONE);
        col.addView(uploading);
        col.addView(bar);
        recBar = buildRecordBar();
        recBar.setVisibility(View.GONE);
        col.addView(recBar);
        return col;
    }

    private void updateSendIcon() {
        if (sendIcon == null) return;
        boolean empty = input.getText().toString().trim().isEmpty();
        sendIcon.setImageResource(empty ? R.drawable.ic_mic : R.drawable.ic_send);
        sendIcon.setRotationY(empty ? 0 : 180);
        ((View) sendIcon.getParent()).setContentDescription(empty ? "הקלטה קולית" : "שליחה");
    }

    @Override
    public void onShow() {
        load(true);
        schedule();
    }

    @Override
    public void onHide() {
        h.removeCallbacks(poll);
        if (recorder != null) finishRecording(false);
        ChatMedia.stopAudio();
        if (typingSentAt > 0) postTyping(false);
    }

    private void schedule() {
        h.removeCallbacks(poll);
        h.postDelayed(poll, 5000);
    }

    // ---------------------------------------------------------------- typing

    private void onTyping(boolean hasText) {
        long now = System.currentTimeMillis();
        if (hasText) {
            if (now - typingSentAt > 3000) {
                typingSentAt = now;
                postTyping(true);
            }
        } else if (typingSentAt > 0) {
            postTyping(false);
        }
    }

    private void postTyping(boolean on) {
        if (!on) typingSentAt = 0;
        JSONObject b = new JSONObject();
        try { b.put("typing", on); } catch (Exception ignored) { }
        call("/chat/typing", b, null);
    }

    // ---------------------------------------------------------------- messages

    private void load(boolean force) {
        call("/chat/list", new JSONObject(), r -> {
            if (!r.ok) {
                if (lastId < 0) empty.setText(r.error);
                return;
            }
            JSONArray arr = r.data.optJSONArray("messages");
            long mx = r.data.optLong("maxFileBytes", 0);
            if (mx > 0 && !admin()) maxBytes = mx;
            showStatus(r.data);
            long newest = 0, newestOther = 0;
            boolean unread = false;
            String other = admin() ? "user" : "admin";
            int n = arr == null ? 0 : arr.length();
            String sig = "";
            for (int i = 0; i < n; i++) {
                JSONObject m = arr.optJSONObject(i);
                newest = Math.max(newest, m.optLong("id"));
                if (other.equals(m.optString("sender"))) {
                    newestOther = Math.max(newestOther, m.optLong("id"));
                    if (!isRead(m)) unread = true;
                } else if (isRead(m)) sig += m.optLong("id") + ",";
            }
            // read ticks of my messages also change the screen
            long key = newest * 31 + sig.hashCode();
            if (!force && key == lastId) return;
            lastId = key;
            render(arr);
            if (admin()) {
                if (unread) call("/chat/read", new JSONObject(), null);
                Notifier.cancel(a, "salamon-admin-chat-" + peer);
            } else if (newestOther > 0) {
                Store.setMark("chat", Math.max(Store.mark("chat"), newestOther));
                Api.post("/chat/read", new JSONObject(), null);
                Notifier.cancel(a, "salamon-chat");
            }
        });
    }

    // the server sends the manager the raw columns (message_text, created_at…), the customer a cleaned shape
    private static String textOf(JSONObject m) { return m.has("text") ? m.optString("text", "") : m.optString("message_text", ""); }
    private static String timeOf(JSONObject m) { return m.has("createdAt") ? m.optString("createdAt") : m.optString("created_at"); }
    private static boolean isDeleted(JSONObject m) { return m.optBoolean("isDeleted") || m.optInt("is_deleted") == 1; }
    private static boolean isRead(JSONObject m) { return m.optBoolean("isRead") || m.optInt("is_read") == 1; }

    /** The line under the name: typing / online / last seen (manager), typing (customer). */
    private void showStatus(JSONObject d) {
        if (!admin()) {
            boolean adminTyping = d.optBoolean("adminTyping");
            typing.setText(adminTyping ? "מקליד/ה…" : "בדרך כלל עונים תוך זמן קצר");
            typing.setTextColor(adminTyping ? Ui.ACCENT : Ui.TEXT3);
            return;
        }
        JSONObject p = d.optJSONObject("presence");
        String line;
        int color = Ui.TEXT3;
        if (d.optBoolean("userTyping")) {
            line = "מקליד/ה…";
            color = Ui.ACCENT;
        } else if (p != null && p.optBoolean("online")) {
            line = "מחובר/ת עכשיו";
            color = Ui.ACCENT;
        } else if (p != null && !p.optString("lastSeenAt", "").isEmpty() && !"null".equals(p.optString("lastSeenAt"))) {
            line = "נראה/תה לאחרונה " + Fmt.when(p.optString("lastSeenAt"));
        } else {
            line = peer;
        }
        typing.setText(line);
        typing.setTextColor(color);
    }

    private void render(JSONArray arr) {
        list.removeAllViews();
        int n = arr == null ? 0 : arr.length();
        if (n == 0) {
            TextView hello = Ui.text(a, admin() ? "אין עדיין הודעות עם " + peerName + ". כתבו, הקליטו 🎤 או שלחו תמונה, סרטון או קובץ." : "👋 שלום! כתבו לנו כאן כל שאלה, הקליטו הודעה קולית 🎤 או שלחו תמונה, סרטון או קובץ, והצוות יענה בהקדם.", 13.5f, Ui.dark ? Ui.c("#ffd279") : Ui.c("#54656f"), 500);
            hello.setGravity(Gravity.CENTER);
            hello.setPadding(Ui.dp(a, 16), Ui.dp(a, 10), Ui.dp(a, 16), Ui.dp(a, 10));
            hello.setBackground(Ui.round(Ui.dark ? Ui.c("#182229") : Ui.c("#fff3c4"), Ui.dp(a, 10)));
            LinearLayout.LayoutParams hp = Ui.wide(a, 24, 0);
            hp.leftMargin = hp.rightMargin = Ui.dp(a, 24);
            list.addView(hello, hp);
        }
        String lastDay = "";
        for (int i = 0; i < n; i++) {
            JSONObject m = arr.optJSONObject(i);
            String at = timeOf(m);
            String day = at.length() >= 10 ? at.substring(0, 10) : "";
            if (!day.equals(lastDay)) {
                lastDay = day;
                list.addView(Bubbles.bubble(a, false, null, 0, dayLabel(day), "", null, null, null, true));
            }
            boolean mine = (admin() ? "admin" : "user").equals(m.optString("sender"));
            boolean deleted = isDeleted(m);
            JSONObject file = deleted ? null : m.optJSONObject("file");
            long id = m.optLong("id");
            String type = file == null ? "" : file.optString("type");
            boolean available = file != null && file.optBoolean("available", true);
            boolean image = available && type.startsWith("image/");
            boolean audio = available && type.startsWith("audio/");
            boolean videoThumb = available && type.startsWith("video/") && !file.optString("thumbUrl", "").isEmpty();
            String fileName = file == null || image || audio || videoThumb ? null : fileLabel(file);
            View.OnClickListener open = file == null ? null : v -> openFile(id, file);
            String status = mine ? (isRead(m) ? "✓✓" : "✓") : null;
            String text = deleted ? "🚫 ההודעה נמחקה" : textOf(m);
            View row = Bubbles.bubble(a, mine, mine ? null : (admin() ? null : "צוות סלומון"), Ui.ACCENT, text, Fmt.time(at), status, fileName, open, false);
            if (image) addPicture(row, mine, file, open, false);
            else if (videoThumb) addPicture(row, mine, file, open, true);
            else if (audio) {
                JSONObject meta = file.optJSONObject("meta");
                long dur = meta == null ? 0 : (long) (meta.optDouble("duration", 0) * 1000);
                Consumer<Consumer<String>> url = cb -> withUrl(id, file, cb);
                insertInBubble(row, mine, ChatMedia.audioRow(a, id, dur, url), Ui.wide());
            }
            list.addView(row);
        }
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    /** "היום" / "אתמול" / weekday / date, like WhatsApp's date chips. */
    static String dayLabel(String ymd) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
            java.util.Date d = f.parse(ymd);
            String today = f.format(new java.util.Date());
            String yest = f.format(new java.util.Date(System.currentTimeMillis() - 86400000L));
            if (ymd.equals(today)) return "היום";
            if (ymd.equals(yest)) return "אתמול";
            if (System.currentTimeMillis() - d.getTime() < 6 * 86400000L) {
                String[] days = {"יום ראשון", "יום שני", "יום שלישי", "יום רביעי", "יום חמישי", "יום שישי", "שבת"};
                java.util.Calendar c = java.util.Calendar.getInstance();
                c.setTime(d);
                return days[c.get(java.util.Calendar.DAY_OF_WEEK) - 1];
            }
            return new java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.US).format(d);
        } catch (Exception e) {
            return ymd;
        }
    }

    private static String fileLabel(JSONObject f) {
        String t = f.optString("type");
        String icon = t.startsWith("audio/") ? "🎧 " : t.startsWith("video/") ? "🎬 " : t.contains("pdf") ? "📄 " : "";
        long size = f.optLong("size");
        String sz = size <= 0 ? "" : size < 1024 * 1024 ? "  ·  " + Math.max(1, size / 1024) + "KB" : String.format(java.util.Locale.US, "  ·  %.1fMB", size / 1048576.0);
        String note = !f.optBoolean("available", true) ? "  ·  לא זמין" : t.startsWith("video/") ? "  ·  ▶ ניגון" : "";
        return icon + f.optString("name", "קובץ") + sz + note;
    }

    private void insertInBubble(View row, boolean mine, View v, LinearLayout.LayoutParams lp) {
        if (!(row instanceof LinearLayout) || ((LinearLayout) row).getChildCount() == 0) return;
        View inner = ((LinearLayout) row).getChildAt(0);
        if (!(inner instanceof LinearLayout)) return;
        LinearLayout b = (LinearLayout) inner;
        b.addView(v, mine ? 0 : Math.min(1, b.getChildCount()), lp);
    }

    /** A picture inside the bubble (like WhatsApp); tap = full screen. Videos get a ▶ on top. */
    private void addPicture(View row, boolean mine, JSONObject file, View.OnClickListener open, boolean video) {
        FrameLayout box = new FrameLayout(a);
        android.widget.ImageView img = new android.widget.ImageView(a);
        img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        img.setBackground(Ui.round(Ui.dark ? 0x22FFFFFF : 0x11000000, Ui.dp(a, 12)));
        img.setClipToOutline(true);
        box.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (video) {
            FrameLayout play = new FrameLayout(a);
            play.setBackground(Ui.circle(0x99000000));
            ImageView ic = new ImageView(a);
            ic.setImageResource(R.drawable.ic_play);
            ic.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
            play.addView(ic, new FrameLayout.LayoutParams(Ui.dp(a, 28), Ui.dp(a, 28), Gravity.CENTER));
            box.addView(play, new FrameLayout.LayoutParams(Ui.dp(a, 56), Ui.dp(a, 56), Gravity.CENTER));
            JSONObject meta = file.optJSONObject("meta");
            double dur = meta == null ? 0 : meta.optDouble("duration", 0);
            if (dur > 0) {
                TextView d = Ui.text(a, "🎬 " + ChatMedia.clock((long) (dur * 1000)), 12, Color.WHITE, 600);
                d.setPadding(Ui.dp(a, 8), Ui.dp(a, 2), Ui.dp(a, 8), Ui.dp(a, 2));
                d.setBackground(Ui.round(0x88000000, Ui.dp(a, 8)));
                FrameLayout.LayoutParams dp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
                dp.setMargins(Ui.dp(a, 8), 0, 0, Ui.dp(a, 8));
                box.addView(d, dp);
            }
        }
        box.setOnClickListener(open);
        int w = Ui.dp(a, 230);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, Ui.dp(a, video ? 170 : 230));
        lp.bottomMargin = Ui.dp(a, 4);
        lp.topMargin = Ui.dp(a, 2);
        insertInBubble(row, mine, box, lp);
        String thumb = file.optString("thumbUrl", "");
        Images.load(img, thumb.isEmpty() ? file.optString("url", "") : thumb, w);
    }

    /** The file's address: from the list, or a fresh one from the server (limited files). */
    private void withUrl(long messageId, JSONObject file, Consumer<String> cb) {
        String url = file.optString("url", "");
        if (url.startsWith("http")) {
            cb.accept(url);
            return;
        }
        JSONObject b = new JSONObject();
        try { b.put("messageId", messageId); } catch (Exception ignored) { }
        call("/chat/file-link", b, r -> {
            String u = r.data.optString("url", "");
            if (r.ok && !u.isEmpty()) cb.accept(u.startsWith("http") ? u : "https://smti.uk" + u);
            else {
                Toast.makeText(a, r.ok ? "לא ניתן לפתוח את הקובץ" : r.error, Toast.LENGTH_SHORT).show();
                cb.accept(null);
            }
        });
    }

    private void openFile(long messageId, JSONObject file) {
        if (!file.optBoolean("available", true)) {
            Toast.makeText(a, "הגישה לקובץ הסתיימה", Toast.LENGTH_SHORT).show();
            return;
        }
        withUrl(messageId, file, u -> {
            if (u != null) show(file, u);
        });
    }

    private void show(JSONObject file, String url) {
        String t = file.optString("type");
        String name = file.optString("name", "file");
        if (t.startsWith("image/")) Images.view(a, url);
        else if (t.startsWith("video/")) ChatMedia.playVideo(a, url, name);
        else Images.download(a, url, name);
    }

    // ---------------------------------------------------------------- attach / camera

    private void attachMenu() {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        android.app.Dialog[] d = new android.app.Dialog[1];
        addRow(box, R.drawable.ic_image, Ui.HUE_VIOLET, "תמונה או סרטון מהגלריה", null, () -> gallery(), d);
        addRow(box, R.drawable.ic_image, Ui.HUE_ROSE, "צילום תמונה", null, () -> capture(false), d);
        addRow(box, R.drawable.ic_play, Ui.HUE_AMBER, "צילום סרטון", null, () -> capture(true), d);
        addRow(box, R.drawable.ic_mic, Ui.HUE_GREEN, "הקלטה קולית", null, this::startRecording, d);
        addRow(box, R.drawable.ic_file, Ui.HUE_BLUE, "קובץ מהטלפון", "PDF, מסמך, שמע ועוד", this::pickFile, d);
        d[0] = Ui.sheet(a, admin() ? "שליחה ל" + peerName : "שליחה לצוות", box);
        d[0].show();
    }

    private void addRow(LinearLayout box, int icon, int hue, String title, String sub, Runnable run, android.app.Dialog[] d) {
        LinearLayout row = Ui.iconRow(a, icon, hue, title, sub);
        row.setOnClickListener(v -> {
            if (d[0] != null) d[0].dismiss();
            run.run();
        });
        box.addView(row, Ui.wide());
    }

    private void gallery() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        start(Intent.createChooser(i, "תמונה או סרטון"), REQ_GALLERY, "לא נמצאה גלריה בטלפון");
    }

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        start(Intent.createChooser(i, "בחירת קובץ"), REQ_FILE, "לא נמצאה אפליקציה לבחירת קבצים");
    }

    private void capture(boolean video) {
        String name = (video ? "video-" : "photo-") + System.currentTimeMillis() + (video ? ".mp4" : ".jpg");
        File f = new File(CaptureProvider.dir(a), name);
        f.delete();
        captureName = name;
        Uri out = CaptureProvider.uriFor(name);
        Intent i = new Intent(video ? MediaStore.ACTION_VIDEO_CAPTURE : MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, out)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri("", out));
        if (video) i.putExtra(MediaStore.EXTRA_SIZE_LIMIT, Math.min(maxBytes, 4000L * 1024 * 1024));
        start(i, video ? REQ_VIDEO : REQ_PHOTO, "לא נמצאה מצלמה בטלפון");
    }

    private void start(Intent i, int code, String fail) {
        try {
            a.startActivityForResult(i, code);
        } catch (Exception e) {
            Toast.makeText(a, fail, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onActivityResult(int code, int result, Intent data) {
        if (result != android.app.Activity.RESULT_OK) {
            if (code == REQ_PHOTO || code == REQ_VIDEO) cleanCapture();
            return;
        }
        if (code == REQ_PHOTO || code == REQ_VIDEO) {
            boolean video = code == REQ_VIDEO;
            File f = captureName == null ? null : new File(CaptureProvider.dir(a), captureName);
            captureName = null;
            if (f != null && f.length() > 0) {
                confirmAndSend(null, f, f.getName(), video ? "video/mp4" : "image/jpeg", f.length());
            } else if (data != null && data.getData() != null) {
                fromUri(data.getData()); // some camera apps save the video themselves
            } else {
                Toast.makeText(a, "הצילום לא נשמר, נסו שוב", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if ((code == REQ_FILE || code == REQ_GALLERY) && data != null && data.getData() != null) fromUri(data.getData());
    }

    private void cleanCapture() {
        if (captureName != null) new File(CaptureProvider.dir(a), captureName).delete();
        captureName = null;
    }

    private void fromUri(Uri uri) {
        String name = "file", mime = a.getContentResolver().getType(uri);
        long size = -1;
        try (android.database.Cursor c = a.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME), si = c.getColumnIndex(android.provider.OpenableColumns.SIZE);
                if (ni >= 0 && c.getString(ni) != null) name = c.getString(ni);
                if (si >= 0) size = c.getLong(si);
            }
        } catch (Exception ignored) { }
        confirmAndSend(uri, null, name, mime == null ? "application/octet-stream" : mime, size);
    }

    private void confirmAndSend(Uri uri, File local, String name, String mime, long size) {
        if (size > maxBytes) {
            Toast.makeText(a, "הקובץ גדול מדי (עד " + sizeLabel(maxBytes) + ")", Toast.LENGTH_LONG).show();
            if (local != null) local.delete();
            return;
        }
        String caption = input.getText().toString().trim();
        String kind = mime.startsWith("image/") ? "📷 תמונה" : mime.startsWith("video/") ? "🎬 סרטון" : mime.startsWith("audio/") ? "🎧 " + name : "📎 " + name;
        new android.app.AlertDialog.Builder(a)
                .setTitle(admin() ? "לשלוח ל" + peerName + "?" : "לשלוח לצוות?")
                .setMessage(kind + (size > 0 ? "  ·  " + sizeLabel(size) : "") + (caption.isEmpty() ? "" : "\n\nעם ההודעה: " + caption))
                .setPositiveButton("שליחה", (d, w) -> upload(uri, local, name, mime, caption, size))
                .setNegativeButton("ביטול", (d, w) -> { if (local != null) local.delete(); })
                .setOnCancelListener(d -> { if (local != null) local.delete(); })
                .show();
    }

    private static String sizeLabel(long size) {
        if (size >= 1024L * 1024 * 1024) return String.format(java.util.Locale.US, "%.1fGB", size / 1073741824.0);
        return size < 1024 * 1024 ? Math.max(1, size / 1024) + "KB" : String.format(java.util.Locale.US, "%.1fMB", size / 1048576.0);
    }

    // ---------------------------------------------------------------- upload

    /** uri = a file chosen on the phone (copied first), or local = a file the app made (photo / video / recording). */
    private void upload(Uri uri, File local, String name, String mime, String caption, long knownSize) {
        uploading.setText("מכין את הקובץ…");
        uploading.setVisibility(View.VISIBLE);
        long size = local != null ? local.length() : knownSize;
        if (size > Api.CHUNK_FROM) {
            uploadBig(uri, local, name, mime, caption, size);
            return;
        }
        new Thread(() -> {
            File f = local;
            if (f == null) {
                f = new File(a.getCacheDir(), "chat-upload-" + System.currentTimeMillis());
                long copied = 0;
                try (java.io.InputStream in = a.getContentResolver().openInputStream(uri); java.io.OutputStream out = new java.io.FileOutputStream(f)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        copied += n;
                        if (copied > maxBytes) throw new java.io.IOException("big");
                    }
                } catch (Exception e) {
                    f.delete();
                    boolean big = copied > maxBytes;
                    h.post(() -> {
                        uploading.setVisibility(View.GONE);
                        Toast.makeText(a, big ? "הקובץ גדול מדי (עד " + sizeLabel(maxBytes) + ")" : "לא ניתן לקרוא את הקובץ", Toast.LENGTH_SHORT).show();
                    });
                    return;
                }
            }
            final File file = f;
            if (file.length() > Api.CHUNK_FROM) { // the phone did not tell the size in advance
                h.post(() -> uploadBig(null, file, name, mime, caption, file.length()));
                return;
            }
            byte[] thumb = ChatMedia.thumbFor(file, mime);
            String meta = ChatMedia.metaFor(file, mime);
            java.util.Map<String, String> fields = new java.util.HashMap<>();
            if (!caption.isEmpty()) fields.put("text", caption);
            if (meta != null) fields.put("meta", meta);
            String label = mime.startsWith("audio/") ? "ההקלטה" : mime.startsWith("video/") ? "הסרטון" : mime.startsWith("image/") ? "התמונה" : "הקובץ";
            h.post(() -> withUploadAuth(fields, fail -> {
                if (fail != null) {
                    uploading.setVisibility(View.GONE);
                    file.delete();
                    Toast.makeText(a, fail, Toast.LENGTH_LONG).show();
                    return;
                }
                uploading.setText("שולח את " + label + "…");
                Api.uploadTo(admin() ? "/admin/chat/send-file" : "/chat/send-file", file, name, mime, fields, thumb,
                        p -> uploading.setText("שולח את " + label + "…  " + p + "%"),
                        r -> {
                            uploading.setVisibility(View.GONE);
                            file.delete();
                            if (!r.ok) {
                                Toast.makeText(a, r.error, Toast.LENGTH_LONG).show();
                                return;
                            }
                            if (!caption.isEmpty() && caption.equals(input.getText().toString().trim())) input.setText("");
                            Toast.makeText(a, label + " נשלח" + (label.equals("ההקלטה") || label.equals("התמונה") ? "ה" : "") + " ✓", Toast.LENGTH_SHORT).show();
                            load(true);
                        });
            }));
        }).start();
    }

    /** Big files: straight from the phone in parts, without copying them first. */
    private void uploadBig(Uri uri, File local, String name, String mime, String caption, long size) {
        String label = mime.startsWith("video/") ? "הסרטון" : "הקובץ";
        new Thread(() -> {
            byte[] thumb = local != null ? ChatMedia.thumbFor(local, mime) : ChatMedia.thumbForUri(a, uri, mime);
            String meta = local != null ? ChatMedia.metaFor(local, mime) : ChatMedia.metaForUri(a, uri, mime);
            java.util.Map<String, String> fields = new java.util.HashMap<>();
            if (!caption.isEmpty()) fields.put("text", caption);
            if (meta != null) fields.put("meta", meta);
            Api.Source src = local != null ? () -> new java.io.FileInputStream(local) : () -> a.getContentResolver().openInputStream(uri);
            h.post(() -> withUploadAuth(fields, fail -> {
                if (fail != null) {
                    uploading.setVisibility(View.GONE);
                    if (local != null) local.delete();
                    Toast.makeText(a, fail, Toast.LENGTH_LONG).show();
                    return;
                }
                uploading.setText("שולח את " + label + " (" + sizeLabel(size) + ")…");
                a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                java.util.Map<String, String> auth = null;
                if (admin()) {
                    auth = new java.util.HashMap<>();
                    auth.put("adminToken", Store.adminToken());
                    auth.put("targetPhone", peer);
                }
                Api.uploadChunked(src, size, name, mime, fields, thumb,
                        p -> uploading.setText("שולח את " + label + " (" + sizeLabel(size) + ")…  " + p + "%  ·  השאירו את המסך פתוח"), auth,
                        r -> {
                            a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                            uploading.setVisibility(View.GONE);
                            if (local != null) local.delete();
                            if (!r.ok) {
                                Toast.makeText(a, r.error, Toast.LENGTH_LONG).show();
                                return;
                            }
                            if (!caption.isEmpty() && caption.equals(input.getText().toString().trim())) input.setText("");
                            Toast.makeText(a, label + " נשלח ✓", Toast.LENGTH_SHORT).show();
                            load(true);
                        });
            }));
        }).start();
    }

    /** Manager uploads carry the manager session and the customer's phone (checked to be alive first). */
    private void withUploadAuth(java.util.Map<String, String> fields, Consumer<String> then) {
        if (!admin()) {
            then.accept(null);
            return;
        }
        AdminApi.ready(r -> {
            if (!r.ok) {
                then.accept(r.error == null ? "אין חיבור לאינטרנט" : r.error);
                return;
            }
            fields.put("adminToken", Store.adminToken());
            fields.put("targetPhone", peer);
            then.accept(null);
        });
    }

    // ---------------------------------------------------------------- voice recording

    private LinearLayout buildRecordBar() {
        LinearLayout rb = new LinearLayout(a);
        rb.setGravity(Gravity.CENTER_VERTICAL);
        rb.setPadding(Ui.dp(a, 8), Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 8));
        LinearLayout field = new LinearLayout(a);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setBackground(Ui.round(Ui.dark ? Ui.c("#2a3942") : Color.WHITE, Ui.dp(a, 24)));
        field.setElevation(Ui.dp(a, 1));
        field.setMinimumHeight(Ui.dp(a, 48));
        ImageView trash = new ImageView(a);
        trash.setImageResource(R.drawable.ic_trash);
        trash.setColorFilter(Ui.c("#e11d48"), PorterDuff.Mode.SRC_IN);
        int p = Ui.dp(a, 11);
        trash.setPadding(p, p, p, p);
        trash.setBackground(Ui.ripple(null));
        trash.setContentDescription("ביטול ההקלטה");
        trash.setOnClickListener(v -> finishRecording(false));
        field.addView(trash, new LinearLayout.LayoutParams(Ui.dp(a, 46), Ui.dp(a, 46)));
        View dot = new View(a);
        dot.setBackground(Ui.circle(Ui.c("#e11d48")));
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(Ui.dp(a, 10), Ui.dp(a, 10));
        dp.setMarginStart(Ui.dp(a, 4));
        field.addView(dot, dp);
        android.view.animation.AlphaAnimation blink = new android.view.animation.AlphaAnimation(1f, 0.2f);
        blink.setDuration(600);
        blink.setRepeatMode(android.view.animation.Animation.REVERSE);
        blink.setRepeatCount(android.view.animation.Animation.INFINITE);
        dot.setTag(blink);
        recTime = Ui.text(a, "0:00", 16, Ui.TEXT, 600);
        recTime.setPadding(Ui.dp(a, 10), 0, Ui.dp(a, 10), 0);
        field.addView(recTime);
        TextView hint = Ui.text(a, "מקליט… לחצו ✓ לשליחה", 13, Ui.TEXT3, 400);
        field.addView(hint, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rb.addView(field, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        FrameLayout send = new FrameLayout(a);
        send.setBackground(Ui.gradient(Ui.blend(Ui.ACCENT, Color.WHITE, 0.10f), Ui.blend(Ui.ACCENT, Color.BLACK, 0.12f), Ui.dp(a, 999)));
        send.setElevation(Ui.dp(a, 2));
        send.setForeground(Ui.ripple(null));
        ImageView ic = new ImageView(a);
        ic.setImageResource(R.drawable.ic_send);
        ic.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
        ic.setRotationY(180);
        send.addView(ic, new FrameLayout.LayoutParams(Ui.dp(a, 22), Ui.dp(a, 22), Gravity.CENTER));
        send.setContentDescription("שליחת ההקלטה");
        send.setOnClickListener(v -> finishRecording(true));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 48));
        sp.setMarginStart(Ui.dp(a, 6));
        rb.addView(send, sp);
        rb.setTag(dot);
        return rb;
    }

    private void startRecording() {
        if (recorder != null) return;
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            wantRecord = true;
            a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        ChatMedia.stopAudio();
        Player.stop();
        recFile = new File(a.getCacheDir(), "chat-rec-" + System.currentTimeMillis() + ".m4a");
        MediaRecorder r = new MediaRecorder();
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC);
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setAudioEncodingBitRate(64000);
            r.setAudioSamplingRate(44100);
            r.setAudioChannels(1);
            r.setOutputFile(recFile.getPath());
            r.prepare();
            r.start();
        } catch (Exception e) {
            try { r.release(); } catch (Exception ignored) { }
            recFile.delete();
            Toast.makeText(a, "לא ניתן להתחיל הקלטה. ייתכן שאפליקציה אחרת משתמשת במיקרופון", Toast.LENGTH_LONG).show();
            return;
        }
        recorder = r;
        recStart = System.currentTimeMillis();
        a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        bar.setVisibility(View.GONE);
        recBar.setVisibility(View.VISIBLE);
        View dot = (View) recBar.getTag();
        if (dot != null && dot.getTag() instanceof android.view.animation.Animation) dot.startAnimation((android.view.animation.Animation) dot.getTag());
        recTime.setText("0:00");
        h.post(recTick);
        postTyping(true);
    }

    private void finishRecording(boolean send) {
        MediaRecorder r = recorder;
        if (r == null) return;
        recorder = null;
        h.removeCallbacks(recTick);
        long ms = System.currentTimeMillis() - recStart;
        boolean ok = true;
        try { r.stop(); } catch (Exception e) { ok = false; }
        try { r.release(); } catch (Exception ignored) { }
        a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        View dot = (View) recBar.getTag();
        if (dot != null) dot.clearAnimation();
        recBar.setVisibility(View.GONE);
        bar.setVisibility(View.VISIBLE);
        postTyping(false);
        File f = recFile;
        recFile = null;
        if (!send) {
            if (f != null) f.delete();
            return;
        }
        if (!ok || ms < 1000 || f == null || f.length() == 0) {
            if (f != null) f.delete();
            Toast.makeText(a, "ההקלטה קצרה מדי. לחצו על המיקרופון ודברו", Toast.LENGTH_SHORT).show();
            return;
        }
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.US).format(new java.util.Date());
        upload(null, f, "הקלטה_" + stamp + ".m4a", "audio/mp4", "", f.length());
    }

    @Override
    public void onPermissionResult(int code, boolean granted) {
        if (code != REQ_MIC || !wantRecord) return;
        wantRecord = false;
        if (granted) startRecording();
        else Toast.makeText(a, "כדי להקליט צריך לאשר גישה למיקרופון", Toast.LENGTH_LONG).show();
    }

    @Override
    public boolean onBack() {
        if (recorder != null) {
            finishRecording(false);
            return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- text

    private void send() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        input.setText("");
        typingSentAt = 0;
        JSONObject b = new JSONObject();
        try { b.put("text", text); } catch (Exception ignored) { }
        call("/chat/send", b, r -> {
            if (!r.ok) {
                input.setText(text);
                Toast.makeText(a, r.error, Toast.LENGTH_SHORT).show();
                return;
            }
            load(true);
        });
    }
}
