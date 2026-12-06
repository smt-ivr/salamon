package uk.smti.salamon;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.media.AudioAttributes;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Audio and video inside the support chat. Files on the server are protected (opened only with the
 * user's own session), so the player sends the same session cookie the pictures use.
 */
public final class ChatMedia {

    private static final Handler ui = new Handler(Looper.getMainLooper());

    private ChatMedia() {
    }

    /** Headers that open a protected chat file: the user's session + the app's name. */
    public static Map<String, String> headers() {
        Map<String, String> m = new HashMap<>();
        m.put("Cookie", "sal_s=" + Store.token());
        m.put("User-Agent", Api.userAgent());
        return m;
    }

    static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    // ------------------------------------------------------------------ audio in a bubble

    private static MediaPlayer mp;
    private static long playingId = -1;
    private static boolean preparing;
    private static AudioRow bound;
    private static final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (bound != null) bound.refresh();
            if (mp != null && !preparing) ui.postDelayed(this, 250);
        }
    };

    /** Stops the chat audio (leaving the screen, recording, playing a video). */
    public static void stopAudio() {
        ui.removeCallbacks(tick);
        if (mp != null) {
            try { mp.release(); } catch (Exception ignored) { }
        }
        mp = null;
        preparing = false;
        long was = playingId;
        playingId = -1;
        if (bound != null && bound.id == was) bound.refresh();
    }

    /** A WhatsApp-like audio row: play / pause, a seek bar and the time. */
    public static View audioRow(Context ctx, long id, long durationMs, Consumer<Consumer<String>> url) {
        return new AudioRow(ctx, id, durationMs, url).root;
    }

    private static final class AudioRow {
        final long id;
        final long knownDuration;
        final Consumer<Consumer<String>> url;
        LinearLayout root;
        ImageView btn;
        ProgressBar spin;
        SeekBar seek;
        TextView time;
        boolean dragging;

        AudioRow(Context ctx, long id, long durationMs, Consumer<Consumer<String>> url) {
            this.id = id;
            this.knownDuration = durationMs;
            this.url = url;
            root = new LinearLayout(ctx);
            root.setGravity(Gravity.CENTER_VERTICAL);
            root.setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 2));
            root.setMinimumWidth(Ui.dp(ctx, 230));

            FrameLayout b = new FrameLayout(ctx);
            b.setBackground(Ui.circle(Ui.c("#00a884")));
            b.setForeground(Ui.ripple(null));
            btn = new ImageView(ctx);
            btn.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
            b.addView(btn, new FrameLayout.LayoutParams(Ui.dp(ctx, 22), Ui.dp(ctx, 22), Gravity.CENTER));
            spin = new ProgressBar(ctx);
            spin.setVisibility(View.GONE);
            b.addView(spin, new FrameLayout.LayoutParams(Ui.dp(ctx, 30), Ui.dp(ctx, 30), Gravity.CENTER));
            b.setContentDescription("ניגון");
            b.setOnClickListener(v -> click(ctx));
            root.addView(b, new LinearLayout.LayoutParams(Ui.dp(ctx, 42), Ui.dp(ctx, 42)));

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            seek = new SeekBar(ctx);
            seek.setMax(1000);
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar s, int p, boolean user) {
                    if (user) time.setText(clock(duration() * p / 1000));
                }

                @Override
                public void onStartTrackingTouch(SeekBar s) {
                    dragging = true;
                }

                @Override
                public void onStopTrackingTouch(SeekBar s) {
                    dragging = false;
                    if (mine() && mp != null && !preparing) {
                        try { mp.seekTo((int) (duration() * s.getProgress() / 1000)); } catch (Exception ignored) { }
                    }
                }
            });
            col.addView(seek, Ui.wide());
            time = Ui.text(ctx, "", 11.5f, Ui.META, 500);
            time.setPadding(Ui.dp(ctx, 14), 0, Ui.dp(ctx, 14), 0);
            col.addView(time);
            root.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            if (playingId == id) bound = this;
            refresh();
        }

        boolean mine() {
            return playingId == id;
        }

        long duration() {
            if (mine() && mp != null && !preparing) {
                try { return mp.getDuration(); } catch (Exception ignored) { }
            }
            return knownDuration;
        }

        void refresh() {
            boolean active = mine();
            boolean playing = false;
            long pos = 0;
            if (active && mp != null && !preparing) {
                try { playing = mp.isPlaying(); pos = mp.getCurrentPosition(); } catch (Exception ignored) { }
            }
            btn.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            boolean loading = active && preparing;
            spin.setVisibility(loading ? View.VISIBLE : View.GONE);
            btn.setVisibility(loading ? View.INVISIBLE : View.VISIBLE);
            long d = duration();
            if (!dragging) seek.setProgress(active && d > 0 ? (int) (pos * 1000 / d) : 0);
            time.setText(active && pos > 0 ? clock(pos) + " / " + clock(d) : (d > 0 ? clock(d) : "הקלטה"));
        }

        void click(Context ctx) {
            if (mine() && mp != null) {
                if (preparing) return;
                try {
                    if (mp.isPlaying()) mp.pause();
                    else mp.start();
                } catch (Exception ignored) { }
                ui.removeCallbacks(tick);
                ui.post(tick);
                refresh();
                return;
            }
            AudioRow old = bound;
            stopAudio();
            Player.stop();
            if (old != null) old.refresh();
            playingId = id;
            preparing = true;
            bound = this;
            refresh();
            url.accept(u -> {
                if (playingId != id) return;
                if (u == null || u.isEmpty()) {
                    stopAudio();
                    return;
                }
                start(ctx, u);
            });
        }

        void start(Context ctx, String u) {
            MediaPlayer p = new MediaPlayer();
            mp = p;
            try {
                p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                p.setDataSource(ctx.getApplicationContext(), Uri.parse(u), headers());
                p.setOnPreparedListener(x -> {
                    if (mp != x) return;
                    preparing = false;
                    try { x.start(); } catch (Exception ignored) { }
                    ui.post(tick);
                });
                p.setOnCompletionListener(x -> {
                    if (mp != x) return;
                    try { x.seekTo(0); } catch (Exception ignored) { }
                    if (bound != null) bound.refresh();
                });
                p.setOnErrorListener((x, w, e) -> {
                    if (mp == x) {
                        stopAudio();
                        Toast.makeText(ctx, "לא ניתן לנגן את ההקלטה", Toast.LENGTH_SHORT).show();
                    }
                    return true;
                });
                p.prepareAsync();
            } catch (Exception e) {
                stopAudio();
                Toast.makeText(ctx, "לא ניתן לנגן את ההקלטה", Toast.LENGTH_SHORT).show();
            }
        }
    }

    // ------------------------------------------------------------------ video, full screen

    /** Plays a chat video full screen, streamed (no download first). */
    public static void playVideo(Activity a, String url, String name) {
        stopAudio();
        Player.stop();
        Dialog d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout box = new FrameLayout(a);
        box.setBackgroundColor(Color.BLACK);
        VideoView vv = new VideoView(a);
        box.addView(vv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        ProgressBar spin = new ProgressBar(a);
        box.addView(spin, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6));
        top.setBackgroundColor(0x66000000);
        ImageView close = new ImageView(a);
        close.setImageResource(R.drawable.ic_close);
        close.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
        int p = Ui.dp(a, 12);
        close.setPadding(p, p, p, p);
        close.setBackground(Ui.ripple(null));
        close.setContentDescription("סגירה");
        close.setOnClickListener(v -> d.dismiss());
        top.addView(close, new LinearLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 48)));
        TextView t = Ui.text(a, name == null ? "" : name, 15, Color.WHITE, 600);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        top.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView save = new ImageView(a);
        save.setImageResource(R.drawable.ic_update);
        save.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
        save.setPadding(p, p, p, p);
        save.setBackground(Ui.ripple(null));
        save.setContentDescription("שמירה בטלפון");
        save.setOnClickListener(v -> Images.download(a, url, name == null || name.isEmpty() ? "video.mp4" : name));
        top.addView(save, new LinearLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 48)));
        box.addView(top, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        MediaController mc = new MediaController(a);
        mc.setAnchorView(vv);
        vv.setMediaController(mc);
        vv.setOnPreparedListener(x -> {
            spin.setVisibility(View.GONE);
            vv.start();
            mc.show(2500);
        });
        vv.setOnErrorListener((x, w, e) -> {
            spin.setVisibility(View.GONE);
            Toast.makeText(a, "לא ניתן לנגן את הסרטון כאן. אפשר לשמור אותו בטלפון בכפתור למעלה", Toast.LENGTH_LONG).show();
            return true;
        });
        d.setOnDismissListener(x -> {
            try { vv.stopPlayback(); } catch (Exception ignored) { }
        });
        d.setContentView(box);
        d.show();
        vv.setVideoURI(Uri.parse(url), headers());
    }

    // ------------------------------------------------------------------ previews for sending

    /** Preview picture for the server (a frame of a video / a small copy of a photo), JPEG, or null. */
    public static byte[] thumbFor(File f, String mime) {
        try {
            Bitmap b = null;
            if (mime.startsWith("video/")) {
                b = ThumbnailUtils.createVideoThumbnail(f.getPath(), android.provider.MediaStore.Images.Thumbnails.MINI_KIND);
            } else if (mime.startsWith("image/") && f.length() > 120 * 1024) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), o);
                int s = 1;
                while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= 480) s *= 2;
                o = new BitmapFactory.Options();
                o.inSampleSize = s;
                b = BitmapFactory.decodeFile(f.getPath(), o);
                b = rotated(f, b);
            }
            if (b == null) return null;
            int max = Math.max(b.getWidth(), b.getHeight());
            if (max > 640) b = Bitmap.createScaledBitmap(b, b.getWidth() * 640 / max, b.getHeight() * 640 / max, true);
            for (int q = 75; q >= 35; q -= 20) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.JPEG, q, out);
                if (out.size() < 380 * 1024) return out.toByteArray();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Photos from the camera are often stored sideways with an EXIF note. */
    private static Bitmap rotated(File f, Bitmap b) {
        if (b == null) return null;
        try {
            int o = new android.media.ExifInterface(f.getPath()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
            int deg = o == 6 ? 90 : o == 3 ? 180 : o == 8 ? 270 : 0;
            if (deg == 0) return b;
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.postRotate(deg);
            return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        } catch (Exception e) {
            return b;
        }
    }

    /** Preview of a big video chosen on the phone (read in place, not copied). */
    public static byte[] thumbForUri(Context ctx, Uri uri, String mime) {
        if (!mime.startsWith("video/")) return null;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(ctx, uri);
            Bitmap b = r.getFrameAtTime(1_000_000);
            if (b == null) return null;
            int max = Math.max(b.getWidth(), b.getHeight());
            if (max > 640) b = Bitmap.createScaledBitmap(b, b.getWidth() * 640 / max, b.getHeight() * 640 / max, true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 70, out);
            return out.size() < 380 * 1024 ? out.toByteArray() : null;
        } catch (Throwable e) {
            return null;
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
    }

    public static String metaForUri(Context ctx, Uri uri, String mime) {
        if (!mime.startsWith("video/") && !mime.startsWith("audio/")) return null;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(ctx, uri);
            org.json.JSONObject m = new org.json.JSONObject();
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) m.put("duration", Long.parseLong(d) / 1000.0);
            return m.length() == 0 ? null : m.toString();
        } catch (Throwable e) {
            return null;
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
    }

    /** {"w","h","duration"} for the server, like the website sends. */
    public static String metaFor(File f, String mime) {
        try {
            org.json.JSONObject m = new org.json.JSONObject();
            if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(f.getPath());
                    String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (d != null) m.put("duration", Long.parseLong(d) / 1000.0);
                    if (mime.startsWith("video/")) {
                        String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                        String h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                        String rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                        if (w != null && h != null) {
                            boolean side = "90".equals(rot) || "270".equals(rot);
                            m.put("w", Integer.parseInt(side ? h : w));
                            m.put("h", Integer.parseInt(side ? w : h));
                        }
                    }
                } finally {
                    try { r.release(); } catch (Exception ignored) { }
                }
            } else if (mime.startsWith("image/")) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), o);
                if (o.outWidth > 0) {
                    m.put("w", o.outWidth);
                    m.put("h", o.outHeight);
                }
            }
            return m.length() == 0 ? null : m.toString();
        } catch (Throwable e) {
            return null;
        }
    }
}
