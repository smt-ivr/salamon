package uk.smti.salamon;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Calls to the manager's side of the support chat. The manager session comes from the app's own
 * account (like the control center does when it opens from the site account), is kept, and is
 * renewed by itself when it ends. Only the main manager gets one.
 */
public final class AdminApi {

    private static final ExecutorService pool = Executors.newFixedThreadPool(2);

    private AdminApi() {
    }

    /** A manager session, made from the app's account if there is none yet. Runs on a background thread. */
    private static Api.Result ensureToken(boolean fresh) {
        if (!fresh && !Store.adminToken().isEmpty()) return null;
        JSONObject b = new JSONObject();
        try {
            b.put("userToken", Store.token());
            b.put("remember", true);
        } catch (Exception ignored) { }
        Api.Result r = Api.postRaw("/admin/login/user", b);
        if (r.ok && !r.data.optString("adminToken").isEmpty()) {
            Store.setAdminToken(r.data.optString("adminToken"));
            return null;
        }
        if (r.status == 403) return new Api.Result(false, 403, r.data, "תיבת התמיכה זמינה רק למנהל הראשי");
        return r;
    }

    /** POST with the manager session (adminToken is added; a session that ended is renewed once). */
    public static void post(String path, JSONObject body, Api.Callback cb) {
        final JSONObject b = body == null ? new JSONObject() : body;
        pool.execute(() -> Api.deliverOn(cb, postNow(path, b)));
    }

    static Api.Result postNow(String path, JSONObject b) {
        Api.Result fail = ensureToken(false);
        if (fail != null) return fail;
        try { b.put("adminToken", Store.adminToken()); } catch (Exception ignored) { }
        Api.Result r = Api.postRaw(path, b);
        if (r.status == 401) {
            fail = ensureToken(true);
            if (fail != null) return fail;
            try { b.put("adminToken", Store.adminToken()); } catch (Exception ignored) { }
            r = Api.postRaw(path, b);
        }
        return r;
    }

    /** Makes sure there is a manager session before an upload (which cannot be retried halfway). */
    public static void ready(Api.Callback cb) {
        pool.execute(() -> {
            Api.Result fail = ensureToken(false);
            if (fail == null) {
                // check it is still alive, and renew it if not
                JSONObject b = new JSONObject();
                try { b.put("adminToken", Store.adminToken()); } catch (Exception ignored) { }
                Api.Result me = Api.postRaw("/admin/me", b);
                if (me.status == 401) fail = ensureToken(true);
                else if (!me.ok && me.status != 0) fail = me;
            }
            Api.deliverOn(cb, fail != null ? fail : new Api.Result(true, 200, new JSONObject(), null));
        });
    }
}
