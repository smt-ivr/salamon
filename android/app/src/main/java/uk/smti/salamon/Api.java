package uk.smti.salamon;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Talks to the Salamon server (smti.uk/salamon/api). Calls run in the background, results on the UI thread. */
public final class Api {

    public static final String BASE = "https://smti.uk/salamon/api";

    public interface Callback {
        void done(Result r);
    }

    public static final class Result {
        public final boolean ok;
        public final int status;
        public final JSONObject data;
        public final String error;

        Result(boolean ok, int status, JSONObject data, String error) {
            this.ok = ok;
            this.status = status;
            this.data = data == null ? new JSONObject() : data;
            this.error = error;
        }

        public boolean appBlocked() { return data.optBoolean("appBlocked"); }
        public boolean relogin() { return status == 401 || data.optBoolean("relogin"); }
    }

    private static final ExecutorService pool = Executors.newFixedThreadPool(4);
    private static final Handler main = new Handler(Looper.getMainLooper());
    /** Called on the UI thread when the server says the session or access is gone. */
    public static Runnable onSessionLost;
    public static Runnable onAppBlocked;

    private Api() {
    }

    public static String userAgent() {
        return "SalamonApp/" + BuildConfig.VERSION_NAME + " (native; Android " + Build.VERSION.RELEASE + "; " + Build.MODEL + ")";
    }

    /** POST JSON. The user's token is added automatically. */
    public static void post(String path, JSONObject body, Callback cb) {
        final JSONObject b = body == null ? new JSONObject() : body;
        try {
            if (!b.has("userToken") && Store.loggedIn()) b.put("userToken", Store.token());
        } catch (Exception ignored) {
        }
        pool.execute(() -> deliver(cb, request("POST", path, b.toString().getBytes(StandardCharsets.UTF_8), "application/json")));
    }

    public static void get(String path, Callback cb) {
        pool.execute(() -> deliver(cb, request("GET", path, null, null)));
    }

    /** Synchronous POST, for background jobs. */
    public static Result postNow(String path, JSONObject body) {
        try {
            if (!body.has("userToken") && Store.loggedIn()) body.put("userToken", Store.token());
        } catch (Exception ignored) {
        }
        return request("POST", path, body.toString().getBytes(StandardCharsets.UTF_8), "application/json");
    }

    /** Uploads a recorded voice message (multipart, like the website). */
    public static void uploadRecording(File file, Callback cb) {
        upload(file, "recording.m4a", "audio/mp4", "record", cb);
    }

    /** Uploads an audio file. uploadType: "record" (recorded in the app) or "file" (chosen from the phone). */
    public static void upload(File file, String fileName, String mime, String uploadType, Callback cb) {
        pool.execute(() -> {
            String boundary = "----salamon" + System.currentTimeMillis();
            try {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                DataOutputStream out = new DataOutputStream(buf);
                field(out, boundary, "userToken", Store.token());
                field(out, boundary, "uploadType", uploadType);
                out.writeBytes("--" + boundary + "\r\n");
                out.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName.replace("\"", "") + "\"\r\n").getBytes(StandardCharsets.UTF_8));
                out.writeBytes("Content-Type: " + mime + "\r\n\r\n");
                try (InputStream in = new FileInputStream(file)) {
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                }
                out.writeBytes("\r\n--" + boundary + "--\r\n");
                out.flush();
                deliver(cb, request("POST", "/messages/upload", buf.toByteArray(), "multipart/form-data; boundary=" + boundary));
            } catch (Exception e) {
                deliver(cb, new Result(false, 0, null, "ההעלאה נכשלה"));
            }
        });
    }

    /** Any file to a multipart endpoint (chat attachments): the user's token + extra fields + "file". */
    public static void uploadTo(String path, File file, String fileName, String mime, java.util.Map<String, String> fields, Callback cb) {
        uploadTo(path, file, fileName, mime, fields, null, null, cb);
    }

    /** Upload progress, 0..100, on the UI thread. */
    public interface Progress {
        void at(int percent);
    }

    /**
     * Streams the file to the server (no full copy in memory), with an optional preview picture ("thumb", JPEG)
     * and progress reports. Big videos work too.
     */
    public static void uploadTo(String path, File file, String fileName, String mime, java.util.Map<String, String> fields,
                                byte[] thumbJpeg, Progress progress, Callback cb) {
        pool.execute(() -> {
            String boundary = "----salamon" + System.currentTimeMillis();
            HttpURLConnection c = null;
            try {
                ByteArrayOutputStream head = new ByteArrayOutputStream();
                DataOutputStream h = new DataOutputStream(head);
                field(h, boundary, "userToken", Store.token());
                if (fields != null) for (java.util.Map.Entry<String, String> e : fields.entrySet()) field(h, boundary, e.getKey(), e.getValue());
                if (thumbJpeg != null && thumbJpeg.length > 0) {
                    h.writeBytes("--" + boundary + "\r\n");
                    h.writeBytes("Content-Disposition: form-data; name=\"thumb\"; filename=\"thumb.jpg\"\r\n");
                    h.writeBytes("Content-Type: image/jpeg\r\n\r\n");
                    h.write(thumbJpeg);
                    h.writeBytes("\r\n");
                }
                h.writeBytes("--" + boundary + "\r\n");
                h.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName.replace("\"", "").replace("\r", "").replace("\n", "") + "\"\r\n").getBytes(StandardCharsets.UTF_8));
                h.writeBytes("Content-Type: " + mime + "\r\n\r\n");
                h.flush();
                byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
                long total = head.size() + file.length() + tail.length;

                c = (HttpURLConnection) new URL(path.startsWith("http") ? path : BASE + path).openConnection();
                c.setRequestMethod("POST");
                c.setConnectTimeout(15000);
                c.setReadTimeout(120000);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(total);
                c.setRequestProperty("User-Agent", userAgent());
                c.setRequestProperty("Accept", "application/json");
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                long sent = 0;
                int last = -1;
                try (OutputStream o = c.getOutputStream(); InputStream in = new FileInputStream(file)) {
                    head.writeTo(o);
                    sent += head.size();
                    byte[] b = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(b)) > 0) {
                        o.write(b, 0, n);
                        sent += n;
                        int pct = (int) (sent * 100 / total);
                        if (progress != null && pct != last) {
                            last = pct;
                            final int p = Math.min(99, pct);
                            main.post(() -> progress.at(p));
                        }
                    }
                    o.write(tail);
                }
                int status = c.getResponseCode();
                InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
                String text = in == null ? "" : readAll(in);
                JSONObject data;
                try { data = text.isEmpty() ? new JSONObject() : new JSONObject(text); } catch (Exception e) { data = new JSONObject(); }
                boolean ok = status >= 200 && status < 300 && data.optBoolean("success", true);
                deliver(cb, new Result(ok, status, data, ok ? null : data.optString("error", status == 413 ? "הקובץ גדול מדי" : "ההעלאה נכשלה")));
            } catch (Exception e) {
                deliver(cb, new Result(false, 0, null, "ההעלאה נכשלה. בדקו את החיבור לאינטרנט ונסו שוב"));
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    /** Opens the bytes of the file being sent (a file chosen on the phone, or one the app made). */
    public interface Source {
        InputStream open() throws Exception;
    }

    /** Files above this size go up in parts (Cloudflare limits one request to ~100MB). */
    public static final long CHUNK_FROM = 90L * 1024 * 1024;

    /**
     * Big files (up to a few GB): sent in parts of 20MB, read straight from the phone (no copy first),
     * each part retried if the connection drops. Same result as uploadTo("/chat/send-file").
     */
    public static void uploadChunked(Source src, long size, String fileName, String mime, java.util.Map<String, String> fields,
                                     byte[] thumbJpeg, Progress progress, Callback cb) {
        uploadChunked(src, size, fileName, mime, fields, thumbJpeg, progress, null, cb);
    }

    /** @param auth null = the customer's own sign-in; otherwise the fields that sign the upload (manager: adminToken + targetPhone). */
    public static void uploadChunked(Source src, long size, String fileName, String mime, java.util.Map<String, String> fields,
                                     byte[] thumbJpeg, Progress progress, java.util.Map<String, String> auth, Callback cb) {
        final java.util.Map<String, String> who = auth != null ? auth : java.util.Collections.singletonMap("userToken", Store.token());
        pool.execute(() -> {
            String uploadId = null;
            try {
                JSONObject start = new JSONObject();
                for (java.util.Map.Entry<String, String> e : who.entrySet()) start.put(e.getKey(), e.getValue());
                start.put("name", fileName);
                start.put("type", mime);
                start.put("size", size);
                Result st = request("POST", "/chat/upload/start", start.toString().getBytes(StandardCharsets.UTF_8), "application/json");
                if (!st.ok) { deliver(cb, st); return; }
                uploadId = st.data.optString("uploadId");
                long partSize = st.data.optLong("partSize", 20L * 1024 * 1024);
                int total = (int) ((size + partSize - 1) / partSize);
                org.json.JSONArray parts = new org.json.JSONArray();
                byte[] buf = new byte[(int) Math.min(partSize, size)];
                try (InputStream in = src.open()) {
                    for (int n = 1; n <= total; n++) {
                        int want = (int) Math.min(partSize, size - partSize * (n - 1));
                        int got = 0;
                        while (got < want) {
                            int r = in.read(buf, got, want - got);
                            if (r < 0) throw new java.io.EOFException();
                            got += r;
                        }
                        Result pr = null;
                        for (int tries = 0; tries < 4; tries++) {
                            pr = sendPart(uploadId, n, buf, want, who);
                            if (pr.ok || pr.status == 401 || pr.status == 403 || pr.status == 404 || pr.status == 413) break;
                            try { Thread.sleep(1500L * (tries + 1)); } catch (InterruptedException ignored) { }
                        }
                        if (pr == null || !pr.ok) { abortUpload(uploadId, who); deliver(cb, pr != null && pr.error != null ? pr : new Result(false, 0, null, "ההעלאה נקטעה")); return; }
                        parts.put(pr.data.optJSONObject("part"));
                        final int pct = (int) ((long) n * 100 / total);
                        if (progress != null) main.post(() -> progress.at(Math.min(99, pct)));
                    }
                }
                String boundary = "----salamon" + System.currentTimeMillis();
                ByteArrayOutputStream buf2 = new ByteArrayOutputStream();
                DataOutputStream out = new DataOutputStream(buf2);
                for (java.util.Map.Entry<String, String> e : who.entrySet()) field(out, boundary, e.getKey(), e.getValue());
                field(out, boundary, "uploadId", uploadId);
                field(out, boundary, "parts", parts.toString());
                if (fields != null) for (java.util.Map.Entry<String, String> e : fields.entrySet()) field(out, boundary, e.getKey(), e.getValue());
                if (thumbJpeg != null && thumbJpeg.length > 0) {
                    out.writeBytes("--" + boundary + "\r\n");
                    out.writeBytes("Content-Disposition: form-data; name=\"thumb\"; filename=\"thumb.jpg\"\r\n");
                    out.writeBytes("Content-Type: image/jpeg\r\n\r\n");
                    out.write(thumbJpeg);
                    out.writeBytes("\r\n");
                }
                out.writeBytes("--" + boundary + "--\r\n");
                out.flush();
                deliver(cb, request("POST", "/chat/upload/complete", buf2.toByteArray(), "multipart/form-data; boundary=" + boundary));
            } catch (Exception e) {
                if (uploadId != null) abortUpload(uploadId, who);
                deliver(cb, new Result(false, 0, null, "ההעלאה נכשלה. בדקו את החיבור לאינטרנט ונסו שוב"));
            }
        });
    }

    private static Result sendPart(String uploadId, int n, byte[] data, int len, java.util.Map<String, String> who) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(BASE + "/chat/upload/part?u=" + URLEncoder.encode(uploadId, "UTF-8") + "&n=" + n).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(120000);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(len);
            c.setRequestProperty("User-Agent", userAgent());
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("Content-Type", "application/octet-stream");
            if (who.containsKey("adminToken")) c.setRequestProperty("X-Admin-Token", who.get("adminToken"));
            else c.setRequestProperty("X-User-Token", who.get("userToken"));
            try (OutputStream o = c.getOutputStream()) {
                o.write(data, 0, len);
            }
            int status = c.getResponseCode();
            InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : readAll(in);
            JSONObject d;
            try { d = text.isEmpty() ? new JSONObject() : new JSONObject(text); } catch (Exception e) { d = new JSONObject(); }
            boolean ok = status >= 200 && status < 300 && d.optBoolean("success", false);
            return new Result(ok, status, d, ok ? null : d.optString("error", "ההעלאה נקטעה"));
        } catch (Exception e) {
            return new Result(false, 0, null, "ההעלאה נקטעה. בדקו את החיבור לאינטרנט ונסו שוב");
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void abortUpload(String uploadId, java.util.Map<String, String> who) {
        try {
            JSONObject b = new JSONObject();
            for (java.util.Map.Entry<String, String> e : who.entrySet()) b.put(e.getKey(), e.getValue());
            b.put("uploadId", uploadId);
            request("POST", "/chat/upload/abort", b.toString().getBytes(StandardCharsets.UTF_8), "application/json");
        } catch (Exception ignored) {
        }
    }

    private static void field(DataOutputStream out, String boundary, String name, String value) throws Exception {
        out.writeBytes("--" + boundary + "\r\n");
        out.writeBytes("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n");
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.writeBytes("\r\n");
    }

    /** Address of a voice message for the player. */
    public static String streamUrl(String fileId) {
        try {
            return BASE + "/messages/stream?userToken=" + URLEncoder.encode(Store.token(), "UTF-8") + "&fileId=" + URLEncoder.encode(fileId, "UTF-8");
        } catch (Exception e) {
            return BASE + "/messages/stream";
        }
    }

    private static Result request(String method, String path, byte[] body, String contentType) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(path.startsWith("http") ? path : BASE + path).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", userAgent());
            c.setRequestProperty("Accept", "application/json");
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", contentType);
                try (OutputStream o = c.getOutputStream()) {
                    o.write(body);
                }
            }
            int status = c.getResponseCode();
            InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : readAll(in);
            JSONObject data;
            try {
                data = text.isEmpty() ? new JSONObject() : new JSONObject(text);
            } catch (Exception e) {
                data = new JSONObject();
            }
            boolean ok = status >= 200 && status < 300 && data.optBoolean("success", true);
            String err = ok ? null : data.optString("error", data.optString("message", status == 0 ? "אין חיבור לאינטרנט" : "משהו השתבש, נסו שוב"));
            return new Result(ok, status, data, err);
        } catch (Exception e) {
            return new Result(false, 0, null, "אין חיבור לאינטרנט");
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** The manager session ended (the user's own sign-in is still fine). */
    static boolean adminExpired(Result r) {
        return r != null && r.status == 401 && r.data != null && "ADMIN_SESSION_EXPIRED".equals(r.data.optString("code"));
    }

    /** Synchronous POST without adding the user's token (the caller sends its own). */
    static Result postRaw(String path, JSONObject body) {
        return request("POST", path, body.toString().getBytes(StandardCharsets.UTF_8), "application/json");
    }

    static void deliverOn(Callback cb, Result r) {
        deliver(cb, r);
    }

    private static void deliver(Callback cb, Result r) {
        main.post(() -> {
            if (r.appBlocked() && onAppBlocked != null) onAppBlocked.run();
            else if (r.status == 401 && Store.loggedIn() && onSessionLost != null && !adminExpired(r)) onSessionLost.run();
            if (cb != null) cb.done(r);
        });
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        in.close();
        return out.toString("UTF-8");
    }
}
