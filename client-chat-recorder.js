// client-chat-recorder.js
// הקלטה קולית ישירה בצ'אט (אתר, אתר חדש ומרכז השליטה): לוחצים על המיקרופון, מדברים, ושולחים.
// מציג פס הקלטה צף עם טיימר, ביטול ושליחה. בסוף מחזיר קובץ שמע רגיל, שנשלח כמו כל קובץ בצ'אט.
(function () {
    const MAX_MS = 15 * 60 * 1000;
    let active = null;

    function pickType() {
        const types = ['audio/webm;codecs=opus', 'audio/mp4', 'audio/webm', 'audio/ogg;codecs=opus'];
        for (const t of types) { try { if (window.MediaRecorder && MediaRecorder.isTypeSupported(t)) return t; } catch (e) {} }
        return '';
    }
    const extOf = t => t.includes('mp4') ? 'm4a' : t.includes('ogg') ? 'ogg' : 'webm';
    const clock = ms => { const s = Math.floor(ms / 1000); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; };

    function css() {
        if (document.getElementById('crec-css')) return;
        const st = document.createElement('style');
        st.id = 'crec-css';
        st.textContent = `
.crec { position: fixed; inset-inline: 0; bottom: max(16px, env(safe-area-inset-bottom)); margin: 0 auto; width: min(420px, calc(100% - 24px)); z-index: 2147483000;
  display: flex; align-items: center; gap: 10px; padding: 10px 12px; border-radius: 999px; background: #fff; color: #111b21; box-shadow: 0 8px 30px rgba(0,0,0,.25); font: 600 15px/1.2 system-ui, sans-serif; direction: rtl; }
.crec .crec-dot { width: 12px; height: 12px; border-radius: 50%; background: #e11d48; animation: crec-b 1s infinite alternate; flex: none; }
.crec .crec-t { font-variant-numeric: tabular-nums; min-width: 44px; }
.crec .crec-h { flex: 1; color: #667781; font-weight: 400; font-size: 13px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.crec button { border: 0; cursor: pointer; width: 44px; height: 44px; border-radius: 50%; display: grid; place-items: center; font-size: 18px; flex: none; }
.crec .crec-x { background: #fee2e2; color: #e11d48; }
.crec .crec-ok { background: #00a884; color: #fff; }
@keyframes crec-b { to { opacity: .25; } }
@media (prefers-color-scheme: dark) { .crec { background: #202c33; color: #e9edef; } .crec .crec-h { color: #8696a0; } .crec .crec-x { background: #3b1d26; } }`;
        document.head.appendChild(st);
    }

    function stopAll(st) { try { st.getTracks().forEach(t => t.stop()); } catch (e) {} }

    // onDone(file) נקרא כשלוחצים "שליחה". onError(text) כשאין גישה למיקרופון
    async function start({ onDone, onError }) {
        if (active) return;
        const fail = msg => { if (onError) onError(msg); else alert(msg); };
        if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia || !window.MediaRecorder) return fail('הדפדפן הזה לא תומך בהקלטה. אפשר לצרף קובץ שמע במקום.');
        let stream;
        try { stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true } }); }
        catch (e) { return fail(e && e.name === 'NotAllowedError' ? 'צריך לאשר גישה למיקרופון (בסמל המנעול ליד כתובת האתר).' : 'לא נמצא מיקרופון זמין.'); }
        const type = pickType();
        let rec;
        try { rec = new MediaRecorder(stream, type ? { mimeType: type, audioBitsPerSecond: 64000 } : undefined); }
        catch (e) { stopAll(stream); return fail('לא ניתן להתחיל הקלטה.'); }
        const chunks = [];
        rec.ondataavailable = e => { if (e.data && e.data.size) chunks.push(e.data); };
        css();
        const bar = document.createElement('div');
        bar.className = 'crec';
        bar.setAttribute('role', 'dialog');
        bar.setAttribute('aria-label', 'הקלטה קולית');
        bar.innerHTML = '<button type="button" class="crec-x" aria-label="ביטול ההקלטה" title="ביטול"><i class="fa-solid fa-trash-can"></i></button><span class="crec-dot"></span><span class="crec-t">0:00</span><span class="crec-h">מקליט… לחצו על החץ כדי לשלוח</span><button type="button" class="crec-ok" aria-label="שליחת ההקלטה" title="שליחה"><i class="fa-solid fa-paper-plane"></i></button>';
        document.body.appendChild(bar);
        const t0 = Date.now();
        const timer = setInterval(() => {
            const ms = Date.now() - t0;
            bar.querySelector('.crec-t').textContent = clock(ms);
            if (ms >= MAX_MS) finish(true);
        }, 250);
        let done = false;
        function finish(send) {
            if (done) return;
            done = true;
            clearInterval(timer);
            const ms = Date.now() - t0;
            rec.onstop = () => {
                stopAll(stream);
                bar.remove();
                active = null;
                if (!send) return;
                if (ms < 1000 || !chunks.length) return fail('ההקלטה קצרה מדי. לחצו על המיקרופון ודברו.');
                const base = (rec.mimeType || type || 'audio/webm').split(';')[0];
                const stamp = new Date().toISOString().slice(0, 19).replace('T', '_').replace(/:/g, '-');
                const file = new File(chunks, `הקלטה_${stamp}.${extOf(base)}`, { type: base });
                onDone(file);
            };
            try { rec.stop(); } catch (e) { rec.onstop(); }
        }
        bar.querySelector('.crec-x').addEventListener('click', () => finish(false));
        bar.querySelector('.crec-ok').addEventListener('click', () => finish(true));
        active = { finish };
        rec.start(1000);
    }

    window.ChatRecorder = {
        start,
        cancel: () => { if (active) active.finish(false); },
        get recording() { return !!active; },
    };
})();
