package uk.smti.salamon;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Updates the app from inside the app: downloads the new APK from smti.uk and hands it to
 * Android's installer (the user taps "Update" once). Uses PackageInstaller, no file sharing needed.
 */
public final class Updater {

    public interface Progress {
        void update(int percent, String status);
    }

    public static final String URL = "https://smti.uk/salamon/app/download";
    private static boolean running;

    private Updater() {
    }

    /** Android 8+: the user must allow this app to install updates (once). */
    public static boolean canInstall(Context ctx) {
        return Build.VERSION.SDK_INT < 26 || ctx.getPackageManager().canRequestPackageInstalls();
    }

    public static void openInstallPermission(Activity a) {
        if (Build.VERSION.SDK_INT >= 26) {
            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
            Toast.makeText(a, "אשרו \"התרה ממקור זה\" וחזרו לאפליקציה", Toast.LENGTH_LONG).show();
        }
    }

    public static void start(Activity a, Progress p) {
        if (running) return;
        if (!canInstall(a)) {
            openInstallPermission(a);
            p.update(-1, "צריך לאשר התקנת עדכונים, ואז ללחוץ שוב");
            return;
        }
        running = true;
        Handler ui = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            HttpURLConnection c = null;
            PackageInstaller.Session session = null;
            try {
                c = (HttpURLConnection) new URL(URL).openConnection();
                c.setRequestProperty("User-Agent", Api.userAgent());
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                int total = c.getContentLength();
                PackageInstaller installer = a.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(a.getPackageName());
                int id = installer.createSession(params);
                session = installer.openSession(id);
                long done = 0;
                try (InputStream in = c.getInputStream(); OutputStream out = session.openWrite("salamon.apk", 0, total > 0 ? total : -1)) {
                    byte[] buf = new byte[65536];
                    int n, lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) (done * 100 / total) : -1;
                        if (pct != lastPct) {
                            lastPct = pct;
                            final int fp = pct;
                            ui.post(() -> p.update(fp, fp >= 0 ? "מוריד… " + fp + "%" : "מוריד…"));
                        }
                    }
                    session.fsync(out);
                }
                Intent done2 = new Intent(a, InstallReceiver.class);
                PendingIntent pi = PendingIntent.getBroadcast(a, id, done2,
                        PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
                session.commit(pi.getIntentSender());
                session.close();
                ui.post(() -> p.update(100, "פותח את ההתקנה…"));
            } catch (Exception e) {
                if (session != null) session.abandon();
                ui.post(() -> p.update(-1, "העדכון נכשל. נסו \"הורדה לטלפון\" למטה."));
            } finally {
                if (c != null) c.disconnect();
                running = false;
            }
        }).start();
    }

    /**
     * The update button: first asks the server which version is current. Up to date = just says so
     * (nothing is downloaded); otherwise offers the new version and installs it inside the app.
     */
    public static void checkAndUpdate(Activity a) {
        android.app.ProgressDialog wait = new android.app.ProgressDialog(a);
        wait.setMessage("בודק אם יש גרסה חדשה…");
        wait.setCancelable(true);
        wait.show();
        Api.get("/app/info", r -> {
            try { wait.dismiss(); } catch (Exception ignored) { }
            if (a.isFinishing()) return;
            int latest = r.data.optInt("versionCode", 0);
            String name = r.data.optString("version", "");
            if (!r.ok || latest == 0) {
                Toast.makeText(a, "לא הצלחתי לבדוק כרגע. נסו שוב בעוד רגע.", Toast.LENGTH_SHORT).show();
                return;
            }
            if (latest <= BuildConfig.VERSION_CODE) {
                new android.app.AlertDialog.Builder(a)
                        .setTitle("האפליקציה מעודכנת ✓")
                        .setMessage("מותקנת הגרסה האחרונה (" + BuildConfig.VERSION_NAME + "). אין צורך להוריד שוב.")
                        .setPositiveButton("מצוין", null)
                        .setNeutralButton("הורדה מחדש לטלפון", (d, w) -> downloadToPhone(a))
                        .show();
                return;
            }
            new android.app.AlertDialog.Builder(a)
                    .setTitle("יש גרסה חדשה" + (name.isEmpty() ? "" : " · " + name))
                    .setMessage("הגרסה שלך: " + BuildConfig.VERSION_NAME + ". העדכון מותקן מתוך האפליקציה, בלי לחפש קבצים.")
                    .setPositiveButton("לעדכן עכשיו", (d, w) -> showDialog(a))
                    .setNeutralButton("הורדה לטלפון", (d, w) -> downloadToPhone(a))
                    .setNegativeButton("אחר כך", null)
                    .show();
        });
    }

    /**
     * Plan B when the update inside the app does not work on a phone: downloads the APK into the phone's
     * Downloads (with a notification), then opens Android's installer. The file stays there and can
     * also be opened from the notification or from the Downloads folder.
     */
    public static void downloadToPhone(Activity a) {
        if (!canInstall(a)) {
            openInstallPermission(a);
            return;
        }
        try {
            android.app.DownloadManager dm = (android.app.DownloadManager) a.getSystemService(Context.DOWNLOAD_SERVICE);
            android.app.DownloadManager.Request r = new android.app.DownloadManager.Request(Uri.parse(URL));
            r.addRequestHeader("User-Agent", Api.userAgent());
            r.setTitle("עכשיו סלומון · גרסה חדשה");
            r.setDescription("לחצו כדי להתקין");
            r.setMimeType("application/vnd.android.package-archive");
            r.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            String name = "salamon-" + System.currentTimeMillis() + ".apk";
            if (Build.VERSION.SDK_INT >= 29) r.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, name);
            else r.setDestinationInExternalFilesDir(a, android.os.Environment.DIRECTORY_DOWNLOADS, name);
            long id = dm.enqueue(r);
            Context app = a.getApplicationContext();
            BroadcastReceiver done = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    if (intent.getLongExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, -1) != id) return;
                    try { app.unregisterReceiver(this); } catch (Exception ignored) { }
                    Uri file = dm.getUriForDownloadedFile(id);
                    if (file == null) {
                        Toast.makeText(ctx, "ההורדה נכשלה. נסו שוב, או היכנסו בדפדפן ל-smti.uk/salamon/app", Toast.LENGTH_LONG).show();
                        return;
                    }
                    openApk(ctx, file);
                }
            };
            android.content.IntentFilter f = new android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE);
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(done, f, Context.RECEIVER_EXPORTED);
            else app.registerReceiver(done, f);
            Toast.makeText(a, "מוריד את הגרסה החדשה לטלפון… בסוף תיפתח ההתקנה (אפשר גם ללחוץ על ההתראה)", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            openInBrowser(a);
        }
    }

    static void openApk(Context ctx, Uri file) {
        try {
            ctx.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(file, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Toast.makeText(ctx, "הקובץ ירד לתיקיית ההורדות. פתחו אותו משם כדי להתקין", Toast.LENGTH_LONG).show();
        }
    }

    /** Last resort: the download page in the browser. */
    public static void openInBrowser(Activity a) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://smti.uk/salamon/app")));
        } catch (Exception e) {
            Toast.makeText(a, "היכנסו בדפדפן ל-smti.uk/salamon/app", Toast.LENGTH_LONG).show();
        }
    }

    /** A proper update window: progress bar, status, and the Android install screen at the end. */
    public static void showDialog(Activity a) {
        android.widget.LinearLayout box = new android.widget.LinearLayout(a);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int p = Ui.dp(a, 22);
        box.setPadding(p, Ui.dp(a, 8), p, 0);
        android.widget.TextView status = Ui.text(a, "מכין את העדכון…", 15, Ui.TEXT2, 500);
        box.addView(status);
        android.widget.ProgressBar bar = new android.widget.ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setIndeterminate(true);
        box.addView(bar, Ui.wide(a, 12, 4));
        android.widget.TextView note = Ui.muted(a, "העדכון עובר ישר להתקנה. בסוף לוחצים \"עדכון\" במסך של אנדרואיד. לא מצליח? \"הורדה לטלפון\" שומר את הקובץ בהורדות ופותח את ההתקנה.");
        box.addView(note, Ui.wide(a, 6, 0));
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(a)
                .setTitle("עדכון האפליקציה")
                .setView(box)
                .setNegativeButton("סגירה", null)
                .setNeutralButton("הורדה לטלפון", (dd, w) -> downloadToPhone(a))
                .setCancelable(false)
                .create();
        d.show();
        start(a, (pct, text) -> {
            status.setText(text);
            if (pct >= 0) {
                bar.setIndeterminate(false);
                bar.setProgress(pct);
            }
            if (pct < 0) bar.setIndeterminate(false);
            if (pct >= 100) status.postDelayed(d::dismiss, 1500);
        });
    }

    /** Android asks the user to confirm the install; this shows that screen. */
    public static class InstallReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(confirm);
                }
            } else if (status == PackageInstaller.STATUS_FAILURE_CONFLICT || status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE) {
                Toast.makeText(ctx, "הגרסה המותקנת לא תואמת לעדכון. יש להסיר את האפליקציה ולהתקין מחדש מ-smti.uk/salamon/app", Toast.LENGTH_LONG).show();
            } else if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                Toast.makeText(ctx, "ההתקנה לא הושלמה. נסו שוב עם \"הורדה לטלפון\" בחלון העדכון", Toast.LENGTH_LONG).show();
            }
        }
    }
}
