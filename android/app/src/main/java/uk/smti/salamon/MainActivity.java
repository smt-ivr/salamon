package uk.smti.salamon;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The main screen, like the classic website: one WhatsApp-style conversation with all the voice
 * messages (each bubble has its own player), and the record / attach bar at the bottom.
 * After sending, "send a tzintuk now" is offered for 90 seconds, as on the site.
 */
public class MainActivity extends BaseActivity {

    private static final int REQ_MIC = 21;
    private static final int REQ_NOTIFY = 22;
    private static final int REQ_FILE = 23;
    private static final int PAGE = 40;

    private static MainActivity current;
    private static boolean foreground;

    private FrameLayout root;
    private TextView stats, chatBadge;
    private View announceBtn, groupsBtn;
    private ScrollView scroll;
    private LinearLayout list;
    private LinearLayout bottom;
    private final Handler h = new Handler(Looper.getMainLooper());

    // messages
    private final List<JSONObject> items = new ArrayList<>();
    private String renderedHash = "";
    private int page = 1;
    private boolean loading, noMore;
    private Button moreBtn;

    /** Controls of each bubble's player, by file id. */
    private static final class Controls {
        ImageView btn;
        WaveView seek;
        TextView cur;
        String idle = "";
        boolean outgoing;
    }

    private final Map<String, Controls> controls = new HashMap<>();
    private final Runnable auto = () -> {
        refresh(true);
        loadStatsHeader();
        loadUnread();
        scheduleAuto();
    };

    /** A push of this type would be on screen now → don't show it as a notification. */
    public static boolean isShowing(String type, String groupId) {
        if ("feed".equals(type)) return current != null && foreground;
        return PageActivity.isShowing(type, groupId);
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        current = this;
        if (!Store.loggedIn()) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }
        Api.onSessionLost = this::sessionLost;
        Api.onAppBlocked = () -> showGate("אין גישה לאפליקציה", "הגישה שלך לאפליקציה נחסמה. לפרטים אפשר לפנות לצוות עכשיו סלומון.", null, null);
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.CHAT_BG);
        setContentView(root);

        applyConfig(Store.config(), false);
        Push.getToken(this, t -> Sync.heartbeat(this, true, r -> {
            if (r.ok) {
                applyConfig(r.data.optJSONObject("config"), r.data.optBoolean("blocked"));
                if (!r.data.optBoolean("blocked")) Commands.runPending(this, r.data.optJSONArray("pending"), this);
            }
        }));
        openFrom(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        openFrom(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        if (list != null) {
            refresh(!items.isEmpty());
            loadStatsHeader();
            loadUnread();
            scheduleAuto();
            Notifier.cancel(this, "salamon-feed");
            // back to the app: anything from the control center that did not arrive is shown now
            if (System.currentTimeMillis() - lastResumeSync > 60000) {
                lastResumeSync = System.currentTimeMillis();
                Sync.heartbeat(this, false, r -> {
                    if (r.ok && !isFinishing()) Commands.runPending(this, r.data.optJSONArray("pending"), this);
                });
            }
        }
    }

    private long lastResumeSync = System.currentTimeMillis();

    @Override
    protected void onPause() {
        super.onPause();
        foreground = false;
        h.removeCallbacks(auto);
    }

    @Override
    protected void onDestroy() {
        if (current == this) current = null;
        if (Player.listener == playerListener) Player.listener = null;
        stopPreview();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (recState != RecState.IDLE) {
            cancelRecording();
            return;
        }
        moveTaskToBack(true);
    }

    private void scheduleAuto() {
        h.removeCallbacks(auto);
        h.postDelayed(auto, 20_000);
    }

    private void sessionLost() {
        Store.clearSession();
        startActivity(new Intent(this, LoginActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }

    /** From a notification: open the right screen. */
    private void openFrom(Intent intent) {
        if (intent == null) return;
        String type = intent.getStringExtra(Notifier.EXTRA_TYPE);
        if (type == null) return;
        intent.removeExtra(Notifier.EXTRA_TYPE);
        if ("chat".equals(type)) PageActivity.open(this, "chat");
        else if ("admin_chat".equals(type)) {
            String ph = intent.getStringExtra(Notifier.EXTRA_GROUP);
            if (ph != null && !ph.isEmpty()) PageActivity.openSupportChat(this, ph, null);
            else PageActivity.open(this, "support");
        }
        else if ("group".equals(type)) {
            WebActivity.openGroups(this, intent.getStringExtra(Notifier.EXTRA_GROUP));
        }
    }

    // ------------------------------------------------------------------ remote settings

    private boolean built;

    private void applyConfig(JSONObject cfg, boolean blocked) {
        if (cfg == null) cfg = new JSONObject();
        if (blocked) {
            showGate("אין גישה לאפליקציה", "הגישה שלך לאפליקציה נחסמה. לפרטים אפשר לפנות לצוות עכשיו סלומון.", null, null);
            return;
        }
        if (cfg.optBoolean("maintenance")) {
            showGate("האפליקציה בתחזוקה", cfg.optString("maintenanceMessage", "נחזור בקרוב."), "נסו שוב", v -> recreate());
            return;
        }
        if (cfg.optBoolean("mustUpdate")) {
            showGate("צריך לעדכן את האפליקציה", cfg.optString("updateMessage", "יצאה גרסה חדשה. כדי להמשיך יש לעדכן."), "עדכון עכשיו", v -> Updater.showDialog(this));
            return;
        }
        if ("web".equals(cfg.optString("mode"))) {
            startActivity(new Intent(this, WebActivity.class).putExtra(WebActivity.EXTRA_URL, cfg.optString("webUrl", "https://smti.uk/salamon")));
            finish();
            return;
        }
        if (!built) build();
        updateHeader(cfg);
        offerUpdate(cfg);
    }

    /** A newer version is published: ask once per version, like normal apps. */
    private void offerUpdate(JSONObject cfg) {
        int latest = cfg.optInt("latestVersionCode");
        if (!cfg.optBoolean("shouldUpdate") || latest <= BuildConfig.VERSION_CODE) return;
        if (Store.mark("offered_update") >= latest) return;
        Store.setMark("offered_update", latest);
        new AlertDialog.Builder(this)
                .setTitle("גרסה חדשה זמינה")
                .setMessage("יצאה גרסה " + cfg.optString("latestVersionName", "") + " של האפליקציה. לעדכן עכשיו?")
                .setPositiveButton("עדכון", (d, w) -> Updater.showDialog(this))
                .setNegativeButton("אחר כך", null)
                .show();
    }

    private void showGate(String title, String text, String action, View.OnClickListener onAction) {
        built = false;
        root.removeAllViews();
        root.setBackgroundColor(Ui.BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        int p = Ui.dp(this, 28);
        col.setPadding(p, p, p, p);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        col.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 84), Ui.dp(this, 84)));
        TextView t = Ui.text(this, title, 22, Ui.TEXT, 700);
        t.setGravity(Gravity.CENTER);
        col.addView(t, Ui.wide(this, 18, 8));
        TextView s = Ui.text(this, text, 16, Ui.TEXT2, 400);
        s.setGravity(Gravity.CENTER);
        col.addView(s, Ui.wide(this, 0, 20));
        if (action != null) {
            Button bt = Ui.button(this, action, true);
            bt.setOnClickListener(onAction);
            col.addView(bt, Ui.wide());
        }
        root.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // ------------------------------------------------------------------ layout

    private void build() {
        built = true;
        root.removeAllViews();
        root.setBackground(Bubbles.wallpaper(this));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // header: v2 .topbar (grey bar, round logo, title + participants, plain icons)
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackground(Ui.headerBg(this));
        header.setPaddingRelative(Ui.dp(this, 10), 0, Ui.dp(this, 6), 0);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        logo.setBackground(Ui.circle(Color.WHITE));
        logo.setClipToOutline(true);
        header.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPaddingRelative(Ui.dp(this, 10), 0, Ui.dp(this, 4), 0);
        titles.addView(Ui.oneLine(Ui.text(this, "עכשיו סלומון", 16, Ui.WA_TEXT, 500)));
        stats = Ui.oneLine(Ui.text(this, "טוען משתתפים…", 12.8f, Ui.WA_SUB, 400));
        titles.addView(stats);
        // tap "participants" = everyone in the system
        titles.setOnClickListener(v -> PageActivity.open(this, "members"));
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        announceBtn = headerIcon(R.drawable.ic_megaphone, "מודעה", v -> showAnnouncement());
        announceBtn.setVisibility(View.GONE);
        header.addView(announceBtn);
        groupsBtn = headerIcon(R.drawable.ic_groups, "קבוצות", v -> WebActivity.openGroups(this, null));
        header.addView(groupsBtn);
        FrameLayout chatWrap = new FrameLayout(this);
        chatWrap.addView(headerIcon(R.drawable.ic_headset, Sync.isAdmin() ? "תמיכה · לקוחות" : "צ׳אט עם ההנהלה", v -> PageActivity.open(this, Sync.isAdmin() ? "support" : "chat")));
        chatBadge = Ui.text(this, "", 10, Color.WHITE, 700);
        chatBadge.setGravity(Gravity.CENTER);
        chatBadge.setMinWidth(Ui.dp(this, 16));
        chatBadge.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        chatBadge.setBackground(Ui.round(Ui.GREEN, Ui.dp(this, 999), Ui.HEADER, Ui.dp(this, 2)));
        chatBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams cblp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 18), Gravity.TOP | Gravity.END);
        cblp.topMargin = Ui.dp(this, 2);
        chatWrap.addView(chatBadge, cblp);
        header.addView(chatWrap);
        header.addView(headerIcon(R.drawable.ic_settings, "הגדרות", v -> PageActivity.open(this, "settings")));
        header.addView(headerIcon(R.drawable.ic_more, "תפריט", this::showMenu));
        col.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 60)));

        // filter chips: v2 .feed-bar
        android.widget.HorizontalScrollView chipScroll = new android.widget.HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setBackground(Ui.headerBg(this));
        chipRow = new LinearLayout(this);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        chipRow.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        chipScroll.addView(chipRow);
        col.addView(chipScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        renderChips();
        // Hebrew: start from the first chip (on the right)
        chipScroll.addOnLayoutChangeListener((v, l, t, r, btm, ol, ot, or, ob) -> {
            if (r - l != or - ol) chipScroll.scrollTo(Math.max(0, chipRow.getWidth() - chipScroll.getWidth()), 0);
        });

        // messages (like #messages-container)
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 10));
        scroll.addView(list);
        col.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        showLoading("טוען הודעות…");

        // bottom bar (like #chat-upload-area)
        bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        // v2 .composer: on the wallpaper, white pill + green mic
        col.addView(bottom, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        renderBottom();

        Player.listener = playerListener;
        askNotificationPermission();
        refresh(false);
        loadStatsHeader();
        loadUnread();
        scheduleAuto();
    }

    /** v2 .tb-actions .icon-btn: plain 40dp icon, no circle. */
    private View headerIcon(int icon, String label, View.OnClickListener l) {
        ImageView b = new ImageView(this);
        b.setImageResource(icon);
        b.setColorFilter(Ui.WA_ICON, PorterDuff.Mode.SRC_IN);
        int p = Ui.dp(this, 11);
        b.setPadding(p, p, p, p);
        b.setBackground(Ui.ripple(null));
        b.setContentDescription(label);
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        return b;
    }

    // ------------------------------------------------------------------ filter chips (v2 feed-bar)

    private LinearLayout chipRow;
    private String filter = "all";

    private boolean matches(JSONObject m, String f) {
        boolean out = m.optBoolean("isOutgoing");
        String web = m.optString("fromWebType", "");
        boolean fromWeb = !web.isEmpty() && !"false".equals(web);
        switch (f) {
            case "unheard": return !out && !m.optBoolean("heardByMe");
            case "mine": return out;
            case "phone": return !fromWeb;
            case "web": return fromWeb;
            default: return true;
        }
    }

    private void renderChips() {
        if (chipRow == null) return;
        chipRow.removeAllViews();
        String[][] chips = {{"all", "הכל"}, {"unheard", "לא שמעתי"}, {"mine", "שלי"}, {"phone", "מהטלפון"}, {"web", "מהאתר"}};
        for (String[] c : chips) {
            boolean on = c[0].equals(filter);
            int n = 0;
            for (JSONObject m : items) if (matches(m, c[0])) n++;
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(c[1]);
            if (!"all".equals(c[0]) && n > 0) {
                int st = sb.length();
                sb.append("  ").append(String.valueOf(n));
                sb.setSpan(new android.text.style.RelativeSizeSpan(0.9f), st, sb.length(), 0);
                if (!on) sb.setSpan(new android.text.style.ForegroundColorSpan(Ui.WA_SUB), st, sb.length(), 0);
            }
            TextView t = Ui.text(this, sb, 13.4f, on ? Ui.GREEN : Ui.WA_SUB, on ? 600 : 500);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
            t.setBackground(Ui.ripple(Ui.round(on ? Ui.blend(Ui.WA_SIDE, Ui.GREEN, 0.18f) : Ui.WA_SIDE, Ui.dp(this, 18))));
            t.setOnClickListener(v -> {
                filter = c[0];
                renderChips();
                render(Scroll.BOTTOM);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 32));
            lp.setMarginEnd(Ui.dp(this, 8));
            chipRow.addView(t, lp);
        }
    }

    private void updateHeader(JSONObject cfg) {
        if (!built) return;
        JSONObject f = cfg.optJSONObject("features");
        groupsBtn.setVisibility(f == null || f.optBoolean("groups", true) ? View.VISIBLE : View.GONE);
        announceBtn.setVisibility(cfg.optString("announcement", "").isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showAnnouncement() {
        String text = Store.config().optString("announcement", "");
        if (text.isEmpty()) return;
        new AlertDialog.Builder(this).setTitle("מודעה").setMessage(text).setPositiveButton("סגירה", null).show();
    }

    private void showMenu(View anchor) {
        LinearLayout items = new LinearLayout(this);
        items.setOrientation(LinearLayout.VERTICAL);
        android.app.Dialog[] ref = new android.app.Dialog[1];
        java.util.function.BiConsumer<LinearLayout, Runnable> add = (row, run) -> {
            row.setOnClickListener(v -> {
                if (ref[0] != null) ref[0].dismiss();
                run.run();
            });
            items.addView(row);
        };
        if (Sync.isAdmin()) {
            add.accept(Ui.iconRow(this, R.drawable.ic_headset, Ui.HUE_GREEN, "תמיכה · לקוחות", "לענות ללקוחות: הודעות, הקלטות, צילום וקבצים"), () -> PageActivity.open(this, "support"));
            add.accept(Ui.iconRow(this, R.drawable.ic_shield, Ui.HUE_GOLD, "ניהול", "מרכז השליטה המלא"), () -> WebActivity.openAdmin(this));
        }
        add.accept(Ui.iconRow(this, R.drawable.ic_users, Ui.HUE_INDIGO, "משתתפים", "כל הרשומים במערכת"), () -> PageActivity.open(this, "members"));
        add.accept(Ui.iconRow(this, R.drawable.ic_headset, Ui.HUE_BLUE, "צ׳אט עם ההנהלה", "שאלות, בקשות וקבצים"), () -> PageActivity.open(this, "chat"));
        add.accept(Ui.iconRow(this, R.drawable.ic_groups, Ui.HUE_TEAL, "קבוצות", "השיחות שלך"), () -> WebActivity.openGroups(this, null));
        add.accept(Ui.iconRow(this, R.drawable.ic_settings, Ui.HUE_SLATE, "הגדרות", "התראות, שעות שקטות, נעילה"), () -> PageActivity.open(this, "settings"));
        add.accept(Ui.iconRow(this, R.drawable.ic_refresh, Ui.HUE_GREEN, "רענון", "טעינה מחדש של ההודעות"), () -> {
            refresh(false);
            loadStatsHeader();
        });
        boolean newer = Store.config().optBoolean("shouldUpdate");
        add.accept(Ui.iconRow(this, R.drawable.ic_update, newer ? Ui.HUE_ROSE : Ui.HUE_VIOLET, newer ? "עדכון האפליקציה" : "בדיקת עדכונים",
                "גרסה " + BuildConfig.VERSION_NAME + (newer ? " · יש גרסה חדשה" : "")), () -> Updater.checkAndUpdate(this));
        ref[0] = Ui.sheet(this, null, items);
        ref[0].show();
    }

    /** A "refresh settings" command from the control center: applies the new config right away. */
    public void reloadFromRemote() {
        applyConfig(Store.config(), false);
        refresh(true);
        loadStatsHeader();
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
        }
    }

    // ------------------------------------------------------------------ header data

    private void loadStatsHeader() {
        Api.post("/stats/members", new JSONObject(), r -> {
            if (stats == null) return;
            JSONObject s = r.data.optJSONObject("stats");
            if (r.ok && s != null) {
                stats.setText("סה״כ " + s.optInt("total") + " משתתפים  |  📞 " + s.optInt("active") + "  🚫 " + s.optInt("blocked"));
            } else if (stats.getText().toString().startsWith("טוען")) {
                stats.setText("");
            }
        });
    }

    private void loadUnread() {
        Api.post("/chat/unread", new JSONObject(), r -> {
            if (chatBadge == null || !r.ok) return;
            int n = r.data.optInt("unreadCount");
            chatBadge.setText(n > 99 ? "99+" : String.valueOf(n));
            chatBadge.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        });
    }

    // ------------------------------------------------------------------ messages

    private void showLoading(String text) {
        list.removeAllViews();
        controls.clear();
        TextView t = sysNote(text);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = Ui.dp(this, 30);
        list.addView(t, lp);
    }

    /** v2 .sys-note: small yellow note in the middle. */
    private TextView sysNote(String text) {
        TextView t = Ui.text(this, text, 13.4f, Ui.WA_SYS_TEXT, 400);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        t.setBackground(bubbleBg(Ui.WA_SYS, Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8)));
        return t;
    }

    /** A rounded shape with the site's hairline shadow under it (box-shadow 0 1px .5px rgba(11,20,26,.13)). */
    private android.graphics.drawable.Drawable bubbleBg(int color, float tl, float tr, float br, float bl) {
        float[] radii = {tl, tl, tr, tr, br, br, bl, bl};
        android.graphics.drawable.GradientDrawable fill = new android.graphics.drawable.GradientDrawable();
        fill.setColor(color);
        fill.setCornerRadii(radii);
        android.graphics.drawable.GradientDrawable sh = new android.graphics.drawable.GradientDrawable();
        sh.setColor(Ui.dark ? 0x40000000 : 0x210B141A);
        sh.setCornerRadii(radii);
        return Ui.softShadow(fill, sh, this);
    }

    /** Reloads the first page. Silent refreshes skip while something is playing, like the site. */
    private void refresh(boolean silent) {
        if (loading || list == null) return;
        if (silent && Player.isPlaying()) return;
        loading = true;
        JSONObject b = new JSONObject();
        try {
            b.put("filesLimit", PAGE);
            b.put("filesFrom", 0);
            b.put("page", 1);
        } catch (Exception ignored) {
        }
        Api.post("/messages/list", b, r -> {
            loading = false;
            if (list == null) return;
            if (!r.ok) {
                if (items.isEmpty()) showLoading(r.error);
                else if (!silent) Toast.makeText(this, r.error, Toast.LENGTH_SHORT).show();
                return;
            }
            JSONArray arr = r.data.optJSONArray("messages");
            List<JSONObject> fresh = new ArrayList<>();
            if (arr != null) for (int i = 0; i < arr.length(); i++) fresh.add(arr.optJSONObject(i));
            StringBuilder hash = new StringBuilder();
            for (JSONObject m : fresh) hash.append(m.optString("name")).append('|');
            if (silent && hash.toString().equals(renderedHash)) {
                loadMessageStats(fresh);
                return;
            }
            boolean first = renderedHash.isEmpty();
            renderedHash = hash.toString();
            if (silent && page > 1 && !items.isEmpty()) {
                // older pages are loaded: keep them, put the new messages on top and drop deleted ones from the first page
                java.util.Set<String> freshIds = new java.util.HashSet<>();
                for (JSONObject m : fresh) freshIds.add(fileId(m));
                long oldestFresh = fresh.isEmpty() ? Long.MAX_VALUE : idNum(fresh.get(fresh.size() - 1));
                List<JSONObject> merged = new ArrayList<>(fresh);
                for (JSONObject m : items) {
                    if (freshIds.contains(fileId(m))) continue;
                    if (idNum(m) >= oldestFresh) continue; // was in the first page and is gone now
                    merged.add(m);
                }
                items.clear();
                items.addAll(merged);
            } else {
                page = 1;
                // the server pages the phone system's folder (recordings + their text files), so a page can hold fewer than PAGE
                noMore = fresh.size() < Math.min(PAGE, 10);
                items.clear();
                items.addAll(fresh);
            }
            render(first || !silent ? Scroll.BOTTOM : Scroll.KEEP_BOTTOM_IF_NEAR);
            if (!fresh.isEmpty()) {
                long newest = idNum(fresh.get(0));
                if (newest > Store.mark("feed")) Store.setMark("feed", newest);
            }
        });
    }

    private void loadMore() {
        if (loading || noMore) return;
        loading = true;
        if (moreBtn != null) moreBtn.setText("טוען הודעות קודמות…");
        JSONObject b = new JSONObject();
        try {
            b.put("filesLimit", PAGE);
            b.put("filesFrom", page * PAGE);
            b.put("page", page + 1);
        } catch (Exception ignored) {
        }
        Api.post("/messages/list", b, r -> {
            loading = false;
            if (!r.ok) {
                if (moreBtn != null) moreBtn.setText("שגיאה, נסו שוב");
                return;
            }
            JSONArray arr = r.data.optJSONArray("messages");
            int n = arr == null ? 0 : arr.length();
            java.util.Set<String> have = new java.util.HashSet<>();
            for (JSONObject m : items) have.add(fileId(m));
            for (int i = 0; i < n; i++) {
                JSONObject m = arr.optJSONObject(i);
                if (m != null && have.add(fileId(m))) items.add(m);
            }
            page++;
            noMore = n == 0;
            render(Scroll.KEEP_POSITION);
        });
    }

    private static String fileId(JSONObject m) {
        String name = m.optString("name");
        int dot = name.indexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static long idNum(JSONObject m) {
        try { return Long.parseLong(fileId(m)); } catch (Exception e) { return 0; }
    }

    /** How the list should scroll after rendering. */
    private enum Scroll { BOTTOM, KEEP_BOTTOM_IF_NEAR, KEEP_POSITION }

    /** Like WhatsApp: oldest at the top, newest at the bottom; "load older" at the top. */
    private void render(Scroll mode) {
        boolean nearBottom = scroll.getChildCount() > 0
                && scroll.getScrollY() + scroll.getHeight() >= list.getHeight() - Ui.dp(this, 120);
        int oldHeight = list.getHeight(), oldY = scroll.getScrollY();
        list.removeAllViews();
        controls.clear();
        if (items.isEmpty()) {
            showLoading(Store.user().optBoolean("canListen", true) ? "אין הודעות להצגה כרגע." : "ההאזנה להודעות לא פעילה בחשבון שלך.");
            return;
        }
        moreBtn = null;
        renderChips();
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.gravity = Gravity.CENTER_HORIZONTAL;
        olp.topMargin = Ui.dp(this, 6);
        olp.bottomMargin = Ui.dp(this, 4);
        if (!noMore) {
            // v2 .older-btn
            moreBtn = new Button(this);
            moreBtn.setAllCaps(false);
            moreBtn.setStateListAnimator(null);
            moreBtn.setText("טעינת הודעות קודמות");
            moreBtn.setTypeface(Ui.font(600));
            moreBtn.setTextSize(13.8f);
            moreBtn.setTextColor(Ui.GREEN);
            moreBtn.setMinHeight(0);
            moreBtn.setMinimumHeight(0);
            moreBtn.setPadding(Ui.dp(this, 16), Ui.dp(this, 7), Ui.dp(this, 16), Ui.dp(this, 7));
            moreBtn.setBackground(Ui.ripple(bubbleBg(Ui.WA_DAY, Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18))));
            moreBtn.setOnClickListener(v -> loadMore());
            list.addView(moreBtn, olp);
        } else {
            list.addView(sysNote("🔒 אלה כל ההודעות"), olp);
        }
        int shown = 0;
        String lastDate = null;
        for (int i = items.size() - 1; i >= 0; i--) {
            JSONObject m = items.get(i);
            if (!matches(m, filter)) continue;
            shown++;
            String mtime = m.optString("mtime", "");
            String date = mtime.contains(" ") ? mtime.substring(0, mtime.indexOf(' ')) : mtime;
            if (!date.equals(lastDate)) list.addView(divider(date));
            lastDate = date;
            list.addView(bubble(m));
        }
        if (shown == 0) {
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            elp.gravity = Gravity.CENTER_HORIZONTAL;
            elp.topMargin = Ui.dp(this, 10);
            list.addView(sysNote("unheard".equals(filter) ? "🎉 שמעת את כל ההודעות" : "אין הודעות כאן עדיין"), elp);
        }
        playerChanged();
        loadMessageStats(items);
        scroll.post(() -> {
            if (mode == Scroll.BOTTOM || (mode == Scroll.KEEP_BOTTOM_IF_NEAR && nearBottom)) scroll.fullScroll(View.FOCUS_DOWN);
            else scroll.scrollTo(0, oldY + (list.getHeight() - oldHeight));
        });
    }

    /** v2 .day: white chip with the day name. */
    private View divider(String date) {
        return Bubbles.bubble(this, false, null, 0, ChatPage.dayLabel(date), "", null, null, null, true);
    }

    /** v2 .stat-btn content: globe N | phone N (grey icons). */
    private CharSequence statsText(int web, int phone) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        appendIcon(sb, R.drawable.ic_globe);
        sb.append(" ").append(String.valueOf(web)).append("  |  ");
        sb.setSpan(new android.text.style.ForegroundColorSpan(Ui.withAlpha(Ui.WA_SUB, 0.45f)), sb.length() - 3, sb.length() - 2, 0);
        appendIcon(sb, R.drawable.ic_phone);
        sb.append(" ").append(String.valueOf(phone));
        return sb;
    }

    private void appendIcon(android.text.SpannableStringBuilder sb, int res) {
        android.graphics.drawable.Drawable d = getDrawable(res).mutate();
        d.setColorFilter(Ui.WA_SUB, PorterDuff.Mode.SRC_IN);
        int sz = Ui.dp(this, 11.5f);
        d.setBounds(0, 0, sz, sz);
        int st = sb.length();
        sb.append("\uFFFC");
        sb.setSpan(new android.text.style.ImageSpan(d, android.text.style.DynamicDrawableSpan.ALIGN_BASELINE), st, sb.length(), 0);
    }

    /** One voice message, built like the website's (v2) bubble: name · source · #id, avatar + play + wave, length · listens · time. */
    private View bubble(JSONObject m) {
        String id = fileId(m);
        boolean out = m.optBoolean("isOutgoing");
        boolean unheard = !out && !m.optBoolean("heardByMe");
        String sender = m.optString("valName", "מערכת");
        String fromWeb = m.optString("fromWebType", "");
        if ("false".equals(fromWeb)) fromWeb = "";
        int tail = Ui.dp(this, 8);
        boolean tailRight = !out;

        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(Ui.dp(this, 8) + (tailRight ? 0 : tail), Ui.dp(this, 6), Ui.dp(this, 8) + (tailRight ? tail : 0), Ui.dp(this, 5));
        b.setBackground(new Bubbles.TailBubble(out ? Ui.BUBBLE_OUT : Ui.BUBBLE_IN, Ui.dp(this, 8), tail, tailRight));

        // head: name (in its colour) · source icon · #id · menu
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(this, 2), 0, Ui.dp(this, 2), Ui.dp(this, 2));
        TextView name = Ui.oneLine(Ui.text(this, sender, 13.8f, Ui.colorFor(sender), 600));
        head.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        ImageView src = new ImageView(this);
        src.setImageResource("file".equals(fromWeb) ? R.drawable.ic_attach : !fromWeb.isEmpty() ? R.drawable.ic_mic : R.drawable.ic_phone);
        src.setColorFilter(Ui.WA_SUB, PorterDuff.Mode.SRC_IN);
        src.setContentDescription("file".equals(fromWeb) ? "הועלה כקובץ" : !fromWeb.isEmpty() ? "הוקלט באתר" : "הוקלט בטלפון");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(this, 12), Ui.dp(this, 12));
        slp.setMarginStart(Ui.dp(this, 6));
        head.addView(src, slp);
        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        String num = id.replaceFirst("^0+(?=\\d)", "");
        TextView idv = Ui.text(this, "#" + num, 11.5f, Ui.WA_SUB, 400);
        idv.setTypeface(android.graphics.Typeface.MONOSPACE);
        idv.setTextDirection(View.TEXT_DIRECTION_LTR);
        head.addView(idv);
        if (out || canDeleteAll()) {
            ImageView menu = new ImageView(this);
            menu.setImageResource(R.drawable.ic_chevron_down);
            menu.setColorFilter(Ui.withAlpha(Ui.WA_SUB, 0.65f), PorterDuff.Mode.SRC_IN);
            menu.setPadding(Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4), Ui.dp(this, 2));
            menu.setBackground(Ui.ripple(null));
            menu.setContentDescription("אפשרויות");
            menu.setOnClickListener(v -> {
                android.widget.PopupMenu pm = new android.widget.PopupMenu(this, v);
                pm.getMenu().add("מחיקת ההודעה");
                pm.setOnMenuItemClickListener(it -> { attemptDelete(m.optString("name"), id, v); return true; });
                pm.show();
            });
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 22));
            mlp.setMarginStart(Ui.dp(this, 4));
            head.addView(menu, mlp);
        }
        b.addView(head);

        // voice note: avatar with mic badge, play, wave
        LinearLayout vn = new LinearLayout(this);
        vn.setGravity(Gravity.CENTER_VERTICAL);
        vn.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
        FrameLayout side = new FrameLayout(this);
        TextView av = Ui.avatar(this, sender, 50);
        side.addView(av, new FrameLayout.LayoutParams(Ui.dp(this, 50), Ui.dp(this, 50), Gravity.CENTER));
        ImageView mic = new ImageView(this);
        mic.setImageResource(R.drawable.ic_mic);
        mic.setColorFilter(unheard || out ? Ui.GREEN : Ui.WA_BLUE, PorterDuff.Mode.SRC_IN);
        mic.setBackground(Ui.circle(out ? Ui.BUBBLE_OUT : Ui.BUBBLE_IN));
        mic.setPadding(Ui.dp(this, 1), Ui.dp(this, 1), Ui.dp(this, 1), Ui.dp(this, 1));
        side.addView(mic, new FrameLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18), Gravity.BOTTOM | Gravity.START));
        vn.addView(side, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)));
        Controls c = new Controls();
        c.outgoing = out;
        c.btn = new ImageView(this);
        c.btn.setImageResource(R.drawable.ic_play);
        c.btn.setColorFilter(unheard ? Ui.GREEN : Ui.WA_ICON, PorterDuff.Mode.SRC_IN);
        int pp = Ui.dp(this, 5);
        c.btn.setPadding(pp, pp, pp, pp);
        c.btn.setBackground(Ui.ripple(null));
        c.btn.setContentDescription("השמעה");
        c.btn.setOnClickListener(v -> {
            try { m.put("heardByMe", true); } catch (Exception ignored) { }
            Player.play(this, id, sender);
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36));
        plp.setMarginStart(Ui.dp(this, 10));
        plp.setMarginEnd(Ui.dp(this, 10));
        vn.addView(c.btn, plp);
        int doneColor = unheard || out ? (Ui.dark && out ? Ui.c("#b9f5d0") : Ui.GREEN) : Ui.WA_BLUE;
        c.seek = new WaveView(this, id, 34, out ? Ui.WA_WAVE_OUT : Ui.WA_WAVE, doneColor);
        c.seek.setOnSeek(pm -> {
            if (id.equals(Player.fileId) && Player.duration() > 0) Player.seekTo((int) ((long) Player.duration() * pm / 1000));
        });
        vn.addView(c.seek, new LinearLayout.LayoutParams(0, Ui.dp(this, 30), 1));
        b.addView(vn);
        controls.put(id, c);

        // foot: length · listens · time ✓✓
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        foot.setMinimumHeight(Ui.dp(this, 20));
        c.idle = m.optString("durationStr", "");
        c.cur = Ui.text(this, c.idle, 11.5f, Ui.WA_SUB, 400);
        c.cur.setTextDirection(View.TEXT_DIRECTION_LTR);
        c.cur.setMinWidth(Ui.dp(this, 34));
        c.cur.setFontFeatureSettings("tnum");
        foot.addView(c.cur);
        TextView st = Ui.text(this, "…", 11.5f, Ui.WA_SUB, 400);
        st.setTag("stats-" + id);
        st.setPadding(Ui.dp(this, 8), Ui.dp(this, 1), Ui.dp(this, 8), Ui.dp(this, 1));
        st.setBackground(Ui.round(0x1F7F7F7F, Ui.dp(this, 10)));
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.setMarginStart(Ui.dp(this, 8));
        foot.addView(st, stlp);
        foot.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        String mt = m.optString("mtime", "");
        TextView time = Ui.text(this, mt.contains(" ") ? mt.substring(mt.indexOf(' ') + 1, Math.min(mt.length(), mt.indexOf(' ') + 6)) : mt, 11.5f, Ui.WA_SUB, 400);
        time.setTextDirection(View.TEXT_DIRECTION_LTR);
        foot.addView(time);
        if (out) {
            ImageView ok = new ImageView(this);
            ok.setImageResource(R.drawable.ic_doublecheck);
            ok.setColorFilter(Ui.WA_SUB, PorterDuff.Mode.SRC_IN);
            ok.setTag("tick-" + id);
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(Ui.dp(this, 15), Ui.dp(this, 15));
            olp.setMarginStart(Ui.dp(this, 4));
            foot.addView(ok, olp);
        }
        b.addView(foot);

        // v2 .bub: max 78% (420), min 250; others on the right, mine on the left
        LinearLayout row = new LinearLayout(this);
        row.setGravity(out ? Gravity.END : Gravity.START);
        int screen = getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 20);
        int w = Math.max(Ui.dp(this, 250) + tail, Math.min((int) (screen * 0.78), Ui.dp(this, 420) + tail));
        row.addView(b, new LinearLayout.LayoutParams(Math.min(w, screen), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.setPadding(0, Ui.dp(this, 6), 0, 0);
        return row;
    }

    private boolean canDeleteAll() {
        JSONObject u = Store.user();
        return u.optBoolean("isAdmin") && (u.optString("adminPermissions").contains("all") || u.optString("adminPermissions").contains("delete_messages"));
    }

    /** Web and phone listens for each message, 5 at a time like the site. */
    private void loadMessageStats(List<JSONObject> msgs) {
        List<String> ids = new ArrayList<>();
        for (JSONObject m : msgs) ids.add(fileId(m));
        loadStatsBatch(ids, 0);
    }

    private void loadStatsBatch(List<String> ids, int from) {
        if (from >= ids.size() || list == null) return;
        int to = Math.min(ids.size(), from + 5);
        final int[] left = {to - from};
        for (int i = from; i < to; i++) {
            String id = ids.get(i);
            JSONObject b = new JSONObject();
            try { b.put("fileId", id); } catch (Exception ignored) { }
            Api.post("/messages/stats", b, r -> {
                TextView st = list == null ? null : list.findViewWithTag("stats-" + id);
                JSONObject s = r.data.optJSONObject("stats");
                if (st != null && r.ok && s != null) {
                    st.setText(statsText(s.optInt("webListens"), s.optInt("phoneListens")));
                    ImageView tk = list.findViewWithTag("tick-" + id);
                    if (tk != null && s.optInt("webListens") + s.optInt("phoneListens") > 0) tk.setColorFilter(Ui.WA_BLUE, PorterDuff.Mode.SRC_IN);
                }
                else if (st != null && st.getText().toString().startsWith("טוען")) st.setText("—");
                if (--left[0] == 0) loadStatsBatch(ids, to);
            });
        }
    }

    private void attemptDelete(String fileName, String id, View btn) {
        btn.setEnabled(false);
        JSONObject b = new JSONObject();
        try { b.put("fileName", fileName); } catch (Exception ignored) { }
        Api.post("/messages/check-delete", b, r -> {
            btn.setEnabled(true);
            if (!r.ok) {
                new AlertDialog.Builder(this).setTitle("פעולה נדחתה").setMessage(r.data.optString("message", r.error)).setPositiveButton("סגירה", null).show();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("מחיקת הודעה")
                    .setMessage("למחוק את ההודעה ID " + id + "? אי אפשר לשחזר.")
                    .setPositiveButton("מחיקה", (d, w) -> Api.post("/messages/delete", b, r2 -> {
                        Toast.makeText(this, r2.ok ? "ההודעה נמחקה" : r2.data.optString("message", r2.error), Toast.LENGTH_LONG).show();
                        if (r2.ok) {
                            if (id.equals(Player.fileId)) Player.stop();
                            refresh(false);
                        }
                    }))
                    .setNegativeButton("ביטול", null)
                    .show();
        });
    }

    // ------------------------------------------------------------------ player ↔ bubbles

    private final Player.Listener playerListener = this::playerChanged;

    private void playerChanged() {
        for (Map.Entry<String, Controls> e : controls.entrySet()) {
            Controls c = e.getValue();
            boolean active = e.getKey().equals(Player.fileId);
            boolean playing = active && Player.isPlaying();
            c.btn.setImageResource(playing || (active && Player.preparing) ? R.drawable.ic_pause : R.drawable.ic_play);
            if (active) {
                int d = Player.duration(), p = Player.position();
                c.seek.setProgress(d > 0 ? (int) ((long) p * 1000 / d) : 0);
                c.cur.setText(Player.preparing ? "טוען…" : Fmt.clock(p));
            } else if (c.seek.getProgress() != 0 || !c.cur.getText().toString().equals(c.idle)) {
                c.seek.setProgress(0);
                c.cur.setText(c.idle);
            }
        }
    }

    // ------------------------------------------------------------------ record / attach bar

    private enum RecState { IDLE, RECORDING, PAUSED, REVIEW, UPLOADING, SENT }

    private RecState recState = RecState.IDLE;
    private MediaRecorder recorder;
    private File recFile;
    private long recElapsed, recStartedAt;
    private TextView recTimer;
    private MediaPlayer preview;
    private int tzLeft;
    private final Runnable recTick = new Runnable() {
        @Override
        public void run() {
            if (recState != RecState.RECORDING || recTimer == null) return;
            long ms = recElapsed + System.currentTimeMillis() - recStartedAt;
            recTimer.setText(Fmt.clock((int) ms));
            if (ms >= 5 * 60_000) {
                stopForReview();
                return;
            }
            h.postDelayed(this, 250);
        }
    };
    private final Runnable tzTick = new Runnable() {
        @Override
        public void run() {
            if (recState != RecState.SENT) return;
            tzLeft--;
            if (tzLeft <= 0) {
                recState = RecState.IDLE;
                renderBottom();
                return;
            }
            if (recTimer != null) recTimer.setText(String.format(java.util.Locale.US, "%02d:%02d", tzLeft / 60, tzLeft % 60));
            h.postDelayed(this, 1000);
        }
    };

    private void renderBottom() {
        if (bottom == null) return;
        bottom.removeAllViews();
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        JSONObject f = Store.config().optJSONObject("features");
        boolean recordOn = (f == null || f.optBoolean("record", true)) && Store.user().optBoolean("canRecord", true);

        switch (recState) {
            case IDLE: {
                TextView status = Ui.oneLine(Ui.text(this, recordOn ? "הקלט או בחר קובץ להעלאה" : "ההקלטה לא פעילה בחשבון שלך", 15.2f, Ui.WA_SUB, 400));
                status.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 6), 0);
                status.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                LinearLayout pill = new LinearLayout(this);
                pill.setGravity(Gravity.CENTER_VERTICAL);
                pill.setBackground(new Bubbles.TailBubble(Ui.WA_SIDE, Ui.dp(this, 24), 0, false));
                pill.addView(status, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1));
                if (Store.user().optBoolean("canUpload")) {
                    ImageView attach = roundIcon(R.drawable.ic_attach, Ui.WA_ICON, 0, "בחירת קובץ מהמכשיר");
                    attach.setOnClickListener(v -> pickFile());
                    pill.addView(attach, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
                }
                row.addView(pill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                ImageView mic = roundIcon(R.drawable.ic_mic, Color.WHITE, Ui.GREEN, "הקלטת הודעה");
                mic.setElevation(Ui.dp(this, 1.5f));
                mic.setEnabled(recordOn);
                mic.setAlpha(recordOn ? 1f : 0.4f);
                mic.setOnClickListener(v -> startRecording());
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
                mlp.setMarginStart(Ui.dp(this, 8));
                row.addView(mic, mlp);
                bottom.addView(row);
                break;
            }
            case RECORDING:
            case PAUSED: {
                boolean paused = recState == RecState.PAUSED;
                ImageView cancel = roundIcon(R.drawable.ic_trash, Ui.c("#ef4444"), 0, "ביטול");
                cancel.setOnClickListener(v -> cancelRecording());
                row.addView(cancel, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
                View dot = new View(this);
                dot.setBackground(Ui.circle(paused ? Ui.META : Ui.c("#ef4444")));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(this, 10), Ui.dp(this, 10));
                dlp.setMarginStart(Ui.dp(this, 8));
                row.addView(dot, dlp);
                recTimer = Ui.text(this, Fmt.clock((int) recElapsed), 18, Ui.TEXT, 700);
                recTimer.setPaddingRelative(Ui.dp(this, 8), 0, 0, 0);
                row.addView(recTimer);
                row.addView(Ui.text(this, paused ? "  מושהה" : "  מקליט…", 14, Ui.TEXT3, 500), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                if (Build.VERSION.SDK_INT >= 24) {
                    ImageView pause = roundIcon(paused ? R.drawable.ic_mic : R.drawable.ic_pause, Ui.TEXT2, 0, paused ? "המשך הקלטה" : "השהיה");
                    pause.setOnClickListener(v -> togglePause());
                    row.addView(pause, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
                }
                ImageView stop = roundIcon(R.drawable.ic_check, Color.WHITE, Ui.GREEN, "סיום הקלטה");
                stop.setOnClickListener(v -> stopForReview());
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(this, 50), Ui.dp(this, 50));
                slp.setMarginStart(Ui.dp(this, 6));
                row.addView(stop, slp);
                bottom.addView(row);
                break;
            }
            case REVIEW: {
                ImageView cancel = roundIcon(R.drawable.ic_trash, Ui.c("#ef4444"), 0, "מחיקת ההקלטה");
                cancel.setOnClickListener(v -> cancelRecording());
                row.addView(cancel, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
                ImageView play = roundIcon(R.drawable.ic_play, Color.WHITE, Ui.GREEN, "השמעת ההקלטה");
                play.setOnClickListener(v -> togglePreview((ImageView) v));
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42));
                plp.setMarginStart(Ui.dp(this, 6));
                row.addView(play, plp);
                TextView info = Ui.text(this, "  הקלטה מוכנה · " + Fmt.clock((int) recElapsed), 14.5f, Ui.TEXT2, 500);
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                Button send = Ui.button(this, "שליחה", true);
                send.setTextSize(15);
                send.setMinHeight(Ui.dp(this, 44));
                send.setOnClickListener(v -> upload(recFile, "recording.m4a", "audio/mp4", "record"));
                row.addView(send, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 44)));
                bottom.addView(row);
                break;
            }
            case UPLOADING: {
                TextView t = Ui.text(this, "מעלה את ההודעה…", 15, Ui.TEXT2, 500);
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
                bottom.addView(t, Ui.wide());
                break;
            }
            case SENT: {
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
                LinearLayout top = new LinearLayout(this);
                top.setGravity(Gravity.CENTER_VERTICAL);
                top.addView(Ui.text(this, "✓ ההודעה הועלתה בהצלחה", 15.5f, Ui.PLAY_OUT, 700), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                recTimer = Ui.text(this, String.format(java.util.Locale.US, "%02d:%02d", tzLeft / 60, tzLeft % 60), 14, Ui.TEXT3, 700);
                top.addView(recTimer);
                box.addView(top);
                JSONObject ff = Store.config().optJSONObject("features");
                boolean tzOn = (ff == null || ff.optBoolean("tzintuk", true)) && Store.user().optBoolean("canTzintuk", true);
                LinearLayout btns = new LinearLayout(this);
                btns.setPadding(0, Ui.dp(this, 8), 0, 0);
                if (tzOn) {
                    Button tz = Ui.button(this, "📞 שלח צינתוק עכשיו", true);
                    tz.setTextSize(15);
                    tz.setOnClickListener(v -> sendTzintuk(tz));
                    btns.addView(tz, new LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1));
                    btns.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
                }
                Button close = Ui.button(this, "סגירה", false);
                close.setTextSize(15);
                close.setOnClickListener(v -> {
                    recState = RecState.IDLE;
                    renderBottom();
                });
                btns.addView(close, new LinearLayout.LayoutParams(tzOn ? ViewGroup.LayoutParams.WRAP_CONTENT : 0, Ui.dp(this, 46), tzOn ? 0 : 1));
                box.addView(btns);
                bottom.addView(box, Ui.wide());
                break;
            }
        }
    }

    private ImageView roundIcon(int icon, int tint, int bg, String label) {
        ImageView b = new ImageView(this);
        b.setImageResource(icon);
        b.setColorFilter(tint, PorterDuff.Mode.SRC_IN);
        int p = Ui.dp(this, 12);
        b.setPadding(p, p, p, p);
        b.setBackground(bg == 0 ? Ui.ripple(null) : Ui.ripple(Ui.circle(bg)));
        b.setContentDescription(label);
        return b;
    }

    private void startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        Player.stop();
        stopPreview();
        recFile = new File(getCacheDir(), "recording.m4a");
        try {
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(44100);
            recorder.setAudioEncodingBitRate(96000);
            recorder.setOutputFile(recFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
        } catch (Exception e) {
            releaseRecorder();
            Toast.makeText(this, "לא ניתן להתחיל הקלטה", Toast.LENGTH_SHORT).show();
            return;
        }
        recElapsed = 0;
        recStartedAt = System.currentTimeMillis();
        recState = RecState.RECORDING;
        renderBottom();
        h.post(recTick);
    }

    private void togglePause() {
        if (recorder == null || Build.VERSION.SDK_INT < 24) return;
        try {
            if (recState == RecState.RECORDING) {
                recorder.pause();
                recElapsed += System.currentTimeMillis() - recStartedAt;
                recState = RecState.PAUSED;
            } else {
                recorder.resume();
                recStartedAt = System.currentTimeMillis();
                recState = RecState.RECORDING;
                h.post(recTick);
            }
        } catch (Exception ignored) {
        }
        renderBottom();
    }

    private void stopForReview() {
        if (recState == RecState.RECORDING) recElapsed += System.currentTimeMillis() - recStartedAt;
        boolean ok = true;
        try {
            if (recorder != null) recorder.stop();
        } catch (Exception e) {
            ok = false;
        }
        releaseRecorder();
        h.removeCallbacks(recTick);
        if (!ok || recElapsed < 800) {
            Toast.makeText(this, "ההקלטה קצרה מדי", Toast.LENGTH_SHORT).show();
            recState = RecState.IDLE;
        } else {
            recState = RecState.REVIEW;
        }
        renderBottom();
    }

    private void cancelRecording() {
        h.removeCallbacks(recTick);
        h.removeCallbacks(tzTick);
        try {
            if (recorder != null) recorder.stop();
        } catch (Exception ignored) {
        }
        releaseRecorder();
        stopPreview();
        recState = RecState.IDLE;
        renderBottom();
    }

    private void releaseRecorder() {
        if (recorder != null) {
            try { recorder.release(); } catch (Exception ignored) { }
        }
        recorder = null;
    }

    private void togglePreview(ImageView btn) {
        if (preview != null) {
            stopPreview();
            btn.setImageResource(R.drawable.ic_play);
            return;
        }
        try {
            preview = new MediaPlayer();
            preview.setDataSource(recFile.getAbsolutePath());
            preview.setOnCompletionListener(p -> {
                stopPreview();
                btn.setImageResource(R.drawable.ic_play);
            });
            preview.prepare();
            preview.start();
            btn.setImageResource(R.drawable.ic_pause);
        } catch (Exception e) {
            stopPreview();
        }
    }

    private void stopPreview() {
        if (preview != null) {
            try { preview.release(); } catch (Exception ignored) { }
        }
        preview = null;
    }

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "בחירת קובץ שמע"), REQ_FILE);
        } catch (Exception e) {
            Toast.makeText(this, "לא נמצאה אפליקציה לבחירת קבצים", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != REQ_FILE || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = "file.mp3";
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = c.getString(idx);
            }
        } catch (Exception ignored) {
        }
        File f = new File(getCacheDir(), "upload.bin");
        try (InputStream in = getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
                if (total > 50L * 1024 * 1024) throw new Exception("too big");
            }
        } catch (Exception e) {
            Toast.makeText(this, "לא ניתן לקרוא את הקובץ", Toast.LENGTH_SHORT).show();
            return;
        }
        String mime = getContentResolver().getType(uri);
        String finalName = name;
        new AlertDialog.Builder(this)
                .setTitle("העלאת קובץ")
                .setMessage("להעלות את \"" + finalName + "\" למערכת?")
                .setPositiveButton("העלאה", (d, w) -> upload(f, finalName, mime == null ? "audio/mpeg" : mime, "file"))
                .setNegativeButton("ביטול", null)
                .show();
    }

    private void upload(File f, String name, String mime, String type) {
        stopPreview();
        recState = RecState.UPLOADING;
        renderBottom();
        Api.upload(f, name, mime, type, r -> {
            if (!r.ok) {
                Toast.makeText(this, r.error, Toast.LENGTH_LONG).show();
                recState = "record".equals(type) ? RecState.REVIEW : RecState.IDLE;
                renderBottom();
                return;
            }
            recState = RecState.SENT;
            tzLeft = 90;
            renderBottom();
            h.removeCallbacks(tzTick);
            h.postDelayed(tzTick, 1000);
            h.postDelayed(() -> refresh(false), 3000);
        });
    }

    private void sendTzintuk(Button b) {
        b.setEnabled(false);
        b.setText("שולח…");
        Api.post("/messages/tzintuk", new JSONObject(), r -> {
            h.removeCallbacks(tzTick);
            String msg = r.ok ? r.data.optString("message", "הצינתוק נשלח בהצלחה") : r.error;
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            recState = RecState.IDLE;
            renderBottom();
        });
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == REQ_MIC) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) startRecording();
            else Toast.makeText(this, "בלי הרשאת מיקרופון אי אפשר להקליט", Toast.LENGTH_LONG).show();
        }
    }
}
