import { DICT, ERR_KG, PLACE_KG, FORM_KG, EXAMPLES } from './i18n.js';

/* ================= состояние ================= */
const S = {
  lang: localStorage.getItem('mn.lang') === 'kg' ? 'kg' : 'ru',
  token: localStorage.getItem('mn.token'),
  user: null,
  specialties: [],
  places: [],
  pharmacies: null,
  drugMeta: null,
  cart: JSON.parse(localStorage.getItem('mn.cart') || '[]'),
  triage: null,
  geo: null,
  clinicFilters: { region: '', city: '', district: '', specialty: '', type: '', sort: 'ai' },
  map: null,
  poll: null,
  after: null,
};

const $ = (s, root = document) => root.querySelector(s);
const $$ = (s, root = document) => [...root.querySelectorAll(s)];
const view = () => $('#view');
const kg = () => S.lang === 'kg';

function t(key, vars) {
  const d = DICT[S.lang] || DICT.ru;
  let s = d[key] ?? DICT.ru[key] ?? key;
  if (vars) for (const [k, v] of Object.entries(vars)) s = s.replaceAll('{' + k + '}', v);
  return s;
}
const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const money = (v) => (v == null ? '—' : Math.round(v).toLocaleString('ru-RU') + ' ' + t('som'));
const priceFrom = (v) => (kg() ? money(v) + 'дон' : 'от ' + money(v));
const place = (p) => (kg() ? PLACE_KG[p] || p : p) || '';
const form = (f) => (kg() ? FORM_KG[f] || f : f) || '';
const DAYS_KG = { 'Пн': 'Дш', 'Вт': 'Шш', 'Ср': 'Шр', 'Чт': 'Бш', 'Пт': 'Жм', 'Сб': 'Иш', 'Вс': 'Жк' };
function days(s) {
  if (!s || !kg()) return s || '';
  return s.replace(/Пн|Вт|Ср|Чт|Пт|Сб|Вс/g, (m) => DAYS_KG[m]).replace('(уточняйте)', '(тактаңыз)').replace(/круглосуточно/i, 'күнү-түнү');
}
const spec = (id) => S.specialties.find((s) => s.id === id);
const specName = (s) => { if (typeof s === 'string') s = spec(s); return s ? (kg() ? s.nameKg || s.name : s.name) : ''; };
const specAbout = (s) => (s ? (kg() ? s.aboutKg || s.about : s.about) : '');
const stars = (r) => '★★★★★'.slice(0, Math.round(r)) + '☆☆☆☆☆'.slice(0, 5 - Math.round(r));
const groupName = (g) => {
  const m = S.drugMeta;
  if (!m || !kg()) return g;
  const i = (m.groups || []).indexOf(g);
  return i >= 0 && m.groupsKg ? m.groupsKg[i] : g;
};
const SPEC_ICON = { therapist: '🩺', pediatrician: '🧸', cardiologist: '❤️', neurologist: '🧠', dentist: '🦷', ophthalmologist: '👁️', ent: '👂', gynecologist: '🌸', urologist: '💧', dermatologist: '🧴', gastroenterologist: '🫃', endocrinologist: '⚖️', traumatologist: '🦴', surgeon: '🔪', pulmonologist: '🫁', psychotherapist: '💬', allergist: '🤧', rheumatologist: '🦵', nephrologist: '🫘', hematologist: '🩸' };

/* ================= API ================= */
class ApiError extends Error { constructor(msg, status) { super(msg); this.status = status; } }

async function api(path, { method, body, lang = true } = {}) {
  let url = '/api' + path;
  if (lang && kg()) url += (url.includes('?') ? '&' : '?') + 'lang=kg';
  const headers = {};
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (S.token) headers.Authorization = 'Bearer ' + S.token;
  let res;
  try {
    res = await fetch(url, { method: method || (body !== undefined ? 'POST' : 'GET'), headers, body: body === undefined ? undefined : JSON.stringify(body) });
  } catch (e) {
    throw new ApiError(t('errNetwork'), 0);
  }
  const data = await res.json().catch(() => null);
  if (!res.ok) {
    let msg = (data && data.error) || t('errGeneric');
    if (kg()) msg = translateError(msg);
    if (res.status === 401 && S.token && path !== '/auth/login') { setSession(null); }
    throw new ApiError(msg, res.status);
  }
  return data;
}
function translateError(msg) {
  if (ERR_KG[msg]) return ERR_KG[msg];
  for (const [ru, k] of Object.entries(ERR_KG)) if (msg.startsWith(ru)) return k + msg.slice(ru.length);
  return msg;
}
const qs = (o) => Object.entries(o).filter(([, v]) => v !== '' && v != null).map(([k, v]) => k + '=' + encodeURIComponent(v)).join('&');

/* ================= UI-помощники ================= */
function toast(msg, kind = '') {
  const el = document.createElement('div');
  el.className = 'toast ' + kind;
  el.textContent = msg;
  const box = $('#toasts');
  box.append(el);
  while (box.children.length > 2) box.firstElementChild.remove();
  setTimeout(() => el.remove(), 3200);
}
function openModal(html, onOpen) {
  $('#modal-body').innerHTML = html;
  $('#modal').hidden = false;
  document.body.style.overflow = 'hidden';
  if (onOpen) onOpen($('#modal-body'));
}
function closeModal() {
  $('#modal').hidden = true;
  $('#modal-body').innerHTML = '';
  document.body.style.overflow = '';
}
document.addEventListener('click', (e) => { if (e.target.closest('[data-close]')) closeModal(); });
document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && !$('#modal').hidden) closeModal(); });

async function busy(btn, fn) {
  const html = btn.innerHTML;
  btn.disabled = true;
  btn.innerHTML = '<span class="spinner"></span>';
  try { return await fn(); } catch (e) { toast(e.message, 'err'); } finally { btn.disabled = false; btn.innerHTML = html; }
}
const loading = () => `<div class="loading"><span class="spinner"></span></div>`;
const empty = (icon, text) => `<div class="empty"><div class="big">${icon}</div>${esc(text)}</div>`;
const statusTag = (st) => {
  const cls = { NEW: 'info', CONFIRMED: 'ok', DONE: 'ok', ISSUED: 'ok', READY: 'ok', AVAILABLE: 'ok', CHOSEN: 'ok', OPEN: 'info', PARTIAL: 'warn', PENDING: 'warn', ACTIVE: 'ok', DECLINED: 'danger', CANCELLED: 'danger', UNAVAILABLE: 'danger', NO_SHOW: 'danger', REJECTED: 'danger' }[st] || '';
  return `<span class="tag ${cls}">${esc(t('st_' + st))}</span>`;
};

/* ================= сессия ================= */
function setSession(s) {
  if (s) { S.token = s.token; S.user = s.user; localStorage.setItem('mn.token', s.token); }
  else { S.token = null; S.user = null; localStorage.removeItem('mn.token'); }
  renderChrome();
}
const HOME_OF = { PATIENT: '#/me', DOCTOR: '#/doctor', CLINIC: '#/clinic-panel', PHARMACY: '#/pharmacy-panel', ADMIN: '#/admin' };
function requireRole(roles) {
  if (!S.user) { S.after = location.hash; location.hash = '#/login'; return false; }
  if (!roles.includes(S.user.role)) {
    view().innerHTML = `<div class="card">${empty('🔒', t('noAccess'))}<div class="row" style="justify-content:center"><a class="btn" href="${HOME_OF[S.user.role]}">${t('myCabinet')}</a></div></div>`;
    return false;
  }
  if (S.user.status === 'PENDING') {
    view().innerHTML = `<div class="card" style="max-width:640px;margin:0 auto">${empty('⏳', S.user.role === 'DOCTOR' ? t('pendingDoctor') : t('pendingOrg'))}
      <p class="muted small" style="text-align:center">${t('pendingHint')}</p></div>`;
    return false;
  }
  if (S.user.status === 'REJECTED') { view().innerHTML = `<div class="card">${empty('⛔', t('rejected'))}</div>`; return false; }
  return true;
}

/* ================= корзина ================= */
function saveCart() { localStorage.setItem('mn.cart', JSON.stringify(S.cart)); renderCartBadge(); }
function cartQty(id) { return (S.cart.find((l) => l.id === id) || {}).qty || 0; }
function setQty(drug, qty) {
  const line = S.cart.find((l) => l.id === drug.id);
  if (qty <= 0) S.cart = S.cart.filter((l) => l.id !== drug.id);
  else if (line) line.qty = Math.min(10, qty);
  else S.cart.push({ id: drug.id, name: drug.name, minPrice: drug.minPrice, image: drug.image, qty: Math.min(10, qty) });
  saveCart();
}
function renderCartBadge() {
  const n = S.cart.reduce((a, l) => a + l.qty, 0);
  $('#cart-count').hidden = !n;
  $('#cart-count').textContent = n;
  $('#cart-btn').setAttribute('aria-label', t('cart'));
}
function cartControl(d) {
  const q = cartQty(d.id);
  return q
    ? `<div class="qty" data-drug="${esc(d.id)}"><button type="button" data-q="-1" aria-label="−">−</button><span>${q}</span><button type="button" data-q="1" aria-label="+">+</button></div>`
    : `<button class="btn primary sm" type="button" data-add="${esc(d.id)}">${t('toCart')}</button>`;
}

/* ================= шапка и меню ================= */
const ICONS = {
  home: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M20.8 8.6a5 5 0 0 0-8.8-3.2 5 5 0 0 0-8.8 3.2c0 5.4 8.8 11.4 8.8 11.4s8.8-6 8.8-11.4z"/><path d="M3.5 12h4l1.5-3 3 6 1.5-3h7"/></svg>',
  clinics: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M12 21s-7-6.2-7-11.5A7 7 0 0 1 19 9.5C19 14.8 12 21 12 21z"/><path d="M12 7v5M9.5 9.5h5"/></svg>',
  labs: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M9 3h6M10 3v6l-5 9a2 2 0 0 0 1.8 3h10.4a2 2 0 0 0 1.8-3l-5-9V3"/><path d="M7.5 15h9"/></svg>',
  drugs: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><rect x="3" y="8.5" width="18" height="7" rx="3.5" transform="rotate(-35 12 12)"/><path d="M9.2 8.1l5.6 7.8"/></svg>',
  me: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/></svg>',
};
function currentRoute() { return (location.hash.replace(/^#\/?/, '').split('?')[0] || 'home'); }

function renderChrome() {
  document.documentElement.lang = kg() ? 'ky' : 'ru';
  document.title = t('brand');
  $$('[data-t]').forEach((el) => { el.textContent = t(el.dataset.t); });
  $$('#lang button').forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.lang === S.lang)));
  const r = currentRoute();
  const items = [['home', '#/', t('navTriage')], ['clinics', '#/clinics', t('navClinics')], ['labs', '#/labs', t('navLabs')], ['drugs', '#/drugs', t('navDrugs')]];
  const active = (id) => id === r || (id === 'home' && r === 'triage') || (id === 'drugs' && r === 'cart');
  $('#mainnav').innerHTML = items.map(([id, h, l]) => `<a href="${h}" class="${active(id) ? 'active' : ''}">${esc(l)}</a>`).join('');
  const meHref = S.user ? HOME_OF[S.user.role] : '#/login';
  const meActive = ['me', 'login', 'register', 'doctor', 'admin', 'clinic-panel', 'pharmacy-panel'].includes(r);
  $('#tabbar').innerHTML = items.map(([id, h, l]) => `<a href="${h}" class="${active(id) ? 'active' : ''}">${ICONS[id]}<span>${esc(id === 'home' ? t('tabHome') : l)}</span></a>`).join('')
    + `<a href="${meHref}" class="${meActive ? 'active' : ''}">${ICONS.me}<span>${esc(S.user ? t('profile') : t('login'))}</span></a>`;
  const acc = $('#account');
  if (!S.user) {
    acc.innerHTML = `<a class="btn primary sm" href="#/login">${t('login')}</a>`;
  } else {
    const u = S.user;
    acc.innerHTML = `<button class="acc-btn" type="button" id="acc-btn" aria-haspopup="true"><span class="avatar">${esc((u.name || '?').trim()[0].toUpperCase())}</span><span class="nm">${esc(u.name.split(' ')[0])}</span></button>
      <div class="acc-menu" id="acc-menu" hidden>
        <div class="who"><b>${esc(u.name)}</b><div class="muted small">${esc(t('role_' + u.role))}${u.status !== 'ACTIVE' ? ' · ' + esc(t('st_' + u.status)) : ''}</div></div>
        <a href="${HOME_OF[u.role]}">${esc(t('cab_' + u.role))}</a>
        <button type="button" id="logout">${t('logout')}</button>
      </div>`;
    $('#acc-btn').onclick = (e) => { e.stopPropagation(); $('#acc-menu').hidden = !$('#acc-menu').hidden; };
    $('#logout').onclick = async () => { try { await api('/auth/logout', { body: {} }); } catch (e) { /* выходим в любом случае */ } setSession(null); location.hash = '#/'; toast(t('loggedOut')); };
  }
  renderCartBadge();
}
document.addEventListener('click', (e) => { const m = $('#acc-menu'); if (m && !m.hidden && !e.target.closest('#account')) m.hidden = true; });
$('#lang').addEventListener('click', (e) => {
  const b = e.target.closest('button[data-lang]');
  if (!b || b.dataset.lang === S.lang) return;
  S.lang = b.dataset.lang;
  localStorage.setItem('mn.lang', S.lang);
  S.drugsCache = null;
  route();
});

/* ================= маршрутизация ================= */
const ROUTES = {};
function params() { return new URLSearchParams(location.hash.split('?')[1] || ''); }
async function route() {
  clearInterval(S.poll);
  S.poll = null;
  if (S.map) { S.map.remove(); S.map = null; }
  closeModal();
  renderChrome();
  const fn = ROUTES[currentRoute()] || ROUTES.home;
  window.scrollTo(0, 0);
  try { await fn(params()); } catch (e) { view().innerHTML = `<div class="card">${empty('⚠️', e.message)}</div>`; }
}
window.addEventListener('hashchange', route);

/* ================= главная ================= */
ROUTES.home = () => {
  view().innerHTML = `
  <section class="hero">
    <div>
      <span class="tag info">${t('heroTag')}</span>
      <h1 style="margin-top:12px">${t('heroTitle')}</h1>
      <p class="lead">${t('heroLead')}</p>
      <div class="hero-points">
        <div><b>78</b>${t('hpClinics')}</div>
        <div><b>9</b>${t('hpRegions')}</div>
        <div><b>61</b>${t('hpPharm')}</div>
        <div><b>${S.specialties.length || 20}</b>${t('hpSpecs')}</div>
      </div>
    </div>
    <div class="card ask">
      <label class="f" for="complaint" style="font-size:15px;color:var(--ink)">${t('askLabel')}</label>
      <textarea id="complaint" rows="4" maxlength="1000" placeholder="${esc(t('askPh'))}"></textarea>
      <div class="chips" id="examples">${EXAMPLES[S.lang].map((x) => `<button type="button" class="chip">${esc(x)}</button>`).join('')}</div>
      <button class="btn primary big block" id="go" type="button">${t('askBtn')}</button>
      <div class="or">${t('or')}</div>
      <a class="btn big block" href="#/labs">${t('labsBtn')}</a>
    </div>
  </section>
  <section class="grid g3 features">
    <a class="card feature" href="#/clinics"><div class="ico">${ICONS.clinics}</div><h3>${t('fClinics')}</h3><p>${t('fClinicsP')}</p></a>
    <a class="card feature" href="#/drugs"><div class="ico">${ICONS.drugs}</div><h3>${t('fDrugs')}</h3><p>${t('fDrugsP')}</p></a>
    <a class="card feature" href="#/labs"><div class="ico">${ICONS.labs}</div><h3>${t('fLabs')}</h3><p>${t('fLabsP')}</p></a>
  </section>
  <section class="steps">
    <div class="step"><b>1</b><div><h3>${t('s1')}</h3><p class="muted small">${t('s1p')}</p></div></div>
    <div class="step"><b>2</b><div><h3>${t('s2')}</h3><p class="muted small">${t('s2p')}</p></div></div>
    <div class="step"><b>3</b><div><h3>${t('s3')}</h3><p class="muted small">${t('s3p')}</p></div></div>
  </section>`;
  const ta = $('#complaint');
  if (S.chat) ta.value = S.chat.text;
  $('#examples').onclick = (e) => { const c = e.target.closest('.chip'); if (c) { ta.value = c.textContent; ta.focus(); } };
  const go = () => {
    const text = ta.value.trim();
    if (!text) { toast(t('askEmpty'), 'err'); ta.focus(); return; }
    S.chat = { text, answers: {} };
    location.hash = '#/triage';
  };
  $('#go').onclick = go;
  ta.addEventListener('keydown', (e) => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); go(); } });
};

/* ================= чат подбора врача ================= */
ROUTES.triage = async () => {
  if (!S.chat) { location.hash = '#/'; return; }
  view().innerHTML = `
  <div class="page-head"><div><a href="#/" class="small">← ${t('newComplaint')}</a><h1 style="margin-top:6px">${t('chatTitle')}</h1><p>${t('chatLead')}</p></div></div>
  <div class="chat-layout">
    <div class="card chat" id="chat"><div id="chat-log"></div></div>
    <div id="chat-result"></div>
  </div>
  <div id="tr-clinics-wrap"></div>`;
  if (S.chat.offline) { await chatStep(); return; }
  if (!S.chat.messages) S.chat.messages = [{ role: 'user', text: S.chat.text }];
  await agentStep();
};

/* AI-агент: языковая модель ведёт разговор; без неё — готовые вопросы встроенной модели */
async function agentStep() {
  const log = $('#chat-log');
  if (!log) return;
  if (!S.chat.agent) renderAgent(null);
  const typing = document.createElement('div');
  typing.className = 'msg bot typing';
  typing.innerHTML = '<span></span><span></span><span></span>';
  log.append(typing);
  typing.scrollIntoView({ block: 'nearest' });
  let d;
  try { d = await api('/agent', { body: { messages: S.chat.messages } }); }
  catch (e) { typing.remove(); toast(e.message, 'err'); return; }
  if (d.mode === 'offline') { S.chat.offline = true; S.chat.problem = d.problem; typing.remove(); return chatStep(); }
  S.chat.agent = d;
  S.chat.messages.push({ role: 'assistant', text: d.reply });
  renderAgent(d);
}

function renderAgent(d) {
  const log = $('#chat-log');
  const msgs = S.chat.messages || [{ role: 'user', text: S.chat.text }];
  let html = msgs.map((m) => `<div class="msg ${m.role === 'user' ? 'user' : 'bot'}">${esc(m.text)}</div>`).join('');
  if (d && !d.done) {
    html += `<div class="answers" id="answers">${d.options.map((o) => `<button type="button" class="ans" data-text="${esc(o)}">${esc(o)}</button>`).join('')}</div>
      <form class="agent-form" id="agent-form"><input id="agent-in" maxlength="500" autocomplete="off" placeholder="${t('chatType')}" aria-label="${t('chatType')}"><button class="btn primary sm" type="submit">${t('chatSend')}</button></form>`;
  }
  if (d) html += `<div class="chat-tools"><button class="btn ghost sm" type="button" id="chat-restart">↺ ${t('chatRestart')}</button><span class="ai-badge">${t(d.provider === 'ollama' ? 'aiLocal' : 'aiCloud')}</span></div>`;
  log.innerHTML = html;
  if (!d) { $('#chat-result').innerHTML = `<div class="card muted-card">${empty('💬', t('chatWait'))}</div>`; return; }
  const send = (text) => {
    text = text.trim(); if (!text) return;
    S.chat.messages.push({ role: 'user', text });
    $$('#answers .ans, #agent-form button').forEach((x) => { x.disabled = true; });
    renderAgent({ ...d, options: [], done: false, pending: true });
    $('#answers')?.remove(); $('#agent-form')?.remove();
    agentStep();
  };
  $('#answers')?.addEventListener('click', (e) => { const b = e.target.closest('.ans'); if (b) send(b.dataset.text); });
  const form = $('#agent-form');
  if (form) form.onsubmit = (e) => { e.preventDefault(); send($('#agent-in').value); };
  $('#chat-restart').onclick = () => { location.hash = '#/'; };
  if (d.pending) return;
  log.lastElementChild?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  if (d.done) renderOutcome(d.result);
  else { $('#chat-result').innerHTML = `<div class="card muted-card">${empty('💬', t('chatWait'))}</div>`; $('#tr-clinics-wrap').innerHTML = ''; }
}

async function chatStep() {
  const log = $('#chat-log');
  if (!log) return;
  const typing = document.createElement('div');
  typing.className = 'msg bot typing';
  typing.innerHTML = '<span></span><span></span><span></span>';
  log.append(typing);
  let d;
  try { d = await api('/chat', { body: { text: S.chat.text, answers: S.chat.answers } }); }
  catch (e) { typing.remove(); toast(e.message, 'err'); return; }
  S.chat.last = d;
  renderChat(d);
}

function renderChat(d) {
  const log = $('#chat-log');
  const detected = d.facts.filter((f) => f.fromText);
  const asked = d.facts.filter((f) => !f.fromText);
  let html = `<div class="msg user">${esc(S.chat.text)}</div>`;
  html += `<div class="msg bot">${t('chatHello')}${detected.length ? `<div class="detected">${t('chatUnderstood')} ${detected.map((f) => `<span class="tag">${esc(f.answer)}</span>`).join(' ')}</div>` : ''}</div>`;
  asked.forEach((f) => { html += `<div class="msg bot">${esc(f.question)}</div><div class="msg user">${esc(f.answer)}</div>`; });
  if (d.status === 'question') {
    const q = d.question;
    html += `<div class="msg bot"><div class="q-step">${t('chatStep', { a: d.asked + 1, b: d.total })}</div>${esc(q.text)}</div>
      <div class="answers" id="answers">${q.options.map((o) => `<button type="button" class="ans" data-q="${esc(q.id)}" data-o="${esc(o.id)}">${esc(o.label)}</button>`).join('')}</div>
      <form class="agent-form" id="chat-free"><input id="chat-free-in" maxlength="300" autocomplete="off" placeholder="${t('chatType')}" aria-label="${t('chatType')}"><button class="btn primary sm" type="submit">${t('chatSend')}</button></form>`;
  } else {
    html += `<div class="msg bot">${d.result.emergency ? t('chatEmergency') : t('chatDone')}</div>`;
  }
  html += `<div class="chat-tools"><button class="btn ghost sm" type="button" id="chat-restart">↺ ${t('chatRestart')}</button>${asked.length && d.status === 'question' ? `<button class="btn ghost sm" type="button" id="chat-back">← ${t('chatBack')}</button>` : ''}<span class="ai-badge">${t('aiBuiltin')}</span></div>${S.chat.problem ? `<div class="note warn small">${t('aiProblem')} ${esc(S.chat.problem)}</div>` : ''}`;
  log.innerHTML = html;
  $('#answers')?.addEventListener('click', (e) => {
    const b = e.target.closest('.ans'); if (!b) return;
    S.chat.answers[b.dataset.q] = b.dataset.o;
    $$('#answers .ans').forEach((x) => { x.disabled = true; x.classList.toggle('on', x === b); });
    chatStep();
  });
  const free = $('#chat-free');
  if (free) free.onsubmit = (e) => {
    e.preventDefault();
    const v = $('#chat-free-in').value.trim(); if (!v) return;
    S.chat.answers[d.question.id] = '_free:' + v;
    $$('#answers .ans, #chat-free button').forEach((x) => { x.disabled = true; });
    chatStep();
  };
  $('#chat-restart').onclick = () => { location.hash = '#/'; };
  const back = $('#chat-back');
  if (back) back.onclick = () => {
    const keys = Object.keys(S.chat.answers);
    delete S.chat.answers[keys[keys.length - 1]];
    chatStep();
  };
  if (window.innerWidth < 1020 || d.status === 'question') log.lastElementChild?.previousElementSibling?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  if (d.status === 'result') renderOutcome(d.result);
  else { $('#chat-result').innerHTML = `<div class="card muted-card">${empty('💬', t('chatWait'))}</div>`; $('#tr-clinics-wrap').innerHTML = ''; }
}

function renderOutcome(r) {
  const sp = r.specialty;
  const urgCls = { EMERGENCY: 'emergency-l', TODAY: 'urgent', SOON: 'soon', ROUTINE: 'routine' }[r.urgency] || 'routine';
  (S.drugsCache = S.drugsCache || {});
  r.conditions.forEach((c) => c.meds.forEach((m) => { if (m.drugId && !S.drugsCache[m.drugId]) S.drugsCache[m.drugId] = { drug: { id: m.drugId, name: m.name, minPrice: m.minPrice, image: m.image } }; }));
  const cond = (c, i) => `
    <article class="card cond ${i ? '' : 'main'}" data-id="cond-${esc(c.id)}">
      <div class="spread" style="align-items:flex-start"><div><span class="tag ${i ? '' : 'info'}">${i ? t('condPossible') : t('condLikely')}</span><h2 style="margin:8px 0 4px">${esc(c.name)}</h2></div>
        ${r.conditions.length > 1 ? `<span class="lik">${c.likelihood}%</span>` : ''}</div>
      <p>${esc(c.about)}</p>
      ${c.serious ? `<div class="note warn"><b>${t('condSerious')}</b> ${esc(c.serious)}</div>` : ''}
      <details ${i ? '' : 'open'}>
        <summary>${t('condMore')}</summary>
        <h4>${t('condHome')}</h4><p>${esc(c.home)}</p>
        <h4>${t('condTreat')}</h4><p>${esc(c.treat)}</p>
        ${r.doctorNeeded ? `<div class="note info" style="margin-top:12px">${t('condMedsDoctor')}</div>` : ''}
        ${c.meds.length ? `<h4>${t('condMeds')}</h4><div class="meds">${c.meds.map((m) => `<div class="med" data-id="${esc(m.drugId || '')}"><div><b>${esc(m.name)}</b>${m.minPrice != null ? ` <span class="muted small">${priceFrom(m.minPrice)}</span>` : ''}<div class="small muted">${esc(m.note)}</div></div>
          ${m.drugId ? `<div class="foot">${cartControl({ id: m.drugId })}</div>` : ''}</div>`).join('')}</div><p class="muted small">${t('condMedsNote')}</p>` : ''}
        <h4>${t('condDoctor')}</h4><p>${esc(c.doctor)}</p>
      </details>
    </article>`;
  $('#chat-result').innerHTML = `
    ${r.emergency ? `<div class="emergency"><div><h2>${esc(r.urgencyLabel)}</h2>${r.flags.map((f) => `<div>${esc(f)}</div>`).join('')}</div><a class="btn big" href="tel:103">📞 103</a></div>` : ''}
    ${r.doctorNeeded ? `<div class="card">
      <div class="spec-hero">
        <div class="spec-ico">${SPEC_ICON[sp.id] || '🩺'}</div>
        <div style="flex:1"><div class="muted small" style="font-weight:700">${t('trWho')}</div><h2 style="margin:2px 0 4px">${esc(specName(sp))}</h2><div class="muted">${esc(specAbout(sp))}</div></div>
      </div>
      <div class="urg ${urgCls}"><b>${esc(r.urgencyLabel)}.</b> ${esc(r.urgencyAdvice)}</div>
      <div class="row" style="margin-top:14px"><a class="btn primary" href="#/clinics?specialty=${sp.id}">${t('findClinics')}</a></div>
    </div>` : `<div class="card self-care">
      <div class="spec-hero">
        <div class="spec-ico">🏠</div>
        <div style="flex:1"><div class="muted small" style="font-weight:700">${t('selfTag')}</div><h2 style="margin:2px 0 4px">${t('selfTitle')}</h2>
          <div class="muted">${t('selfLead', { d: r.selfCareDays, s: esc(specName(sp)) })}</div></div>
      </div>
      <div class="row" style="margin-top:14px"><a class="btn primary" href="#/cart">🛒 ${t('selfCart')}</a><a class="btn" href="#/clinics?specialty=${sp.id}">${t('findClinics')}</a></div>
    </div>`}
    ${r.conditions.map(cond).join('')}
    ${!r.conditions.length && !r.emergency ? `<div class="card"><p>${t('condNone')}</p></div>` : ''}
    ${r.alsoMentioned?.length ? `<div class="card also"><b>${t('chatAlso')}</b><div class="row" style="margin-top:10px">${r.alsoMentioned.map((g) => `<button class="btn sm" type="button" data-also="${esc(g.id)}">${t('chatAlsoBtn', { s: esc(g.label) })}</button>`).join('')}</div></div>` : ''}
    <p class="muted small" style="margin-top:12px">${t('condDisc', { v: esc(r.modelVersion) })}</p>`;
  $('#chat-result').onclick = (e) => {
    const a = e.target.closest('[data-also]');
    if (a) { S.chat = { text: S.chat.text, answers: { _group: a.dataset.also }, offline: true, problem: S.chat.problem }; route(); window.scrollTo(0, 0); return; }
    handleCartClick(e);
  };
  loadTriageClinics(sp);
}

async function loadTriageClinics(sp) {
  const wrap = $('#tr-clinics-wrap');
  wrap.innerHTML = `<div class="spread" style="margin:26px 0 12px"><h2 style="margin:0">${t('trClinics', { s: esc(specName(sp)) })}</h2><a href="#/clinics?specialty=${sp.id}">${t('allClinics')} →</a></div><div id="tr-clinics">${loading()}</div>`;
  const f = S.clinicFilters;
  const list = await api('/clinics?' + qs({ specialty: sp.id, region: f.region, city: f.city, lat: S.geo?.lat, lon: S.geo?.lon }));
  if (!$('#tr-clinics')) return;
  $('#tr-clinics').innerHTML = list.length ? `<div class="grid g3">${list.slice(0, 3).map(clinicCard).join('')}</div>` : empty('🏥', t('noClinics'));
  bindClinicCards($('#tr-clinics'), sp.id);
}

/* ================= клиники ================= */
function clinicCard(c) {
  return `<article class="card clinic" data-id="${c.id}">
    <div class="spread" style="align-items:flex-start"><h3>${esc(c.name)}</h3><span class="tag ${c.type}">${t(c.type === 'gov' ? 'gov' : 'private')}</span></div>
    <div class="meta">${esc(place(c.city))}${c.district ? ', ' + esc(place(c.district)) : ''} · ${esc(c.address)}</div>
    <div class="facts">
      <span><span class="stars">${stars(c.rating)}</span> <b>${c.rating}</b> <span class="muted">(${c.reviewCount})</span></span>
      ${c.price != null ? `<span>${t('visit')}: <b>${c.price === 0 ? t('free') : money(c.price)}</b></span>` : ''}
      <span>📍 <b>${c.distanceKm}</b> ${t('km')}</span>
    </div>
    ${c.reviewSummary ? `<div class="small muted">💬 ${esc(c.reviewSummary)}</div>` : ''}
    ${c.scoreReasons?.length ? `<div class="reasons">${c.scoreReasons.map((x) => `<span class="tag">${esc(x)}</span>`).join('')}</div>` : ''}
    <div class="row" style="margin-top:12px"><button class="btn primary sm" type="button" data-open="${c.id}">${t('bookBtn')}</button></div>
  </article>`;
}
function bindClinicCards(root, specialty) {
  root.onclick = (e) => {
    const b = e.target.closest('[data-open]');
    if (b) openClinic(+b.dataset.open, specialty);
  };
}

ROUTES.clinics = async (p) => {
  const f = S.clinicFilters;
  if (p.get('specialty') !== null) f.specialty = p.get('specialty');
  if (!S.places.length) S.places = await api('/places', { lang: false });
  const regionCities = (S.places.find((x) => x.region === f.region) || {}).cities || [];
  view().innerHTML = `
  <div class="page-head"><div><h1>${t('clTitle')}</h1><p>${t('clLead')}</p></div>
    <div class="row"><button class="btn" id="near" type="button">📍 ${t('nearMe')}</button>
    <div class="seg view-toggle" id="vt"><button class="on" data-v="list" type="button">${t('list')}</button><button data-v="map" type="button">${t('map')}</button></div></div></div>
  <div class="filters">
    <select id="f-region" aria-label="${t('region')}"><option value="">${t('allKg')}</option>${S.places.map((x) => `<option value="${esc(x.region)}" ${x.region === f.region ? 'selected' : ''}>${esc(place(x.region))} (${x.count})</option>`).join('')}</select>
    <select id="f-city" aria-label="${t('city')}" ${regionCities.length > 1 ? '' : 'hidden'}><option value="">${t('allCities')}</option>${regionCities.map((c) => `<option ${c === f.city ? 'selected' : ''} value="${esc(c)}">${esc(place(c))}</option>`).join('')}</select>
    <select id="f-district" aria-label="${t('district')}" ${f.region === 'Бишкек' ? '' : 'hidden'}><option value="">${t('allDistricts')}</option>${['Ленинский', 'Октябрьский', 'Первомайский', 'Свердловский'].map((d) => `<option ${d === f.district ? 'selected' : ''} value="${d}">${esc(place(d))}</option>`).join('')}</select>
    <select id="f-spec" class="wide" aria-label="${t('specialty')}"><option value="">${t('anySpec')}</option>${S.specialties.map((s) => `<option value="${s.id}" ${s.id === f.specialty ? 'selected' : ''}>${esc(specName(s))}</option>`).join('')}</select>
    <select id="f-type" aria-label="${t('type')}"><option value="">${t('anyType')}</option><option value="gov" ${f.type === 'gov' ? 'selected' : ''}>${t('gov')}</option><option value="private" ${f.type === 'private' ? 'selected' : ''}>${t('private')}</option></select>
    <select id="f-sort" aria-label="${t('sort')}">${['ai', 'distance', 'price', 'rating'].map((s) => `<option value="${s}" ${s === f.sort ? 'selected' : ''}>${t('sort_' + s)}</option>`).join('')}</select>
  </div>
  <div class="clinic-layout list-mode" id="cl-layout">
    <div class="list"><div class="result-count" id="cl-count"></div><div id="cl-list">${loading()}</div>
      <p class="muted small" style="margin-top:14px">${t('clSource')}</p></div>
    <div class="map-wrap"><div id="map"></div></div>
  </div>`;
  const reload = () => { route(); };
  $('#f-region').onchange = (e) => { f.region = e.target.value; f.city = ''; f.district = ''; reload(); };
  $('#f-city').onchange = (e) => { f.city = e.target.value; loadClinics(); };
  $('#f-district').onchange = (e) => { f.district = e.target.value; loadClinics(); };
  $('#f-spec').onchange = (e) => { f.specialty = e.target.value; history.replaceState(null, '', f.specialty ? '#/clinics?specialty=' + f.specialty : '#/clinics'); loadClinics(); };
  $('#f-type').onchange = (e) => { f.type = e.target.value; loadClinics(); };
  $('#f-sort').onchange = (e) => { f.sort = e.target.value; loadClinics(); };
  $('#vt').onclick = (e) => {
    const b = e.target.closest('button'); if (!b) return;
    $$('#vt button').forEach((x) => x.classList.toggle('on', x === b));
    $('#cl-layout').className = 'clinic-layout ' + b.dataset.v + '-mode';
    if (S.map) setTimeout(() => S.map.invalidateSize(), 50);
  };
  $('#near').onclick = () => {
    if (!navigator.geolocation) { toast(t('geoNo'), 'err'); return; }
    navigator.geolocation.getCurrentPosition((pos) => {
      S.geo = { lat: pos.coords.latitude, lon: pos.coords.longitude };
      f.sort = 'distance'; $('#f-sort').value = 'distance';
      toast(t('geoOk'), 'ok');
      loadClinics();
    }, () => toast(t('geoNo'), 'err'), { timeout: 8000 });
  };
  bindClinicCards($('#cl-list'), null);
  initMap();
  await loadClinics();
};

function initMap() {
  if (!window.L) return;
  S.map = L.map('map', { scrollWheelZoom: false }).setView([42.8746, 74.6034], 12);
  L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 18, attribution: '© OpenStreetMap' }).addTo(S.map);
  S.markers = L.layerGroup().addTo(S.map);
}

async function loadClinics() {
  const f = S.clinicFilters;
  $('#cl-list').innerHTML = loading();
  const list = await api('/clinics?' + qs({ specialty: f.specialty, type: f.type, region: f.region, city: f.city, district: f.district, sort: f.sort, lat: S.geo?.lat, lon: S.geo?.lon }));
  $('#cl-count').textContent = t('found', { n: list.length });
  $('#cl-list').innerHTML = list.length ? list.map(clinicCard).join('') : empty('🏥', t('noClinics'));
  bindClinicCards($('#cl-list'), f.specialty || null);
  if (S.map && S.markers) {
    S.markers.clearLayers();
    const pts = [];
    list.forEach((c) => {
      const m = L.circleMarker([c.lat, c.lon], { radius: 8, weight: 2, color: '#fff', fillColor: c.type === 'gov' ? '#2459d6' : '#0b6e63', fillOpacity: 1 })
        .bindPopup(`<b>${esc(c.name)}</b><br>${esc(c.address)}<br><a href="#" data-open-map="${c.id}">${t('bookBtn')}</a>`);
      m.addTo(S.markers);
      pts.push([c.lat, c.lon]);
    });
    if (S.geo) L.circleMarker([S.geo.lat, S.geo.lon], { radius: 7, color: '#d0342c', fillColor: '#d0342c', fillOpacity: 1 }).addTo(S.markers);
    if (pts.length) S.map.fitBounds(pts, { padding: [30, 30], maxZoom: 14 });
    setTimeout(() => S.map && S.map.invalidateSize(), 100);
  }
}
document.addEventListener('click', (e) => {
  const a = e.target.closest('[data-open-map]');
  if (a) { e.preventDefault(); openClinic(+a.dataset.openMap, S.clinicFilters.specialty || null); }
});

async function openClinic(id, specialty) {
  openModal(loading());
  const d = await api('/clinics/' + id + (specialty ? '?specialty=' + specialty : ''));
  const c = d.clinic, card = d.card, sum = d.summary;
  const services = c.services || [];
  let chosen = specialty && services.some((s) => s.specialty === specialty) ? specialty : (services[0] || {}).specialty;
  const ext = c.type === 'gov' && c.bookingUrl;
  openModal(`
    <div class="row" style="gap:8px;margin-bottom:6px"><span class="tag ${c.type}">${t(c.type === 'gov' ? 'gov' : 'private')}</span><span class="tag">${esc(place(c.city))}</span>${c.district ? `<span class="tag">${esc(place(c.district))}</span>` : ''}</div>
    <h2 style="padding-right:40px">${esc(c.name)}</h2>
    <div class="kv" style="margin-bottom:12px"><span>📍 ${esc(c.address)}</span>${c.hours ? `<span>🕘 ${esc(days(c.hours))}</span>` : ''}${c.phone ? `<span>📞 <a href="tel:${esc(c.phone)}">${esc(c.phone)}</a></span>` : ''}<span><span class="stars">${stars(card.rating)}</span> <b>${card.rating}</b> (${card.reviewCount})</span></div>
    <div class="grid g2">
      <div>
        <h3>${t('services')}</h3>
        <table class="services">${services.map((s) => `<tr><td>${esc(specName(s.specialty))}${s.doctor ? `<div class="muted small">${esc(s.doctor)}</div>` : ''}</td><td>${s.price === 0 ? t('free') : money(s.price)}</td></tr>`).join('')}</table>
        <p class="muted small" style="margin-top:8px">${t('priceDemo')}</p>
        <h3 style="margin-top:16px">${t('reviewsAi')}</h3>
        <p>${esc(sum.text)}</p>
        <div class="reviews">${(c.reviews || []).slice(0, 4).map((r) => `<div class="rev"><span class="stars">${stars(r.rating)}</span> <b>${esc(r.author)}</b><div>${esc(r.text)}</div></div>`).join('')}</div>
        <p class="muted small">${t('reviewsDemo')}</p>
      </div>
      <div>
        <h3>${t('booking')}</h3>
        <div id="book-area"></div>
      </div>
    </div>
    <p class="muted small" style="margin-top:12px">${t('source')}: ${esc(c.source || 'OpenStreetMap')}${c.osm ? ` · <a href="https://www.openstreetmap.org/${esc(c.osm)}" target="_blank" rel="noopener">OSM</a>` : ''}</p>`);
  const area = $('#book-area');
  if (ext) {
    area.innerHTML = `<div class="note info">${t('govBooking')}</div><a class="btn primary block" style="margin-top:10px" href="${esc(c.bookingUrl)}" target="_blank" rel="noopener">${t('govBookingBtn')}</a>`;
    return;
  }
  if (!services.length) { area.innerHTML = `<p class="muted">${t('noServices')}</p>`; return; }
  if (!S.user) {
    area.innerHTML = `<div class="note">${t('loginToBook')}</div><button class="btn primary block" style="margin-top:10px" id="go-login" type="button">${t('loginRegister')}</button>`;
    $('#go-login').onclick = () => { S.after = location.hash; S.afterClinic = { id, specialty: chosen }; closeModal(); location.hash = '#/login'; };
    return;
  }
  if (S.user.role !== 'PATIENT') { area.innerHTML = `<div class="note">${t('patientsOnly')}</div>`; return; }
  let slot = null;
  const draw = async () => {
    area.innerHTML = `<label class="f">${t('specialty')}</label>
      <select id="b-spec">${services.map((s) => `<option value="${s.specialty}" ${s.specialty === chosen ? 'selected' : ''}>${esc(specName(s.specialty))} · ${s.price === 0 ? t('free') : money(s.price)}</option>`).join('')}</select>
      <div id="b-slots" style="margin-top:12px">${loading()}</div>
      <div class="field" style="margin-top:12px"><label class="f" for="b-phone">${t('phone')}</label><input id="b-phone" type="tel" value="${esc(S.user.phone || '')}" placeholder="+996 ..."></div>
      <div class="field"><label class="f" for="b-comment">${t('comment')}</label><input id="b-comment" type="text" maxlength="300" value="${esc(S.chat ? S.chat.text : '')}"></div>
      <button class="btn primary block" id="b-go" type="button" disabled>${t('chooseTime')}</button>`;
    $('#b-spec').onchange = (e) => { chosen = e.target.value; slot = null; draw(); };
    const ds = await api('/clinics/' + id + '/slots?specialty=' + chosen, { lang: false });
    let day = 0;
    const drawSlots = () => {
      $('#b-slots').innerHTML = ds.length ? `<div class="seg day-tabs">${ds.map((d, i) => `<button type="button" data-day="${i}" class="${i === day ? 'on' : ''}">${esc(days(d.label))}</button>`).join('')}</div>
        <div class="slots">${ds[day].times.length ? ds[day].times.map((tm) => `<button type="button" class="slot ${slot && slot.date === ds[day].date && slot.time === tm ? 'on' : ''}" data-time="${tm}">${tm}</button>`).join('') : `<span class="muted">${t('noSlots')}</span>`}</div>` : `<span class="muted">${t('noSlots')}</span>`;
    };
    drawSlots();
    $('#b-slots').onclick = (e) => {
      const db = e.target.closest('[data-day]');
      if (db) { day = +db.dataset.day; drawSlots(); return; }
      const sb = e.target.closest('[data-time]');
      if (sb) { slot = { date: ds[day].date, time: sb.dataset.time, label: ds[day].label }; drawSlots(); $('#b-go').disabled = false; $('#b-go').textContent = t('bookAt', { d: days(slot.label), t: slot.time }); }
    };
    $('#b-go').onclick = (e) => busy(e.currentTarget, async () => {
      const phone = $('#b-phone').value.trim();
      if (phone.replace(/\D/g, '').length < 9) { toast(t('phoneBad'), 'err'); return; }
      const b = await api('/me/bookings', { body: { clinicId: id, specialty: chosen, date: slot.date, time: slot.time, phone, comment: $('#b-comment').value.trim() } });
      area.innerHTML = `<div class="note ok"><b>${t('booked')}</b><br>${t('bookedCode', { c: esc(b.code) })}<br>${t('bookedWait')}</div><a class="btn block" style="margin-top:10px" href="#/me">${t('myBookings')}</a>`;
    });
  };
  draw();
}

/* ================= анализы ================= */
ROUTES.labs = async () => {
  view().innerHTML = `
  <div class="page-head"><div><h1>${t('labsTitle')}</h1><p>${t('labsLead')}</p></div></div>
  <div class="grid g2">
    <div class="card" id="lab-card">
      <div class="row" style="margin-bottom:12px">
        <label class="btn primary"><input type="file" accept="image/*,application/pdf,.pdf,.txt,text/plain" id="lab-file" hidden>📎 ${t('labsUpload')}</label>
        <label class="btn"><input type="file" accept="image/*" capture="environment" id="lab-photo" hidden>📷 ${t('labsPhoto')}</label>
        <button class="btn ghost" id="ocr-demo" type="button">${t('labsDemo')}</button>
      </div>
      <p class="small muted" style="margin:-4px 0 8px">${t('labsUploadHint')}</p>
      <div class="ocr-box" id="ocr" hidden><div class="progress"><i id="ocr-bar" style="width:0"></i></div><span class="small muted" id="ocr-text"></span></div>
      <img id="ocr-prev" alt="" hidden style="max-height:180px;border-radius:12px;margin:10px 0;border:1px solid var(--line)">
      <label class="f" for="lab-text" style="margin-top:10px">${t('labsText')}</label>
      <textarea id="lab-text" rows="9" placeholder="${esc(t('labsPh'))}"></textarea>
      <div class="chips" id="lab-samples" style="margin:10px 0 14px"></div>
      <button class="btn primary block big" id="lab-go" type="button">${t('labsGo')}</button>
    </div>
    <div id="lab-out"><div class="card">${empty('🧪', t('labsEmpty'))}</div></div>
  </div>`;
  const samples = await api('/labs/samples', { lang: false });
  $('#lab-samples').innerHTML = samples.map((s) => `<button class="chip" type="button" data-s="${s.id}">${esc(kg() ? s.titleKg : s.title)}</button>`).join('');
  $('#lab-samples').onclick = (e) => {
    const c = e.target.closest('[data-s]'); if (!c) return;
    const s = samples.find((x) => x.id === c.dataset.s);
    $('#lab-text').value = s.text.split('\n').filter((l) => !l.startsWith('#')).join('\n');
    $$('#lab-samples .chip').forEach((x) => x.classList.toggle('on', x === c));
  };
  const ocr = async (img) => {
    if (!window.Tesseract) { toast(t('ocrNo'), 'err'); return; }
    $('#ocr').hidden = false;
    const setP = (p, txt) => { $('#ocr-bar').style.width = Math.round(p * 100) + '%'; $('#ocr-text').textContent = txt; };
    setP(0.03, t('ocrLoad'));
    try {
      const { data } = await Tesseract.recognize(img, 'rus+eng', {
        workerPath: '/vendor/tesseract/worker.min.js', corePath: '/vendor/tesseract/core', langPath: '/vendor/tesseract/lang',
        logger: (m) => setP(m.progress || 0, m.status === 'recognizing text' ? t('ocrRun') + ' ' + Math.round((m.progress || 0) * 100) + '%' : t('ocrLoad')),
      });
      $('#lab-text').value = data.text.trim();
      setP(1, t('ocrDone'));
    } catch (e) { setP(0, t('ocrFail')); }
  };
  // PDF из лаборатории: сначала берём текст из файла, если его нет (скан) — распознаём страницы как фото
  const fromPdf = async (f) => {
    $('#ocr').hidden = false;
    $('#ocr-bar').style.width = '5%'; $('#ocr-text').textContent = t('ocrLoad');
    try {
      const pdfjs = await import('/vendor/pdfjs/pdf.min.js');
      pdfjs.GlobalWorkerOptions.workerSrc = '/vendor/pdfjs/pdf.worker.min.js';
      const doc = await pdfjs.getDocument({ data: await f.arrayBuffer() }).promise;
      const pages = Math.min(doc.numPages, 5);
      let text = '';
      for (let i = 1; i <= pages; i++) {
        const page = await doc.getPage(i);
        const c = await page.getTextContent();
        // собираем строки по координате y, чтобы «Гемоглобин … 105 … г/л» осталось в одной строке
        const rows = new Map();
        c.items.forEach((it) => { const y = Math.round(it.transform[5]); rows.set(y, (rows.get(y) || '') + ' ' + it.str); });
        text += [...rows.entries()].sort((a, b) => b[0] - a[0]).map((r) => r[1].trim()).filter(Boolean).join('\n') + '\n';
      }
      if (text.replace(/\s/g, '').length > 30) {
        $('#lab-text').value = text.trim();
        $('#ocr-bar').style.width = '100%'; $('#ocr-text').textContent = t('ocrDone');
        return;
      }
      const page = await doc.getPage(1);
      const vp = page.getViewport({ scale: 2.5 });
      const canvas = document.createElement('canvas');
      canvas.width = vp.width; canvas.height = vp.height;
      await page.render({ canvasContext: canvas.getContext('2d'), viewport: vp }).promise;
      $('#ocr-prev').src = canvas.toDataURL('image/png'); $('#ocr-prev').hidden = false;
      await ocr(canvas);
    } catch (e) { $('#ocr-bar').style.width = '0'; $('#ocr-text').textContent = t('ocrFail'); }
  };
  const loadFile = async (f) => {
    if (!f) return;
    $('#ocr-prev').hidden = true;
    if (f.type === 'application/pdf' || /\.pdf$/i.test(f.name)) return fromPdf(f);
    if (f.type.startsWith('text/') || /\.txt$/i.test(f.name)) { $('#lab-text').value = (await f.text()).trim(); return; }
    if (!f.type.startsWith('image/')) { toast(t('labsBadFile'), 'err'); return; }
    $('#ocr-prev').src = URL.createObjectURL(f); $('#ocr-prev').hidden = false;
    ocr(f);
  };
  $('#lab-file').onchange = (e) => loadFile(e.target.files[0]);
  $('#lab-photo').onchange = (e) => loadFile(e.target.files[0]);
  const card = $('#lab-card');
  card.ondragover = (e) => { e.preventDefault(); card.classList.add('drop'); };
  card.ondragleave = () => card.classList.remove('drop');
  card.ondrop = (e) => { e.preventDefault(); card.classList.remove('drop'); loadFile(e.dataTransfer.files[0]); };
  $('#ocr-demo').onclick = () => { $('#ocr-prev').src = 'samples/blank-demo.png'; $('#ocr-prev').hidden = false; ocr('/samples/blank-demo.png'); };
  $('#lab-go').onclick = (e) => {
    const text = $('#lab-text').value.trim();
    if (!text) { toast(t('labsNoText'), 'err'); return; }
    busy(e.currentTarget, async () => renderLabs(await api('/labs/parse', { body: { text } })));
  };
};
function renderLabs(r) {
  const out = $('#lab-out');
  if (!r.items.length) { out.innerHTML = `<div class="card">${empty('🤔', t('labsNone'))}</div>`; return; }
  const stCls = { LOW: 'warn', HIGH: 'danger', NORMAL: 'ok' };
  out.innerHTML = `<div class="card">
    <h3>${t('labsRes')}</h3>
    <div class="table-wrap"><table class="tbl"><thead><tr><th>${t('labsInd')}</th><th>${t('labsVal')}</th><th>${t('labsNorm')}</th><th></th></tr></thead><tbody>
    ${r.items.map((i) => `<tr class="lab-row"><td>${esc(i.name)}${i.explanation ? `<div class="muted small">${esc(i.explanation)}</div>` : ''}</td><td>${i.value} <span class="muted small">${esc(i.unit)}</span></td><td class="small nowrap">${i.low}–${i.high}</td><td class="lab-st"><span class="tag ${stCls[i.status] || ''}">${esc(t('lab_' + i.status))}${i.deviationPct ? ' ' + (i.status === 'LOW' ? '−' : '+') + i.deviationPct + '%' : ''}</span></td></tr>`).join('')}
    </tbody></table></div>
    ${r.unrecognized?.length ? `<p class="muted small">${t('labsUnrec', { n: r.unrecognized.length })}</p>` : ''}
  </div>
  <div class="card">
    ${r.recommended ? `<div class="spec-hero"><div class="spec-ico">${SPEC_ICON[r.recommended.id] || '🩺'}</div><div><div class="muted small" style="font-weight:700">${t('trWho')}</div><h2 style="margin:2px 0">${esc(specName(r.recommended))}</h2>
      ${r.reasons?.length ? `<ul style="padding-left:18px;margin:6px 0">${r.reasons.map((x) => `<li>${esc(x)}</li>`).join('')}</ul>` : ''}</div></div>
      <div class="urg ${{ EMERGENCY: 'emergency-l', TODAY: 'urgent', SOON: 'soon' }[r.urgency] || 'routine'}"><b>${esc(r.urgencyLabel)}.</b> ${esc(r.urgencyAdvice)}</div>
      ${r.also?.length ? `<p class="small" style="margin-top:10px">${t('labsAlso')}: ${r.also.map((s) => esc(specName(s))).join(', ')}</p>` : ''}
      <a class="btn primary" style="margin-top:12px" href="#/clinics?specialty=${r.recommended.id}">${t('findClinics')}</a>`
    : `<div class="note ok">${t('labsAllOk')}</div>`}
    <p class="muted small" style="margin-top:12px">${t('labsDisc')}</p>
  </div>`;
}

/* ================= лекарства ================= */
let drugTimer;
ROUTES.drugs = async () => {
  if (!S.drugMeta) S.drugMeta = await api('/drugs/meta', { lang: false });
  const m = S.drugMeta;
  S.drugGroup = S.drugGroup || '';
  view().innerHTML = `
  <div class="page-head"><div><h1>${t('drTitle')}</h1><p>${t('drLead')}</p></div>
    <a class="btn cart-inline-btn" href="#/cart">🛒 ${t('cart')} <span class="tag" id="cart-inline">${S.cart.reduce((a, l) => a + l.qty, 0)}</span></a></div>
  <div class="drug-search">
    <input type="search" id="dq" placeholder="${esc(t('drPh'))}" value="${esc(S.drugQ || '')}" aria-label="${esc(t('drPh'))}">
    <label class="btn" title="${esc(t('drPhoto'))}"><input type="file" accept="image/*" id="dphoto" hidden>📷 <span class="hide-sm">${t('drPhoto')}</span></label>
  </div>
  <div class="ocr-box" id="docr" hidden><div class="progress"><i id="docr-bar" style="width:0"></i></div><span class="small muted" id="docr-text"></span></div>
  <div class="chips" id="dgroups"><button class="chip ${!S.drugGroup ? 'on' : ''}" data-g="" type="button">${t('all')}</button>${(m.groups || []).map((g) => `<button type="button" class="chip ${g === S.drugGroup ? 'on' : ''}" data-g="${esc(g)}">${esc(groupName(g))}</button>`).join('')}</div>
  <div id="dlist">${loading()}</div>
  <p class="muted small" style="margin-top:16px">${t('drSource', { n: m.count, d: esc(m.collectedAt || '') })}</p>`;
  $('#dq').oninput = (e) => { S.drugQ = e.target.value; clearTimeout(drugTimer); drugTimer = setTimeout(searchDrugs, 250); };
  $('#dgroups').onclick = (e) => {
    const c = e.target.closest('[data-g]'); if (!c) return;
    S.drugGroup = c.dataset.g;
    $$('#dgroups .chip').forEach((x) => x.classList.toggle('on', x === c));
    searchDrugs();
  };
  $('#dphoto').onchange = (e) => { const f = e.target.files[0]; if (f) drugFromPhoto(f); };
  $('#dlist').onclick = onDrugListClick;
  await searchDrugs();
};
async function searchDrugs() {
  const list = await api('/drugs?' + qs({ q: S.drugQ || '', group: S.drugGroup || '' }), { lang: false });
  S.drugsCache = Object.fromEntries(list.map((x) => [x.drug.id, x]));
  renderDrugList(list);
}
function renderDrugList(list, title) {
  const el = $('#dlist');
  if (!el) return;
  el.innerHTML = (title ? `<h3 style="margin-top:14px">${esc(title)}</h3>` : '') + (list.length ? `<div class="drug-grid">${list.map(({ drug: d }) => `
    <article class="card drug" data-id="${esc(d.id)}">
      <div class="pic" data-info="${esc(d.id)}">${d.image ? `<img src="${esc(d.image)}" alt="${esc(d.name)}" loading="lazy">` : '<span class="ph">💊</span>'}</div>
      <div class="body">
        <span class="tag" style="align-self:flex-start">${esc(form(d.form))}</span>
        <div class="name" data-info="${esc(d.id)}">${esc(d.name)}</div>
        <div class="muted small">${esc(d.inn)}</div>
        <div class="price">${d.minPrice != null ? priceFrom(d.minPrice) : '—'}</div>
        <div class="muted small">${t('inPharm', { n: d.pharmacies })}</div>
        <div class="foot">${cartControl(d)}</div>
      </div>
    </article>`).join('')}</div>` : empty('🔍', t('drNone')));
}
function onDrugListClick(e) {
  const info = e.target.closest('[data-info]');
  if (info) { openDrug(info.dataset.info); return; }
  handleCartClick(e);
}
function handleCartClick(e) {
  const add = e.target.closest('[data-add]');
  const qb = e.target.closest('[data-q]');
  if (!add && !qb) return;
  const id = add ? add.dataset.add : qb.closest('[data-drug]').dataset.drug;
  const entry = S.drugsCache && S.drugsCache[id];
  const d = entry ? entry.drug : S.cart.find((l) => l.id === id);
  if (!d) return;
  const q = cartQty(id) + (add ? 1 : +qb.dataset.q);
  if (q > 10) { toast(t('max10'), 'err'); return; }
  setQty(d, q);
  if (add) toast(t('added', { n: d.name }), 'ok');
  // обновляем только кнопки этого препарата
  $$(`[data-id="${CSS.escape(id)}"] .foot, #dm-cart`).forEach((f) => { f.innerHTML = cartControl(d); });
  const ci = $('#cart-inline'); if (ci) ci.textContent = S.cart.reduce((a, l) => a + l.qty, 0);
}
async function drugFromPhoto(file) {
  if (!window.Tesseract) { toast(t('ocrNo'), 'err'); return; }
  $('#docr').hidden = false;
  const setP = (p, txt) => { $('#docr-bar').style.width = Math.round(p * 100) + '%'; $('#docr-text').textContent = txt; };
  setP(0.03, t('ocrLoad'));
  try {
    const { data } = await Tesseract.recognize(file, 'rus+eng', {
      workerPath: '/vendor/tesseract/worker.min.js', corePath: '/vendor/tesseract/core', langPath: '/vendor/tesseract/lang',
      logger: (m) => setP(m.progress || 0, m.status === 'recognizing text' ? t('ocrRun') + ' ' + Math.round((m.progress || 0) * 100) + '%' : t('ocrLoad')),
    });
    const r = await api('/drugs/from-text', { body: { text: data.text }, lang: false });
    setP(1, r.items.length ? t('drFound', { m: r.matched.join(', ') }) : t('drPhotoNone'));
    if (r.items.length) {
      r.items.forEach((x) => { (S.drugsCache = S.drugsCache || {})[x.drug.id] = x; });
      renderDrugList(r.items, t('drFromPhoto'));
    }
  } catch (e) { setP(0, t('ocrFail')); }
}
function openDrug(id) {
  const x = S.drugsCache && S.drugsCache[id];
  if (!x) return;
  const d = x.drug;
  const offers = (d.offers || []).filter((o) => o.price != null).sort((a, b) => a.price - b.price);
  openModal(`
    <div class="grid g2" style="align-items:start">
      <div class="drug" style="border:1px solid var(--line);border-radius:16px;overflow:hidden"><div class="pic" style="aspect-ratio:1">${d.image ? `<img src="${esc(d.image)}" alt="">` : '<span class="ph">💊</span>'}</div></div>
      <div>
        <span class="tag">${esc(groupName(d.group))}</span>
        <h2 style="margin-top:8px">${esc(d.name)}</h2>
        <div class="kv"><span>${t('inn')}: <b>${esc(d.inn)}</b></span><span>${t('form')}: <b>${esc(form(d.form))}</b></span></div>
        <div class="price" style="font-size:24px;font-weight:800;margin:12px 0 4px">${money(d.minPrice)}${d.maxPrice && d.maxPrice !== d.minPrice ? ' – ' + money(d.maxPrice) : ''}</div>
        <div class="muted small">${t('inPharm', { n: d.pharmacies })}</div>
        <div id="dm-cart" style="margin-top:14px">${cartControl(d)}</div>
        <div class="note warn small" style="margin-top:14px">${t('rxNote')}</div>
      </div>
    </div>
    <h3 style="margin-top:18px">${t('pricesIn')}</h3>
    <div class="table-wrap"><table class="offers"><thead><tr><th>${t('pharmacy')}</th><th>${t('address')}</th><th style="text-align:right">${t('price')}</th></tr></thead><tbody>
      ${offers.slice(0, 12).map((o) => `<tr><td>${esc(o.pharmacy)}${o.buyLabel ? `<div class="muted small">${esc(o.buyLabel)}</div>` : ''}</td><td>${esc(o.address)}</td><td class="p">${money(o.price)}</td></tr>`).join('')}
    </tbody></table></div>
    ${x.neman?.length ? `<p class="small" style="margin-top:10px"><b>Неман:</b> ${x.neman.map((n) => esc(n.name) + ' — ' + money(n.price)).join('; ')}</p>` : ''}
    <p class="muted small" style="margin-top:10px">${t('source')}: <a href="${esc(d.url)}" target="_blank" rel="noopener">apteki.kg</a></p>`,
  (root) => { root.onclick = (e) => handleCartClick(e); });
}

/* ================= корзина и заказ ================= */
ROUTES.cart = async () => {
  if (!S.pharmacies) S.pharmacies = await api('/pharmacies', { lang: false });
  const cities = [...new Set(S.pharmacies.map((p) => p.city))];
  S.cartCity = S.cartCity || 'Бишкек';
  S.chosenPh = S.chosenPh || [];
  S.delivery = S.delivery || false;
  if (!S.cart.length) {
    view().innerHTML = `<div class="page-head"><h1>${t('cart')}</h1></div><div class="card">${empty('🛒', t('cartEmpty'))}<div class="row" style="justify-content:center"><a class="btn primary" href="#/drugs">${t('toCatalog')}</a></div></div>`;
    return;
  }
  view().innerHTML = `
  <div class="page-head"><div><h1>${t('cartTitle')}</h1><p>${t('cartLead')}</p></div></div>
  <div class="cart-layout">
    <div>
      <div class="card"><h3>${t('cartItems')}</h3><div id="cart-lines"></div></div>
      <div class="card">
        <div class="spread"><h3 style="margin:0">${t('choosePh')}</h3><span class="tag" id="ph-count"></span></div>
        <p class="muted small">${t('choosePhHint')}</p>
        <div class="row" style="margin-bottom:10px"><label class="f" style="margin:0">${t('city')}</label>
          <select id="ph-city" style="width:auto">${cities.map((c) => `<option value="${esc(c)}" ${c === S.cartCity ? 'selected' : ''}>${esc(place(c))}</option>`).join('')}</select></div>
        <div class="ph-list" id="ph-list">${loading()}</div>
      </div>
    </div>
    <div class="card sticky">
      <h3>${t('checkout')}</h3>
      <div class="seg" id="deliv" style="margin-bottom:12px"><button type="button" data-d="0" class="${!S.delivery ? 'on' : ''}">${t('pickup')}</button><button type="button" data-d="1" class="${S.delivery ? 'on' : ''}">${t('delivery')}</button></div>
      <div class="field" id="addr-f" ${S.delivery ? '' : 'hidden'}><label class="f" for="o-addr">${t('address')}</label><input id="o-addr" type="text" maxlength="200"></div>
      <div class="field"><label class="f" for="o-phone">${t('phone')}</label><input id="o-phone" type="tel" placeholder="+996 ..." value="${esc(S.user?.phone || '')}"></div>
      <div class="field"><label class="f" for="o-comment">${t('comment')}</label><input id="o-comment" type="text" maxlength="300"></div>
      <div class="spread" style="margin:6px 0 12px"><span class="muted">${t('estimate')}</span><b id="o-est">—</b></div>
      <button class="btn primary block big" id="o-go" type="button">${t('sendOrder')}</button>
      <p class="muted small" style="margin-top:10px">${t('orderHow')}</p>
    </div>
  </div>`;
  const drawLines = () => {
    $('#cart-lines').innerHTML = S.cart.map((l) => `<div class="cart-line" data-id="${esc(l.id)}"><div class="nm">${esc(l.name)}<div class="muted small">${priceFrom(l.minPrice)}</div></div>
      <div class="qty" data-drug="${esc(l.id)}"><button type="button" data-q="-1">−</button><span>${l.qty}</span><button type="button" data-q="1">+</button></div>
      <button class="btn ghost sm" type="button" data-rm="${esc(l.id)}" aria-label="${t('remove')}">✕</button></div>`).join('');
  };
  drawLines();
  let quotes = [];
  const drawQuotes = () => {
    S.chosenPh = S.chosenPh.filter((id) => quotes.some((q) => q.pharmacy.id === id));
    $('#ph-list').innerHTML = quotes.length ? quotes.map((q) => {
      const on = S.chosenPh.includes(q.pharmacy.id);
      return `<label class="ph-opt ${on ? 'on' : ''}"><input type="checkbox" value="${esc(q.pharmacy.id)}" ${on ? 'checked' : ''}>
        <div><b>${esc(q.pharmacy.name)}</b><div class="muted small">${esc(q.pharmacy.address)}${q.distanceKm != null ? ' · ' + q.distanceKm + ' ' + t('km') : ''}</div>
        <div class="small">${q.knownPrices === q.lines ? `<span class="tag ok">${t('pricesKnown')}</span>` : q.knownPrices ? `<span class="tag warn">${t('pricesSome', { a: q.knownPrices, b: q.lines })}</span>` : `<span class="tag">${t('pricesEst')}</span>`}</div></div>
        <div class="est">≈ ${money(q.estimate)}</div></label>`;
    }).join('') : empty('🏪', t('noPharm'));
    $('#ph-count').textContent = t('chosenN', { n: S.chosenPh.length });
    const best = quotes.filter((q) => S.chosenPh.includes(q.pharmacy.id)).map((q) => q.estimate);
    const lo = Math.min(...best), hi = Math.max(...best);
    $('#o-est').textContent = best.length ? (hi - lo >= 1 ? money(lo) + ' – ' + money(hi) : money(lo)) : '—';
  };
  const loadQuotes = async () => {
    $('#ph-list').innerHTML = loading();
    quotes = await api('/pharmacies/quotes', { body: { items: S.cart.map((l) => ({ drugId: l.id, qty: l.qty })), city: S.cartCity, lat: S.geo?.lat, lon: S.geo?.lon }, lang: false });
    if (!S.chosenPh.length) S.chosenPh = quotes.slice(0, 3).map((q) => q.pharmacy.id);
    drawQuotes();
  };
  $('#cart-lines').onclick = (e) => {
    const rm = e.target.closest('[data-rm]');
    if (rm) { S.cart = S.cart.filter((l) => l.id !== rm.dataset.rm); saveCart(); if (!S.cart.length) { route(); return; } drawLines(); loadQuotes(); return; }
    const qb = e.target.closest('[data-q]');
    if (qb) {
      const l = S.cart.find((x) => x.id === qb.closest('[data-drug]').dataset.drug);
      const q = l.qty + +qb.dataset.q;
      if (q > 10) { toast(t('max10'), 'err'); return; }
      setQty(l, q);
      if (!S.cart.length) { route(); return; }
      drawLines(); loadQuotes();
    }
  };
  $('#ph-list').onchange = (e) => {
    const id = e.target.value;
    if (e.target.checked) {
      if (S.chosenPh.length >= 5) { e.target.checked = false; toast(t('max5'), 'err'); return; }
      S.chosenPh.push(id);
    } else S.chosenPh = S.chosenPh.filter((x) => x !== id);
    drawQuotes();
  };
  $('#ph-city').onchange = (e) => { S.cartCity = e.target.value; S.chosenPh = []; loadQuotes(); };
  $('#deliv').onclick = (e) => {
    const b = e.target.closest('[data-d]'); if (!b) return;
    S.delivery = b.dataset.d === '1';
    $$('#deliv button').forEach((x) => x.classList.toggle('on', x === b));
    $('#addr-f').hidden = !S.delivery;
  };
  $('#o-go').onclick = (e) => {
    if (!S.user) { S.after = '#/cart'; toast(t('loginToOrder')); location.hash = '#/login'; return; }
    if (S.user.role !== 'PATIENT') { toast(t('patientsOnlyOrder'), 'err'); return; }
    if (!S.chosenPh.length) { toast(t('choosePhErr'), 'err'); return; }
    const phone = $('#o-phone').value.trim();
    if (phone.replace(/\D/g, '').length < 9) { toast(t('phoneBad'), 'err'); return; }
    if (S.delivery && !$('#o-addr').value.trim()) { toast(t('addrBad'), 'err'); return; }
    busy(e.currentTarget, async () => {
      const o = await api('/me/orders', { body: { items: S.cart.map((l) => ({ drugId: l.id, qty: l.qty })), pharmacyIds: S.chosenPh, delivery: S.delivery, address: $('#o-addr').value.trim(), phone, comment: $('#o-comment').value.trim() } });
      S.cart = []; S.chosenPh = []; saveCart();
      toast(t('orderSent', { id: o.id }), 'ok');
      location.hash = '#/me?tab=orders';
    });
  };
  await loadQuotes();
};

/* ================= вход и регистрация ================= */
ROUTES.login = () => {
  if (S.user) { location.hash = HOME_OF[S.user.role]; return; }
  view().innerHTML = `
  <div class="auth">
    <div class="card">
      <h2>${t('loginTitle')}</h2>
      <form id="lf" novalidate>
        <div class="field"><label class="f" for="l-email">E-mail</label><input id="l-email" type="email" autocomplete="username" required></div>
        <div class="field"><label class="f" for="l-pass">${t('password')}</label><input id="l-pass" type="password" autocomplete="current-password" required></div>
        <button class="btn primary block big" type="submit">${t('login')}</button>
      </form>
      <p style="margin-top:14px;text-align:center">${t('noAccount')} <a href="#/register">${t('register')}</a></p>
    </div>
    <div class="card">
      <h2>${t('demoTitle')}</h2>
      <p class="muted small">${t('demoLead')}</p>
      <div class="demo-btns" id="demo">
        ${[['PATIENT', '🙂'], ['DOCTOR', '🩺'], ['CLINIC', '🏥'], ['PHARMACY', '💊'], ['ADMIN', '🛡️']].map(([r, e]) => `<button type="button" data-role="${r}"><span class="e">${e}</span><span>${t('role_' + r)}<small>${t('demo_' + r)}</small></span></button>`).join('')}
      </div>
    </div>
  </div>`;
  $('#lf').onsubmit = (e) => {
    e.preventDefault();
    const btn = e.target.querySelector('button');
    busy(btn, async () => afterLogin(await api('/auth/login', { body: { email: $('#l-email').value.trim(), password: $('#l-pass').value }, lang: true })));
  };
  $('#demo').onclick = (e) => {
    const b = e.target.closest('[data-role]'); if (!b) return;
    busy(b, async () => afterLogin(await api('/auth/demo', { body: { role: b.dataset.role } })));
  };
};
function afterLogin(s) {
  setSession(s);
  toast(t('hello', { n: s.user.name.split(' ')[0] }), 'ok');
  const back = S.after && s.user.role === 'PATIENT' ? S.after : HOME_OF[s.user.role];
  S.after = null;
  location.hash = back;
  if (S.afterClinic && s.user.role === 'PATIENT') { const c = S.afterClinic; S.afterClinic = null; setTimeout(() => openClinic(c.id, c.specialty), 300); }
}

ROUTES.register = async () => {
  if (S.user) { location.hash = HOME_OF[S.user.role]; return; }
  S.regRole = S.regRole || 'PATIENT';
  const role = S.regRole;
  let extra = '';
  if (role === 'DOCTOR') {
    extra = `<div class="field"><label class="f" for="r-license">${t('license')}</label><input id="r-license" type="text" placeholder="KG-..." maxlength="40"></div>
      <div class="field"><label class="f" for="r-spec">${t('specialty')}</label><select id="r-spec"><option value="">—</option>${S.specialties.map((s) => `<option value="${s.id}">${esc(specName(s))}</option>`).join('')}</select></div>
      <div class="field"><label class="f" for="r-work">${t('workplace')}</label><input id="r-work" type="text" maxlength="120"></div>`;
  } else if (role === 'CLINIC') {
    const all = await api('/clinics?sort=rating', { lang: false });
    extra = `<div class="field"><label class="f" for="r-clinic">${t('yourClinic')}</label><select id="r-clinic"><option value="">—</option>${all.sort((a, b) => a.name.localeCompare(b.name)).map((c) => `<option value="${c.id}">${esc(c.name)} · ${esc(place(c.city))}</option>`).join('')}</select></div>`;
  } else if (role === 'PHARMACY') {
    if (!S.pharmacies) S.pharmacies = await api('/pharmacies', { lang: false });
    extra = `<div class="field"><label class="f" for="r-ph">${t('yourPharmacy')}</label><select id="r-ph"><option value="">—</option>${S.pharmacies.map((p) => `<option value="${p.id}">${esc(p.name)} · ${esc(p.address)}</option>`).join('')}</select></div>`;
  }
  view().innerHTML = `
  <div class="card" style="max-width:620px;margin:0 auto">
    <h2>${t('regTitle')}</h2>
    <div class="role-pick" id="rp">${['PATIENT', 'DOCTOR', 'CLINIC', 'PHARMACY'].map((r) => `<button type="button" data-r="${r}" class="${r === role ? 'on' : ''}">${t('role_' + r)}<small>${t('reg_' + r)}</small></button>`).join('')}</div>
    ${role !== 'PATIENT' ? `<div class="note info" style="margin-bottom:14px">${role === 'DOCTOR' ? t('regDoctorNote') : t('regOrgNote')}</div>` : ''}
    <form id="rf" novalidate>
      <div class="field"><label class="f" for="r-name">${t('fullName')}</label><input id="r-name" type="text" autocomplete="name" maxlength="80"></div>
      <div class="grid g2" style="gap:12px">
        <div class="field"><label class="f" for="r-email">E-mail</label><input id="r-email" type="email" autocomplete="email"></div>
        <div class="field"><label class="f" for="r-phone">${t('phone')}</label><input id="r-phone" type="tel" placeholder="+996 ..." autocomplete="tel"></div>
      </div>
      <div class="field"><label class="f" for="r-pass">${t('password')}</label><input id="r-pass" type="password" autocomplete="new-password" placeholder="${esc(t('passHint'))}"></div>
      ${extra}
      <button class="btn primary block big" type="submit">${t('createAcc')}</button>
    </form>
    <p style="margin-top:14px;text-align:center">${t('haveAccount')} <a href="#/login">${t('login')}</a></p>
  </div>`;
  $('#rp').onclick = (e) => { const b = e.target.closest('[data-r]'); if (b) { S.regRole = b.dataset.r; route(); } };
  $('#rf').onsubmit = (e) => {
    e.preventDefault();
    const v = (id) => ($('#' + id) ? $('#' + id).value.trim() : null);
    const body = { role, name: v('r-name'), email: v('r-email'), phone: v('r-phone'), password: $('#r-pass').value,
      license: v('r-license'), specialty: v('r-spec'), workplace: v('r-work'), clinicId: v('r-clinic') ? +v('r-clinic') : null, pharmacyId: v('r-ph') };
    if (body.name.length < 2) { toast(t('errName'), 'err'); return; }
    if (!/^\S+@\S+\.\S+$/.test(body.email)) { toast(t('errEmail'), 'err'); return; }
    if (body.password.length < 8) { toast(t('errPass'), 'err'); return; }
    busy(e.target.querySelector('button[type=submit]'), async () => {
      const s = await api('/auth/register', { body });
      if (s.user.status === 'PENDING') toast(t('regPending'), 'ok');
      afterLogin(s);
    });
  };
};

/* ================= кабинет пациента ================= */
ROUTES.me = async (p) => {
  if (!requireRole(['PATIENT'])) return;
  const tab = p.get('tab') || 'bookings';
  view().innerHTML = `
  <div class="page-head"><div><h1>${t('cab_PATIENT')}</h1><p>${esc(S.user.name)} · ${esc(S.user.email)}</p></div></div>
  <div class="tabs" id="tabs"><button data-tab="bookings" class="${tab === 'bookings' ? 'on' : ''}">${t('myBookings')}</button><button data-tab="orders" class="${tab === 'orders' ? 'on' : ''}">${t('myOrders')}</button></div>
  <div id="me-body">${loading()}</div>`;
  $('#tabs').onclick = (e) => { const b = e.target.closest('[data-tab]'); if (b) location.hash = '#/me?tab=' + b.dataset.tab; };
  const load = tab === 'orders' ? drawOrders : drawBookings;
  await load();
  S.poll = setInterval(() => { if (!document.hidden && $('#modal').hidden) load(true); }, 8000);
};
async function drawBookings() {
  const list = await api('/me/bookings');
  const el = $('#me-body'); if (!el) return;
  el.innerHTML = list.length ? list.map((b) => `<div class="item">
    <div class="spread"><h4>${esc(b.clinicName)}</h4>${statusTag(b.status)}</div>
    <div class="kv"><span>${esc(specName(b.specialty))}</span><span>📅 <b>${esc(b.date)} ${esc(b.time)}</b></span><span>📍 ${esc(b.clinicAddress)}</span><span class="muted">${t('code')}: ${esc(b.code)}</span></div>
    ${b.note ? `<div class="note" style="margin-top:8px">${t('clinicNote')}: ${esc(b.note)}</div>` : ''}
    ${['NEW', 'CONFIRMED'].includes(b.status) ? `<div class="row" style="margin-top:10px"><button class="btn danger sm" data-cancel="${esc(b.code)}" type="button">${t('cancelBooking')}</button></div>` : ''}
  </div>`).join('') : `<div class="card">${empty('📅', t('noBookings'))}<div class="row" style="justify-content:center"><a class="btn primary" href="#/clinics">${t('findClinic')}</a></div></div>`;
  el.onclick = (e) => {
    const c = e.target.closest('[data-cancel]');
    if (c) busy(c, async () => { await api('/me/bookings/' + c.dataset.cancel + '/cancel', { body: {} }); toast(t('cancelled')); drawBookings(); });
  };
}
async function drawOrders() {
  const list = await api('/me/orders');
  const el = $('#me-body'); if (!el) return;
  el.innerHTML = list.length ? list.map((o) => `<div class="item">
    <div class="spread"><h4>${t('order')} ${esc(o.id)} <span class="muted small">· ${esc(o.createdAt)}</span></h4>${statusTag(o.status)}</div>
    <div class="small" style="margin:4px 0 6px">${o.items.map((i) => `${esc(i.name)} × ${i.qty}`).join(' · ')}</div>
    <div class="kv"><span>${o.delivery ? '🚚 ' + t('delivery') + ': ' + esc(o.address) : '🏪 ' + t('pickup')}</span><span>📞 ${esc(o.phone)}</span></div>
    <div style="margin-top:8px">${o.requests.map((r) => `<div class="req"><div><b>${esc(r.pharmacyName)}</b><div class="muted small">${esc(r.pharmacyAddress)}</div>${r.note ? `<div class="small">💬 ${esc(r.note)}</div>` : ''}</div>
      <div class="row">${r.total != null ? `<b>${money(r.total)}</b>` : r.estimate != null ? `<span class="muted small">≈ ${money(r.estimate)}</span>` : ''}${statusTag(r.status)}
      ${o.status === 'OPEN' && ['AVAILABLE', 'PARTIAL'].includes(r.status) ? `<button class="btn primary sm" type="button" data-choose="${esc(o.id)}|${esc(r.pharmacyId)}">${t('chooseThis')}</button>` : ''}</div></div>`).join('')}</div>
    ${o.status === 'OPEN' && o.requests.every((r) => r.status === 'NEW') ? `<p class="muted small">${t('waitPharm')}</p>` : ''}
    ${['OPEN', 'CHOSEN'].includes(o.status) ? `<div class="row" style="margin-top:8px"><button class="btn danger sm" type="button" data-ocancel="${esc(o.id)}">${t('cancelOrder')}</button></div>` : ''}
  </div>`).join('') : `<div class="card">${empty('💊', t('noOrders'))}<div class="row" style="justify-content:center"><a class="btn primary" href="#/drugs">${t('toCatalog')}</a></div></div>`;
  el.onclick = (e) => {
    const ch = e.target.closest('[data-choose]');
    if (ch) { const [oid, pid] = ch.dataset.choose.split('|'); busy(ch, async () => { await api('/me/orders/' + oid + '/choose', { body: { pharmacyId: pid } }); toast(t('chosenOk'), 'ok'); drawOrders(); }); return; }
    const c = e.target.closest('[data-ocancel]');
    if (c) busy(c, async () => { await api('/me/orders/' + c.dataset.ocancel + '/cancel', { body: {} }); toast(t('cancelled')); drawOrders(); });
  };
}

/* ================= панель клиники ================= */
ROUTES['clinic-panel'] = async () => {
  if (!requireRole(['CLINIC'])) return;
  view().innerHTML = loading();
  const draw = async () => {
    const d = await api('/clinic/panel');
    if (currentRoute() !== 'clinic-panel') return;
    view().innerHTML = `
    <div class="page-head"><div><span class="tag">${t('cab_CLINIC')}</span><h1 style="margin-top:8px">${esc(d.clinic.name)}</h1><p>${esc(place(d.clinic.city))} · ${esc(d.clinic.address)}</p></div></div>
    <div class="grid g3" style="margin-bottom:16px">
      <div class="card stat"><div class="v">${d.stats.new}</div><div class="l">${t('stNew')}</div></div>
      <div class="card stat"><div class="v">${d.stats.confirmed}</div><div class="l">${t('stConfirmed')}</div></div>
      <div class="card stat"><div class="v">${d.stats.total}</div><div class="l">${t('stTotal')}</div></div>
    </div>
    <div id="cp-list">${d.bookings.length ? d.bookings.map((b) => `<div class="item">
      <div class="spread"><h4>${esc(b.name)} · <a href="tel:${esc(b.phone)}">${esc(b.phone)}</a></h4>${statusTag(b.status)}</div>
      <div class="kv"><span>${esc(specName(b.specialty))}</span><span>📅 <b>${esc(b.date)} ${esc(b.time)}</b></span><span class="muted">${t('code')}: ${esc(b.code)} · ${esc(b.createdAt)}</span></div>
      ${b.comment ? `<div class="small" style="margin-top:6px">💬 ${esc(b.comment)}</div>` : ''}
      ${b.status === 'NEW' ? `<div class="row" style="margin-top:10px"><input type="text" class="dn" style="flex:1;min-width:180px" maxlength="200" placeholder="${esc(t('declineWhy'))}"><button class="btn ok sm" data-st="CONFIRMED|${esc(b.code)}" type="button">${t('confirm')}</button><button class="btn danger sm" data-st="DECLINED|${esc(b.code)}" type="button">${t('decline')}</button></div>` : ''}
      ${b.status === 'CONFIRMED' ? `<div class="row" style="margin-top:10px"><button class="btn sm" data-st="DONE|${esc(b.code)}" type="button">${t('came')}</button><button class="btn danger sm" data-st="NO_SHOW|${esc(b.code)}" type="button">${t('noShow')}</button></div>` : ''}
    </div>`).join('') : `<div class="card">${empty('📭', t('noRequests'))}</div>`}</div>
    <p class="muted small" style="margin-top:12px">${t('panelPrivacy')}</p>`;
    $('#cp-list').onclick = (e) => {
      const b = e.target.closest('[data-st]'); if (!b) return;
      const [st, code] = b.dataset.st.split('|');
      const inp = b.closest('.item').querySelector('.dn');
      const note = inp ? inp.value.trim() : '';
      busy(b, async () => { await api('/clinic/bookings/' + code + '/status', { body: { status: st, note } }); toast(t('saved'), 'ok'); draw(); });
    };
  };
  await draw();
  S.poll = setInterval(() => { if (!document.hidden && !document.activeElement?.matches('input')) draw(); }, 10000);
};

/* ================= панель аптеки ================= */
ROUTES['pharmacy-panel'] = async () => {
  if (!requireRole(['PHARMACY'])) return;
  view().innerHTML = loading();
  const draw = async () => {
    const d = await api('/pharmacy/panel');
    if (currentRoute() !== 'pharmacy-panel') return;
    const pid = d.pharmacy.id;
    view().innerHTML = `
    <div class="page-head"><div><span class="tag">${t('cab_PHARMACY')}</span><h1 style="margin-top:8px">${esc(d.pharmacy.name)}</h1><p>${esc(place(d.pharmacy.city))} · ${esc(d.pharmacy.address)}</p></div></div>
    <div class="grid g2" style="margin-bottom:16px">
      <div class="card stat"><div class="v">${d.stats.new}</div><div class="l">${t('stNewOrders')}</div></div>
      <div class="card stat"><div class="v">${d.stats.total}</div><div class="l">${t('stTotal')}</div></div>
    </div>
    <div id="pp-list">${d.orders.length ? d.orders.map((o) => {
      const r = o.requests.find((x) => x.pharmacyId === pid);
      const mine = ['CHOSEN', 'READY', 'ISSUED'].includes(r.status);
      return `<div class="item" data-order="${esc(o.id)}">
        <div class="spread"><h4>${t('order')} ${esc(o.id)} <span class="muted small">· ${esc(o.createdAt)}</span></h4>${statusTag(r.status)}</div>
        <ul class="lines">${o.items.map((i) => `<li>${esc(i.name)} <b>× ${i.qty}</b></li>`).join('')}</ul>
        <div class="kv"><span>${o.delivery ? '🚚 ' + t('delivery') + (mine ? ': ' + esc(o.address) : '') : '🏪 ' + t('pickup')}</span>${mine ? `<span>👤 ${esc(o.userName)} · <a href="tel:${esc(o.phone)}">${esc(o.phone)}</a></span>` : `<span class="muted">${t('contactsAfter')}</span>`}${o.comment ? `<span>💬 ${esc(o.comment)}</span>` : ''}</div>
        ${r.status === 'NEW' && o.status === 'OPEN' ? `<div class="row" style="margin-top:12px"><input type="number" min="1" step="1" class="tot" style="width:140px" placeholder="${esc(t('sum'))}" value="${r.estimate ? Math.round(r.estimate) : ''}"><input type="text" class="nt" style="flex:1;min-width:160px" placeholder="${esc(t('notePh'))}" maxlength="200"></div>
          <div class="row" style="margin-top:8px"><button class="btn ok sm" type="button" data-ans="AVAILABLE">${t('ansAll')}</button><button class="btn sm" type="button" data-ans="PARTIAL">${t('ansPart')}</button><button class="btn danger sm" type="button" data-ans="UNAVAILABLE">${t('ansNone')}</button></div>` : ''}
        ${r.total != null && r.status !== 'NEW' ? `<div class="small" style="margin-top:8px">${t('yourAnswer')}: <b>${money(r.total)}</b>${r.note ? ' · ' + esc(r.note) : ''}</div>` : ''}
        ${['AVAILABLE', 'PARTIAL'].includes(r.status) && o.status === 'OPEN' ? `<p class="muted small" style="margin-top:6px">${t('waitPatient')}</p>` : ''}
        ${r.status === 'CANCELLED' ? `<p class="muted small" style="margin-top:6px">${t('otherChosen')}</p>` : ''}
        ${r.status === 'CHOSEN' ? `<div class="row" style="margin-top:10px"><button class="btn primary sm" type="button" data-adv="READY">${t('markReady')}</button></div>` : ''}
        ${r.status === 'READY' ? `<div class="row" style="margin-top:10px"><button class="btn ok sm" type="button" data-adv="ISSUED">${o.delivery ? t('markDelivered') : t('markIssued')}</button></div>` : ''}
      </div>`;
    }).join('') : `<div class="card">${empty('📭', t('noPhOrders'))}</div>`}</div>
    <p class="muted small" style="margin-top:12px">${t('phDemo')}</p>`;
    $('#pp-list').onclick = (e) => {
      const it = e.target.closest('[data-order]'); if (!it) return;
      const oid = it.dataset.order;
      const a = e.target.closest('[data-ans]');
      if (a) {
        const total = parseFloat($('.tot', it).value);
        if (a.dataset.ans !== 'UNAVAILABLE' && !(total > 0)) { toast(t('sumBad'), 'err'); return; }
        busy(a, async () => { await api('/pharmacy/orders/' + oid + '/respond', { body: { answer: a.dataset.ans, total: total || null, note: $('.nt', it).value.trim() } }); toast(t('saved'), 'ok'); draw(); });
        return;
      }
      const adv = e.target.closest('[data-adv]');
      if (adv) busy(adv, async () => { await api('/pharmacy/orders/' + oid + '/status', { body: { status: adv.dataset.adv } }); toast(t('saved'), 'ok'); draw(); });
    };
  };
  await draw();
  S.poll = setInterval(() => { if (!document.hidden && !document.activeElement?.matches('input')) draw(); }, 10000);
};

/* ================= кабинет врача ================= */
ROUTES.doctor = async () => {
  if (!requireRole(['DOCTOR'])) return;
  view().innerHTML = loading();
  const draw = async () => {
    const d = await api('/doctor/referrals');
    const unl = d.referrals.filter((r) => !r.doctorLabel);
    view().innerHTML = `
    <div class="page-head"><div><span class="tag ok">✔ ${t('verified')} · ${esc(S.user.license || '')}</span><h1 style="margin-top:8px">${t('cab_DOCTOR')}</h1>
      <p>${d.scope ? t('docScope', { s: esc(specName(d.scope)) }) : t('docLead')}</p></div>
      <button class="btn primary" id="retrain" type="button" ${d.pending ? '' : 'disabled'}>${d.scope ? t('retrainScope', { s: esc(specName(d.scope)), n: d.pending }) : t('retrain')}</button></div>
    <div class="grid g3" style="margin-bottom:16px">
      <div class="card stat"><div class="v">${esc(d.modelVersion)}</div><div class="l">${t('modelVer')}</div></div>
      <div class="card stat"><div class="v">${unl.length}</div><div class="l">${t('toLabel')}</div></div>
      <div class="card stat"><div class="v">${d.pending}</div><div class="l">${t('pendingLabels')}</div></div>
    </div>
    <div class="card"><h3>${t('referrals')}</h3>
      ${d.referrals.length ? `<div class="table-wrap"><table class="tbl"><thead><tr><th>${t('complaint')}</th><th>${t('aiSays')}</th><th>${t('yourLabel')}</th></tr></thead><tbody>
      ${d.referrals.map((r) => `<tr data-ref="${esc(r.id)}"><td>${esc(r.text)}<div class="muted small">${esc(r.time)}</div></td><td><b>${esc(specName(r.predicted))}</b><div class="muted small">${Math.round(r.confidence * 100)}%</div></td>
        <td>${r.doctorLabel ? `<span class="tag ${r.doctorLabel === r.predicted ? 'ok' : 'warn'}">${esc(specName(r.doctorLabel))}</span><div class="muted small">${esc(r.labeledBy || '')}</div>` : `<div class="row" style="flex-wrap:nowrap"><button class="btn ok sm" type="button" data-ok="${esc(r.predicted)}">✓ ${t('correct')}</button>
          <select class="fix" style="min-width:150px"><option value="">${t('fixTo')}</option>${S.specialties.map((s) => `<option value="${s.id}">${esc(specName(s))}</option>`).join('')}</select></div>`}</td></tr>`).join('')}
      </tbody></table></div>` : empty('📝', t('noReferrals'))}
    </div>
    <div class="card"><h3>${t('versions')}</h3>${versionsTable(d.versions)}<p class="muted small">${t('gateNote')}</p></div>`;
    const label = (row, sp, el) => busy(el, async () => { await api('/doctor/feedback', { body: { referralId: row.dataset.ref, correct: sp } }); toast(t('saved'), 'ok'); draw(); });
    $('#view').onclick = (e) => {
      const ok = e.target.closest('[data-ok]');
      if (ok) label(ok.closest('[data-ref]'), ok.dataset.ok, ok);
    };
    $$('select.fix').forEach((s) => { s.onchange = () => { if (s.value) label(s.closest('[data-ref]'), s.value, s); }; });
    $('#retrain').onclick = (e) => busy(e.currentTarget, async () => {
      const v = await api('/doctor/retrain', { body: {} });
      toast(v.promoted ? t('promoted', { v: v.version, a: pct(v.top1) }) : t('notPromoted', { v: v.version }) + '. ' + v.note, v.promoted ? 'ok' : 'err');
      draw();
    });
  };
  await draw();
};
const pct = (x) => Math.round(x * 100) + '%';
function versionsTable(vs) {
  return `<div class="table-wrap"><table class="tbl"><thead><tr><th>${t('version')}</th><th>${t('date')}</th><th>${t('scopeCol')}</th><th>${t('examples')}</th><th>top-1</th><th>top-3</th><th></th></tr></thead><tbody>
  ${vs.slice().reverse().map((v) => `<tr><td><b>${esc(v.version)}</b></td><td>${esc(v.trainedAt)}</td><td>${v.scope ? esc(specName(v.scope)) + (v.newExamples ? ` <span class="muted small">+${v.newExamples}</span>` : '') : `<span class="muted">${t('scopeAll')}</span>`}</td><td>${v.baseExamples} + ${v.doctorExamples}</td><td>${pct(v.top1)}</td><td>${pct(v.top3)}</td><td>${v.promoted ? `<span class="tag ok">${t('live')}</span>` : `<span class="tag danger">${t('rejectedV')}</span>`}</td></tr>`).join('')}</tbody></table></div>`;
}

/* ================= админка ================= */
ROUTES.admin = async (p) => {
  if (!requireRole(['ADMIN'])) return;
  const tab = p.get('tab') || 'users';
  view().innerHTML = `
  <div class="page-head"><div><span class="tag">${t('cab_ADMIN')}</span><h1 style="margin-top:8px">${t('adminTitle')}</h1></div></div>
  <div class="tabs" id="tabs">${['users', 'stats', 'ai'].map((x) => `<button data-tab="${x}" class="${x === tab ? 'on' : ''}">${t('adm_' + x)}</button>`).join('')}</div>
  <div id="adm">${loading()}</div>`;
  $('#tabs').onclick = (e) => { const b = e.target.closest('[data-tab]'); if (b) location.hash = '#/admin?tab=' + b.dataset.tab; };
  if (tab === 'users') await adminUsers();
  else if (tab === 'stats') await adminStats();
  else await adminAi();
};
async function adminUsers() {
  const list = await api('/admin/users');
  list.sort((a, b) => (a.status === 'PENDING' ? -1 : 0) - (b.status === 'PENDING' ? -1 : 0));
  const extra = (u) => [u.license && t('license') + ': ' + u.license, u.specialty && specName(u.specialty), u.workplace, u.clinicId && t('clinic') + ' #' + u.clinicId, u.pharmacyId && t('pharmacy') + ' ' + u.pharmacyId].filter(Boolean).map(esc).join(' · ');
  $('#adm').innerHTML = `<div class="card"><div class="table-wrap"><table class="tbl"><thead><tr><th>${t('user')}</th><th>${t('roleH')}</th><th>${t('details')}</th><th>${t('statusH')}</th><th></th></tr></thead><tbody>
    ${list.map((u) => `<tr><td><b>${esc(u.name)}</b>${u.demo ? ' <span class="tag">demo</span>' : ''}<div class="muted small">${esc(u.email)}${u.phone ? ' · ' + esc(u.phone) : ''}</div></td><td>${esc(t('role_' + u.role))}</td><td class="small">${extra(u)}</td><td>${statusTag(u.status)}</td>
      <td>${u.role !== 'ADMIN' && u.role !== 'PATIENT' ? `<div class="row" style="flex-wrap:nowrap">${u.status !== 'ACTIVE' ? `<button class="btn ok sm" type="button" data-us="${esc(u.id)}|ACTIVE">${t('approve')}</button>` : ''}${u.status !== 'REJECTED' ? `<button class="btn danger sm" type="button" data-us="${esc(u.id)}|REJECTED">${t('reject')}</button>` : ''}</div>` : ''}</td></tr>`).join('')}
  </tbody></table></div><p class="muted small">${t('verifyNote')}</p></div>`;
  $('#adm').onclick = (e) => {
    const b = e.target.closest('[data-us]'); if (!b) return;
    const [id, st] = b.dataset.us.split('|');
    busy(b, async () => { await api('/admin/users/' + id + '/status', { body: { status: st } }); toast(t('saved'), 'ok'); adminUsers(); });
  };
}
async function adminStats() {
  const s = await api('/admin/stats');
  const max = Math.max(1, ...s.bySpecialty.map((x) => x.count));
  $('#adm').innerHTML = `
  <div class="grid g4">
    ${[[s.referrals, t('aStRef')], [s.bookings, t('aStBook')], [s.orders, t('aStOrd')], [s.pending, t('aStPend')], [s.users.patients, t('aStPat')], [s.users.doctors, t('aStDoc')], [s.registry.clinics, t('aStCl')], [s.registry.pharmacies, t('aStPh')]].map(([v, l]) => `<div class="card stat"><div class="v">${v}</div><div class="l">${l}</div></div>`).join('')}
  </div>
  <div class="grid g2" style="margin-top:16px">
    <div class="card"><h3>${t('aTopSpec')}</h3>${s.bySpecialty.length ? `<div class="bars">${s.bySpecialty.map((x) => `<div class="bar"><span>${esc(specName(x.id))}</span><i style="width:${(x.count / max) * 100}%"></i><b>${x.count}</b></div>`).join('')}</div>` : `<p class="muted">${t('aNoData')}</p>`}</div>
    <div class="card"><h3>${t('aAgree')}</h3><div class="stat" style="padding:0"><div class="v">${s.labeled ? Math.round((s.agreed / s.labeled) * 100) + '%' : '—'}</div><div class="l">${t('aAgreeL', { a: s.agreed, b: s.labeled })}</div></div>
      <p class="muted small" style="margin-top:12px">${t('aAgreeHint')}</p></div>
  </div>`;
}
async function adminAi() {
  const m = await api('/admin/metrics');
  const row = (name, sc, hint) => `<tr><td><b>${name}</b><div class="muted small">${hint}</div></td><td>${sc.n}</td><td><b>${pct(sc.top1)}</b></td><td>${pct(sc.top3)}</td></tr>`;
  $('#adm').innerHTML = `
  <div class="grid g4">
    <div class="card stat"><div class="v">${pct(m.fresh.top1)}</div><div class="l">${t('mFresh1')}</div></div>
    <div class="card stat"><div class="v">${pct(m.fresh.top3)}</div><div class="l">${t('mFresh3')}</div></div>
    <div class="card stat"><div class="v">${pct(m.redFlags.recall)}</div><div class="l">${t('mRed')}</div></div>
    <div class="card stat"><div class="v">${pct(m.labs.accuracy)}</div><div class="l">${t('mLabs')}</div></div>
  </div>
  <div class="card" style="margin-top:16px"><div class="spread"><h3 style="margin:0">${t('mTriage', { v: esc(m.modelVersion) })}</h3>
    <div class="row"><button class="btn sm" id="m-demo" type="button">${t('mDemoFb')}</button><button class="btn sm" id="m-retrain" type="button">${t('retrain')}</button><button class="btn danger sm" id="m-reset" type="button">${t('mReset')}</button></div></div>
    <div class="table-wrap" style="margin-top:10px"><table class="tbl"><thead><tr><th>${t('mSet')}</th><th>n</th><th>top-1</th><th>top-3</th></tr></thead><tbody>
      ${row(t('mSetTest'), m.triage, t('mSetTestH'))}${row(t('mSetReal'), m.realistic, t('mSetRealH'))}${row(t('mSetFresh'), m.fresh, t('mSetFreshH'))}
    </tbody></table></div>
    <p class="muted small">${t('mHonest')}</p>
    <details style="margin-top:8px"><summary class="small" style="cursor:pointer;font-weight:700">${t('mMisses', { n: m.fresh.misses.length })}</summary>
      <table class="tbl small">${m.fresh.misses.map((x) => `<tr><td>${esc(x.text)}</td><td>${esc(specName(x.expected))}</td><td class="muted">${esc(specName(x.predicted))}</td></tr>`).join('')}</table></details>
  </div>
  <div class="grid g2" style="margin-top:16px">
    <div class="card"><h3>${t('mRedTitle')}</h3><p>${t('mRedText', { d: m.redFlags.dangerous, s: m.redFlags.safe, r: pct(m.redFlags.recall), sp: pct(m.redFlags.specificity) })}</p><p class="muted small">${t('mRedHint')}</p></div>
    <div class="card"><h3>${t('mLabsTitle')}</h3><p>${t('mLabsText', { c: m.labs.correct, e: m.labs.expected })}</p></div>
  </div>
  <div class="card"><h3>${t('versions')}</h3>${versionsTable(m.versions)}<p class="muted small">${t('gateNote')}</p></div>`;
  $('#m-demo').onclick = (e) => busy(e.currentTarget, async () => { const r = await api('/admin/model/demo-feedback', { body: {} }); toast(t('mDemoDone', { n: r.added }), 'ok'); adminAi(); });
  $('#m-retrain').onclick = (e) => busy(e.currentTarget, async () => { const v = await api('/doctor/retrain', { body: {} }); toast(v.promoted ? t('promoted', { v: v.version, a: pct(v.top1) }) : t('notPromoted', { v: v.version }), v.promoted ? 'ok' : 'err'); adminAi(); });
  $('#m-reset').onclick = (e) => busy(e.currentTarget, async () => { await api('/admin/model/reset', { body: {} }); toast(t('saved'), 'ok'); adminAi(); });
}

/* ================= старт ================= */
async function boot() {
  renderChrome();
  try { S.specialties = await api('/specialties', { lang: false }); } catch (e) { /* покажем ошибку на странице */ }
  if (S.token) {
    try { S.user = await api('/auth/me', { lang: false }); } catch (e) { setSession(null); }
  }
  await route();
}
boot();
