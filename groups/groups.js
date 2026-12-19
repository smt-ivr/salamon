// groups.js — הצ'אט הקבוצתי של עכשיו סלומון, בכתובת /salamon/groups.
// חשבונות משלו (שם משתמש / מייל + סיסמה), עם אפשרות כניסה עם חשבון עכשיו סלומון.
// עדכונים בזמן אמת דרך חיבור פתוח לשרת, ואם הוא חסום (למשל בסינון) - בדיקה כל כמה שניות.
// כל ההרשאות נבדקות בשרת; כאן רק מציגים את מה שמותר לכל אחד.

(() => {
'use strict';

const API = location.origin + '/salamon/api';
const EMOJIS = ['😊', '🙏', '👍', '❤️', '😂', '🙂', '😅', '🤔', '😮', '😢', '🎉', '✅', '❌', '🔥', '👏', '💪', '📞', '🎧', '⏳', '📩', '🙌', '😉', '🤝', '⭐'];
const COLORS = ['#1a73e8', '#0b8043', '#c5221f', '#e37400', '#8430ce', '#129eaf', '#d01884', '#5f6368', '#188038', '#a142f4'];
const ROLE = { owner: ['בעלים', 'owner'], admin: ['מנהל', 'admin'], moderator: ['מפקח', 'mod'] };
const DURATIONS = [[15, '15 דקות'], [60, 'שעה'], [1440, 'יום'], [10080, 'שבוע'], [43200, 'חודש'], [0, 'ללא הגבלה']];
const LOG_LABELS = { CREATE: 'יצירת הקבוצה', SETTINGS: 'הגדרות', JOIN: 'הצטרפות', JOIN_REQUEST: 'בקשת הצטרפות', LEAVE: 'עזיבה', APPROVE: 'אישור', REJECT: 'דחייה', REMOVE: 'הסרה', BAN: 'חסימה', UNBAN: 'ביטול חסימה', MUTE: 'השתקה', UNMUTE: 'ביטול השתקה', PROMOTE: 'מינוי למפקח', DEMOTE: 'הסרת מפקח', OWNER: 'מינוי לבעלים', RENAME: 'שינוי שם', INVITE_CREATE: 'יצירת הזמנה', INVITE_REVOKE: 'ביטול הזמנה', PIN: 'הצמדה', UNPIN: 'ביטול הצמדה', DELETE_MESSAGE: 'מחיקת הודעה', RESTORE_MESSAGE: 'שחזור הודעה', ADD_MEMBERS: 'הוספת חברים', ARCHIVE: 'ארכיון', UNARCHIVE: 'החזרה מארכיון' };

const $ = (s, r = document) => r.querySelector(s);
const $$ = (s, r = document) => [...r.querySelectorAll(s)];
const esc = v => String(v ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const ls = { get: k => { try { return localStorage.getItem(k); } catch (e) { return null; } }, set: (k, v) => { try { v === null ? localStorage.removeItem(k) : localStorage.setItem(k, v); } catch (e) {} } };
const ss = { get: k => { try { return sessionStorage.getItem(k); } catch (e) { return null; } }, set: (k, v) => { try { v === null ? sessionStorage.removeItem(k) : sessionStorage.setItem(k, v); } catch (e) {} } };

const S = {
    auth: {}, config: {}, me: null, groups: [], discover: [], canCreate: false, gid: null, info: null, messages: [], hash: '', hasMore: false, lastRead: 0, perms: {},
    replyTo: null, editId: null, attach: null, panel: null, manageTab: 'requests', search: '', typingAt: 0, typingPeople: {}, loadingOlder: false, fetching: false,
    ws: null, wsGroup: null, wsFails: 0, wsBlockedUntil: 0, pollTimer: null, unreadBelow: 0, inviteCode: null,
};

// ---------- תקשורת ----------

async function api(path, data = {}) {
    try {
        const res = await fetch(API + path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ ...S.auth, ...data }) });
        let d = {};
        try { d = await res.json(); } catch (e) {}
        const ok = res.ok && d.success !== false;
        if (res.status === 401 && S.auth.token && !path.startsWith('/gc/auth/')) { signOut(true); }
        return { ok, status: res.status, data: d, error: ok ? null : (d.error || 'משהו השתבש, נסו שוב') };
    } catch (e) { return { ok: false, status: 0, data: {}, error: navigator.onLine ? 'אין תקשורת עם השרת' : 'אין חיבור לאינטרנט' }; }
}

async function upload(path, file, fields) {
    const fd = new FormData();
    for (const [k, v] of Object.entries({ ...S.auth, ...fields })) if (v !== undefined && v !== null && v !== '') fd.append(k, v);
    fd.append('file', file, file.name);
    try {
        const res = await fetch(API + path, { method: 'POST', body: fd });
        let d = {};
        try { d = await res.json(); } catch (e) {}
        const ok = res.ok && d.success !== false;
        return { ok, data: d, error: ok ? null : (d.error || 'הקובץ לא נשלח') };
    } catch (e) { return { ok: false, data: {}, error: 'אין תקשורת עם השרת' }; }
}

function toast(msg, tone = '') {
    const el = document.createElement('div');
    el.className = `toast ${tone}`;
    el.textContent = msg;
    $('#toasts').appendChild(el);
    setTimeout(() => el.remove(), 3800);
}

// ---------- עזרי תצוגה ----------

function hue(str) { let h = 0; for (const c of String(str || '')) h = (h * 31 + c.charCodeAt(0)) % 360; return h; }
function avatar(name, { color, cls = '', online = false } = {}) {
    const letter = String(name || '?').trim().charAt(0) || '?';
    return `<span class="avatar ${cls}" style="background:${esc(color || `hsl(${hue(name)} 50% 45%)`)}">${esc(letter)}${online ? '<i class="on"></i>' : ''}</span>`;
}
function roleTag(role) { const r = ROLE[role]; return r ? `<span class="tag ${r[1]}">${r[0]}</span>` : ''; }
const parseDate = s => { const d = s ? new Date(String(s).replace(' ', 'T')) : null; return d && !isNaN(d) ? d : null; };
const hm = s => { const d = parseDate(s); return d ? d.toLocaleTimeString('he-IL', { hour: '2-digit', minute: '2-digit' }) : ''; };
const fullWhen = s => { const d = parseDate(s); return d ? d.toLocaleString('he-IL', { day: 'numeric', month: 'numeric', year: '2-digit', hour: '2-digit', minute: '2-digit' }) : ''; };
function shortWhen(s) { const d = parseDate(s); if (!d) return ''; const t = new Date(); t.setHours(0, 0, 0, 0); return d >= t ? hm(s) : d.toLocaleDateString('he-IL', { day: 'numeric', month: 'numeric' }); }
function dayLabel(d) { const t = new Date(); t.setHours(0, 0, 0, 0); const x = new Date(d); x.setHours(0, 0, 0, 0); const n = Math.round((t - x) / 86400000); return n === 0 ? 'היום' : n === 1 ? 'אתמול' : d.toLocaleDateString('he-IL', { weekday: 'long', day: 'numeric', month: 'long' }); }

// טקסט בטוח: קישורים לחיצים ו-@שם מודגש
function rich(text) {
    let h = esc(text).replace(/(https?:\/\/[^\s<]+[^\s<.,;:!?)\]'"])/g, u => `<a href="${u}" target="_blank" rel="noopener noreferrer">${u}</a>`);
    const names = ((S.info && S.info.members) || []).map(m => m.name).filter(Boolean).sort((a, b) => b.length - a.length);
    for (const n of names) {
        const e = esc(n).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
        h = h.replace(new RegExp(`@${e}`, 'g'), m => `<span class="at ${S.info && n === S.info.me.name ? 'at-me' : ''}">${m}</span>`);
    }
    return h;
}

// ---------- קבצים בצ'אט ----------
// ---------- קבצים בצ'אט ----------
// הקובץ נטען ישירות מהקישור שהשרת נותן (לא דרך הזיכרון של הדף), כך שגם סינון כמו נטפרי רואה ומעביר אותו כרגיל.
// לפי ההגדרה במרכז השליטה: קישור קבוע שנבדק מול עוגיית החיבור (כמו גוגל), או קישור חתום ומוגבל בזמן.
// כל הקבצים נפתחים בתוך הצ'אט (תמונה, וידאו, שמע, PDF, טקסט), ותמיד אפשר גם לשמור אותם.
// קובץ שהמנהל הגביל (צפייה חד-פעמית / מספר צפיות / תוקף) לא נטען אוטומטית, וכל פתיחה שלו נספרת.

// api: פונקציה שמחזירה את כתובת ה-API, auth: פונקציה שמחזירה את הטוקן לבקשה
function createChatFiles({ api, auth, esc, toast, onChange, viewer = 'user', thumbPath = '/chat/file-thumb', linkPath = '/chat/file-link' }) {
    const PDFJS = '/salamon/vendor/pdf.min.js';
    const PDFJS_WORKER = '/salamon/vendor/pdf.worker.min.js';
    const VIDEO_EXT = /\.(mp4|m4v|mov|3gp|mkv|avi|webm)$/i;
    const kind = (type, name) => {
        const t = String(type || '');
        // יש טלפונים שמסמנים סרטון mp4 כקובץ שמע
        if (t.startsWith('audio/') && /\.(mp4|m4v|mov|3gp|mkv|avi)$/i.test(String(name || ''))) return 'video';
        if ((!t || t === 'application/octet-stream') && VIDEO_EXT.test(String(name || ''))) return 'video';
        if (/^image\/(png|jpe?g|gif|webp|avif|bmp)$/.test(t)) return 'img';
        if (t.startsWith('video/')) return 'video';
        if (t.startsWith('audio/')) return 'audio';
        if (t === 'application/pdf') return 'pdf';
        if (t === 'text/plain') return 'text';
        return 'file';
    };

    function size(n) {
        if (!n) return '';
        if (n < 1024) return `${n} B`;
        if (n < 1024 * 1024) return `${Math.round(n / 1024)} KB`;
        return `${(n / 1024 / 1024).toFixed(1)} MB`;
    }
    function icon(type, name) {
        const t = String(type || ''), n = String(name || '').toLowerCase();
        if (t.startsWith('image/')) return 'fa-file-image';
        if (t.startsWith('audio/')) return 'fa-file-audio';
        if (t.startsWith('video/')) return 'fa-file-video';
        if (t === 'application/pdf') return 'fa-file-pdf';
        if (/\.(docx?|odt|rtf)$/.test(n)) return 'fa-file-word';
        if (/\.(xlsx?|ods|csv)$/.test(n)) return 'fa-file-excel';
        if (/\.(pptx?|odp)$/.test(n)) return 'fa-file-powerpoint';
        if (/\.(zip|rar|7z|gz)$/.test(n)) return 'fa-file-zipper';
        return 'fa-file-lines';
    }
    function when(str) {
        const d = str ? new Date(String(str).replace(' ', 'T')) : null;
        return d && !isNaN(d) ? d.toLocaleString('he-IL', { day: 'numeric', month: 'numeric', hour: '2-digit', minute: '2-digit' }) : '';
    }
    function limitText(f) {
        const parts = [];
        if (f.maxViews === 1) parts.push(viewer === 'admin' ? `צפייה חד-פעמית · ${f.views ? 'נצפה' : 'לא נצפה'}` : 'צפייה חד-פעמית');
        else if (f.maxViews !== null && f.maxViews !== undefined) parts.push(viewer === 'admin' ? `נצפה ${f.views}/${f.maxViews}` : `נותרו ${Math.max(0, f.maxViews - f.views)} צפיות`);
        else if (viewer === 'admin' && f.views) parts.push(`נצפה ${f.views} פעמים`);
        if (f.expiresAt) parts.push(`עד ${when(f.expiresAt)}`);
        return parts.join(' · ');
    }
    const BLOCKED = { expired: 'פג תוקף הקובץ', used: 'הקובץ כבר נצפה', revoked: 'הגישה לקובץ בוטלה' };
    const OPEN_TEXT = { img: 'לחץ לצפייה', video: 'לחץ לצפייה', audio: 'לחץ להשמעה', pdf: 'לחץ לפתיחה', text: 'לחץ לפתיחה', file: 'לחץ לפתיחה' };
    const OPEN_ICON = { video: 'fa-circle-play', audio: 'fa-circle-play' };

    function duration(sec) {
        if (!sec) return '';
        const s = Math.round(sec), h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), r = String(s % 60).padStart(2, '0');
        return h ? `${h}:${String(m).padStart(2, '0')}:${r}` : `${m}:${r}`;
    }

    // קישור לפתיחה: קובץ רגיל - הקישור שהגיע עם ההודעה (אם לא עומד לפוג); קובץ מוגבל - קישור חדש מהשרת, ואז נספרת צפייה
    // קישור קבוע (גישה לפי חיבור) לא פג; קישור חתום או אישור פתיחה - בודקים את מועד התפוגה שבו
    function linkExpired(u) {
        const s = String(u || '');
        if (!s) return true;
        const m = /[?&]e=(\d+)/.exec(s) || /\/(?:chat|groups|gc)\/f\/\d+\/[ft]\/(\d+)\//.exec(s);
        return !!m && Number(m[1]) * 1000 < Date.now() + 60000;
    }
    async function linkFor(id, f) {
        const limited = viewer === 'user' && f.limited && !f.master;
        if (!limited && f.url && !linkExpired(f.url)) return f.url;
        let res;
        try {
            res = await fetch(`${api()}${linkPath}`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ ...auth(), messageId: Number(id) }) });
        } catch (e) { throw new Error('שגיאת תקשורת מול השרת'); }
        let d = {};
        try { d = await res.json(); } catch (e) {}
        if (!res.ok || !d.url) throw new Error(d.error || 'לא ניתן לפתוח את הקובץ');
        if (!limited) { f.url = d.url; if (d.thumbUrl) f.thumbUrl = d.thumbUrl; }
        return d.url;
    }

    // ---------- תמונה מקדימה ----------
    // נוצרת בדפדפן של השולח לפני ההעלאה: פריים מהסרטון, העמוד הראשון של PDF, או תמונה מוקטנת
    const THUMB_MAX = 520;
    const timeout = (p, ms) => Promise.race([p, new Promise(r => setTimeout(() => r(null), ms))]);
    const toJpeg = c => new Promise(r => c.toBlob(r, 'image/jpeg', 0.8));
    function fit(w, h) {
        const s = Math.min(1, THUMB_MAX / Math.max(w, h));
        const c = document.createElement('canvas');
        c.width = Math.max(1, Math.round(w * s)); c.height = Math.max(1, Math.round(h * s));
        return c;
    }
    function once(el, ev) { return new Promise((res, rej) => { el.addEventListener(ev, res, { once: true }); el.addEventListener('error', rej, { once: true }); }); }
    // src: הקובץ שנבחר להעלאה (File), או קישור לקובץ שכבר בשרת
    const srcUrl = src => typeof src === 'string' ? src : URL.createObjectURL(src);
    const release = (src, url) => { if (typeof src !== 'string') URL.revokeObjectURL(url); };
    async function imageThumb(src, bytes) {
        const url = srcUrl(src);
        try {
            const img = new Image(); img.src = url; await once(img, 'load');
            const meta = { w: img.naturalWidth, h: img.naturalHeight };
            if (bytes < 120 * 1024) return { thumb: null, meta };
            const c = fit(meta.w, meta.h); c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
            return { thumb: await toJpeg(c), meta };
        } finally { release(src, url); }
    }
    async function videoThumb(src) {
        const url = srcUrl(src);
        const v = document.createElement('video');
        v.muted = true; v.playsInline = true; v.preload = 'auto'; v.src = url;
        try {
            await once(v, 'loadedmetadata');
            const meta = { duration: v.duration && isFinite(v.duration) ? v.duration : undefined, w: v.videoWidth || undefined, h: v.videoHeight || undefined };
            if (!v.videoWidth) return { thumb: null, meta };
            v.currentTime = Math.min(1, (meta.duration || 0) * 0.25);
            await timeout(once(v, 'seeked'), 4000);
            const c = fit(v.videoWidth, v.videoHeight); c.getContext('2d').drawImage(v, 0, 0, c.width, c.height);
            return { thumb: await toJpeg(c), meta };
        } finally { v.removeAttribute('src'); v.load(); release(src, url); }
    }
    const PDF_FONTS = '/salamon/vendor/standard_fonts/';
    async function pdfThumb(src) {
        const lib = await loadPdfJs();
        const doc = await lib.getDocument(typeof src === 'string' ? { url: src, standardFontDataUrl: PDF_FONTS } : { data: new Uint8Array(await src.arrayBuffer()), standardFontDataUrl: PDF_FONTS }).promise;
        const page = await doc.getPage(1);
        const base = page.getViewport({ scale: 1 });
        const vp = page.getViewport({ scale: THUMB_MAX / Math.max(base.width, base.height) });
        const c = document.createElement('canvas');
        c.width = Math.round(vp.width); c.height = Math.round(vp.height); c.dir = 'ltr'; c.style.direction = 'ltr';
        const ctx = c.getContext('2d'); ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, c.width, c.height);
        await page.render({ canvasContext: ctx, viewport: vp }).promise;
        return { thumb: await toJpeg(c), meta: { pages: doc.numPages, w: Math.round(base.width), h: Math.round(base.height) } };
    }
    async function makeThumb(src, type, name, bytes) {
        const k = kind(type || src.type, name || src.name);
        try {
            if (k === 'img') return await timeout(imageThumb(src, bytes ?? src.size), 8000);
            if (k === 'video') return await timeout(videoThumb(src), 10000);
            if (k === 'pdf') return await timeout(pdfThumb(src), 15000);
        } catch (e) {}
        return null;
    }
    // שדות שמצורפים להעלאה (thumb + meta), מוכנים פעם אחת לכל קובץ
    const prepared = new WeakMap();
    function prepare(file) {
        if (!prepared.has(file)) prepared.set(file, makeThumb(file).then(t => t ? { thumb: t.thumb || undefined, meta: JSON.stringify(t.meta || {}) } : {}).catch(() => ({})));
        return prepared.get(file);
    }
    // קובץ ישן בלי תמונה מקדימה: מכינים אותה מהקובץ שנפתח (דרך הקישור שלו) ושולחים לשרת
    async function backfill(id, f, url) {
        if (f.thumb || !['img', 'video', 'pdf'].includes(kind(f.type, f.name))) return;
        const t = await makeThumb(url, f.type, f.name, f.size);
        if (!t || (!t.thumb && !t.meta)) return;
        const fd = new FormData();
        for (const [k, v] of Object.entries(auth())) if (v) fd.append(k, v);
        fd.append('messageId', String(id));
        fd.append('meta', JSON.stringify(t.meta || {}));
        if (t.thumb) fd.append('thumb', t.thumb, 'thumb.jpg');
        const r = await fetch(`${api()}${thumbPath}`, { method: 'POST', body: fd }).catch(() => null);
        if (r && r.ok) {
            f.meta = f.meta || t.meta;
            if (t.thumb) f.thumb = true;
            if (onChange) onChange();
        }
    }

    // ---------- נגן הקלטות בתוך הבועה (כמו וואטסאפ) ----------
    // נגן אחד לכל הצ'אט; הקובץ יורד פעם אחת (כמו הורדה רגילה) ומתנגן מהעותק שבזיכרון
    const voiceFiles = new Map();
    const voiceBlobs = new Map();
    const VS = { key: '', audio: null, loading: false, pct: 0 };
    const voiceEls = key => document.querySelectorAll(`.cf-voice[data-voice="${CSS.escape(key)}"]`);
    function voiceHtml(f, key) {
        const meta = f.meta || {};
        const on = VS.key === key, a = on ? VS.audio : null;
        const dur = a && isFinite(a.duration) && a.duration ? a.duration : meta.duration || 0;
        const icon = on && VS.loading ? 'fa-circle-notch fa-spin' : a && !a.paused ? 'fa-pause' : 'fa-play';
        const pos = a && dur ? Math.round(a.currentTime / dur * 1000) : 0;
        const time = on && VS.loading && VS.pct ? `${VS.pct}%` : a && a.currentTime ? duration(a.currentTime) || '0:00' : duration(dur) || '0:00';
        return `<div class="cf-voice" data-voice="${esc(key)}" dir="ltr"><button type="button" class="cf-vplay" data-vc="play" aria-label="השמעה"><i class="fa-solid ${icon}"></i></button><input type="range" class="cf-vbar" data-vc="seek" min="0" max="1000" value="${pos}" aria-label="מיקום"><small class="cf-vtime">${time}</small><button type="button" class="cf-vdl" data-vc="save" aria-label="שמירה" title="שמירה למכשיר"><i class="fa-solid fa-download"></i></button></div>`;
    }
    function voicePaint(key) {
        const f = voiceFiles.get(key);
        if (!f) return;
        voiceEls(key).forEach(el => {
            const tmp = document.createElement('div'); tmp.innerHTML = voiceHtml(f, key);
            const n = tmp.firstChild;
            el.querySelector('.cf-vplay').innerHTML = n.querySelector('.cf-vplay').innerHTML;
            el.querySelector('.cf-vtime').textContent = n.querySelector('.cf-vtime').textContent;
            const bar = el.querySelector('.cf-vbar');
            if (document.activeElement !== bar) bar.value = n.querySelector('.cf-vbar').value;
            el.classList.toggle('on', VS.key === key);
        });
    }
    function voiceStop() {
        const k = VS.key;
        if (VS.audio) { VS.audio.pause(); VS.audio.removeAttribute('src'); VS.audio.load(); }
        VS.key = ''; VS.audio = null; VS.loading = false; VS.pct = 0;
        if (k) voicePaint(k);
    }
    async function voiceBlob(key, f) {
        if (voiceBlobs.has(key)) return voiceBlobs.get(key);
        const url = await linkFor(key, f);
        try {
            const r = await fetch(url + (url.includes('?') ? '&' : '?') + 'dl=1');
            if (!r.ok) throw new Error('HTTP ' + r.status);
            const total = Number(r.headers.get('content-length')) || f.size || 0;
            const parts = []; let got = 0;
            if (r.body && total) {
                const rd = r.body.getReader();
                for (;;) {
                    const { done, value } = await rd.read();
                    if (done) break;
                    parts.push(value); got += value.length;
                    if (VS.key === key) { VS.pct = Math.min(99, Math.floor(got * 100 / total)); voicePaint(key); }
                }
            } else parts.push(await r.blob());
            const b = new Blob(parts, { type: f.type || '' });
            if (!b.size) throw new Error('empty');
            const u = URL.createObjectURL(b);
            voiceBlobs.set(key, u);
            return u;
        } catch (e) { return url; } // ההורדה נכשלה: מנסים הזרמה רגילה
    }
    async function voicePlay(key) {
        const f = voiceFiles.get(key);
        if (!f) return;
        if (VS.key === key && VS.audio) { if (VS.audio.paused) VS.audio.play().catch(() => {}); else VS.audio.pause(); return; }
        if (VS.key === key && VS.loading) return;
        voiceStop();
        document.querySelectorAll('video, audio').forEach(m => { if (!m.paused) m.pause(); });
        VS.key = key; VS.loading = true; voicePaint(key);
        let src;
        try { src = await voiceBlob(key, f); } catch (e) { if (VS.key === key) voiceStop(); toast(e.message || 'לא ניתן להשמיע את ההקלטה'); return; }
        if (VS.key !== key) return;
        const a = new Audio();
        VS.audio = a;
        const paint = () => { if (VS.audio === a) voicePaint(key); };
        ['play', 'pause', 'timeupdate', 'loadedmetadata', 'durationchange'].forEach(ev => a.addEventListener(ev, paint));
        a.addEventListener('playing', () => { if (VS.audio === a) { VS.loading = false; paint(); } });
        a.addEventListener('ended', () => { if (VS.audio !== a) return; a.currentTime = 0; paint(); });
        a.addEventListener('error', () => {
            if (VS.audio !== a) return;
            if (src.startsWith('blob:')) { // העותק לא התנגן: ניסיון אחד בהזרמה
                URL.revokeObjectURL(src); voiceBlobs.delete(key);
                linkFor(key, f).then(u => { if (VS.audio === a) { src = u; a.src = u; a.play().catch(() => {}); } }).catch(() => {});
                return;
            }
            voiceStop(); toast('הדפדפן לא מצליח להשמיע את ההקלטה. אפשר לשמור אותה למכשיר.');
        });
        a.src = src;
        a.play().catch(() => { if (VS.audio === a) { VS.loading = false; paint(); } });
        if (!limitedFile(f)) backfillVoice(key, f, a);
    }
    const limitedFile = f => viewer === 'user' && f.limited && !f.master;
    function backfillVoice(key, f, a) { a.addEventListener('loadedmetadata', () => { if (isFinite(a.duration) && a.duration && !(f.meta || {}).duration) f.meta = { ...(f.meta || {}), duration: a.duration }; }, { once: true }); }
    document.addEventListener('click', e => {
        const b = e.target.closest('.cf-voice [data-vc]');
        if (!b) return;
        e.stopPropagation();
        if (b.dataset.vc === 'seek') return;
        e.preventDefault();
        const key = b.closest('.cf-voice').dataset.voice;
        if (b.dataset.vc === 'play') voicePlay(key);
        else if (b.dataset.vc === 'save') { const f = voiceFiles.get(key); if (f) linkFor(key, f).then(u => save(u, f.name)).catch(e2 => toast(e2.message)); }
    }, true);
    document.addEventListener('input', e => {
        const bar = e.target.closest && e.target.closest('.cf-voice .cf-vbar');
        if (!bar) return;
        const key = bar.closest('.cf-voice').dataset.voice;
        if (VS.key !== key || !VS.audio || !isFinite(VS.audio.duration)) { if (VS.key !== key) bar.value = 0; return; }
        VS.audio.currentTime = bar.value / 1000 * VS.audio.duration;
    }, true);

    function card(cls, ic, name, sub, attrs = '', tail = '') {
        return `<div class="cf-card ${cls}" ${attrs}><i class="fa-solid ${ic}"></i><span><b>${esc(name)}</b><small>${sub}</small></span>${tail}</div>`;
    }

    // state: 'up' (עולה), 'failed' (ההעלאה נכשלה), או ריק להודעה שנשמרה
    function html(f, id, state) {
        if (!f) return '';
        const t = String(f.type || ''), k = kind(t, f.name), key = String(id), meta = f.meta || {};
        if (state) return card('', icon(t, f.name), f.name, state === 'failed' ? 'לא נשלח · לחץ לשליחה חוזרת' : '<i class="fa-solid fa-circle-notch fa-spin"></i> מעלה…');
        const lim = f.limited || (viewer === 'admin' && f.views) ? limitText(f) : '';
        const badge = viewer === 'admin' && lim ? `<div class="cf-limit ${f.blocked ? 'off' : ''}"><i class="fa-solid fa-${f.blocked ? 'ban' : 'eye'}"></i> ${esc(lim)}${f.blocked ? ` · ${esc(BLOCKED[f.blocked] || '')}` : ''}</div>` : '';
        const openAttrs = `role="button" tabindex="0" data-file-open="${esc(key)}"`;
        if (viewer === 'user' && !f.available) return card('off', 'fa-lock', f.name, esc(BLOCKED[f.blocked] || 'הקובץ אינו זמין'));
        if (viewer === 'user' && f.limited && !f.master) return card('locked', 'fa-lock', f.name, `${esc(lim)} · ${OPEN_TEXT[k]}`, openAttrs, '<i class="fa-solid fa-eye cf-act"></i>');
        const pic = (thumb) => {
            const ratio = meta.w && meta.h ? ` style="aspect-ratio:${meta.w}/${meta.h}"` : '';
            return `<img src="${esc(thumb ? f.thumbUrl : f.url)}" loading="lazy" decoding="async" alt=""${ratio}>`;
        };
        if (k === 'img' && (f.thumbUrl || f.url)) return `<button type="button" class="cf-img" data-file-open="${esc(key)}" aria-label="${esc(f.name)}">${pic(!!f.thumbUrl)}</button>${badge}`;
        if (k === 'video' && f.thumbUrl) {
            return `<button type="button" class="cf-img cf-video" data-file-open="${esc(key)}" aria-label="${esc(f.name)}">${pic(true)}<span class="cf-play"><i class="fa-solid fa-play"></i></span>${meta.duration ? `<span class="cf-dur"><i class="fa-solid fa-video"></i> ${esc(duration(meta.duration))}</span>` : ''}</button>${badge}`;
        }
        if (k === 'pdf' && f.thumbUrl) {
            return `<button type="button" class="cf-img cf-doc" data-file-open="${esc(key)}" aria-label="${esc(f.name)}">${pic(true)}<span class="cf-doc-bar"><i class="fa-solid fa-file-pdf"></i><b>${esc(f.name)}</b><small>${meta.pages ? `${meta.pages} עמ' · ` : ''}${esc(size(f.size))}</small></span></button>${badge}`;
        }
        if (k === 'audio') { voiceFiles.set(key, f); return voiceHtml(f, key) + badge; }
        const extra = k === 'video' && meta.duration ? `${esc(duration(meta.duration))} · ` : k === 'pdf' && meta.pages ? `${meta.pages} עמ' · ` : '';
        return card(k === 'video' || k === 'audio' ? 'media' : '', OPEN_ICON[k] || icon(t, f.name), f.name, `${extra}${esc(size(f.size))} · ${OPEN_TEXT[k]}`, openAttrs, `<i class="fa-solid fa-${k === 'video' || k === 'audio' ? 'play' : 'eye'} cf-act"></i>`) + badge;
    }

    // תמונה שלא נטענה (למשל קישור שפג) מסומנת, ובלחיצה עליה נוצר קישור חדש
    function hydrate(root) {
        if (!root) return;
        root.querySelectorAll('.cf-img img:not([data-watch])').forEach(el => {
            el.dataset.watch = '1';
            el.addEventListener('error', () => el.closest('.cf-img')?.classList.add('broken'), { once: true });
        });
    }

    function save(url, name) {
        const a = document.createElement('a');
        a.href = url + (url.includes('?') ? '&' : '?') + 'dl=1'; a.download = name || 'file'; a.rel = 'noopener';
        document.body.appendChild(a); a.click(); a.remove();
    }

    let pdfjsReady = null;
    function loadPdfJs() {
        if (window.pdfjsLib) return Promise.resolve(window.pdfjsLib);
        if (!pdfjsReady) {
            pdfjsReady = new Promise((resolve, reject) => {
                const s = document.createElement('script');
                s.src = PDFJS;
                s.onload = () => { if (!window.pdfjsLib) return reject(new Error('pdf')); window.pdfjsLib.GlobalWorkerOptions.workerSrc = PDFJS_WORKER; resolve(window.pdfjsLib); };
                s.onerror = () => { pdfjsReady = null; reject(new Error('pdf')); };
                document.head.appendChild(s);
            });
        }
        return pdfjsReady;
    }

    // הצגת PDF בתוך הצ'אט, עמוד אחרי עמוד (גם בטלפונים, שבהם הדפדפן היה מוריד את הקובץ)
    async function renderPdf(url, body, isOpen) {
        body.innerHTML = '<div class="cf-v-wait"><i class="fa-solid fa-circle-notch fa-spin"></i> טוען מסמך…</div>';
        const lib = await loadPdfJs();
        const doc = await lib.getDocument({ url, standardFontDataUrl: PDF_FONTS }).promise;
        body.innerHTML = '';
        const width = Math.min(body.clientWidth - 20, 900);
        const dpr = Math.min(window.devicePixelRatio || 1, 2);
        for (let n = 1; n <= Math.min(doc.numPages, 300); n++) {
            if (!isOpen()) return;
            const page = await doc.getPage(n);
            const base = page.getViewport({ scale: 1 });
            const vp = page.getViewport({ scale: (width / base.width) * dpr });
            const canvas = document.createElement('canvas');
            // הטקסט במסמך כבר ממוקם במדויק; כיוון ימין-לשמאל של הדף היה מזיז כל אות
            canvas.dir = 'ltr';
            canvas.style.direction = 'ltr';
            canvas.width = vp.width; canvas.height = vp.height;
            canvas.style.width = `${Math.round(vp.width / dpr)}px`;
            body.appendChild(canvas);
            await page.render({ canvasContext: canvas.getContext('2d'), viewport: vp }).promise;
        }
    }

    // אודיו/וידאו מנוגנים מעותק שהורד (blob) ולא בהזרמה ישירה: יש מסננים (כמו נטפרי)
    // שחוסמים הזרמת מדיה אבל מעבירים הורדה רגילה. רק אם זה נכשל מנסים הזרמה רגילה.
    const BLOB_MEDIA_MAX = 300 * 1024 * 1024;
    function playMedia(el, url, f, alive, fail) {
        let inline = false;
        const tryInline = () => {
            if (!alive()) return;
            if (inline) return fail();
            inline = true;
            el.addEventListener('error', () => { if (alive()) fail(); }, { once: true });
            el.src = url;
        };
        if (f.size && f.size > BLOB_MEDIA_MAX) return tryInline();
        const box = el.parentElement;
        const st = document.createElement('div');
        st.className = 'cf-v-load';
        st.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i> <span>טוען…</span>';
        box.appendChild(st);
        const pct = st.querySelector('span');
        fetch(url + (url.includes('?') ? '&' : '?') + 'dl=1').then(async r => {
            if (!r.ok) throw new Error('HTTP ' + r.status);
            const total = Number(r.headers.get('content-length')) || f.size || 0;
            let blob;
            if (r.body && total) {
                const rd = r.body.getReader(), parts = [];
                let got = 0;
                for (;;) {
                    const { done, value } = await rd.read();
                    if (done) break;
                    if (!alive()) { rd.cancel().catch(() => {}); return; }
                    parts.push(value); got += value.length;
                    pct.textContent = `טוען… ${Math.min(99, Math.floor(got * 100 / total))}%`;
                }
                blob = new Blob(parts, { type: f.type || '' });
            } else blob = new Blob([await r.blob()], { type: f.type || '' });
            if (!alive() || !blob.size) throw new Error('empty');
            st.remove();
            el._blob = URL.createObjectURL(blob);
            el.addEventListener('error', () => {
                if (!alive()) return;
                URL.revokeObjectURL(el._blob); el._blob = null;
                tryInline();
            }, { once: true });
            el.src = el._blob;
        }).catch(() => { st.remove(); tryInline(); });
    }

    function viewerOpen(url, f) {
        const k = kind(f.type, f.name);
        const ov = document.createElement('div');
        ov.className = 'cf-viewer';
        ov.innerHTML = `<div class="cf-v-bar"><b>${esc(f.name)}</b><small>${esc(size(f.size))}</small><button type="button" class="cf-v-btn" data-v="save" aria-label="שמירה" title="שמירה למכשיר"><i class="fa-solid fa-download"></i></button><button type="button" class="cf-v-btn" data-v="close" aria-label="סגירה"><i class="fa-solid fa-xmark"></i></button></div>
            <div class="cf-v-body ${k === 'pdf' || k === 'text' ? 'doc' : ''}"></div>
            ${f.limited && viewer === 'user' && !f.master ? `<div class="cf-v-note"><i class="fa-solid fa-lock"></i> ${esc(limitText(f))}</div>` : ''}`;
        const body = ov.querySelector('.cf-v-body');
        let open = true;
        if (k === 'img') body.innerHTML = `<img src="${esc(url)}" alt="">`;
        else if (k === 'video') body.innerHTML = `<video controls autoplay playsinline preload="metadata"></video>`;
        else if (k === 'audio') body.innerHTML = `<div class="cf-v-audio"><i class="fa-solid fa-music"></i><audio controls autoplay></audio></div>`;
        else if (k === 'text') fetch(url).then(r => r.text()).then(t => { if (open) body.innerHTML = `<pre class="cf-v-text">${esc(t.slice(0, 500000))}</pre>`; }).catch(() => {});
        else if (k === 'pdf') renderPdf(url, body, () => open).catch(() => {
            if (open) body.innerHTML = `<div class="cf-v-file"><i class="fa-solid fa-file-pdf"></i><b>${esc(f.name)}</b><p>לא ניתן להציג את המסמך כאן.</p><button type="button" class="cf-v-dl" data-v="save"><i class="fa-solid fa-download"></i> שמירה למכשיר</button></div>`;
        });
        else body.innerHTML = `<div class="cf-v-file"><i class="fa-solid ${icon(f.type, f.name)}"></i><b>${esc(f.name)}</b><p>${esc(size(f.size))} · אין תצוגה מקדימה לסוג קובץ זה</p><button type="button" class="cf-v-dl" data-v="save"><i class="fa-solid fa-download"></i> שמירה למכשיר</button></div>`;
        if (k === 'video') body.querySelector('video').addEventListener('loadedmetadata', e => {
            // הקול מתנגן אבל אין תמונה: הדפדפן לא מכיר את הקידוד של הסרטון (למשל HEVC מחלק מהטלפונים)
            if (open && !e.target.videoWidth) body.insertAdjacentHTML('beforeend', '<div class="cf-v-warn"><i class="fa-solid fa-circle-info"></i> הדפדפן הזה לא מצליח להציג את התמונה של הסרטון (רק את הקול). אפשר לשמור אותו ולצפות בו בגלריה של המכשיר.</div>');
        });
        if (k === 'video' || k === 'audio') playMedia(body.querySelector(k), url, f, () => open, () => {
            if (open) body.innerHTML = `<div class="cf-v-file"><i class="fa-solid ${k === 'video' ? 'fa-file-video' : 'fa-file-audio'}"></i><b>${esc(f.name)}</b><p>הדפדפן הזה לא מצליח ${k === 'video' ? 'להציג את הסרטון' : 'לנגן את ההקלטה'}. אפשר לשמור ${k === 'video' ? 'אותו ולצפות בו' : 'אותה ולשמוע אותה'} במכשיר.</p><button type="button" class="cf-v-dl" data-v="save"><i class="fa-solid fa-download"></i> שמירה למכשיר</button></div>`;
        });

        const close = () => { open = false; ov.querySelectorAll('video, audio').forEach(m => { m.pause(); m.removeAttribute('src'); m.load(); if (m._blob) URL.revokeObjectURL(m._blob); }); ov.remove(); document.removeEventListener('keydown', onKey, true); };
        const onKey = e => { if (e.key === 'Escape') { e.stopPropagation(); close(); } };
        ov.addEventListener('click', e => {
            const b = e.target.closest('[data-v]');
            if (b && b.dataset.v === 'save') { save(url, f.name); return; }
            if (b || e.target === ov || e.target === body) close();
        });
        document.addEventListener('keydown', onKey, true);
        document.body.appendChild(ov);
    }

    async function open(id, f) {
        if (!f) return;
        const key = String(id);
        const limited = viewer === 'user' && f.limited && !f.master;
        try {
            const url = await linkFor(key, f);
            viewerOpen(url, f);
            if (!limited) backfill(key, f, url).catch(() => {});
        } catch (e) {
            toast(e.message);
        }
        if (limited && onChange) onChange();
    }

    function clear() {}

    return { html, hydrate, open, clear, size, icon, limitText, prepare };
}

function injectChatFileStyles() {
    if (document.getElementById('cf-styles')) return;
    const css = document.createElement('style');
    css.id = 'cf-styles';
    css.textContent = `
    .cf-card { display: flex; align-items: center; gap: 10px; min-width: 210px; max-width: 290px; padding: 9px 11px; margin: 1px 0 4px; border-radius: 9px; background: rgba(127,127,127,.13); color: inherit; text-align: start; }
    .cf-card[data-file-open] { cursor: pointer; }
    .cf-card[data-file-open]:hover { background: rgba(127,127,127,.2); }
    .cf-card > i:first-child { font-size: 1.6rem; color: #3b82f6; flex-shrink: 0; }
    .cf-card.media > i:first-child { color: #16a34a; font-size: 1.9rem; }
    .cf-card.locked > i:first-child { color: #f59e0b; }
    .cf-card.off { opacity: .75; }
    .cf-card.off > i:first-child { color: #94a3b8; }
    .cf-card span { flex: 1; min-width: 0; line-height: 1.3; }
    .cf-card b { display: block; font-size: .86rem; font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .cf-card small { font-size: .73rem; opacity: .75; }
    .cf-card .cf-act { opacity: .7; }
    .cf-img { display: block; padding: 0; border: none; background: none; cursor: zoom-in; margin: 0 0 4px; border-radius: 8px; overflow: hidden; }
    .cf-img img { display: block; max-width: min(300px, 100%); max-height: 280px; object-fit: cover; }
    .cf-img img { min-width: 120px; min-height: 80px; }
    .cf-img.broken img { width: 220px; height: 60px; }
    .cf-img img { background: rgba(127,127,127,.15); }
    .cf-video, .cf-doc { position: relative; }
    .cf-video img { min-width: 200px; min-height: 120px; max-height: 300px; }
    .cf-play { position: absolute; inset: 0; margin: auto; width: 54px; height: 54px; border-radius: 50%; background: rgba(0,0,0,.55); color: #fff; display: grid; place-items: center; font-size: 1.25rem; padding-inline-start: 4px; box-shadow: 0 2px 12px rgba(0,0,0,.35); pointer-events: none; }
    .cf-dur { position: absolute; bottom: 6px; inset-inline-start: 6px; padding: 2px 7px; border-radius: 6px; background: rgba(0,0,0,.6); color: #fff; font-size: .72rem; direction: ltr; pointer-events: none; }
    .cf-doc { width: 260px; max-width: 100%; background: rgba(127,127,127,.13); text-align: start; }
    .cf-doc img { width: 100%; max-width: none; height: 150px; max-height: none; object-fit: cover; object-position: top; background: #fff; }
    .cf-doc-bar { display: flex; align-items: center; gap: 8px; padding: 8px 10px; color: inherit; }
    .cf-doc-bar i { color: #ef4444; font-size: 1.3rem; }
    .cf-doc-bar b { flex: 1; min-width: 0; font-size: .82rem; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .cf-doc-bar small { font-size: .7rem; opacity: .75; white-space: nowrap; }
    .cf-v-warn { position: absolute; bottom: 70px; inset-inline: 16px; margin: auto; max-width: 460px; padding: 10px 14px; border-radius: 10px; background: rgba(15,23,42,.92); color: #fde68a; font-size: .85rem; text-align: center; }
    .cf-limit { font-size: .72rem; opacity: .85; margin: -1px 0 4px; }
    .cf-limit.off { color: #ef4444; opacity: 1; }
    .cf-viewer { position: fixed; inset: 0; z-index: 3000; display: flex; flex-direction: column; background: rgba(2,6,23,.97); color: #fff; direction: rtl; font-family: inherit; animation: cfFade .15s ease; }
    @keyframes cfFade { from { opacity: 0; } }
    .cf-v-bar { display: flex; align-items: center; gap: 8px; padding: 10px 14px; flex-shrink: 0; }
    .cf-v-bar b { flex: 1; min-width: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-size: .95rem; }
    .cf-v-bar small { opacity: .6; font-size: .78rem; direction: ltr; }
    .cf-v-btn { width: 40px; height: 40px; border-radius: 50%; border: none; background: rgba(255,255,255,.12); color: #fff; cursor: pointer; font-size: 1rem; flex-shrink: 0; }
    .cf-v-btn:hover { background: rgba(255,255,255,.22); }
    .cf-v-body { position: relative; flex: 1; min-height: 0; display: flex; align-items: center; justify-content: center; padding: 10px; }
    .cf-v-body.doc { flex-direction: column; justify-content: flex-start; gap: 10px; overflow: auto; -webkit-overflow-scrolling: touch; }
    .cf-v-body img, .cf-v-body video { max-width: 100%; max-height: 100%; object-fit: contain; border-radius: 6px; background: #000; }
    .cf-v-body canvas { display: block; max-width: 100%; height: auto; background: #fff; border-radius: 4px; box-shadow: 0 4px 20px rgba(0,0,0,.4); flex-shrink: 0; }
    .cf-v-audio { display: flex; flex-direction: column; align-items: center; gap: 22px; width: min(460px, 100%); }
    .cf-v-audio > i { font-size: 4rem; opacity: .5; }
    .cf-v-audio audio { width: 100%; }
    .cf-voice { display: flex; align-items: center; gap: 8px; min-width: 220px; max-width: 300px; padding: 6px 8px; margin: 0 0 4px; border-radius: 22px; background: rgba(127,127,127,.15); }
    .cf-vplay { flex: none; width: 38px; height: 38px; border-radius: 50%; border: none; background: #25a36f; color: #fff; display: flex; align-items: center; justify-content: center; cursor: pointer; font-size: .95rem; }
    .cf-vplay .fa-play { margin-left: 2px; }
    .cf-vbar { flex: 1; min-width: 60px; accent-color: #25a36f; cursor: pointer; margin: 0; }
    .cf-vtime { flex: none; min-width: 34px; font-variant-numeric: tabular-nums; opacity: .8; font-size: .78rem; text-align: center; }
    .cf-vdl { flex: none; border: none; background: none; color: inherit; opacity: .55; cursor: pointer; padding: 4px; }
    .cf-vdl:hover { opacity: 1; }
    .cf-v-load { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; gap: 8px; color: #fff; font-size: 1rem; pointer-events: none; }
    .cf-v-audio .cf-v-load { position: static; }
    .cf-v-text { width: min(900px, 100%); margin: 0; padding: 18px; background: #fff; color: #0f172a; border-radius: 8px; white-space: pre-wrap; word-wrap: break-word; font: 14px/1.6 ui-monospace, monospace; text-align: start; direction: auto; }
    .cf-v-file, .cf-v-wait { margin: auto; text-align: center; max-width: 340px; }
    .cf-v-file > i { font-size: 4rem; color: #60a5fa; display: block; margin-bottom: 14px; }
    .cf-v-file b { display: block; font-size: 1rem; word-break: break-word; }
    .cf-v-file p { opacity: .7; font-size: .88rem; margin: 6px 0 18px; }
    .cf-v-dl { border: none; border-radius: 999px; padding: 11px 22px; background: #16a34a; color: #fff; font: inherit; font-weight: 600; cursor: pointer; }
    .cf-v-note { text-align: center; padding: 10px 14px 16px; font-size: .85rem; color: #fcd34d; flex-shrink: 0; }
    `;
    document.head.appendChild(css);
}


const F = createChatFiles({
    api: () => API, auth: () => S.auth, esc, viewer: 'user', thumbPath: '/gc/file-thumb', linkPath: '/gc/file-link',
    toast: msg => toast(msg, 'bad'),
    onChange: () => { S.hash = ''; loadMessages(); },
});

// ---------- כניסה, הרשמה, שכחתי סיסמה ----------

function showGate(html) {
    $('#splash').hidden = true; $('#app').hidden = true; $('#gate').hidden = false;
    $('#gate-body').innerHTML = html;
}

async function inviteHeader() {
    if (!S.inviteCode) return '';
    if (!S.invite) { const r = await api('/gc/invite/info', { code: S.inviteCode }); S.invite = r.ok ? r.data : { error: r.error }; }
    if (S.invite.error) return `<div class="alert bad">${esc(S.invite.error)}</div>`;
    const g = S.invite.group;
    return `<div class="gate-group">${avatar(g.name, { color: g.color, cls: 'group' })}<div><b>הוזמנת לקבוצה ${esc(g.name)}</b><div class="muted">${g.members} חברים${g.description ? ' · ' + esc(g.description) : ''}</div></div></div>`;
}

async function showAuth(tab = 'login', note = '') {
    const c = S.config;
    const regOpen = c.registration === 'open' || (c.registration === 'invite' && S.inviteCode && S.invite && !S.invite.error);
    if (tab === 'register' && !regOpen) tab = 'login';
    const salamonToken = ls.get('userToken');
    const salamon = c.salamonLogin ? `<div class="divider">או</div>
        ${salamonToken ? '<button class="btn block salamon-btn" data-act="auth-salamon"><i class="fa-solid fa-right-to-bracket"></i> כניסה עם החשבון שלי בעכשיו סלומון</button>'
            : '<a class="btn block" href="/salamon" data-act="remember-return"><i class="fa-solid fa-right-to-bracket"></i> יש לי חשבון בעכשיו סלומון</a><p class="muted" style="margin:8px 0 0">התחברו באתר, ואז חזרו לכאן.</p>'}` : '';
    const form = tab === 'register' ? `<form id="auth-form" data-mode="register">
            <div class="field"><label>שם מלא (כך יראו אותך בקבוצות)</label><input class="input" name="displayName" required minlength="2" maxlength="40" autocomplete="name"></div>
            <div class="field"><label>שם משתמש</label><input class="input ltr" name="username" required pattern="[A-Za-z0-9][A-Za-z0-9._]{2,29}" autocomplete="username" placeholder="israel.cohen"><small>אותיות באנגלית, ספרות, נקודה או קו תחתון</small></div>
            <div class="field"><label>מייל (לשחזור סיסמה, לא חובה)</label><input class="input ltr" name="email" type="email" autocomplete="email"></div>
            <div class="field"><label>סיסמה</label><input class="input ltr" name="password" type="password" required minlength="8" autocomplete="new-password"><small>לפחות 8 תווים, אותיות וספרות</small></div>
            <label class="check"><input type="checkbox" name="remember" checked> להישאר מחובר/ת במכשיר הזה</label>
            <button class="btn primary block">יצירת חשבון</button>
        </form>` : `<form id="auth-form" data-mode="login">
            <div class="field"><label>שם משתמש או מייל</label><input class="input ltr" name="login" required autocomplete="username"></div>
            <div class="field"><label>סיסמה</label><input class="input ltr" name="password" type="password" required autocomplete="current-password"></div>
            <label class="check"><input type="checkbox" name="remember" checked> להישאר מחובר/ת במכשיר הזה</label>
            <button class="btn primary block">כניסה</button>
            <p style="margin:12px 0 0"><button type="button" class="link" data-act="auth-forgot">שכחתי סיסמה</button></p>
        </form>`;
    showGate(`<h1>קבוצות · עכשיו סלומון</h1><p>צ'אט קבוצתי לצוותים, מתנדבים וקהילות.</p>
        ${await inviteHeader()}
        ${note ? `<div class="alert info">${esc(note)}</div>` : ''}
        <div class="gate-tabs"><button class="${tab === 'login' ? 'on' : ''}" data-act="auth-tab" data-tab="login">כניסה</button>${regOpen ? `<button class="${tab === 'register' ? 'on' : ''}" data-act="auth-tab" data-tab="register">הרשמה</button>` : ''}</div>
        <div id="auth-err"></div>${form}${salamon}
        ${c.registration === 'closed' && tab === 'login' ? '<p class="muted" style="margin-top:14px">חשבונות חדשים נפתחים על ידי ההנהלה.</p>' : ''}`);
    $('#auth-form').addEventListener('submit', submitAuth);
}

async function submitAuth(e) {
    e.preventDefault();
    const f = e.target, btn = f.querySelector('button.primary');
    const data = Object.fromEntries(new FormData(f).entries());
    data.remember = !!f.remember.checked;
    if (f.dataset.mode === 'register' && S.inviteCode) data.inviteCode = S.inviteCode;
    btn.disabled = true;
    const r = await api(f.dataset.mode === 'register' ? '/gc/auth/register' : '/gc/auth/login', data);
    btn.disabled = false;
    if (!r.ok) { $('#auth-err').innerHTML = `<div class="alert bad">${esc(r.error)}</div>`; return; }
    signedIn(r.data.token, data.remember);
}

async function salamonLogin() {
    const r = await api('/gc/auth/salamon', { userToken: ls.get('userToken'), remember: true });
    if (!r.ok) { $('#auth-err') ? ($('#auth-err').innerHTML = `<div class="alert bad">${esc(r.error)}</div>`) : toast(r.error, 'bad'); return; }
    signedIn(r.data.token, true);
}

function showForgot(step = 1, login = '') {
    showGate(`<h1>שחזור סיסמה</h1>
        <p>${step === 1 ? 'נשלח קוד לאיפוס למייל של החשבון.' : 'הזינו את הקוד שקיבלתם במייל ובחרו סיסמה חדשה.'}</p>
        <div id="auth-err"></div>
        <form id="forgot-form">
            ${step === 1 ? '<div class="field"><label>שם משתמש או מייל</label><input class="input ltr" name="login" required></div><button class="btn primary block">שליחת קוד</button>'
                : `<input type="hidden" name="login" value="${esc(login)}"><div class="field"><label>קוד מהמייל</label><input class="input ltr" name="code" required inputmode="numeric" maxlength="6" autocomplete="one-time-code"></div>
                   <div class="field"><label>סיסמה חדשה</label><input class="input ltr" name="password" type="password" required minlength="8" autocomplete="new-password"></div><button class="btn primary block">איפוס והתחברות</button>`}
        </form>
        <p style="margin-top:14px"><button class="link" data-act="auth-tab" data-tab="login">חזרה לכניסה</button></p>`);
    $('#forgot-form').addEventListener('submit', async e => {
        e.preventDefault();
        const d = Object.fromEntries(new FormData(e.target).entries());
        const r = await api(step === 1 ? '/gc/auth/forgot' : '/gc/auth/reset', d);
        if (!r.ok) { $('#auth-err').innerHTML = `<div class="alert bad">${esc(r.error)}</div>`; return; }
        if (step === 1) { toast(r.data.message || 'אם קיים חשבון עם מייל, נשלח קוד', 'good'); showForgot(2, d.login); }
        else signedIn(r.data.token, false);
    });
}

function signedIn(token, remember) {
    S.auth = { token };
    (remember ? ls : ss).set('gcToken', token);
    (remember ? ss : ls).set('gcToken', null);
    enterApp();
}

function signOut(expired) {
    if (S.auth.token && !expired) fetch(API + '/gc/auth/logout', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ token: S.auth.token }), keepalive: true }).catch(() => {});
    ls.set('gcToken', null); ss.set('gcToken', null);
    closeSocket();
    S.auth = {}; S.gid = null; S.me = null;
    showAuth('login', expired ? 'החיבור פג תוקף. התחברו שוב.' : '');
}

// ---------- האפליקציה ----------

async function enterApp() {
    if (S.auth.token) {
        const r = await api('/gc/me');
        if (!r.ok) { if (r.status !== 401) showAuth('login', r.error); return; }
        S.me = r.data.account;
    } else S.me = { name: 'צוות עכשיו סלומון', admin: true, color: '#c5221f' };
    if (S.inviteCode && S.auth.token) {
        const a = await api('/gc/invite/accept', { code: S.inviteCode });
        S.inviteCode = null; ls.set('gcInvite', null);
        history.replaceState(null, '', location.pathname + (a.ok ? `#g=${a.data.groupId}` : ''));
        if (a.ok) toast(a.data.status === 'pending' ? 'בקשת ההצטרפות נשלחה לאישור' : 'הצטרפת לקבוצה', 'good');
        else toast(a.error, 'bad');
    }
    $('#splash').hidden = true; $('#gate').hidden = true; $('#app').hidden = false;
    renderMe();
    await refreshList();
    const m = /g=(\d+)/.exec(location.hash);
    if (m) openGroup(Number(m[1]));
    else if (S.groups.length && matchMedia('(min-width: 901px)').matches) { const g = S.groups.find(x => x.status === 'active'); if (g) openGroup(g.id); }
    if (!S.timers) {
        S.timers = true;
        setInterval(() => { if (!document.hidden) refreshList(); }, 15000);
        document.addEventListener('visibilitychange', () => { if (!document.hidden && S.gid) { loadMessages(); ensureSocket(); } });
        window.addEventListener('online', () => { if (S.gid) { S.wsFails = 0; ensureSocket(); loadMessages(); } });
    }
}

function renderMe() {
    const m = S.me;
    $('#me').innerHTML = `${avatar(m.name, { color: m.color })}<span style="min-width:0"><b>${esc(m.name)}</b><small>${m.admin ? 'מנהל ראשי' : m.username ? `<bdi>@${esc(m.username)}</bdi>` : 'הפרופיל שלי'}</small></span>`;
}

async function refreshList() {
    const r = await api('/gc/groups');
    if (!r.ok) return;
    S.groups = r.data.groups; S.discover = r.data.discover || []; S.canCreate = r.data.canCreate;
    $('#btn-create').hidden = !S.canCreate;
    renderList();
}

function renderList() {
    const q = S.search.toLowerCase();
    const match = g => !q || String(g.name).toLowerCase().includes(q);
    const mine = S.groups.filter(match);
    let html = mine.length ? '' : `<div class="empty">${S.groups.length ? 'לא נמצאו קבוצות' : 'עדיין אין לך קבוצות.<br>אפשר להצטרף מקישור הזמנה' + (S.discover.length ? ' או מהרשימה למטה' : '') + '.'}</div>`;
    for (const g of mine) {
        const tag = g.status === 'pending' ? '<span class="tag warn">ממתין לאישור</span>' : g.status === 'banned' ? '<span class="tag bad">חסום</span>' : '';
        const icons = `${g.announce ? '<i class="fa-solid fa-bullhorn" style="font-size:.72rem;color:var(--text-3)" title="ערוץ הודעות"></i>' : ''}${g.hours && !g.hours.open ? '<i class="fa-solid fa-moon" style="font-size:.72rem;color:var(--text-3)" title="מחוץ לשעות הפעילות"></i>' : ''}${g.muted ? '<i class="fa-solid fa-bell-slash" style="font-size:.72rem;color:var(--text-3)" title="התראות מושתקות"></i>' : ''}`;
        const last = g.last ? `${g.last.sender ? esc(g.last.sender) + ': ' : ''}${esc(g.last.text)}` : esc(g.description || '');
        html += `<button class="gl-item ${S.gid === g.id ? 'on' : ''} ${g.unread ? 'unread' : ''}" data-act="open" data-id="${g.id}">
            ${avatar(g.name, { color: g.color, cls: 'group' })}
            <span class="gl-text"><b>${esc(g.name)} ${tag}${icons}</b><small>${last}</small></span>
            <span class="gl-meta">${g.last ? esc(shortWhen(g.last.at)) : ''}${g.unread ? `<span class="badge-n ${g.mention ? 'at' : g.muted ? 'quiet' : ''}">${g.mention ? '@' : ''}${g.unread > 99 ? '99+' : g.unread}</span>` : ''}</span>
        </button>`;
    }
    const disc = S.discover.filter(match);
    if (disc.length) {
        html += '<div class="gl-title">קבוצות שאפשר להצטרף אליהן</div>';
        for (const g of disc) html += `<div class="gl-item">${avatar(g.name, { color: g.color, cls: 'group' })}<span class="gl-text"><b>${esc(g.name)}</b><small>${g.members} חברים${g.description ? ' · ' + esc(g.description) : ''}</small></span>
            <button class="btn sm ${g.join === 'open' ? 'primary' : ''}" data-act="join" data-id="${g.id}">${g.join === 'open' ? 'הצטרפות' : 'בקשה'}</button></div>`;
    }
    $('#group-list').innerHTML = html;
    const total = S.groups.reduce((n, g) => n + (g.muted ? 0 : g.unread || 0), 0);
    document.title = `${total ? `(${total}) ` : ''}קבוצות · עכשיו סלומון`;
}

// ---------- חדר ----------

async function openGroup(id) {
    if (!id) return;
    const changed = S.gid !== id;
    S.gid = id;
    if (changed) {
        S.messages = []; S.hash = ''; S.hasMore = false; S.replyTo = null; S.editId = null; S.unreadBelow = 0; S.typingPeople = {}; setAttach(null); bars();
        $('#msgs').innerHTML = '<div class="empty"><i class="fa-solid fa-circle-notch spin"></i></div>';
        closeSocket();
    }
    history.replaceState(null, '', `#g=${id}`);
    $('#app').classList.add('in-room'); $('#empty-main').hidden = true; $('#room').hidden = false;
    renderList();
    const r = await api('/gc/group/open', { groupId: id });
    if (S.gid !== id) return;
    if (!r.ok) {
        S.info = null;
        $('#room-name').textContent = (S.groups.find(g => g.id === id) || {}).name || ''; $('#room-sub').textContent = '';
        $('#room-avatar').innerHTML = '';
        $('#msgs').innerHTML = `<div class="empty"><i class="fa-solid fa-lock" style="font-size:2rem;opacity:.5"></i><p>${esc(r.error)}</p></div>`;
        $('#composer').hidden = true; $('#notice').hidden = true; $('#typing').textContent = '';
        ['btn-pinned', 'btn-members', 'btn-manage'].forEach(b => { $('#' + b).hidden = true; });
        return;
    }
    S.info = r.data;
    S.lastRead = r.data.me.lastRead || 0;
    renderHead();
    if (S.panel && S.panel !== 'account') renderPanel();
    await loadMessages({ first: true });
    ensureSocket();
    if (matchMedia('(min-width: 901px)').matches) $('#input').focus();
}

async function reloadInfo() {
    if (!S.gid) return;
    const r = await api('/gc/group/open', { groupId: S.gid });
    if (!r.ok) { openGroup(S.gid); return; }
    S.info = r.data; renderHead();
    if (S.panel && S.panel !== 'account' && S.panel !== 'search') renderPanel();
}

function renderHead() {
    const d = S.info, g = d.group, p = d.me.perms;
    $('#room-avatar').innerHTML = avatar(g.name, { color: g.color, cls: 'group' });
    $('#room-name').textContent = g.name;
    const online = d.members.filter(m => m.online).length;
    $('#room-sub').textContent = `${d.memberCount} חברים${online ? ` · ${online} מחוברים` : ''}${g.announce ? ' · ערוץ הודעות' : ''}`;
    $('#btn-pinned').hidden = false;
    $('#pinned-count').hidden = !d.pinned.length; $('#pinned-count').textContent = d.pinned.length;
    $('#btn-members').hidden = !p.seeMembers;
    $('#btn-manage').hidden = !(p.moderator || p.manage || p.invite);
    $('#pending-count').hidden = !d.pendingCount; $('#pending-count').textContent = d.pendingCount;
    $('#input').maxLength = g.maxMessageLength || 2000;
}

let loadQueued = false;
async function loadMessages({ first = false } = {}) {
    const id = S.gid;
    if (!id || !S.info) return;
    if (S.fetching) { loadQueued = true; return; }
    S.fetching = true;
    const r = await api('/gc/messages', { groupId: id });
    S.fetching = false;
    if (S.gid !== id) return;
    if (!r.ok) { if (r.status === 403) openGroup(id); return; }
    const msgs = r.data.messages;
    S.perms = r.data.perms;
    renderNotice();
    if (!S.ws || S.ws.readyState !== 1) setTyping(r.data.typing || []);
    const oldest = msgs.length ? msgs[0].id : Infinity;
    const merged = S.messages.filter(m => m.id < oldest).concat(msgs);
    const hash = JSON.stringify(merged);
    if (hash !== S.hash) {
        const prevLast = (S.messages[S.messages.length - 1] || {}).id || 0;
        const fresh = msgs.filter(m => m.id > prevLast && !m.mine && m.kind === 'msg').length;
        S.hash = hash; S.messages = merged;
        if (merged.length === msgs.length) S.hasMore = r.data.hasMore;
        const box = $('#msgs');
        const away = box.scrollHeight - box.scrollTop - box.clientHeight > 160;
        if (!first && away && fresh) S.unreadBelow += fresh;
        renderMessages({ first, bottom: !first && msgs.length && msgs[msgs.length - 1].mine && msgs[msgs.length - 1].id > prevLast });
    }
    markRead();
    if (loadQueued) { loadQueued = false; loadMessages(); }
}

function markRead() {
    const last = S.messages[S.messages.length - 1];
    if (!last || document.hidden) return;
    const box = $('#msgs');
    if (box.scrollHeight - box.scrollTop - box.clientHeight > 160) return;
    const g = S.groups.find(x => x.id === S.gid);
    if (g && g.unread) { g.unread = 0; g.mention = false; renderList(); }
    if (S.sentRead !== last.id) { S.sentRead = last.id; api('/gc/read', { groupId: S.gid, lastId: last.id }); }
}

async function loadOlder() {
    if (S.loadingOlder || !S.messages.length) return;
    S.loadingOlder = true;
    renderMessages({ keep: true });
    const r = await api('/gc/messages', { groupId: S.gid, beforeId: S.messages[0].id });
    S.loadingOlder = false;
    if (r.ok) { S.messages = r.data.messages.concat(S.messages); S.hasMore = r.data.hasMore; S.hash = JSON.stringify(S.messages); }
    renderMessages({ keep: true });
}

function renderNotice() {
    const p = S.perms || {}, d = S.info;
    let note = '';
    if (!p.post) {
        if (p.muted) note = `<i class="fa-solid fa-volume-xmark"></i> הושתקת בקבוצה עד ${esc(fullWhen(p.muted))}`;
        else if (p.hours && !p.hours.open) note = `<i class="fa-solid fa-moon"></i> הכתיבה סגורה עכשיו (שעות היום: ${esc(p.hours.today)})${p.hours.next ? ` · תיפתח ${esc(p.hours.next)}` : ''}`;
        else if (d && d.group.announce) note = '<i class="fa-solid fa-bullhorn"></i> רק המפקחים כותבים בקבוצה הזו';
        else note = '<i class="fa-solid fa-lock"></i> אין לך הרשאה לכתוב בקבוצה הזו';
    }
    $('#notice').hidden = !note; $('#notice').innerHTML = note;
    $('#composer').hidden = !p.post;
    $('#btn-attach').hidden = !p.files;
}

function senderTag(m) { return m.senderRole === 'admin' ? roleTag('admin') : m.senderRole === 'owner' ? roleTag('owner') : m.senderRole === 'moderator' ? roleTag('moderator') : ''; }
function memberColor(key) { const m = S.info && S.info.members.find(x => x.key === key); return m && m.color; }

function renderMessages({ first = false, bottom = false, keep = false } = {}) {
    const box = $('#msgs');
    const atBottom = box.scrollHeight - box.scrollTop - box.clientHeight < 90;
    const ph = box.scrollHeight, pt = box.scrollTop;
    const d = S.info, p = d ? d.me.perms : {};
    const myName = d ? d.me.name : '';
    let html = S.hasMore ? `<button class="btn sm older" data-act="older">${S.loadingOlder ? '<i class="fa-solid fa-circle-notch spin"></i>' : 'הודעות קודמות'}</button>` : '';
    if (!S.hasMore && d && d.group.welcome) html += `<div class="welcome">${rich(d.group.welcome)}</div>`;
    let lastDay = '', prev = null, unreadShown = false;
    for (const m of S.messages) {
        const dt = parseDate(m.at);
        const day = dt ? dt.toDateString() : lastDay;
        if (day !== lastDay) { lastDay = day; prev = null; html += `<div class="day">${esc(dt ? dayLabel(dt) : '')}</div>`; }
        if (!unreadShown && S.lastRead && m.id > S.lastRead && !m.mine && m.kind === 'msg') { unreadShown = true; html += '<div class="unread-line" id="unread-line">הודעות חדשות</div>'; prev = null; }
        if (m.kind === 'system') { html += `<div class="sys">${esc(m.text)}</div>`; prev = null; continue; }
        const firstOf = !prev || prev.senderKey !== m.senderKey || (parseDate(m.at) - parseDate(prev.at)) > 5 * 60000;
        prev = m;
        const quote = m.replyTo && !m.deleted ? `<span class="quote" data-act="jump" data-id="${m.replyTo.id}"><b>${esc(m.replyTo.sender || '')}</b>${esc(m.replyTo.text)}</span>` : '';
        let body;
        if (m.deleted) {
            body = `<div class="m-text">${m.deletedBy === 'mod' ? '🚫 ההודעה נמחקה על ידי מפקח' : '🚫 ההודעה נמחקה'}</div>`;
            if (m.deletedText !== undefined && (m.deletedText || m.deletedFile)) body += `<details class="m-deleted"><summary>הצגת התוכן שנמחק (רק למפקחים)</summary><div>${esc(m.deletedText || '')}${m.deletedFile ? `\n📎 ${esc(m.deletedFile)}` : ''}</div>${m.canRestore ? `<button class="btn sm" style="margin-top:6px" data-act="restore" data-id="${m.id}"><i class="fa-solid fa-rotate-left"></i> שחזור</button>` : ''}</details>`;
        } else body = `${quote}${m.file ? F.html(m.file, m.id) : ''}${m.text ? `<div class="m-text">${rich(m.text)}</div>` : ''}`;
        const reacts = !m.deleted && m.reactions && m.reactions.length ? `<div class="reacts">${m.reactions.map(r => `<button class="react ${r.mine ? 'mine' : ''}" data-act="react" data-id="${m.id}" data-e="${esc(r.emoji)}" ${p.react ? '' : 'disabled'}>${esc(r.emoji)}<small>${r.count}</small></button>`).join('')}</div>` : '';
        const foot = [
            m.edited ? (m.canSeeHistory ? `<button data-act="history" data-id="${m.id}" title="מה שונה">נערך${m.editCount > 1 ? ` ${m.editCount} פעמים` : ''}</button>` : 'נערך') : '',
            m.pinned ? '<span><i class="fa-solid fa-thumbtack"></i> מוצמד</span>' : '',
            m.mine && m.readBy !== undefined && !m.deleted ? `<button data-act="seen" data-id="${m.id}"><i class="fa-solid fa-check-double" ${m.readBy ? 'style="color:#1a73e8"' : ''}></i> ${m.readBy ? `נקרא ע״י ${m.readBy}` : 'נשלח'}</button>` : '',
        ].filter(Boolean).join('');
        const mention = !m.mine && myName && m.text && m.text.includes('@' + myName);
        html += `<div class="m ${firstOf ? 'first' : ''} ${m.mine ? 'mine' : ''} ${m.deleted ? 'deleted' : ''} ${m.pinned ? 'pinned' : ''} ${mention ? 'mentioned' : ''}" data-id="${m.id}">
            <div class="m-av">${firstOf ? avatar(m.sender, { cls: 'sm', color: m.senderRole === 'admin' ? '#c5221f' : memberColor(m.senderKey) }) : ''}</div>
            <div class="m-body">
                ${firstOf ? `<div class="m-head"><span class="m-name" style="color:${esc(memberColor(m.senderKey) || `hsl(${hue(m.sender)} 50% 38%)`)}">${esc(m.sender)}</span>${senderTag(m)}<span class="m-time" title="${esc(fullWhen(m.at))}">${esc(hm(m.at))}</span></div>` : ''}
                ${body}${reacts}${foot ? `<div class="m-foot">${foot}</div>` : ''}
            </div>
            ${m.deleted ? '' : `<div class="m-actions">
                ${p.react && d.group.reactions.length ? `<button data-act="react-pick" data-id="${m.id}" title="תגובה"><i class="fa-regular fa-face-smile"></i></button>` : ''}
                ${p.reply && p.post ? `<button data-act="reply" data-id="${m.id}" title="ציטוט ותשובה"><i class="fa-solid fa-reply"></i></button>` : ''}
                <button data-act="msg-menu" data-id="${m.id}" title="עוד"><i class="fa-solid fa-ellipsis-vertical"></i></button>
            </div>`}
        </div>`;
    }
    if (!S.messages.length) html += '<div class="empty">אין עדיין הודעות</div>';
    box.innerHTML = html;
    F.hydrate(box);
    const line = $('#unread-line');
    if (keep) box.scrollTop = box.scrollHeight - ph + pt;
    else if (first && line) line.scrollIntoView({ block: 'center' });
    else if (first || bottom || atBottom) box.scrollTop = box.scrollHeight;
    else box.scrollTop = pt;
    updateFab();
}

function updateFab() {
    const b = $('#msgs');
    const away = b.scrollHeight - b.scrollTop - b.clientHeight > 200;
    if (!away) S.unreadBelow = 0;
    $('#fab').classList.toggle('on', away);
    $('#fab-count').hidden = !S.unreadBelow; $('#fab-count').textContent = S.unreadBelow;
}

function jump(id) {
    const el = $(`#msgs .m[data-id="${CSS.escape(String(id))}"]`);
    if (!el) { toast('ההודעה לא מוצגת כרגע. טענו הודעות קודמות.'); return; }
    el.scrollIntoView({ block: 'center', behavior: 'smooth' });
    el.classList.remove('flash'); void el.offsetWidth; el.classList.add('flash');
}

function setTyping(names) {
    const list = names.filter(n => n && n !== (S.info && S.info.me.name));
    $('#typing').textContent = list.length ? `${list.slice(0, 3).join(', ')}${list.length > 3 ? ' ועוד' : ''} ${list.length > 1 ? 'מקלידים' : 'מקליד/ה'}…` : '';
}

// ---------- זמן אמת ----------

async function ensureSocket() {
    const gid = S.gid;
    if (!gid || !S.info || document.hidden) return;
    if (S.ws && S.wsGroup === gid && S.ws.readyState <= 1) return;
    if (Date.now() < S.wsBlockedUntil || !('WebSocket' in window)) return schedulePoll();
    closeSocket();
    const r = await api('/gc/ticket', { groupId: gid });
    if (!r.ok || S.gid !== gid) return schedulePoll();
    let ws;
    try { ws = new WebSocket(r.data.url); } catch (e) { return socketFailed(); }
    S.ws = ws; S.wsGroup = gid;
    const opened = setTimeout(() => { if (ws.readyState !== 1) { try { ws.close(); } catch (e) {} } }, 8000);
    ws.onopen = () => { clearTimeout(opened); S.wsFails = 0; setConn('live'); schedulePoll(); S.ping = setInterval(() => { try { ws.send('ping'); } catch (e) {} }, 30000); loadMessages(); };
    ws.onmessage = e => onEvent(e.data);
    ws.onclose = () => { clearTimeout(opened); clearInterval(S.ping); if (S.ws === ws) { S.ws = null; socketFailed(); } };
}

function socketFailed() {
    S.wsFails++;
    // אחרי כמה ניסיונות כושלים (סינון שחוסם חיבורים פתוחים) - בדיקה כל כמה שניות, וניסיון חוזר מאוחר יותר
    if (S.wsFails >= 3) S.wsBlockedUntil = Date.now() + 5 * 60000;
    setConn('poll');
    schedulePoll();
    if (S.wsFails < 3) setTimeout(ensureSocket, 1500 * S.wsFails);
}

function closeSocket() {
    if (S.ws) { const w = S.ws; S.ws = null; try { w.close(); } catch (e) {} }
    clearInterval(S.ping);
}

function schedulePoll() {
    clearTimeout(S.pollTimer);
    const live = S.ws && S.ws.readyState === 1;
    S.pollTimer = setTimeout(() => { if (S.gid && !document.hidden) loadMessages(); schedulePoll(); }, live ? 25000 : 3000);
}

function setConn(state) {
    const el = $('#conn');
    el.hidden = false;
    el.innerHTML = state === 'live' ? '<i class="fa-solid fa-circle" style="color:#34a853"></i> מחובר בזמן אמת' : '<i class="fa-solid fa-circle" style="color:#f9ab00"></i> מתעדכן כל כמה שניות';
}

let evTimer = null;
function onEvent(raw) {
    if (raw === 'pong') return;
    let e; try { e = JSON.parse(raw); } catch (x) { return; }
    if (e.t === 'typing') {
        if (e.key === (S.info && S.info.me.key)) return;
        if (e.on) S.typingPeople[e.name] = Date.now(); else delete S.typingPeople[e.name];
        clearTimeout(S.typingClear);
        const tick = () => { const now = Date.now(); for (const [n, t] of Object.entries(S.typingPeople)) if (now - t > 7000) delete S.typingPeople[n]; setTyping(Object.keys(S.typingPeople)); if (Object.keys(S.typingPeople).length) S.typingClear = setTimeout(tick, 1500); };
        tick();
        return;
    }
    if (e.t === 'msg') S.typingPeople = {}, setTyping([]);
    if (['members', 'meta', 'pin'].includes(e.t)) reloadInfo();
    clearTimeout(evTimer);
    evTimer = setTimeout(() => { loadMessages(); if (e.t === 'msg') refreshList(); }, 120);
}

// ---------- כתיבה ----------

function bars() {
    $('#replybar').hidden = !S.replyTo;
    if (S.replyTo) { $('#rb-who').textContent = `תשובה ל${S.replyTo.sender}`; $('#rb-text').textContent = S.replyTo.text; }
    $('#editbar').hidden = !S.editId;
    if (S.editId) { const m = S.messages.find(x => x.id === S.editId); $('#eb-text').textContent = m ? m.text : ''; }
    sendState();
}
function sendState() { $('#send').disabled = !$('#input').value.trim() && !S.attach; }
function grow() { const i = $('#input'); i.style.height = 'auto'; i.style.height = Math.min(160, i.scrollHeight) + 'px'; }

function setAttach(file) {
    const max = ((S.info && S.info.group.maxFileMb) || 20) * 1024 * 1024;
    if (file && file.size > max) { toast(`הקובץ גדול מדי (עד ${max / 1048576}MB בקבוצה הזו)`, 'bad'); file = null; }
    S.attach = file || null;
    $('#attachbar').hidden = !S.attach;
    $('#file').value = '';
    if (S.attach) {
        $('#ab-icon').className = `fa-solid ${F.icon(S.attach.type, S.attach.name)}`;
        $('#ab-name').textContent = S.attach.name;
        $('#ab-size').textContent = `${F.size(S.attach.size)} · אפשר להוסיף הודעה ולשלוח`;
        $('#input').focus();
    }
    sendState();
}

async function send() {
    const input = $('#input');
    const text = input.value.trim();
    if (!text && !S.attach) return;
    const btn = $('#send');
    btn.disabled = true;
    const file = S.attach, editId = S.editId, replyTo = S.replyTo;
    let r;
    if (editId) r = await api('/gc/edit', { messageId: editId, text });
    else if (file) r = await upload('/gc/send-file', file, { groupId: S.gid, text, replyTo: replyTo ? replyTo.id : undefined, ...(await F.prepare(file)) });
    else r = await api('/gc/send', { groupId: S.gid, text, replyTo: replyTo ? replyTo.id : undefined });
    btn.disabled = false;
    if (!r.ok) { toast(r.error, 'bad'); sendState(); return; }
    if (input.value.trim() === text) { input.value = ''; grow(); }
    if (S.attach === file) setAttach(null);
    if (S.editId === editId) S.editId = null;
    if (S.replyTo === replyTo) S.replyTo = null;
    bars();
    S.typingAt = 0;
    api('/gc/typing', { groupId: S.gid, typing: false });
    S.fetching = false;
    await loadMessages();
    const b = $('#msgs'); b.scrollTop = b.scrollHeight;
}

function typing() {
    if (Date.now() - S.typingAt < 3500 || !S.gid) return;
    S.typingAt = Date.now();
    api('/gc/typing', { groupId: S.gid });
}

// השלמת @שם מתוך רשימת החברים
function mentionState() {
    const i = $('#input'), pos = i.selectionStart, before = i.value.slice(0, pos);
    const m = /(^|\s)@([^\s@]{0,20})$/.exec(before);
    const box = $('#mentions');
    if (!m || !S.info || !S.info.members.length) { box.hidden = true; return; }
    const q = m[2].toLowerCase();
    const list = S.info.members.filter(x => x.key !== S.info.me.key && (x.name.toLowerCase().includes(q) || (x.username || '').includes(q))).slice(0, 8);
    if (!list.length) { box.hidden = true; return; }
    S.mentionAt = pos - m[2].length - 1;
    box.innerHTML = list.map((x, k) => `<button type="button" class="${k === 0 ? 'on' : ''}" data-act="mention" data-name="${esc(x.name)}">${avatar(x.name, { cls: 'sm', color: x.color })}<span><b>${esc(x.name)}</b>${x.username ? `<small class="muted ltr"> @${esc(x.username)}</small>` : ''}</span></button>`).join('');
    box.hidden = false;
}
function insertMention(name) {
    const i = $('#input');
    i.setRangeText(`@${name} `, S.mentionAt, i.selectionStart, 'end');
    $('#mentions').hidden = true; i.focus(); sendState();
}

// ---------- תפריט הודעה ----------

function popMenu(anchor, html) {
    const pop = $('#menu-pop');
    pop.innerHTML = html; pop.hidden = false;
    const r = anchor.getBoundingClientRect();
    const w = pop.offsetWidth, h = pop.offsetHeight;
    pop.style.top = Math.max(8, Math.min(innerHeight - h - 8, r.bottom + 4)) + 'px';
    pop.style.left = Math.max(8, Math.min(innerWidth - w - 8, r.left)) + 'px';
}
function closeMenu() { $('#menu-pop').hidden = true; }

function msgMenu(el) {
    const m = S.messages.find(x => String(x.id) === el.dataset.id);
    if (!m) return;
    const p = S.info.me.perms, g = S.info.group;
    popMenu(el, `
        ${p.react && g.reactions.length ? `<div class="react-row">${g.reactions.map(e => `<button data-act="react" data-id="${m.id}" data-e="${e}">${e}</button>`).join('')}</div>` : ''}
        ${p.reply && p.post ? `<button data-act="reply" data-id="${m.id}"><i class="fa-solid fa-reply"></i> ציטוט ותשובה</button>` : ''}
        ${m.text ? `<button data-act="copy" data-id="${m.id}"><i class="fa-regular fa-copy"></i> העתקת הטקסט</button>` : ''}
        ${m.canEdit ? `<button data-act="edit" data-id="${m.id}"><i class="fa-solid fa-pen"></i> עריכה</button>` : ''}
        ${m.canSeeHistory ? `<button data-act="history" data-id="${m.id}"><i class="fa-solid fa-clock-rotate-left"></i> מה שונה (היסטוריית עריכות)</button>` : ''}
        ${m.mine && m.readBy !== undefined ? `<button data-act="seen" data-id="${m.id}"><i class="fa-solid fa-check-double"></i> מי קרא</button>` : ''}
        ${p.pin ? `<button data-act="pin" data-id="${m.id}"><i class="fa-solid fa-thumbtack"></i> ${m.pinned ? 'ביטול הצמדה' : 'הצמדה לראש הקבוצה'}</button>` : ''}
        <button data-act="delete-me" data-id="${m.id}"><i class="fa-regular fa-eye-slash"></i> מחיקה אצלי בלבד</button>
        ${m.canDelete ? `<button class="danger" data-act="delete-all" data-id="${m.id}"><i class="fa-solid fa-trash-can"></i> מחיקה לכולם</button>` : ''}`);
}

function reactPick(el) {
    const g = S.info.group;
    popMenu(el, `<div class="react-row" style="border:none;margin:0">${g.reactions.map(e => `<button data-act="react" data-id="${el.dataset.id}" data-e="${e}">${e}</button>`).join('')}</div>`);
}

function modal(title, html) {
    $('#modal-title').textContent = title;
    $('#modal-body').innerHTML = html;
    $('#modal').hidden = false;
}
function closeModal() { $('#modal').hidden = true; }

function confirmBox(title, text, okLabel, danger = true) {
    return new Promise(res => {
        modal(title, `<p style="margin:0 0 16px;line-height:1.6">${esc(text)}</p><div style="display:flex;gap:8px;justify-content:flex-end"><button class="btn" id="cb-no">ביטול</button><button class="btn ${danger ? 'solid-danger' : 'primary'}" id="cb-yes">${esc(okLabel)}</button></div>`);
        $('#cb-no').onclick = () => { closeModal(); res(false); };
        $('#cb-yes').onclick = () => { closeModal(); res(true); };
    });
}

async function showHistory(id) {
    const r = await api('/gc/history', { messageId: Number(id) });
    if (!r.ok) { toast(r.error, 'bad'); return; }
    const v = r.data.versions;
    modal('מה שונה בהודעה', `<div class="versions">${v.slice().reverse().map((x, k) => `<div class="v ${x.current ? 'cur' : ''}"><small>${x.current ? 'הנוסח הנוכחי' : k === v.length - 1 ? 'הנוסח המקורי' : 'נוסח קודם'} · ${esc(fullWhen(x.at))}</small><div>${esc(x.text || '')}</div></div>`).join('')}</div>`);
}

async function showSeen(id) {
    const r = await api('/gc/seen', { messageId: Number(id) });
    if (!r.ok) { toast(r.error, 'bad'); return; }
    const row = n => `<div class="row">${avatar(n.name, { cls: 'sm' })}<div class="r-text"><b>${esc(n.name)}</b></div></div>`;
    modal('מי קרא', `<div class="sec">קראו (${r.data.read.length})</div>${r.data.read.map(row).join('') || '<div class="muted" style="padding:6px">עדיין אף אחד</div>'}
        <div class="sec">עוד לא קראו (${r.data.unread.length})</div>${r.data.unread.map(row).join('') || '<div class="muted" style="padding:6px">כולם קראו</div>'}`);
}

// ---------- פאנל צד ----------

function openPanel(name) { S.panel = name; $('#panel').hidden = false; renderPanel(); }
function closePanel() { S.panel = null; $('#panel').hidden = true; }

async function renderPanel() {
    const body = $('#panel-body');
    if (S.panel === 'account') return renderAccount(body);
    const d = S.info;
    if (!d) { closePanel(); return; }
    const p = d.me.perms;
    if (S.panel === 'pinned') {
        $('#panel-title').textContent = 'הודעות מוצמדות';
        body.innerHTML = d.pinned.length ? d.pinned.map(m => `<div class="card-lite"><div class="muted">${esc(m.sender)} · ${esc(fullWhen(m.at))}</div><div style="white-space:pre-wrap;margin:6px 0">${rich(m.text)}</div>
            <button class="btn sm" data-act="jump" data-id="${m.id}">מעבר להודעה</button>${p.pin ? ` <button class="btn sm" data-act="pin" data-id="${m.id}" data-off="1">ביטול הצמדה</button>` : ''}</div>`).join('') : '<div class="empty">אין הודעות מוצמדות</div>';
        return;
    }
    if (S.panel === 'members') {
        $('#panel-title').textContent = `חברים (${d.memberCount})`;
        body.innerHTML = d.members.map(m => `<div class="row">${avatar(m.name, { cls: 'sm', color: m.color, online: m.online })}<div class="r-text"><b>${esc(m.name)} ${roleTag(m.role)}${m.muted ? '<span class="tag warn">מושתק</span>' : ''}</b><small>${m.username ? `<span class="ltr">@${esc(m.username)}</span>` : ''}${m.online ? ' · מחובר/ת' : ''}</small></div></div>`).join('') || '<div class="empty">אין חברים להצגה</div>';
        return;
    }
    if (S.panel === 'search') {
        $('#panel-title').textContent = 'חיפוש בקבוצה';
        body.innerHTML = `<div class="side-search" style="margin:0 0 12px"><i class="fa-solid fa-magnifying-glass"></i><input id="room-search" placeholder="מילה או שם קובץ" autocomplete="off"></div><div id="search-results"><div class="empty">הקלידו לפחות 2 תווים</div></div>`;
        let t;
        $('#room-search').addEventListener('input', e => { clearTimeout(t); t = setTimeout(() => searchRoom(e.target.value.trim()), 300); });
        $('#room-search').focus();
        return;
    }
    if (S.panel === 'info') {
        $('#panel-title').textContent = 'פרטי הקבוצה';
        const g = d.group, h = p.hours || {};
        body.innerHTML = `<div style="text-align:center;margin:6px 0 16px">${avatar(g.name, { color: g.color, cls: 'lg group' })}<h3 style="margin:10px 0 4px">${esc(g.name)}</h3><div class="muted">${esc(g.description || '')}</div></div>
            <div class="card-lite">
                <div class="row"><i class="fa-solid fa-user-tag"></i><div class="r-text"><b>התפקיד שלך</b><small>${{ admin: 'מנהל ראשי', owner: 'בעלים', moderator: 'מפקח' }[d.me.role] || 'חבר'}</small></div></div>
                <div class="row"><i class="fa-solid fa-pen-to-square"></i><div class="r-text"><b>כתיבה</b><small>${g.announce ? 'רק מפקחים' : 'כל החברים'}${g.slowModeSeconds ? ` · הודעה אחת כל ${g.slowModeSeconds} שניות` : ''}${g.editWindowMinutes ? ` · עריכה עד ${g.editWindowMinutes} דק'` : ''}</small></div></div>
                ${h.today ? `<div class="row"><i class="fa-solid fa-clock"></i><div class="r-text"><b>שעות פעילות</b><small>היום: ${esc(h.today)}${h.open ? ' · פתוח עכשיו' : ' · סגור עכשיו'}</small></div></div>` : ''}
                <div class="row"><i class="fa-solid fa-paperclip"></i><div class="r-text"><b>קבצים</b><small>${p.files ? `מותר · עד ${g.maxFileMb}MB` : 'לא זמין לך'}</small></div></div>
            </div>
            ${d.me.role !== 'admin' ? `<div class="card-lite"><div class="switch-row"><span>השתקת ההתראות של הקבוצה<small>ההודעות לא ייספרו במונה בכותרת</small></span><label class="switch"><input type="checkbox" id="notify-mute" ${d.me.notifyMuted ? 'checked' : ''}><i></i></label></div></div>
            <button class="btn danger block" data-act="leave"><i class="fa-solid fa-right-from-bracket"></i> יציאה מהקבוצה</button>` : ''}`;
        $('#notify-mute')?.addEventListener('change', async e => { const r = await api('/gc/notify', { groupId: S.gid, muted: e.target.checked }); if (r.ok) { d.me.notifyMuted = e.target.checked; refreshList(); } });
        return;
    }
    if (S.panel === 'manage') {
        $('#panel-title').textContent = 'ניהול הקבוצה';
        const tabs = [...(p.approve ? [['requests', 'בקשות', d.pendingCount]] : []), ...(p.moderator || p.manage ? [['members', 'חברים'], ['banned', 'חסומים']] : []), ...(p.invite ? [['invites', 'הזמנות']] : []), ...(d.settings ? [['settings', 'הגדרות']] : []), ...(p.viewLog || p.manage ? [['log', 'יומן']] : [])];
        if (!tabs.some(t => t[0] === S.manageTab)) S.manageTab = tabs[0] ? tabs[0][0] : 'invites';
        body.innerHTML = `<div class="tabs">${tabs.map(([k, l, n]) => `<button class="${S.manageTab === k ? 'on' : ''}" data-act="manage-tab" data-tab="${k}">${l}${n ? `<span class="n">${n}</span>` : ''}</button>`).join('')}</div><div id="manage-body"><div class="empty"><i class="fa-solid fa-circle-notch spin"></i></div></div>`;
        renderManage();
    }
}

async function searchRoom(q) {
    const box = $('#search-results');
    if (!box) return;
    if (q.length < 2) { box.innerHTML = '<div class="empty">הקלידו לפחות 2 תווים</div>'; return; }
    const r = await api('/gc/search', { groupId: S.gid, q });
    if (!r.ok) { box.innerHTML = `<div class="empty">${esc(r.error)}</div>`; return; }
    box.innerHTML = r.data.results.length ? r.data.results.map(x => `<div class="row click" data-act="jump" data-id="${x.id}"><div class="r-text"><b>${esc(x.sender)}</b><small>${esc(fullWhen(x.at))}</small><div style="font-size:.88rem;margin-top:2px">${esc(x.text)}</div></div></div>`).join('') : '<div class="empty">לא נמצאו הודעות</div>';
}

async function renderManage() {
    const box = $('#manage-body');
    if (!box) return;
    const p = S.info.me.perms, tab = S.manageTab;
    if (['requests', 'members', 'banned'].includes(tab)) {
        const r = await api('/gc/mod/members', { groupId: S.gid });
        if (!r.ok) { box.innerHTML = `<div class="empty">${esc(r.error)}</div>`; return; }
        const list = r.data.members.filter(m => tab === 'requests' ? m.status === 'pending' : tab === 'banned' ? m.status === 'banned' : m.status === 'active');
        const add = tab === 'members' && p.add ? `<div class="card-lite"><div class="field" style="margin:0"><label>הוספת חברים</label><input class="input" id="add-search" placeholder="חיפוש לפי שם או שם משתמש" autocomplete="off"></div><div id="add-results"></div></div>` : '';
        box.innerHTML = add + (list.length ? list.map(m => memberRow(m, p)).join('') : `<div class="empty">${tab === 'requests' ? 'אין בקשות שממתינות' : tab === 'banned' ? 'אין חסומים' : 'אין חברים'}</div>`);
        if (add) { let t; $('#add-search').addEventListener('input', e => { clearTimeout(t); t = setTimeout(() => searchAccounts(e.target.value.trim()), 300); }); }
        return;
    }
    if (tab === 'invites') return renderInvites(box);
    if (tab === 'settings') return renderSettings(box);
    if (tab === 'log') {
        const r = await api('/gc/mod/log', { groupId: S.gid });
        box.innerHTML = r.ok && r.data.log.length ? r.data.log.map(l => `<div class="row"><div class="r-text"><b>${esc(LOG_LABELS[l.action] || l.action)}</b><small>${esc(l.actor)} · ${esc(fullWhen(l.at))}</small>${l.details ? `<div style="font-size:.84rem;color:var(--text-2)">${esc(l.details)}</div>` : ''}</div></div>`).join('') : '<div class="empty">היומן ריק</div>';
    }
}

async function searchAccounts(q) {
    const box = $('#add-results');
    if (!box) return;
    if (q.length < 2) { box.innerHTML = ''; return; }
    const r = await api('/gc/mod/search', { groupId: S.gid, q });
    if (!r.ok) { box.innerHTML = `<div class="muted">${esc(r.error)}</div>`; return; }
    box.innerHTML = r.data.results.length ? r.data.results.map(a => `<div class="row">${avatar(a.name, { cls: 'sm', color: a.color })}<div class="r-text"><b>${esc(a.name)}</b><small class="ltr">${a.username ? '@' + esc(a.username) : ''}</small></div>
        ${a.memberStatus === 'active' ? '<span class="tag good">חבר</span>' : `<button class="btn sm primary" data-act="add-member" data-id="${esc(a.id)}">הוספה</button>`}</div>`).join('') : '<div class="muted" style="padding:8px">לא נמצאו חשבונות</div>';
}

function memberRow(m, p) {
    const status = m.status === 'banned' ? `<span class="tag bad">חסום${m.bannedUntil ? ' עד ' + esc(fullWhen(m.bannedUntil)) : ''}</span>` : m.mutedUntil ? `<span class="tag warn">מושתק עד ${esc(fullWhen(m.mutedUntil))}</span>` : '';
    const sub = [m.username ? `<span class="ltr">@${esc(m.username)}</span>` : '', m.contact ? `<span class="ltr">${esc(m.contact)}</span>` : '', m.banReason ? esc(m.banReason) : '', m.lastSeenAt ? `נראה ${esc(fullWhen(m.lastSeenAt))}` : ''].filter(Boolean).join(' · ');
    const self = m.key === S.info.me.key;
    let acts = '';
    if (!self) {
        if (m.status === 'pending' && p.approve) acts = `<button class="btn sm primary" data-act="mod" data-a="approve" data-k="${esc(m.key)}">אישור</button><button class="btn sm" data-act="mod" data-a="reject" data-k="${esc(m.key)}">דחייה</button>`;
        else if (m.status === 'banned' && p.ban) acts = `<button class="btn sm" data-act="mod" data-a="unban" data-k="${esc(m.key)}">ביטול חסימה</button>`;
        else if (m.status === 'active' && ((m.role === 'member') || p.manage)) acts = `<button class="btn sm" data-act="member-menu" data-k="${esc(m.key)}"><i class="fa-solid fa-ellipsis"></i></button>`;
    }
    return `<div class="row">${avatar(m.name, { cls: 'sm', color: m.color })}<div class="r-text"><b>${esc(m.name)} ${roleTag(m.role)}${status}</b><small>${sub}</small></div>${acts}</div>`;
}

function memberMenu(el) {
    const key = el.dataset.k, p = S.info.me.perms;
    popMenu(el, `
        ${p.mute ? `<button data-act="mod-dur" data-a="mute" data-k="${esc(key)}"><i class="fa-solid fa-volume-xmark"></i> השתקה…</button><button data-act="mod" data-a="unmute" data-k="${esc(key)}"><i class="fa-solid fa-volume-high"></i> ביטול השתקה</button>` : ''}
        ${p.ban ? `<button class="danger" data-act="mod-dur" data-a="ban" data-k="${esc(key)}"><i class="fa-solid fa-ban"></i> חסימה…</button>` : ''}
        ${p.remove ? `<button class="danger" data-act="mod" data-a="remove" data-k="${esc(key)}"><i class="fa-solid fa-user-minus"></i> הסרה מהקבוצה</button>` : ''}
        ${p.manage ? `<button data-act="mod" data-a="promote" data-k="${esc(key)}"><i class="fa-solid fa-user-shield"></i> מינוי למפקח</button><button data-act="mod" data-a="demote" data-k="${esc(key)}"><i class="fa-solid fa-user"></i> הסרת מפקח</button>
            <button data-act="mod" data-a="owner" data-k="${esc(key)}"><i class="fa-solid fa-crown"></i> מינוי לבעלים</button><button data-act="mod-rename" data-k="${esc(key)}"><i class="fa-solid fa-i-cursor"></i> שינוי השם בקבוצה</button>` : ''}`);
}

function modDuration(el) {
    const key = el.dataset.k, action = el.dataset.a;
    closeMenu();
    modal(action === 'ban' ? 'חסימה בקבוצה' : 'השתקה בקבוצה', `<div class="field"><label>משך</label><select class="input" id="md-dur">${DURATIONS.map(([m, l]) => `<option value="${m}" ${m === 1440 ? 'selected' : ''}>${l}</option>`).join('')}</select></div>
        ${action === 'ban' ? '<div class="field"><label>סיבה (רואים אותה המפקחים)</label><input class="input" id="md-reason" maxlength="200"></div>' : ''}
        <div style="display:flex;gap:8px;justify-content:flex-end"><button class="btn" data-act="modal-close">ביטול</button><button class="btn solid-danger" id="md-go">${action === 'ban' ? 'חסימה' : 'השתקה'}</button></div>`);
    $('#md-go').onclick = async () => { const minutes = Number($('#md-dur').value), reason = $('#md-reason') ? $('#md-reason').value.trim() : ''; closeModal(); await modAction(key, action, { minutes, reason }); };
}

async function modAction(key, action, extra = {}) {
    if (['remove', 'reject'].includes(action) && !(await confirmBox(action === 'remove' ? 'הסרה מהקבוצה' : 'דחיית בקשה', action === 'remove' ? 'החבר יוסר מהקבוצה. אפשר להוסיף אותו שוב בהמשך.' : 'הבקשה תידחה.', action === 'remove' ? 'הסרה' : 'דחייה'))) return;
    const r = await api('/gc/mod/action', { groupId: S.gid, memberKey: key, action, ...extra });
    if (!r.ok) { toast(r.error, 'bad'); return; }
    toast('בוצע', 'good');
    await reloadInfo();
    renderManage();
}

async function renderInvites(box) {
    const r = await api('/gc/mod/invites', { groupId: S.gid });
    if (!r.ok) { box.innerHTML = `<div class="empty">${esc(r.error)}</div>`; return; }
    const p = S.info.me.perms;
    box.innerHTML = `<form class="card-lite" id="inv-form">
            <div class="field"><label>למי ההזמנה (תיאור)</label><input class="input" name="note" maxlength="80" placeholder="למשל: מתנדבים חדשים"></div>
            <div class="grid2">
                <div class="field"><label>תוקף</label><select class="input" name="hours"><option value="1">שעה</option><option value="24">יום</option><option value="168" selected>שבוע</option><option value="720">חודש</option><option value="0">ללא הגבלה</option></select></div>
                <div class="field"><label>מספר שימושים</label><select class="input" name="maxUses"><option value="0">ללא הגבלה</option><option value="1">1</option><option value="5">5</option><option value="10">10</option><option value="50">50</option><option value="200">200</option></select></div>
            </div>
            <div class="switch-row"><span>אישור לכל מצטרף<small>המצטרפים ימתינו לאישור מפקח</small></span><label class="switch"><input type="checkbox" name="approval"><i></i></label></div>
            ${p.manage ? '<div class="switch-row"><span>מצטרפים כמפקחים</span><label class="switch"><input type="checkbox" name="mod"><i></i></label></div>' : ''}
            <button class="btn primary block" style="margin-top:10px"><i class="fa-solid fa-link"></i> יצירת קישור הזמנה</button>
            <p class="muted" style="margin:8px 0 0">מי שאין לו חשבון יוכל להירשם דרך הקישור.</p>
        </form>
        <div class="sec">הזמנות</div>
        ${r.data.invites.map(i => `<div class="card-lite">
            <b>${esc(i.note || 'הזמנה')}</b> ${i.active ? '<span class="tag good">פעילה</span>' : i.revoked ? '<span class="tag bad">בוטלה</span>' : '<span class="tag">לא פעילה</span>'}
            <div class="muted">${i.uses}${i.maxUses ? '/' + i.maxUses : ''} שימושים · ${i.expiresAt ? 'עד ' + esc(fullWhen(i.expiresAt)) : 'ללא תוקף'}${i.approval ? ' · באישור' : ''}${i.role === 'moderator' ? ' · כמפקחים' : ''}</div>
            ${i.active ? `<div class="inline"><input class="input ltr" readonly value="${esc(location.origin + '/salamon/groups?invite=' + i.code)}"><button class="btn sm" data-act="copy-input">העתקה</button><button class="btn sm danger" data-act="revoke" data-id="${esc(i.id)}">ביטול</button></div>` : ''}
        </div>`).join('') || '<div class="empty">אין הזמנות</div>'}`;
    $('#inv-form').addEventListener('submit', async e => {
        e.preventDefault();
        const f = e.target;
        const r2 = await api('/gc/mod/invites', { groupId: S.gid, create: { note: f.note.value.trim(), hours: Number(f.hours.value), maxUses: Number(f.maxUses.value), approval: f.approval.checked, role: f.mod && f.mod.checked ? 'moderator' : 'member' } });
        if (!r2.ok) { toast(r2.error, 'bad'); return; }
        toast('קישור ההזמנה נוצר', 'good');
        renderInvites(box);
    });
}

// ---------- טופס הגדרות קבוצה ----------

function settingsForm(s, { manage, name, description, color }) {
    const sw = (k, label, hint = '') => `<div class="switch-row"><span>${label}${hint ? `<small>${hint}</small>` : ''}</span><label class="switch"><input type="checkbox" data-k="${k}" ${s[k] ? 'checked' : ''}><i></i></label></div>`;
    const sel = (k, label, opts, hint = '') => `<div class="field"><label>${label}</label><select class="input" data-k="${k}">${opts.map(([v, l]) => `<option value="${v}" ${String(s[k]) === String(v) ? 'selected' : ''}>${l}</option>`).join('')}</select>${hint ? `<small>${hint}</small>` : ''}</div>`;
    const days = ['א׳', 'ב׳', 'ג׳', 'ד׳', 'ה׳', 'ו׳', 'ש׳'];
    const mins = [[0, 'ללא הגבלה'], [5, '5 דקות'], [15, '15 דקות'], [60, 'שעה'], [1440, 'יום']];
    return `<div class="card-lite">
        <div class="field"><label>שם הקבוצה</label><input class="input" data-g="name" maxlength="60" value="${esc(name)}"></div>
        <div class="field"><label>תיאור</label><input class="input" data-g="description" maxlength="300" value="${esc(description || '')}"></div>
        <div class="field"><label>צבע</label><div class="colors">${COLORS.map(c => `<button type="button" class="${c === color ? 'on' : ''}" style="background:${c}" data-act="pick-color" data-c="${c}"></button>`).join('')}</div><input type="hidden" data-g="color" value="${esc(color || COLORS[0])}"></div>
        <div class="field"><label>הודעת פתיחה (בראש הקבוצה)</label><textarea class="input" data-k="welcome" rows="3" maxlength="1000">${esc(s.welcome || '')}</textarea></div>
    </div>
    <div class="sec">מי נכנס</div><div class="card-lite">
        ${sel('visibility', 'מי רואה את הקבוצה', [['private', 'רק מי שצורף או הוזמן'], ['request', 'כל החשבונות רואים ומבקשים להצטרף'], ['public', 'כל החשבונות רואים ומצטרפים חופשי']])}
        ${sw('joinApproval', 'אישור מפקח לכל מצטרף', 'גם בהצטרפות דרך קישור הזמנה')}
        ${sw('membersCanInvite', 'גם חברים רגילים יוצרים קישורי הזמנה')}
    </div>
    <div class="sec">כתיבה וקבצים</div><div class="card-lite">
        ${sel('whoCanPost', 'מי כותב', [['all', 'כל החברים'], ['moderators', 'רק מפקחים (ערוץ הודעות)']])}
        ${sw('allowFiles', 'שליחת קבצים')}
        <div class="grid2">
            ${sel('maxFileMb', 'גודל קובץ מרבי', [[1, '1MB'], [5, '5MB'], [10, '10MB'], [20, '20MB']])}
            ${sel('slowModeSeconds', 'השהיה בין הודעות', [[0, 'ללא'], [5, '5 שניות'], [15, '15 שניות'], [30, '30 שניות'], [60, 'דקה'], [300, '5 דקות'], [900, '15 דקות'], [3600, 'שעה']])}
        </div>
        ${sel('maxMessageLength', 'אורך הודעה מרבי', [[200, '200 תווים'], [500, '500 תווים'], [1000, '1000 תווים'], [2000, '2000 תווים'], [4000, '4000 תווים']])}
        ${sw('allowReplies', 'ציטוט ותשובה')}
        ${sw('allowReactions', 'תגובות באימוג׳י')}
    </div>
    <div class="sec">עריכה ומחיקה</div><div class="card-lite">
        ${sw('allowEditOwn', 'חברים עורכים הודעות שלהם')}
        ${sel('editWindowMinutes', 'כמה זמן אחרי השליחה אפשר לערוך', mins)}
        ${sel('editHistory', 'מי רואה מה שונה בהודעה שנערכה', [['all', 'כל החברים'], ['moderators', 'רק מפקחים (והכותב)'], ['none', 'אף אחד']])}
        ${sw('allowDeleteOwn', 'חברים מוחקים הודעות שלהם')}
        ${sel('deleteWindowMinutes', 'כמה זמן אחרי השליחה אפשר למחוק', mins)}
        ${sw('deletedPlaceholder', 'להשאיר "ההודעה נמחקה" במקום ההודעה', 'כשכבוי, ההודעה נעלמת לגמרי')}
        ${sw('moderatorsSeeDeleted', 'מפקחים רואים תוכן שנמחק ויכולים לשחזר')}
    </div>
    <div class="sec">פרטיות</div><div class="card-lite">
        ${sel('showMembers', 'מי רואה את רשימת החברים', [['all', 'כולם'], ['moderators', 'רק מפקחים']])}
        ${sw('readReceipts', 'אישורי קריאה ("נקרא ע״י")')}
        ${sw('showOnline', 'להציג מי מחובר עכשיו')}
    </div>
    <div class="sec">שעות פעילות (שעון ישראל)</div><div class="card-lite">
        <div class="switch-row"><span>הגבלה לפי שעות</span><label class="switch"><input type="checkbox" data-h="enabled" ${s.hours.enabled ? 'checked' : ''}><i></i></label></div>
        <div class="field" style="margin-top:8px"><label>מחוץ לשעות</label><select class="input" data-h="mode"><option value="readonly" ${s.hours.mode === 'readonly' ? 'selected' : ''}>אפשר לקרוא, אי אפשר לכתוב</option><option value="closed" ${s.hours.mode === 'closed' ? 'selected' : ''}>הקבוצה סגורה לגמרי</option></select></div>
        <div class="switch-row"><span>המפקחים לא מוגבלים</span><label class="switch"><input type="checkbox" data-h="exemptModerators" ${s.hours.exemptModerators ? 'checked' : ''}><i></i></label></div>
        ${s.hours.days.map((d, i) => `<div class="hours-day"><span>יום ${days[i]}</span><label class="switch"><input type="checkbox" data-day="${i}" data-f="on" ${d.on ? 'checked' : ''}><i></i></label><input type="time" class="input" data-day="${i}" data-f="from" value="${esc(d.from)}"><input type="time" class="input" data-day="${i}" data-f="to" value="${esc(d.to)}"></div>`).join('')}
    </div>
    ${manage ? `<div class="sec">מה מפקחים רשאים לעשות</div><div class="card-lite">
        ${[['approve', 'אישור מצטרפים'], ['add', 'הוספת חברים'], ['remove', 'הסרת חברים'], ['ban', 'חסימה'], ['mute', 'השתקה'], ['deleteMessages', 'מחיקת הודעות של אחרים'], ['pin', 'הצמדת הודעות'], ['invites', 'ניהול קישורי הזמנה'], ['editSettings', 'שינוי הגדרות הקבוצה'], ['viewLog', 'צפייה ביומן']]
            .map(([k, l]) => `<div class="switch-row"><span>${l}</span><label class="switch"><input type="checkbox" data-mp="${k}" ${s.moderatorPerms[k] ? 'checked' : ''}><i></i></label></div>`).join('')}
    </div>` : ''}`;
}

function readSettingsForm(root) {
    const out = { settings: { hours: { days: [] }, moderatorPerms: {} } };
    $$('[data-g]', root).forEach(el => { out[el.dataset.g] = el.value; });
    $$('[data-k]', root).forEach(el => { out.settings[el.dataset.k] = el.type === 'checkbox' ? el.checked : (el.tagName === 'SELECT' && /^\d+$/.test(el.value) ? Number(el.value) : el.value); });
    $$('[data-h]', root).forEach(el => { out.settings.hours[el.dataset.h] = el.type === 'checkbox' ? el.checked : el.value; });
    $$('[data-day]', root).forEach(el => { const i = Number(el.dataset.day); out.settings.hours.days[i] = out.settings.hours.days[i] || {}; out.settings.hours.days[i][el.dataset.f] = el.type === 'checkbox' ? el.checked : el.value; });
    $$('[data-mp]', root).forEach(el => { out.settings.moderatorPerms[el.dataset.mp] = el.checked; });
    return out;
}

function renderSettings(box) {
    const d = S.info;
    box.innerHTML = `<form id="set-form">${settingsForm(d.settings, { manage: d.me.perms.manage, name: d.group.name, description: d.group.description, color: d.group.color })}<button class="btn primary block" style="margin-top:12px">שמירת הגדרות</button></form>`;
    $('#set-form').addEventListener('submit', async e => {
        e.preventDefault();
        const r = await api('/gc/mod/settings', { groupId: S.gid, ...readSettingsForm(e.target) });
        if (!r.ok) { toast(r.error, 'bad'); return; }
        toast('ההגדרות נשמרו', 'good');
        await reloadInfo();
        refreshList();
    });
}

// ---------- החשבון שלי ----------

async function renderAccount(body) {
    $('#panel-title').textContent = 'החשבון שלי';
    if (!S.auth.token) { body.innerHTML = '<div class="empty">נכנסת ממרכז השליטה כמנהל ראשי.</div>'; return; }
    const [me, sess] = await Promise.all([api('/gc/me'), api('/gc/account/sessions')]);
    if (!me.ok) { body.innerHTML = `<div class="empty">${esc(me.error)}</div>`; return; }
    const a = me.data.account;
    S.me = a; renderMe();
    const salamonToken = ls.get('userToken');
    body.innerHTML = `<div style="text-align:center;margin:4px 0 14px">${avatar(a.name, { color: a.color, cls: 'lg' })}<h3 style="margin:8px 0 0">${esc(a.name)}</h3><div class="muted ltr">${a.username ? '@' + esc(a.username) : ''}</div></div>
        <form class="card-lite" id="acc-form">
            <div class="field"><label>שם תצוגה</label><input class="input" name="displayName" value="${esc(a.name)}" maxlength="40" required></div>
            <div class="field"><label>שם משתמש</label><input class="input ltr" name="username" value="${esc(a.username)}" placeholder="בחרו שם משתמש" pattern="[A-Za-z0-9][A-Za-z0-9._]{2,29}"></div>
            <div class="field"><label>מייל (לשחזור סיסמה)</label><input class="input ltr" name="email" type="email" value="${esc(a.email)}"></div>
            <div class="field"><label>משפט עליי</label><input class="input" name="bio" value="${esc(a.bio)}" maxlength="160"></div>
            <div class="field"><label>צבע</label><div class="colors">${COLORS.map(c => `<button type="button" class="${c === a.color ? 'on' : ''}" style="background:${c}" data-act="pick-color" data-c="${c}"></button>`).join('')}</div><input type="hidden" name="color" data-g="color" value="${esc(a.color)}"></div>
            <button class="btn primary block">שמירה</button>
        </form>
        <div class="sec">סיסמה</div>
        <form class="card-lite" id="pw-form">
            ${a.hasPassword ? '<div class="field"><label>הסיסמה הנוכחית</label><input class="input ltr" name="current" type="password" required autocomplete="current-password"></div>' : '<div class="alert info">עדיין אין לחשבון סיסמה (נכנסת עם עכשיו סלומון). קבעו שם משתמש וסיסמה כדי להיכנס גם בלי האתר.</div>'}
            <div class="field"><label>${a.hasPassword ? 'סיסמה חדשה' : 'סיסמה'}</label><input class="input ltr" name="password" type="password" required minlength="8" autocomplete="new-password"><small>לפחות 8 תווים, אותיות וספרות</small></div>
            <button class="btn block">${a.hasPassword ? 'החלפת סיסמה' : 'קביעת סיסמה'}</button>
        </form>
        <div class="sec">עכשיו סלומון</div>
        <div class="card-lite">${a.linkedSalamon ? `<div class="row"><i class="fa-solid fa-link" style="color:var(--accent)"></i><div class="r-text"><b>מחובר לחשבון עכשיו סלומון</b><small>אפשר להיכנס בלחיצה מהאתר</small></div><button class="btn sm" data-act="unlink-salamon">ניתוק</button></div>`
            : salamonToken ? '<div class="row"><i class="fa-solid fa-link-slash"></i><div class="r-text"><b>לא מחובר</b><small>אתם מחוברים לאתר בדפדפן הזה</small></div><button class="btn sm primary" data-act="link-salamon">חיבור</button></div>'
            : '<div class="muted">כדי לחבר, התחברו קודם לאתר עכשיו סלומון באותו דפדפן.</div>'}</div>
        <div class="sec">מכשירים מחוברים</div>
        <div class="card-lite">${sess.ok ? sess.data.sessions.map(s => `<div class="row"><i class="fa-solid fa-${/iPhone|Android/.test(s.device) ? 'mobile-screen' : 'laptop'}"></i><div class="r-text"><b>${esc(s.device)} ${s.current ? '<span class="tag good">המכשיר הזה</span>' : ''}</b><small>פעילות אחרונה ${esc(fullWhen(s.lastUsedAt))}</small></div>${s.current ? '' : `<button class="btn sm" data-act="revoke-session" data-id="${esc(s.id)}">ניתוק</button>`}</div>`).join('') : ''}
            ${sess.ok && sess.data.sessions.length > 1 ? '<button class="btn sm block" style="margin-top:8px" data-act="revoke-session" data-id="others">ניתוק כל שאר המכשירים</button>' : ''}</div>
        <button class="btn block" data-act="logout" style="margin-top:6px"><i class="fa-solid fa-right-from-bracket"></i> יציאה</button>
        <button class="btn danger block" data-act="delete-account" style="margin-top:8px">מחיקת החשבון</button>`;
    $('#acc-form').addEventListener('submit', async e => {
        e.preventDefault();
        const d = Object.fromEntries(new FormData(e.target).entries());
        if (!d.username) delete d.username;
        const r = await api('/gc/account/update', d);
        if (!r.ok) { toast(r.error, 'bad'); return; }
        toast('הפרטים נשמרו', 'good'); S.me = r.data.account; renderMe(); renderPanel();
    });
    $('#pw-form').addEventListener('submit', async e => {
        e.preventDefault();
        const r = await api('/gc/account/password', Object.fromEntries(new FormData(e.target).entries()));
        if (!r.ok) { toast(r.error, 'bad'); return; }
        toast(r.data.message || 'הסיסמה נשמרה', 'good'); renderPanel();
    });
}

// ---------- פעולות ----------

const actions = {
    'auth-tab': el => showAuth(el.dataset.tab),
    'auth-forgot': () => showForgot(1),
    'auth-salamon': salamonLogin,
    'remember-return': () => ls.set('salamonReturnTo', location.href),
    open: el => { closePanelOnMobile(); openGroup(Number(el.dataset.id)); },
    back: () => { $('#app').classList.remove('in-room'); S.gid = null; closeSocket(); history.replaceState(null, '', location.pathname); renderList(); },
    join: async el => {
        const r = await api('/gc/join', { groupId: Number(el.dataset.id) });
        if (!r.ok) { toast(r.error, 'bad'); return; }
        toast(r.data.status === 'pending' ? 'הבקשה נשלחה לאישור' : 'הצטרפת לקבוצה', 'good');
        await refreshList();
        if (r.data.status === 'active') openGroup(Number(el.dataset.id));
    },
    create: () => {
        modal('קבוצה חדשה', `<form id="create-form"><div class="field"><label>שם הקבוצה</label><input class="input" name="name" required maxlength="60"></div><div class="field"><label>תיאור</label><input class="input" name="description" maxlength="300"></div>
            <div class="field"><label>צבע</label><div class="colors">${COLORS.map((c, k) => `<button type="button" class="${k === 0 ? 'on' : ''}" style="background:${c}" data-act="pick-color" data-c="${c}"></button>`).join('')}</div><input type="hidden" name="color" data-g="color" value="${COLORS[0]}"></div>
            <button class="btn primary block">יצירה</button><p class="muted" style="margin:8px 0 0">את/ה תהיה הבעלים של הקבוצה, ותוכל/י להגדיר אותה אחרי היצירה.</p></form>`);
        $('#create-form').addEventListener('submit', async e => {
            e.preventDefault();
            const r = await api('/gc/group/create', Object.fromEntries(new FormData(e.target).entries()));
            if (!r.ok) { toast(r.error, 'bad'); return; }
            closeModal(); await refreshList(); openGroup(r.data.id);
        });
    },
    leave: async () => {
        if (!(await confirmBox('יציאה מהקבוצה', 'לא תקבלו יותר הודעות מהקבוצה. כדי לחזור תצטרכו להצטרף שוב.', 'יציאה'))) return;
        const r = await api('/gc/leave', { groupId: S.gid });
        if (!r.ok) { toast(r.error, 'bad'); return; }
        closePanel(); S.gid = null; closeSocket(); $('#room').hidden = true; $('#empty-main').hidden = false; $('#app').classList.remove('in-room');
        refreshList();
    },
    panel: el => { S.panel === el.dataset.panel ? closePanel() : openPanel(el.dataset.panel); },
    'panel-close': closePanel,
    'manage-tab': el => { S.manageTab = el.dataset.tab; renderPanel(); },
    'member-menu': el => memberMenu(el),
    'mod-dur': el => modDuration(el),
    'mod-rename': async el => {
        closeMenu();
        modal('שינוי השם בקבוצה', `<div class="field"><label>השם שיוצג בקבוצה</label><input class="input" id="rn" maxlength="40"></div><div style="display:flex;gap:8px;justify-content:flex-end"><button class="btn" data-act="modal-close">ביטול</button><button class="btn primary" id="rn-go">שמירה</button></div>`);
        $('#rn-go').onclick = () => { const name = $('#rn').value.trim(); closeModal(); if (name) modAction(el.dataset.k, 'rename', { name }); };
    },
    mod: el => { closeMenu(); modAction(el.dataset.k, el.dataset.a); },
    'add-member': async el => {
        const r = await api('/gc/mod/add', { groupId: S.gid, accounts: [el.dataset.id] });
        if (!r.ok) { toast(r.error, 'bad'); return; }
        toast(r.data.added ? 'נוסף לקבוצה' : 'כבר חבר בקבוצה', 'good');
        await reloadInfo(); renderManage();
    },
    revoke: async el => {
        if (!(await confirmBox('ביטול הזמנה', 'הקישור יפסיק לעבוד מיד.', 'ביטול הקישור'))) return;
        const r = await api('/gc/mod/invites', { groupId: S.gid, revoke: el.dataset.id });
        if (!r.ok) { toast(r.error, 'bad'); return; }
        renderManage();
    },
    'copy-input': el => { const i = el.parentElement.querySelector('input'); navigator.clipboard?.writeText(i.value).then(() => toast('הקישור הועתק', 'good')).catch(() => { i.select(); document.execCommand('copy'); }); },
    'pick-color': el => { const wrap = el.closest('.field'); $$('.colors button', wrap).forEach(b => b.classList.toggle('on', b === el)); wrap.querySelector('input[type=hidden]').value = el.dataset.c; },
    older: loadOlder,
    bottom: () => { const b = $('#msgs'); b.scrollTo({ top: b.scrollHeight, behavior: 'smooth' }); },
    jump: el => { if (matchMedia('(max-width: 900px)').matches) closePanel(); jump(el.dataset.id); },
    reply: el => { closeMenu(); const m = S.messages.find(x => String(x.id) === el.dataset.id); if (!m) return; S.editId = null; S.replyTo = { id: m.id, sender: m.sender, text: m.text || (m.file ? '📎 ' + m.file.name : '') }; bars(); $('#input').focus(); },
    'reply-cancel': () => { S.replyTo = null; bars(); },
    edit: el => { closeMenu(); const m = S.messages.find(x => String(x.id) === el.dataset.id); if (!m) return; S.replyTo = null; S.editId = m.id; $('#input').value = m.text; grow(); bars(); $('#input').focus(); },
    'edit-cancel': () => { S.editId = null; $('#input').value = ''; grow(); bars(); },
    history: el => { closeMenu(); showHistory(el.dataset.id); },
    seen: el => { closeMenu(); showSeen(el.dataset.id); },
    'msg-menu': el => msgMenu(el),
    'react-pick': el => reactPick(el),
    react: async el => {
        closeMenu();
        const r = await api('/gc/react', { messageId: Number(el.dataset.id), emoji: el.dataset.e });
        if (!r.ok) { toast(r.error, 'bad'); return; }
        S.hash = ''; loadMessages();
    },
    'delete-me': async el => {
        closeMenu();
        const r = await api('/gc/delete', { messageId: Number(el.dataset.id), scope: 'me' });
        if (!r.ok) { toast(r.error, 'bad'); return; }
        S.messages = S.messages.filter(m => String(m.id) !== el.dataset.id); S.hash = ''; renderMessages();
    },
    'delete-all': async el => {
        closeMenu();
        const m = S.messages.find(x => String(x.id) === el.dataset.id);
        if (!m || !(await confirmBox('מחיקה לכולם', m.mine ? 'ההודעה תימחק אצל כל חברי הקבוצה.' : `ההודעה של ${m.sender} תימחק אצל כל חברי הקבוצה.`, 'מחיקה'))) return;
        const r = await api('/gc/delete', { messageId: m.id, scope: 'all' });
        if (!r.ok) { toast(r.error, 'bad'); return; }
        S.hash = ''; loadMessages();
    },
    restore: async el => {
        const r = await api('/gc/restore', { messageId: Number(el.dataset.id) });
        if (!r.ok) { toast(r.error, 'bad'); return; }
        toast('ההודעה שוחזרה', 'good'); S.hash = ''; loadMessages();
    },
    pin: async el => {
        closeMenu();
        const m = S.messages.find(x => String(x.id) === el.dataset.id);
        const pinned = el.dataset.off ? false : !(m && m.pinned);
        const r = await api('/gc/pin', { messageId: Number(el.dataset.id), pinned });
        if (!r.ok) { toast(r.error, 'bad'); return; }
        await reloadInfo(); S.hash = ''; loadMessages();
    },
    copy: el => { closeMenu(); const m = S.messages.find(x => String(x.id) === el.dataset.id); if (m) navigator.clipboard?.writeText(m.text).then(() => toast('הועתק', 'good')); },
    emoji: () => { $('#emoji').hidden = !$('#emoji').hidden; },
    'emoji-pick': el => { const i = $('#input'); i.setRangeText(el.dataset.e, i.selectionStart, i.selectionEnd, 'end'); i.focus(); sendState(); },
    mention: el => insertMention(el.dataset.name),
    attach: () => $('#file').click(),
    'attach-cancel': () => setAttach(null),
    'modal-close': closeModal,
    logout: () => { closePanel(); signOut(false); },
    'revoke-session': async el => { const r = await api('/gc/account/sessions', { revoke: el.dataset.id }); if (!r.ok) toast(r.error, 'bad'); else { toast('המכשיר נותק', 'good'); renderPanel(); } },
    'link-salamon': async () => { const r = await api('/gc/account/salamon', { userToken: ls.get('userToken') }); if (!r.ok) toast(r.error, 'bad'); else { toast('החשבון חובר לעכשיו סלומון', 'good'); renderPanel(); } },
    'unlink-salamon': async () => { if (!(await confirmBox('ניתוק מעכשיו סלומון', 'לא תוכלו יותר להיכנס בלחיצה מהאתר. הכניסה תהיה עם שם משתמש וסיסמה.', 'ניתוק'))) return; const r = await api('/gc/account/salamon', { unlink: true }); if (!r.ok) toast(r.error, 'bad'); else { toast('נותק', 'good'); renderPanel(); } },
    'delete-account': () => {
        modal('מחיקת החשבון', `<p style="margin:0 0 12px;line-height:1.6">החשבון יימחק, ותצאו מכל הקבוצות. ההודעות ששלחתם יישארו בקבוצות בשם "חשבון שנמחק".</p>
            ${S.me.hasPassword ? '<div class="field"><label>הסיסמה שלכם לאישור</label><input class="input ltr" type="password" id="del-pw"></div>' : ''}
            <div style="display:flex;gap:8px;justify-content:flex-end"><button class="btn" data-act="modal-close">ביטול</button><button class="btn solid-danger" id="del-go">מחיקה לצמיתות</button></div>`);
        $('#del-go').onclick = async () => {
            const r = await api('/gc/account/delete', { password: $('#del-pw') ? $('#del-pw').value : '' });
            if (!r.ok) { toast(r.error, 'bad'); return; }
            closeModal(); closePanel(); ls.set('gcToken', null); ss.set('gcToken', null); S.auth = {}; showAuth('login', 'החשבון נמחק.');
        };
    },
};

function closePanelOnMobile() { if (matchMedia('(max-width: 900px)').matches) closePanel(); }

function bind() {
    document.addEventListener('click', e => {
        const el = e.target.closest('[data-act]');
        if (!e.target.closest('#menu-pop') && !(el && ['msg-menu', 'member-menu', 'react-pick'].includes(el.dataset.act))) closeMenu();
        if (!e.target.closest('#emoji, [data-act="emoji"]')) $('#emoji').hidden = true;
        if (!el) {
            if (e.target === $('#modal')) closeModal();
            const fo = e.target.closest('[data-file-open]');
            if (fo) { const m = S.messages.find(x => String(x.id) === fo.dataset.fileOpen); if (m && m.file) F.open(m.id, m.file); return; }
            const row = e.target.closest('.m');
            if (row && matchMedia('(hover: none)').matches) { $$('#msgs .show-actions').forEach(r => r !== row && r.classList.remove('show-actions')); row.classList.toggle('show-actions'); }
            return;
        }
        const fn = actions[el.dataset.act];
        if (fn) { if (el.tagName !== 'A') e.preventDefault(); fn(el); }
    });
    document.addEventListener('keydown', e => { if (e.key === 'Escape') { closeMenu(); closeModal(); $('#mentions').hidden = true; } });
    $('#emoji').innerHTML = EMOJIS.map(x => `<button type="button" data-act="emoji-pick" data-e="${x}">${x}</button>`).join('');
    $('#search').addEventListener('input', e => { S.search = e.target.value.trim(); renderList(); });
    const input = $('#input');
    input.addEventListener('input', () => { grow(); sendState(); mentionState(); if (input.value.trim()) typing(); });
    input.addEventListener('keydown', e => {
        const mb = $('#mentions');
        if (!mb.hidden && ['ArrowDown', 'ArrowUp', 'Enter', 'Tab'].includes(e.key)) {
            const items = $$('button', mb); let i = items.findIndex(b => b.classList.contains('on'));
            if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); items[i]?.classList.remove('on'); i = (i + (e.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length; items[i].classList.add('on'); return; }
            e.preventDefault(); insertMention(items[Math.max(0, i)].dataset.name); return;
        }
        if (e.key === 'Enter' && !e.shiftKey && !e.isComposing && !matchMedia('(hover: none)').matches) { e.preventDefault(); send(); }
        if (e.key === 'Escape') { S.replyTo = null; S.editId = null; bars(); }
        if (e.key === 'ArrowUp' && !input.value) { const m = [...S.messages].reverse().find(x => x.canEdit); if (m) { e.preventDefault(); actions.edit({ dataset: { id: String(m.id) } }); } }
    });
    input.addEventListener('blur', () => setTimeout(() => { $('#mentions').hidden = true; }, 200));
    input.addEventListener('paste', e => { const f = [...((e.clipboardData && e.clipboardData.files) || [])][0]; if (f && S.perms.files) { e.preventDefault(); setAttach(f); } });
    $('#composer').addEventListener('submit', e => { e.preventDefault(); send(); });
    $('#file').addEventListener('change', e => setAttach(e.target.files && e.target.files[0]));
    $('#msgs').addEventListener('scroll', () => { updateFab(); markRead(); if ($('#msgs').scrollTop < 40 && S.hasMore && !S.loadingOlder) loadOlder(); }, { passive: true });
    const room = $('#room');
    room.addEventListener('dragover', e => { if (S.perms.files && [...e.dataTransfer.types].includes('Files')) e.preventDefault(); });
    room.addEventListener('drop', e => { const f = e.dataTransfer.files && e.dataTransfer.files[0]; if (f && S.perms.files) { e.preventDefault(); setAttach(f); } });
    window.addEventListener('hashchange', () => { const m = /g=(\d+)/.exec(location.hash); if (m && Number(m[1]) !== S.gid && !$('#app').hidden) openGroup(Number(m[1])); });
}

document.addEventListener('DOMContentLoaded', async () => {
    injectChatFileStyles();
    bind();
    const params = new URLSearchParams(location.search);
    S.inviteCode = params.get('invite') || ls.get('gcInvite');
    if (params.get('invite')) { ls.set('gcInvite', params.get('invite')); history.replaceState(null, '', location.pathname + location.hash); }
    // מנהל שנכנס ממרכז השליטה: הטוקן עובר לזיכרון של הלשונית בלבד
    const handoff = ls.get('salamonGroupsAdmin');
    if (handoff) { ss.set('gcAdmin', handoff); ls.set('salamonGroupsAdmin', null); }
    const cfg = await api('/gc/config');
    S.config = cfg.ok ? cfg.data : { registration: 'open', salamonLogin: true };
    const token = ss.get('gcToken') || ls.get('gcToken');
    const admin = ss.get('gcAdmin');
    if (/(^|[#&])as=admin/.test(location.hash) && admin) { S.auth = { adminToken: admin }; return enterApp(); }
    if (token) { S.auth = { token }; return enterApp(); }
    if (cfg.ok && !S.config.enabled) { showGate('<h1>הצ\'אט הקבוצתי כבוי כרגע</h1><p>נסו שוב מאוחר יותר.</p>'); return; }
    // מתוך האפליקציה: נכנסים אוטומטית עם החשבון של האפליקציה
    if (params.get('app') === '1' && ls.get('userToken') && S.config.salamonLogin !== false) {
        const r = await api('/gc/auth/salamon', { userToken: ls.get('userToken'), remember: true });
        if (r.ok) return signedIn(r.data.token, true);
    }
    // מי שמחובר לאתר עכשיו סלומון נכנס בלחיצה אחת (אם החשבון כבר קיים, ישר; אחרת מוצג מסך הכניסה)
    showAuth(S.inviteCode && S.config.registration !== 'closed' ? 'register' : 'login');
});
})();
