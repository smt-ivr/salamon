package uk.smti.salamon;

import android.content.Context;
import android.content.Intent;
import android.graphics.PorterDuff;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A secondary screen with a back arrow: chat with management, groups, settings. */
public class PageActivity extends BaseActivity {

    public static final String EXTRA_PAGE = "page";
    public static final String EXTRA_GROUP = "group";

    private Page page;
    /** Status line under the title (the chat shows "typing…" here). */
    public TextView subtitle;
    private static PageActivity current;
    private static boolean foreground;
    private String kind;

    public static void open(Context ctx, String kind) {
        ctx.startActivity(new Intent(ctx, PageActivity.class).putExtra(EXTRA_PAGE, kind));
    }

    public static final String EXTRA_PHONE = "phone", EXTRA_NAME = "name";

    /** The manager's conversation with one customer (native, with recording, camera and files). */
    public static void openSupportChat(Context ctx, String phone, String name) {
        Intent i = new Intent(ctx, SupportChatActivity.class).putExtra(EXTRA_PAGE, "support_chat").putExtra(EXTRA_PHONE, phone).putExtra(EXTRA_NAME, name);
        if (!(ctx instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    /** Is this screen (and group) open right now? Then a push for it is not shown. */
    public static boolean isShowing(String type, String groupId) {
        PageActivity p = current;
        if (p == null || !foreground) return false;
        if ("chat".equals(type)) return "chat".equals(p.kind);
        if ("admin_chat".equals(type)) return ("support_chat".equals(p.kind) && p.page instanceof ChatPage && groupId != null && groupId.equals(((ChatPage) p.page).peer()));
        if ("group".equals(type)) return "groups".equals(p.kind) && p.page instanceof GroupsPage && ((GroupsPage) p.page).isOpen(groupId);
        return false;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        current = this;
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        kind = getIntent().getStringExtra(EXTRA_PAGE);
        if (kind == null) kind = "settings";
        String title;
        switch (kind) {
            case "chat": page = new ChatPage(this); title = "צ׳אט עם ההנהלה"; break;
            case "groups": page = new GroupsPage(this); title = "קבוצות"; break;
            case "members": page = new MembersPage(this); title = "משתתפים"; break;
            case "support": page = new SupportInboxPage(this); title = "תמיכה · לקוחות"; break;
            case "support_chat": {
                String ph = getIntent().getStringExtra(EXTRA_PHONE), nm = getIntent().getStringExtra(EXTRA_NAME);
                if (nm == null || nm.isEmpty() || "משתמש לא מזוהה".equals(nm)) nm = ph;
                page = new ChatPage(this, ph, nm);
                title = nm;
                break;
            }
            default: page = new SettingsPage(this); title = "הגדרות"; break;
        }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        if ("settings".equals(kind) || "members".equals(kind) || "support".equals(kind)) col.setBackgroundColor(Ui.BG);
        else col.setBackground(Bubbles.wallpaper(this));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(Ui.headerBg(this));
        bar.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 16), 0);
        bar.setElevation(Ui.dp(this, 2));
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_back);
        back.setColorFilter(Ui.WA_ICON, PorterDuff.Mode.SRC_IN);
        back.setRotationY(180);
        int p = Ui.dp(this, 12);
        back.setPadding(p, p, p, p);
        back.setBackground(Ui.ripple(null));
        back.setContentDescription("חזרה");
        back.setOnClickListener(v -> onBackPressed());
        bar.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        if ("chat".equals(kind) || "support_chat".equals(kind)) {
            // like a WhatsApp conversation header: picture, name, status line
            boolean sup = "support_chat".equals(kind);
            bar.addView(Ui.avatar(this, sup ? title : "צוות סלומון", 40));
            LinearLayout tt = new LinearLayout(this);
            tt.setOrientation(LinearLayout.VERTICAL);
            tt.setPaddingRelative(Ui.dp(this, 10), 0, 0, 0);
            tt.addView(Ui.oneLine(Ui.text(this, sup ? title : "צוות עכשיו סלומון", 16, Ui.WA_TEXT, 500)));
            subtitle = Ui.oneLine(Ui.text(this, sup ? "" : "בדרך כלל עונים תוך זמן קצר", 12.8f, Ui.WA_SUB, 400));
            tt.addView(subtitle);
            bar.addView(tt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (sup) {
                String ph = getIntent().getStringExtra(EXTRA_PHONE);
                ImageView call = new ImageView(this);
                call.setImageResource(R.drawable.ic_phone);
                call.setColorFilter(Ui.WA_ICON, PorterDuff.Mode.SRC_IN);
                call.setPadding(p, p, p, p);
                call.setBackground(Ui.ripple(null));
                call.setContentDescription("התקשרות ללקוח");
                call.setOnClickListener(v -> { try { startActivity(new Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + ph))); } catch (Exception ignored) { } });
                bar.addView(call, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
            }
        } else {
            TextView t = Ui.text(this, title, 17, Ui.WA_TEXT, 500);
            bar.addView(t);
        }
        col.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 60)));

        FrameLayout content = new FrameLayout(this);
        content.addView(page.view());
        col.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(col);

        String g = getIntent().getStringExtra(EXTRA_GROUP);
        if (g != null && page instanceof GroupsPage) ((GroupsPage) page).openGroup(g, null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String g = intent.getStringExtra(EXTRA_GROUP);
        if (g != null && page instanceof GroupsPage) ((GroupsPage) page).openGroup(g, null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        current = this;
        foreground = true;
        page.onShow();
    }

    @Override
    protected void onPause() {
        super.onPause();
        foreground = false;
        page.onHide();
    }

    @Override
    protected void onDestroy() {
        if (current == this) current = null;
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (!page.onBack()) finish();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        page.onActivityResult(code, result, data);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (page instanceof SettingsPage) ((SettingsPage) page).refresh();
        page.onPermissionResult(code, res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED);
    }
}
