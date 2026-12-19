package uk.smti.salamon;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** The manager's support inbox: every customer conversation, like WhatsApp's chat list. */
public class SupportInboxPage extends Page {

    private static final int FILTER_ALL = 0, FILTER_UNREAD = 1, FILTER_ARCHIVE = 2;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable poll = () -> {
        load();
        schedule();
    };
    private final List<JSONObject> all = new ArrayList<>(), shown = new ArrayList<>();
    private int filter = FILTER_ALL;
    private String query = "";
    private ListView listView;
    private TextView empty;
    private final TextView[] chips = new TextView[3];
    private Adapter adapter;

    public SupportInboxPage(Activity a) {
        super(a);
    }

    @Override
    protected View build() {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(Ui.BG);

        // search
        LinearLayout search = new LinearLayout(a);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setBackground(Ui.round(Ui.dark ? Ui.c("#202c33") : Ui.c("#f0f2f5"), Ui.dp(a, 24)));
        search.setPadding(Ui.dp(a, 14), 0, Ui.dp(a, 6), 0);
        ImageView si = new ImageView(a);
        si.setImageResource(R.drawable.ic_search);
        si.setColorFilter(Ui.TEXT3, PorterDuff.Mode.SRC_IN);
        search.addView(si, new LinearLayout.LayoutParams(Ui.dp(a, 20), Ui.dp(a, 20)));
        EditText q = new EditText(a);
        q.setHint("חיפוש לקוח, טלפון או הודעה");
        q.setHintTextColor(Ui.TEXT3);
        q.setTextColor(Ui.TEXT);
        q.setTextSize(15);
        q.setTypeface(Ui.font(400));
        q.setSingleLine(true);
        q.setInputType(InputType.TYPE_CLASS_TEXT);
        q.setBackground(null);
        q.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
        q.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) { }
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) { }

            @Override
            public void afterTextChanged(Editable s) {
                query = s.toString().trim().toLowerCase();
                apply();
            }
        });
        search.addView(q, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams sp = Ui.wide(a, 10, 6);
        sp.leftMargin = sp.rightMargin = Ui.dp(a, 12);
        col.addView(search, sp);

        // filter chips: all / unread / archive
        LinearLayout chipRow = new LinearLayout(a);
        chipRow.setPadding(Ui.dp(a, 12), Ui.dp(a, 2), Ui.dp(a, 12), Ui.dp(a, 8));
        String[] names = {"הכל", "לא נקראו", "ארכיון"};
        for (int i = 0; i < 3; i++) {
            final int f = i;
            TextView c = Ui.text(a, names[i], 13.5f, Ui.TEXT2, 600);
            c.setPadding(Ui.dp(a, 14), Ui.dp(a, 6), Ui.dp(a, 14), Ui.dp(a, 6));
            c.setOnClickListener(v -> {
                filter = f;
                paintChips();
                apply();
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.setMarginEnd(Ui.dp(a, 8));
            chipRow.addView(c, cp);
            chips[i] = c;
        }
        paintChips();
        col.addView(chipRow);

        FrameLayout box = new FrameLayout(a);
        listView = new ListView(a);
        listView.setDivider(null);
        listView.setSelector(android.R.color.transparent);
        adapter = new Adapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((p, v, pos, id) -> open(shown.get(pos)));
        listView.setOnItemLongClickListener((p, v, pos, id) -> {
            menu(shown.get(pos));
            return true;
        });
        box.addView(listView);
        empty = Ui.muted(a, "טוען שיחות…");
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(Ui.dp(a, 24), Ui.dp(a, 60), Ui.dp(a, 24), 0);
        box.addView(empty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return col;
    }

    private void paintChips() {
        for (int i = 0; i < 3; i++) {
            boolean on = i == filter;
            chips[i].setTextColor(on ? (Ui.dark ? Ui.c("#d9fdd3") : Ui.blend(Ui.ACCENT, Color.BLACK, 0.12f)) : Ui.TEXT2);
            chips[i].setBackground(Ui.round(on ? (Ui.dark ? Ui.c("#0a332c") : Ui.c("#d9fdd3")) : (Ui.dark ? Ui.c("#202c33") : Ui.c("#f0f2f5")), Ui.dp(a, 999)));
        }
    }

    @Override
    public void onShow() {
        load();
        schedule();
    }

    @Override
    public void onHide() {
        h.removeCallbacks(poll);
    }

    private void schedule() {
        h.removeCallbacks(poll);
        h.postDelayed(poll, 6000);
    }

    private void load() {
        AdminApi.post("/admin/chat/conversations", new JSONObject(), r -> {
            if (!r.ok) {
                if (all.isEmpty()) {
                    empty.setText(r.error == null ? "אין חיבור לאינטרנט" : r.error);
                    empty.setVisibility(View.VISIBLE);
                }
                return;
            }
            JSONArray arr = r.data.optJSONArray("conversations");
            all.clear();
            for (int i = 0; arr != null && i < arr.length(); i++) all.add(arr.optJSONObject(i));
            apply();
        });
    }

    private void apply() {
        shown.clear();
        int unreadTotal = 0;
        for (JSONObject c : all) {
            boolean archived = c.optBoolean("archived");
            int unread = c.optInt("unread_count");
            if (!archived) unreadTotal += unread > 0 ? 1 : 0;
            if (filter == FILTER_ARCHIVE ? !archived : archived && unread == 0) continue;
            if (filter == FILTER_UNREAD && unread == 0) continue;
            if (!query.isEmpty()) {
                String hay = (c.optString("user_name") + " " + c.optString("user_phone") + " " + c.optString("note") + " "
                        + c.optJSONObject("last_message").optString("text")).toLowerCase();
                if (!hay.contains(query)) continue;
            }
            shown.add(c);
        }
        chips[FILTER_UNREAD].setText(unreadTotal > 0 ? "לא נקראו · " + unreadTotal : "לא נקראו");
        adapter.notifyDataSetChanged();
        if (shown.isEmpty()) {
            empty.setText(!query.isEmpty() ? "לא נמצאו שיחות" : filter == FILTER_UNREAD ? "אין הודעות שלא נקראו 🎉" : filter == FILTER_ARCHIVE ? "הארכיון ריק" : "אין עדיין שיחות");
            empty.setVisibility(View.VISIBLE);
        } else empty.setVisibility(View.GONE);
    }

    private void open(JSONObject c) {
        PageActivity.openSupportChat(a, c.optString("user_phone"), c.optString("user_name"));
        try { c.put("unread_count", 0); } catch (Exception ignored) { }
        adapter.notifyDataSetChanged();
    }

    /** Long press: pin, archive, mark unread. */
    private void menu(JSONObject c) {
        String phone = c.optString("user_phone");
        boolean pinned = c.optBoolean("pinned"), archived = c.optBoolean("archived");
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        android.app.Dialog[] d = new android.app.Dialog[1];
        row(box, d, R.drawable.ic_pin, Ui.HUE_AMBER, pinned ? "ביטול הצמדה" : "הצמדה למעלה", () -> meta(phone, "pinned", !pinned));
        row(box, d, R.drawable.ic_file, Ui.HUE_SLATE, archived ? "הוצאה מהארכיון" : "העברה לארכיון", () -> meta(phone, "archived", !archived));
        row(box, d, R.drawable.ic_chat, Ui.HUE_GREEN, "סימון כלא נקרא", () -> {
            JSONObject b = new JSONObject();
            try { b.put("targetPhone", phone); } catch (Exception ignored) { }
            AdminApi.post("/admin/chat/unread", b, r -> {
                if (!r.ok) Toast.makeText(a, r.error, Toast.LENGTH_SHORT).show();
                load();
            });
        });
        row(box, d, R.drawable.ic_phone, Ui.HUE_BLUE, "התקשרות · " + phone, () -> {
            try { a.startActivity(new android.content.Intent(android.content.Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + phone))); } catch (Exception ignored) { }
        });
        d[0] = Ui.sheet(a, c.optString("user_name", phone), box);
        d[0].show();
    }

    private void row(LinearLayout box, android.app.Dialog[] d, int icon, int hue, String title, Runnable run) {
        LinearLayout r = Ui.iconRow(a, icon, hue, title, null);
        r.setOnClickListener(v -> {
            if (d[0] != null) d[0].dismiss();
            run.run();
        });
        box.addView(r, Ui.wide());
    }

    private void meta(String phone, String field, boolean on) {
        JSONObject b = new JSONObject();
        try {
            b.put("targetPhone", phone);
            b.put(field, on);
        } catch (Exception ignored) { }
        AdminApi.post("/admin/chat/meta", b, r -> {
            if (!r.ok) Toast.makeText(a, r.error, Toast.LENGTH_SHORT).show();
            load();
        });
    }

    // ------------------------------------------------------------------ rows

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            Holder hd = convert != null ? (Holder) convert.getTag() : new Holder();
            if (convert == null) convert = hd.root;
            hd.bind(shown.get(i));
            return convert;
        }
    }

    private final class Holder {
        final LinearLayout root = new LinearLayout(a);
        final FrameLayout avatarBox = new FrameLayout(a);
        final View dot = new View(a);
        final TextView name, time, preview, badge;
        final ImageView pin = new ImageView(a);

        Holder() {
            root.setTag(this);
            root.setGravity(Gravity.CENTER_VERTICAL);
            root.setPadding(Ui.dp(a, 14), Ui.dp(a, 10), Ui.dp(a, 14), Ui.dp(a, 10));
            root.setBackground(Ui.ripple(null));
            root.addView(avatarBox, new LinearLayout.LayoutParams(Ui.dp(a, 50), Ui.dp(a, 50)));
            dot.setBackground(Ui.round(Ui.c("#25d366"), Ui.dp(a, 8), Ui.BG, Ui.dp(a, 2)));

            LinearLayout mid = new LinearLayout(a);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setPaddingRelative(Ui.dp(a, 12), 0, 0, 0);
            LinearLayout top = new LinearLayout(a);
            top.setGravity(Gravity.CENTER_VERTICAL);
            name = Ui.oneLine(Ui.text(a, "", 16, Ui.TEXT, 600));
            top.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            time = Ui.text(a, "", 12, Ui.TEXT3, 400);
            top.addView(time);
            mid.addView(top);
            LinearLayout bottom = new LinearLayout(a);
            bottom.setGravity(Gravity.CENTER_VERTICAL);
            preview = Ui.oneLine(Ui.text(a, "", 14, Ui.TEXT3, 400));
            bottom.addView(preview, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            pin.setImageResource(R.drawable.ic_pin);
            pin.setColorFilter(Ui.TEXT3, PorterDuff.Mode.SRC_IN);
            bottom.addView(pin, new LinearLayout.LayoutParams(Ui.dp(a, 16), Ui.dp(a, 16)));
            badge = Ui.text(a, "", 12, Color.WHITE, 700);
            badge.setGravity(Gravity.CENTER);
            badge.setMinWidth(Ui.dp(a, 22));
            badge.setPadding(Ui.dp(a, 6), Ui.dp(a, 1), Ui.dp(a, 6), Ui.dp(a, 1));
            badge.setBackground(Ui.round(Ui.c("#25d366"), Ui.dp(a, 999)));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(a, 22));
            bp.setMarginStart(Ui.dp(a, 6));
            bottom.addView(badge, bp);
            LinearLayout.LayoutParams blp = Ui.wide();
            blp.topMargin = Ui.dp(a, 3);
            mid.addView(bottom, blp);
            root.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }

        void bind(JSONObject c) {
            String nm = c.optString("user_name");
            String phone = c.optString("user_phone");
            if (nm.isEmpty() || nm.equals("משתמש לא מזוהה")) nm = phone;
            avatarBox.removeAllViews();
            avatarBox.addView(Ui.avatar(a, nm, 50), new FrameLayout.LayoutParams(Ui.dp(a, 50), Ui.dp(a, 50)));
            if (c.optBoolean("online")) {
                FrameLayout.LayoutParams dp = new FrameLayout.LayoutParams(Ui.dp(a, 14), Ui.dp(a, 14), Gravity.BOTTOM | Gravity.START);
                avatarBox.addView(dot, dp);
            }
            name.setText(nm);
            int unread = c.optInt("unread_count");
            time.setText(shortWhen(c.optString("last_message_time")));
            time.setTextColor(unread > 0 ? Ui.c("#1fa855") : Ui.TEXT3);
            JSONObject last = c.optJSONObject("last_message");
            if (c.optBoolean("typing")) {
                preview.setText("מקליד/ה…");
                preview.setTextColor(Ui.c("#1fa855"));
            } else {
                String t = last == null ? "" : last.optString("text");
                boolean mine = last != null && "admin".equals(last.optString("sender"));
                preview.setText((mine ? "✓ " : "") + (t.isEmpty() ? " " : t));
                preview.setTextColor(unread > 0 ? Ui.TEXT : Ui.TEXT3);
            }
            pin.setVisibility(c.optBoolean("pinned") ? View.VISIBLE : View.GONE);
            badge.setVisibility(unread > 0 ? View.VISIBLE : View.GONE);
            badge.setText(unread > 99 ? "99+" : String.valueOf(unread));
            name.setTypeface(Ui.font(unread > 0 ? 700 : 600));
        }
    }

    /** "14:30" today, "אתמול", or a date — like the chat list in WhatsApp. */
    static String shortWhen(String s) {
        String w = Fmt.when(s);
        if (w.startsWith("היום ")) return w.substring(5);
        if (w.startsWith("אתמול")) return "אתמול";
        int sp = w.indexOf(' ');
        return sp > 0 && w.indexOf('/') > 0 ? w.substring(0, sp) : w;
    }
}
