package uk.smti.salamon;

import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

/** Profile, notifications, screen lock, version and update, sign out. */
public class SettingsPage extends Page {

    private LinearLayout col;

    public SettingsPage(android.app.Activity a) {
        super(a);
    }

    @Override
    protected View build() {
        ScrollView scroll = new ScrollView(a);
        col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(a, 16);
        col.setPadding(p, Ui.dp(a, 4), p, Ui.dp(a, 28));
        scroll.addView(col);
        fill();
        return scroll;
    }

    @Override
    public void onShow() {
        refresh();
    }

    public void refresh() {
        if (col != null) fill();
    }

    private void fill() {
        col.removeAllViews();
        JSONObject u = Store.user();
        JSONObject cfg = Store.config();

        // ---- profile ----
        // v2 settings hero: green gradient card, square avatar with a light ring
        LinearLayout prof = new LinearLayout(a);
        prof.setOrientation(LinearLayout.HORIZONTAL);
        prof.setGravity(Gravity.CENTER_VERTICAL);
        prof.setPadding(Ui.dp(a, 18), Ui.dp(a, 22), Ui.dp(a, 18), Ui.dp(a, 22));
        android.graphics.drawable.GradientDrawable hero = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TR_BL, new int[]{Ui.c("#16a34a"), Ui.c("#22c55e")});
        hero.setCornerRadius(Ui.dp(a, 28));
        prof.setBackground(hero);
        prof.setElevation(Ui.dp(a, 6));
        String name = u.optString("name", "");
        if ("לא מזוהה".equals(name)) name = "";
        String key = name.isEmpty() ? u.optString("phone", "?") : name;
        TextView av = Ui.text(a, Ui.initial(key), 26, Color.WHITE, 700);
        av.setGravity(Gravity.CENTER);
        av.setBackground(Ui.round(Ui.colorFor(key), Ui.dp(a, 20), 0x66FFFFFF, Ui.dp(a, 3)));
        prof.addView(av, new LinearLayout.LayoutParams(Ui.dp(a, 70), Ui.dp(a, 70)));
        LinearLayout pt = new LinearLayout(a);
        pt.setOrientation(LinearLayout.VERTICAL);
        pt.setPaddingRelative(Ui.dp(a, 16), 0, 0, 0);
        pt.addView(Ui.text(a, name.isEmpty() ? "החשבון שלי" : name, 20, Color.WHITE, 700));
        TextView ph = Ui.text(a, u.optString("phone", ""), 14.5f, 0xE6FFFFFF, 400);
        ph.setTextDirection(View.TEXT_DIRECTION_LTR);
        ph.setGravity(Gravity.START);
        pt.addView(ph);
        if (!u.optString("email").isEmpty()) {
            TextView em = Ui.text(a, u.optString("email"), 12.5f, Color.WHITE, 500);
            em.setPadding(Ui.dp(a, 10), Ui.dp(a, 3), Ui.dp(a, 10), Ui.dp(a, 3));
            em.setBackground(Ui.round(0x33FFFFFF, Ui.dp(a, 999)));
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            elp.topMargin = Ui.dp(a, 8);
            pt.addView(em, elp);
        }
        prof.addView(pt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        col.addView(prof, Ui.wide(a, 4, 16));

        // ---- notifications (v2: list rows with a coloured square icon, a line between rows) ----
        col.addView(section("התראות"));
        LinearLayout n = group();
        boolean allowed = Notifier.allowed(a);
        boolean server = cfg.optBoolean("pushConfigured");
        boolean token = !Store.pushToken().isEmpty();
        String state;
        int stateColor;
        if (!allowed) { state = "חסומות בטלפון · לחצו כדי לאפשר"; stateColor = Ui.BAD; }
        else if (server && token) { state = "פעיל · מגיעות גם כשהאפליקציה סגורה"; stateColor = Ui.GOOD; }
        else { state = "פעיל בבדיקה תקופתית (כל כרבע שעה)"; stateColor = Ui.WARN; }
        Runnable openSys = () -> {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName());
            try { a.startActivity(i); } catch (Exception ignored) { }
        };
        LinearLayout stRow = row(n, R.drawable.ic_bell, !allowed ? Ui.HUE_ROSE : Ui.HUE_GREEN, "מצב ההתראות", state, null, openSys);
        TextView stSub = stRow.findViewWithTag("sub");
        if (stSub != null) stSub.setTextColor(stateColor);
        row(n, R.drawable.ic_mic, Ui.HUE_TEAL, "הודעות קוליות חדשות", null, toggle("feed"), null);
        row(n, R.drawable.ic_chat, Ui.HUE_BLUE, "תשובות מהצוות בצ׳אט", null, toggle("chat"), null);
        row(n, R.drawable.ic_groups, Ui.HUE_VIOLET, "הודעות בקבוצות", null, toggle("groups"), null);
        final LinearLayout[] testRow = new LinearLayout[1];
        testRow[0] = row(n, R.drawable.ic_send, Ui.HUE_BLUE, "שליחת התראת בדיקה", "לבדוק שההתראות מגיעות לטלפון", null, () -> {
            testRow[0].setEnabled(false);
            Api.post("/app/test-push", new JSONObject(), r -> {
                testRow[0].setEnabled(true);
                Toast.makeText(a, r.ok ? "נשלחה. היא אמורה להופיע בעוד רגע." : r.error, Toast.LENGTH_LONG).show();
            });
        });
        row(n, R.drawable.ic_settings, Ui.HUE_SLATE, "הגדרות התראות בטלפון", "צליל, חלונית ותג על הסמל", null, openSys);
        col.addView(n, Ui.wide(a, 0, 18));

        // ---- when and how ----
        col.addView(section("מתי ואיך"));
        LinearLayout when = group();

        // mute for a while
        long mute = Store.muteUntil();
        boolean muted = mute > System.currentTimeMillis();
        row(when, R.drawable.ic_bell, muted ? Ui.HUE_ROSE : Ui.HUE_AMBER, muted ? "ההתראות מושתקות" : "השתקה זמנית",
                muted ? "עד " + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(new java.util.Date(mute)) + " · לחצו לביטול" : "לשעה, ל-8 שעות או עד הבוקר", null, () -> {
            if (Store.muteUntil() > System.currentTimeMillis()) {
                Store.setMuteUntil(0);
                fill();
                return;
            }
            String[] opts = {"שעה", "8 שעות", "עד הבוקר (07:00)", "24 שעות"};
            new AlertDialog.Builder(a).setTitle("להשתיק התראות ל…").setItems(opts, (d, which) -> {
                long now = System.currentTimeMillis(), until;
                if (which == 0) until = now + 3600_000L;
                else if (which == 1) until = now + 8 * 3600_000L;
                else if (which == 3) until = now + 24 * 3600_000L;
                else {
                    java.util.Calendar c = java.util.Calendar.getInstance();
                    c.set(java.util.Calendar.HOUR_OF_DAY, 7);
                    c.set(java.util.Calendar.MINUTE, 0);
                    c.set(java.util.Calendar.SECOND, 0);
                    if (c.getTimeInMillis() <= now) c.add(java.util.Calendar.DAY_OF_MONTH, 1);
                    until = c.getTimeInMillis();
                }
                Store.setMuteUntil(until);
                fill();
            }).show();
        });

        // quiet hours
        Switch qs = plainSwitch(Store.quietOn());
        qs.setOnCheckedChangeListener((b, on) -> {
            Store.setQuietOn(on);
            fill();
        });
        row(when, R.drawable.ic_moon, Ui.HUE_INDIGO, "שעות שקטות",
                Store.quietOn() ? "פעיל · " + hhmm(Store.quietFrom()) + " עד " + hhmm(Store.quietTo()) + " (בלי צליל)" : "כבוי · ההתראות מגיעות בכל שעה", qs, null);
        if (Store.quietOn()) {
            row(when, R.drawable.ic_moon, Ui.HUE_INDIGO, "מהשעה", null, value(hhmm(Store.quietFrom())),
                    () -> pickTime(Store.quietFrom(), m -> { Store.setQuiet(m, Store.quietTo()); fill(); }));
            row(when, R.drawable.ic_moon, Ui.HUE_INDIGO, "עד השעה", null, value(hhmm(Store.quietTo())),
                    () -> pickTime(Store.quietTo(), m -> { Store.setQuiet(Store.quietFrom(), m); fill(); }));
        }

        // sound
        String mode = Store.soundMode();
        String modeLabel = "vibrate".equals(mode) ? "רטט בלבד" : "silent".equals(mode) ? "שקט (בלי צליל ורטט)" : "צליל ורטט";
        row(when, R.drawable.ic_megaphone, Ui.HUE_VIOLET, "צליל ההתראות", modeLabel, null, () -> {
            String[] keys = {"sound", "vibrate", "silent"};
            String[] labels = {"צליל ורטט", "רטט בלבד", "שקט (בלי צליל ורטט)"};
            int cur = java.util.Arrays.asList(keys).indexOf(Store.soundMode());
            new AlertDialog.Builder(a).setTitle("צליל ההתראות").setSingleChoiceItems(labels, Math.max(0, cur), (d, which) -> {
                Store.setSoundMode(keys[which]);
                d.dismiss();
                fill();
            }).show();
        });

        // preview
        Switch ps = plainSwitch(Store.showPreview());
        ps.setOnCheckedChangeListener((b, on) -> {
            Store.setShowPreview(on);
            fill();
        });
        row(when, R.drawable.ic_lock, Ui.HUE_SLATE, "הצגת תוכן ההודעה",
                Store.showPreview() ? "רואים בהתראה מה נכתב" : "מוצג רק \"הודעה חדשה\" (פרטיות)", ps, null);

        // battery saver (the most common reason notifications are late)
        try {
            android.os.PowerManager pm = (android.os.PowerManager) a.getSystemService(android.content.Context.POWER_SERVICE);
            if (!pm.isIgnoringBatteryOptimizations(a.getPackageName())) {
                row(when, R.drawable.ic_bolt, Ui.HUE_ROSE, "חיסכון בסוללה מעכב התראות", "לחצו כדי לאשר לאפליקציה לקבל התראות תמיד בזמן", null, () -> {
                    try {
                        a.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:" + a.getPackageName())));
                    } catch (Exception e) {
                        try { a.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Exception ignored) { }
                    }
                });
            }
        } catch (Exception ignored) { }
        col.addView(when, Ui.wide(a, 0, 18));

        // ---- security ----
        col.addView(section("אבטחה"));
        LinearLayout sec = group();
        boolean forced = cfg.optBoolean("requireLock");
        Switch lock = plainSwitch(forced || Store.lockByUser());
        lock.setEnabled(!forced);
        lock.setOnCheckedChangeListener((b, on) -> {
            KeyguardManager km = a.getSystemService(KeyguardManager.class);
            if (on && (km == null || !km.isDeviceSecure())) {
                b.setChecked(false);
                Toast.makeText(a, "קודם צריך להגדיר נעילת מסך בטלפון", Toast.LENGTH_LONG).show();
                return;
            }
            Store.setLockByUser(on);
        });
        row(sec, R.drawable.ic_shield, Ui.HUE_GREEN, "נעילה בכניסה", forced ? "הופעלה על ידי הנהלת סלומון" : "טביעת אצבע או קוד הטלפון", lock, null);
        col.addView(sec, Ui.wide(a, 0, 18));

        // ---- management (managers only) ----
        if (Sync.isAdmin()) {
            col.addView(section("ניהול"));
            LinearLayout adm = group();
            row(adm, R.drawable.ic_headset, Ui.HUE_GREEN, "תמיכה · לקוחות", "לענות ללקוחות: הודעות, הקלטות וקבצים", null, () -> PageActivity.open(a, "support"));
            row(adm, R.drawable.ic_shield, Ui.HUE_GOLD, "מרכז השליטה", "לקוחות, מכשירים, שליחת התראות ושליטה מרחוק", null, () -> WebActivity.openAdmin(a));
            col.addView(adm, Ui.wide(a, 0, 18));
        }

        // ---- version ----
        col.addView(section("אפליקציה"));
        LinearLayout ver = group();
        int latestCode = cfg.optInt("latestVersionCode");
        String latestName = cfg.optString("latestVersionName", "");
        boolean newer = latestCode > BuildConfig.VERSION_CODE;
        LinearLayout vr = row(ver, R.drawable.ic_update, newer ? Ui.HUE_AMBER : Ui.HUE_BLUE, newer ? "יש גרסה חדשה: " + latestName : "גרסה " + BuildConfig.VERSION_NAME,
                newer ? "מותקנת " + BuildConfig.VERSION_NAME + " · לחצו לעדכון" : (latestName.isEmpty() ? "לחצו לבדיקת עדכונים" : "זו הגרסה העדכנית ✓"), null, () -> Updater.checkAndUpdate(a));
        if (newer) {
            TextView vs = vr.findViewWithTag("sub");
            if (vs != null) vs.setTextColor(Ui.WARN);
        }
        col.addView(ver, Ui.wide(a, 0, 18));

        // ---- sign out ----
        LinearLayout outG = group();
        LinearLayout outRow = row(outG, R.drawable.ic_logout, Ui.HUE_ROSE, "יציאה מהחשבון", null, null, () -> new AlertDialog.Builder(a)
                .setMessage("לצאת מהחשבון באפליקציה? ההתראות יפסיקו להגיע לטלפון הזה.")
                .setPositiveButton("יציאה", (d, w) -> logout())
                .setNegativeButton("ביטול", null)
                .show());
        TextView ot = outRow.findViewWithTag("title");
        if (ot != null) ot.setTextColor(Ui.BAD);
        col.addView(outG, Ui.wide(a, 0, 8));
        TextView foot = Ui.muted(a, "עכשיו סלומון · " + Build.MANUFACTURER + " " + Build.MODEL);
        foot.setGravity(Gravity.CENTER);
        col.addView(foot, Ui.wide(a, 8, 0));
    }

    /** v2 settings list: white rounded box, rows separated by hairlines. */
    private LinearLayout group() {
        LinearLayout g = new LinearLayout(a);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackground(Ui.round(Ui.CARD, Ui.dp(a, 22), Ui.LINE, Math.max(1, Ui.dp(a, 1))));
        g.setClipToOutline(true);
        return g;
    }

    /** One v2 settings row: coloured square icon, title (+ subtitle), and a switch / value / chevron at the end. */
    private LinearLayout row(LinearLayout group, int icon, int hue, String title, String sub, View end, Runnable onClick) {
        if (group.getChildCount() > 0) {
            View line = new View(a);
            line.setBackgroundColor(Ui.LINE);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(a, 1)));
            group.addView(line, llp);
        }
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(Ui.dp(a, 68));
        r.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12));
        r.addView(Ui.iconTile(a, icon, hue, 36), new LinearLayout.LayoutParams(Ui.dp(a, 36), Ui.dp(a, 36)));
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPaddingRelative(Ui.dp(a, 14), 0, Ui.dp(a, 8), 0);
        TextView tt = Ui.text(a, title, 15.5f, Ui.TEXT, 600);
        tt.setTag("title");
        t.addView(tt);
        if (sub != null && !sub.isEmpty()) {
            TextView st = Ui.text(a, sub, 13, Ui.TEXT3, 400);
            st.setTag("sub");
            t.addView(st);
        }
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (end != null) r.addView(end);
        if (onClick != null) {
            if (end == null) {
                ImageView ch = new ImageView(a);
                ch.setImageResource(R.drawable.ic_chevron_left);
                ch.setColorFilter(Ui.TEXT3, android.graphics.PorterDuff.Mode.SRC_IN);
                r.addView(ch, new LinearLayout.LayoutParams(Ui.dp(a, 13), Ui.dp(a, 13)));
            }
            r.setBackground(Ui.pressed(null));
            r.setOnClickListener(v -> onClick.run());
        }
        group.addView(r);
        return r;
    }

    private TextView value(String v) {
        TextView t = Ui.text(a, v, 15, Ui.TEXT3, 500);
        t.setTextDirection(View.TEXT_DIRECTION_LTR);
        t.setPaddingRelative(0, 0, Ui.dp(a, 4), 0);
        return t;
    }

    private Switch plainSwitch(boolean checked) {
        Switch s = new Switch(a);
        s.setChecked(checked);
        return s;
    }

    private TextView section(String s) {
        TextView t = Ui.text(a, s, 13.5f, Ui.TEXT3, 600);
        t.setPaddingRelative(Ui.dp(a, 18), 0, 0, Ui.dp(a, 8));
        return t;
    }

    private Switch sw(String label, boolean checked) {
        Switch s = new Switch(a);
        s.setText(label);
        s.setTextSize(15.5f);
        s.setTypeface(Ui.font(500));
        s.setTextColor(Ui.TEXT);
        s.setChecked(checked);
        s.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 10));
        return s;
    }

    private Switch toggle(String kind) {
        Switch s = plainSwitch(Store.notify(kind));
        s.setOnCheckedChangeListener((b, on) -> {
            Store.setNotify(kind, on);
            Sync.heartbeat(a, false, null);
        });
        return s;
    }

    private static String hhmm(int minutes) {
        return String.format(java.util.Locale.US, "%02d:%02d", minutes / 60, minutes % 60);
    }

    private void pickTime(int minutes, java.util.function.IntConsumer done) {
        new android.app.TimePickerDialog(a, (tp, h, m) -> done.accept(h * 60 + m), minutes / 60, minutes % 60, true).show();
    }

    private void logout() {
        JSONObject b = new JSONObject();
        try { b.put("pushToken", Store.pushToken()); } catch (Exception ignored) { }
        Api.post("/app/logout", b, null);
        Player.stop();
        Store.clearSession();
        a.startActivity(new Intent(a, LoginActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK));
        a.finish();
    }
}
