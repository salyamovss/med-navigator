'use strict';
{
  const $ = (s) => document.querySelector(s);
  const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const som = (n) => n === 0 ? 'Бесплатно' : n == null ? '' : n.toLocaleString('ru-RU') + ' сом';
  const pct = (x) => Math.round(x * 100) + '%';

  async function api(path, body) {
    const opt = body === undefined ? {} : { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) };
    const res = await fetch('/api' + path, opt);
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || 'Ошибка сервера');
    return data;
  }

  const state = { specs: [], specById: {}, lat: null, lon: null, map: null, layer: null, lang: 'ru' };

  /* ---------- язык ---------- */
  const KG = {
    brand: 'Мед-навигатор', navClinics: 'Клиникалар', navDrugs: 'Дарылар', navCabinet: 'Клиникага', navDoctor: 'Дарыгерге', navMetrics: 'AI сапаты',
    heroTitle: 'Кайсы дарыгерге жана кайда барыш керек — бир мүнөттө',
    heroLead: 'Эмне тынчсыздандырып жатканын өз сөзүңүз менен жазыңыз же анализдин сүрөтүн жүктөңүз. Адисти, шашылыштыгын жана жакын жердеги Бишкек клиникаларын көрсөтөбүз: мамлекеттик жана жеке, баасы жана пикирлери менен.',
    askLabel: 'Сизди эмне тынчсыздандырат?', askPh: 'Мисалы: башым ооруйт, жүрөгүм айланат',
    askBtn: 'Дарыгер тандоо', or: 'же', labsBtn: 'Анализдерди жүктөө',
    s1: 'Даттануу же бланктын сүрөтү', s2: 'AI: кайсы дарыгер жана канчалык шашылыш', s3: 'Жакынкы клиникалар: баасы, пикирлер, жазылуу',
    disc: 'Сервис диагноз койбойт жана дарылоо дайындабайт. Кайсы адиске кайрылуу керектигин гана айтат. Коркунучтуу белгилер болсо 103кө чалыңыз.',
  };
  const RU = {};
  document.querySelectorAll('[data-i18n]').forEach((el) => { RU[el.dataset.i18n] = el.textContent; });
  RU.askPh = $('#complaint').placeholder;
  function setLang(lang) {
    state.lang = lang;
    const dict = lang === 'kg' ? KG : RU;
    document.querySelectorAll('[data-i18n]').forEach((el) => { if (dict[el.dataset.i18n]) el.textContent = dict[el.dataset.i18n]; });
    $('#complaint').placeholder = dict.askPh;
    document.querySelectorAll('#lang button').forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.lang === lang)));
    document.documentElement.lang = lang === 'kg' ? 'ky' : 'ru';
    renderExamples();
    try { localStorage.setItem('mn-lang', lang); } catch (e) { /* без localStorage */ }
  }
  $('#lang').addEventListener('click', (e) => { const b = e.target.closest('[data-lang]'); if (b) setLang(b.dataset.lang); });

  /* ---------- главная ---------- */
  const EXAMPLES = {
    ru: ['Третий день болит горло и температура 38', 'Часто хочу пить и бегаю в туалет', 'У ребёнка кашель и сопли', 'Болит голова каждый день уже месяц', 'Давит в груди и отдаёт в левую руку'],
    kg: ['Башым ооруйт, жүрөгүм айланат', 'Балам жөтөлүп жатат үч күн', 'Тишим сыздап ооруйт', 'Ашказаным күйүп жатат'],
  };
  function renderExamples() {
    $('#examples').innerHTML = EXAMPLES[state.lang].map((t) => `<button type="button" class="chip">${esc(t)}</button>`).join('');
  }
  $('#examples').addEventListener('click', (e) => {
    if (e.target.classList.contains('chip')) { $('#complaint').value = e.target.textContent; $('#complaint').focus(); }
  });
  $('#go-triage').addEventListener('click', runTriage);
  $('#complaint').addEventListener('keydown', (e) => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); runTriage(); } });

  /* ---------- сценарий А: жалоба ---------- */
  let lastTriage = null;
  async function runTriage() {
    const text = $('#complaint').value.trim();
    if (!text) { $('#complaint').focus(); return; }
    const btn = $('#go-triage');
    btn.disabled = true;
    try {
      lastTriage = await api('/triage', { text });
      location.hash = 'triage';
      renderTriage(lastTriage, null);
    } catch (e) { alertBox(e.message); } finally { btn.disabled = false; }
  }

  function renderTriage(r, chosenId) {
    const out = $('#triage-out');
    if (r.emergency) {
      out.innerHTML = `<div class="emergency">
        <h2>Звоните 103</h2>
        <p style="font-size:19px">По вашему описанию есть признаки, при которых нельзя ждать записи к врачу:</p>
        <ul>${r.redFlags.map((f) => `<li>${esc(f.message)}</li>`).join('')}</ul>
        <a class="btn" href="tel:103">Позвонить 103</a>
        <p style="margin-top:14px">Если позвонить не получается, езжайте в ближайшее приёмное отделение. Сервис не ведёт дальше в таких случаях, чтобы не терять время.</p>
      </div>
      <p class="disclaimer" style="margin-top:16px">Ваш текст: «${esc(r.text)}»</p>`;
      return;
    }
    const spec = chosenId ? state.specById[chosenId] : r.specialty;
    const ask = r.needsClarification && !chosenId;
    const known = [r.sex === 'm' ? 'мужчина' : r.sex === 'f' ? 'женщина' : '', r.age ? r.age + ' лет' : ''].filter(Boolean);
    const badges = `<div class="badges"><span class="pill u-${esc(r.urgency)}">${esc(r.urgencyLabel)}</span>${known.length ? `<span class="pill soft">Учли: ${esc(known.join(', '))}</span>` : ''}</div>`;
    const why = `<div class="card">
        <h3>Почему так</h3>
        ${r.why.length ? `<div class="muted small">Ключевые слова в вашей жалобе:</div><div class="why">${r.why.map((w) => `<span>${esc(w)}</span>`).join('')}</div>` : ''}
        <div class="muted small" style="margin-top:14px">Насколько модель уверена (можно выбрать другого):</div>
        ${r.top3.map((c) => `<div class="prob"><button type="button" data-choose="${esc(c.specialty.id)}">${esc(c.specialty.name)}</button><div class="track"><i style="width:${Math.max(3, c.probability * 100)}%"></i></div><span>${pct(c.probability)}</span></div>`).join('')}
        ${ask ? '' : '<div id="tmap" class="tmap"></div>'}
        <p class="muted small">Модель ${esc(r.modelVersion)}: классификатор на словах и частях слов (рус/кыргыз) плюс правила красных флагов. Это подсказка, а не диагноз.</p>
      </div>`;
    if (ask) {
      // Модель не уверена: не показываем крупный ответ, сначала спрашиваем.
      const opts = r.top3.map((c) => c.specialty);
      if (!opts.some((o) => o.id === 'therapist')) opts.push(state.specById.therapist);
      out.innerHTML = `<div class="result">
        <div class="card">
          <p class="quote">«${esc(r.text)}»</p>
          ${badges}
          <h2 class="ask-q">Уточните, что ближе к вашей ситуации</h2>
          <p class="muted" style="margin-top:0">По описанию подходят несколько врачей. Выберите, что больше похоже на ваш случай.</p>
          <div class="opts">${opts.map((o) => `<button type="button" class="opt" data-choose="${esc(o.id)}">
            ${icon(o.id)}<span><b>${o.id === 'therapist' ? 'Не знаю, начать с терапевта' : esc(o.name)}</b><small>${esc(o.about)}</small></span></button>`).join('')}</div>
        </div>
        ${why}
      </div>`;
      return;
    }
    out.innerHTML = `<div class="result">
      <div class="card">
        <p class="quote">«${esc(r.text)}»</p>
        ${badges}
        <div class="muted small">Вам к врачу:</div>
        <div class="spec-row">${icon(spec.id)}<div class="spec-name">${esc(spec.name)}</div></div>
        <p class="muted" style="margin-top:0">${esc(spec.about)}</p>
        <p>${esc(r.urgencyAdvice)}</p>
        ${r.generalComplaint && !chosenId ? '<p class="small">Жалоба общая: терапевт осмотрит и направит к нужному специалисту.</p>' : ''}
        ${r.child ? '<p class="small"><b>Ребёнок:</b> детей сначала смотрит педиатр, он направит к узкому специалисту.</p>' : ''}
      </div>
      ${why}
    </div>
    <h2>Где принимает ${esc(spec.name.toLowerCase())}</h2>
    <div id="triage-clinics" class="mini-list"><div class="loading">Подбираем клиники…</div></div>
    <p><a class="btn outline" href="#clinics" data-spec="${esc(spec.id)}">Все клиники с этим врачом и карта</a></p>`;
    loadMiniClinics('#triage-clinics', spec.id).then((list) => miniMap('tmap', list, spec.id));
  }

  /* Иконки специальностей (простые линейные SVG). */
  const ICONS = {
    heart: 'M12 20s-7-4.5-7-10a4 4 0 0 1 7-2.5A4 4 0 0 1 19 10c0 5.5-7 10-7 10z',
    head: 'M12 3a7 7 0 0 0-4 12.7V21h8v-5.3A7 7 0 0 0 12 3zM9 10h.01M15 10h.01',
    tooth: 'M7 4c-2 0-3 2-3 4 0 3 2 4 2 7s1 5 2 5 1-3 2-5 1-2 2-2 1 0 2 2 1 5 2 5 2-2 2-5 2-4 2-7c0-2-1-4-3-4s-3 1-5 1-3-1-5-1z',
    eye: 'M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12zM12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z',
    ear: 'M7 9a5 5 0 1 1 10 0c0 3.5-3.5 4.5-3.5 8a3 3 0 0 1-5.5 1.5M10 9a2 2 0 1 1 4 0',
    stomach: 'M9 3v5c0 2-4 3-4 7a6 6 0 0 0 12 0c0-2-2-3-4-3s-2 2-4 2',
    bone: 'M8 16l8-8M6 14a2.5 2.5 0 1 0 1.5 4.5A2.5 2.5 0 1 0 10 17M18 10a2.5 2.5 0 1 0-1.5-4.5A2.5 2.5 0 1 0 14 7',
    drop: 'M12 3s6 7 6 11a6 6 0 0 1-12 0c0-4 6-11 6-11z',
    lungs: 'M12 3v9M12 12c-2 0-3-4-5-4s-3 5-3 9 2 3 4 3 4-2 4-8zM12 12c2 0 3-4 5-4s3 5 3 9-2 3-4 3-4-2-4-8z',
    skin: 'M4 6h16v12H4zM8 10h.01M13 9h.01M10 14h.01M16 13h.01',
    child: 'M12 4a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM7 21v-5a5 5 0 0 1 10 0v5',
    steth: 'M6 3v6a4 4 0 0 0 8 0V3M10 13v3a4 4 0 0 0 8 0v-3M18 9a2 2 0 1 0 0 4 2 2 0 0 0 0-4z',
  };
  const ICON_OF = { cardiologist: 'heart', neurologist: 'head', psychotherapist: 'head', dentist: 'tooth', ophthalmologist: 'eye',
    ent: 'ear', gastroenterologist: 'stomach', surgeon: 'stomach', traumatologist: 'bone', rheumatologist: 'bone',
    hematologist: 'drop', endocrinologist: 'drop', nephrologist: 'drop', urologist: 'drop', pulmonologist: 'lungs',
    allergist: 'lungs', dermatologist: 'skin', pediatrician: 'child', gynecologist: 'child' };
  function icon(id) {
    return `<span class="ico" aria-hidden="true"><svg viewBox="0 0 24 24" width="26" height="26" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="${ICONS[ICON_OF[id] || 'steth']}"/></svg></span>`;
  }

  function miniMap(elId, list, spec) {
    const el = document.getElementById(elId);
    if (!el || !window.L || !list.length) { if (el) el.remove(); return; }
    if (state.tmap) { state.tmap.remove(); state.tmap = null; }
    const m = L.map(el, { scrollWheelZoom: false, zoomControl: false, attributionControl: true });
    L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 18, attribution: '© OpenStreetMap' }).addTo(m);
    const pts = list.map((c) => [c.lat, c.lon]);
    list.forEach((c) => L.circleMarker([c.lat, c.lon], { radius: 9, weight: 2, color: '#fff', fillOpacity: 1, fillColor: c.type === 'gov' ? '#16834a' : '#1d5bd8' })
      .bindTooltip(c.name, { permanent: true, direction: 'right', className: 'tip' }).addTo(m));
    m.fitBounds(pts, { padding: [40, 40], maxZoom: 14 });
    state.tmap = m;
  }

  $('#triage-out').addEventListener('click', (e) => {
    const b = e.target.closest('[data-choose]');
    if (b && lastTriage) renderTriage(lastTriage, b.dataset.choose);
    const a = e.target.closest('[data-spec]');
    if (a) $('#f-spec').value = a.dataset.spec;
  });

  /* ---------- сценарий Б: анализы ---------- */
  api('/labs/samples').then((list) => {
    $('#lab-samples').innerHTML = list.map((s) => `<button type="button" class="chip" data-id="${esc(s.id)}">${esc(s.title)}</button>`).join('');
    $('#lab-samples').addEventListener('click', (e) => {
      const s = list.find((x) => x.id === e.target.dataset.id);
      if (!s) return;
      $('#lab-text').value = s.text.split('\n').filter((l) => !l.startsWith('#')).join('\n');
      document.querySelectorAll('#lab-samples .chip').forEach((c) => c.classList.toggle('on', c === e.target));
    });
  }).catch(() => {});

  async function ocr(image) {
    if (!window.Tesseract) { alertBox('OCR не загрузился. Вставьте текст бланка вручную.'); return; }
    $('#ocr-status').hidden = false;
    const setP = (p, t) => { $('#ocr-bar').style.width = Math.round(p * 100) + '%'; $('#ocr-text').textContent = t; };
    setP(0.02, 'Загружаем модель распознавания…');
    try {
      const { data } = await Tesseract.recognize(image, 'rus+eng', {
        // Всё лежит локально в /vendor: распознавание работает без интернета.
        workerPath: '/vendor/tesseract/worker.min.js', corePath: '/vendor/tesseract/core', langPath: '/vendor/tesseract/lang',
        logger: (m) => setP(m.progress || 0, m.status === 'recognizing text' ? 'Распознаём текст… ' + Math.round((m.progress || 0) * 100) + '%' : 'Готовим: ' + m.status),
      });
      setP(1, 'Готово. Проверьте цифры и нажмите «Разобрать анализы».');
      $('#lab-text').value = data.text.trim();
    } catch (e) {
      setP(0, 'Не получилось распознать. Попробуйте фото ровнее и светлее, или введите текст.');
    }
  }
  $('#lab-photo').addEventListener('change', (e) => {
    const f = e.target.files[0];
    if (!f) return;
    const url = URL.createObjectURL(f);
    $('#ocr-preview').src = url;
    $('#ocr-preview').hidden = false;
    ocr(f);
  });
  $('#ocr-demo').addEventListener('click', () => {
    $('#ocr-preview').src = 'samples/blank-demo.png';
    $('#ocr-preview').hidden = false;
    ocr('/samples/blank-demo.png');
  });
  $('#go-labs').addEventListener('click', async () => {
    const text = $('#lab-text').value.trim();
    if (!text) { $('#lab-text').focus(); return; }
    try { renderLabs(await api('/labs/parse', { text })); } catch (e) { alertBox(e.message); }
  });

  function rangeBar(i) {
    const span = i.high - i.low || 1;
    const lo = i.low - span / 2, hi = i.high + span / 2;
    const pos = Math.min(98, Math.max(2, ((i.value - lo) / (hi - lo)) * 100));
    return `<div class="range" aria-hidden="true"><b style="left:${pos}%"></b></div><div class="range-l"><span>${esc(i.low)}</span><span>${esc(i.high)}</span></div>`;
  }
  function renderLabs(r) {
    const out = $('#labs-out');
    if (!r.items.length) {
      out.innerHTML = '<div class="card">Не нашли знакомых показателей. Проверьте текст: название показателя и число должны быть в одной строке.</div>';
      return;
    }
    const bad = r.items.filter((i) => i.status !== 'NORMAL');
    const st = { LOW: 'Ниже нормы', HIGH: 'Выше нормы', NORMAL: 'В норме' };
    out.innerHTML = `<div class="result">
      <div class="card">
        <div class="muted small">${bad.length ? 'С этими анализами лучше к врачу:' : 'Все распознанные показатели в норме. Если что-то беспокоит:'}</div>
        <div class="spec-name">${esc(r.recommended.name)}</div>
        <p class="muted" style="margin-top:0">${r.reasons.map(esc).join(', ')}</p>
        <span class="pill u-${esc(r.urgency)}">${esc(r.urgencyLabel)}</span>
        <p>${esc(r.urgencyAdvice)}</p>
        ${r.also.length ? `<p class="small">Также может понадобиться: ${r.also.map((s) => esc(s.name)).join(', ')}. Начните с основного врача, он решит.</p>` : ''}
      </div>
      <div class="card">
        <h3>Итог</h3>
        <p><b style="font-size:30px;color:var(--red)">${bad.length}</b> из ${r.items.length} показателей вне нормы.</p>
        ${r.unrecognized.length ? `<p class="muted small">Не распознали строк: ${r.unrecognized.length}. Если там что-то важное, впишите название показателя полностью.</p>` : ''}
        <p class="muted small">Нормы взрослые, общие. Если на бланке есть свой референс, берём его. Лаборатории и возраст могут менять нормы.</p>
      </div>
    </div>
    <div class="card" style="margin-bottom:20px">
      ${r.items.map((i) => `<div class="lab-row">
        <div><div class="lab-name">${esc(i.name)}</div><div class="st st-${esc(i.status)}">${st[i.status]}${i.deviationPct ? ' на ' + esc(i.deviationPct) + '%' : ''}</div></div>
        <div><div class="lab-val">${esc(String(i.value).replace('.', ','))} <small>${esc(i.unit)}</small></div>${rangeBar(i)}</div>
        <p style="margin:0">${esc(i.explanation)}${i.refFromBlank ? ' <span class="muted small">(норма с бланка)</span>' : ''}</p>
      </div>`).join('')}
    </div>
    <h2>Где принимает ${esc(r.recommended.name.toLowerCase())}</h2>
    <div id="labs-clinics" class="mini-list"><div class="loading">Подбираем клиники…</div></div>
    <p><a class="btn outline" href="#clinics" data-spec="${esc(r.recommended.id)}">Все клиники с этим врачом и карта</a></p>`;
    out.querySelector('[data-spec]').addEventListener('click', () => { $('#f-spec').value = r.recommended.id; });
    loadMiniClinics('#labs-clinics', r.recommended.id);
    out.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }

  /* ---------- клиники ---------- */
  function clinicCard(c, spec) {
    const specName = spec ? state.specById[spec]?.name : null;
    return `<article class="clinic">
      <div class="clinic-head">
        <div><h3>${esc(c.name)}</h3><span class="tag ${c.type === 'gov' ? 'gov' : ''}">${c.type === 'gov' ? 'Гос · ЦСМ' : 'Частная'}</span></div>
        ${c.price != null ? `<div class="price">${som(c.price)}</div>` : ''}
      </div>
      <div class="meta"><span><span class="star">★</span> ${esc(c.rating)} · ${esc(c.reviewCount)} отзывов</span><span>${esc(c.district)}, ${esc(c.address)}</span><span>${esc(c.distanceKm)} км</span></div>
      ${specName ? `<div class="small">${esc(specName)}${c.doctor ? ': ' + esc(c.doctor) : ''}${c.price === 0 ? ' · по направлению семейного врача' : ''}</div>` : ''}
      <div class="summary"><b>AI-сводка отзывов:</b> ${esc(c.reviewSummary)}</div>
      ${c.scoreReasons.length ? `<div class="reasons">${c.scoreReasons.map(esc).join(' · ')}</div>` : ''}
      <div class="btns">
        <button class="btn ghost" type="button" data-open="${c.id}" data-s="${esc(spec || '')}">Подробнее</button>
        ${c.type === 'gov'
          ? `<a class="btn primary" href="https://mis.med.kg" target="_blank" rel="noopener">Записаться в Sanarip</a>`
          : `<button class="btn primary" type="button" data-book="${c.id}" data-s="${esc(spec || '')}">Записаться</button>`}
      </div>
    </article>`;
  }

  function query(spec, extra = {}) {
    const p = new URLSearchParams({ specialty: spec || '', ...extra });
    if (state.lat != null) { p.set('lat', state.lat); p.set('lon', state.lon); }
    return '/clinics?' + p.toString();
  }
  async function loadMiniClinics(sel, spec) {
    const list = await api(query(spec));
    // Сначала лучшие частные и обязательно один бесплатный вариант (ЦСМ), если он есть.
    const top = list.filter((c) => c.type === 'private').slice(0, 2);
    const gov = list.find((c) => c.type === 'gov');
    if (gov) top.push(gov); else if (list[2]) top.push(list[2]);
    $(sel).innerHTML = top.length ? top.map((c) => clinicCard(c, spec)).join('') : '<div class="card">Пока нет клиник с этим врачом в демо-реестре.</div>';
    return top;
  }

  async function loadClinics() {
    const spec = $('#f-spec').value;
    const extra = { type: $('#f-type').value, district: $('#f-district').value, sort: $('#f-sort').value };
    if ($('#f-price').value) extra.maxPrice = $('#f-price').value;
    const list = await api(query(spec, extra));
    $('#clinic-list').innerHTML = list.length ? list.map((c) => clinicCard(c, spec)).join('') : '<div class="card">Ничего не нашли. Ослабьте фильтры.</div>';
    drawMap(list, spec);
  }
  ['#f-spec', '#f-type', '#f-district', '#f-price', '#f-sort'].forEach((s) => $(s).addEventListener('change', loadClinics));
  $('#geo').addEventListener('click', () => {
    if (!navigator.geolocation) return;
    navigator.geolocation.getCurrentPosition((p) => {
      state.lat = p.coords.latitude; state.lon = p.coords.longitude;
      $('#f-sort').value = 'distance';
      loadClinics();
    }, () => alertBox('Не удалось получить геолокацию. Считаем расстояние от площади Ала-Тоо.'));
  });

  function drawMap(list, spec) {
    if (!window.L) { $('#map').innerHTML = '<p class="muted" style="padding:16px">Карта не загрузилась (нужен интернет для OpenStreetMap).</p>'; return; }
    if (!state.map) {
      state.map = L.map('map', { scrollWheelZoom: false }).setView([42.8746, 74.6034], 12);
      L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 18, attribution: '© OpenStreetMap' }).addTo(state.map);
    }
    if (state.layer) state.layer.remove();
    state.layer = L.layerGroup(list.map((c) => L.circleMarker([c.lat, c.lon], {
      radius: 9, weight: 2, color: '#fff', fillOpacity: 1, fillColor: c.type === 'gov' ? '#16834a' : '#1446a0',
    }).bindPopup(`<b>${esc(c.name)}</b><br>${esc(c.address)}<br>★ ${esc(c.rating)}${c.price != null ? ' · ' + som(c.price) : ''}<br><a href="#clinics" data-open="${c.id}" data-s="${esc(spec || '')}">Подробнее</a>`))).addTo(state.map);
    if (state.lat != null) L.circleMarker([state.lat, state.lon], { radius: 7, color: '#e4312b', fillOpacity: 1 }).addTo(state.layer);
    setTimeout(() => state.map.invalidateSize(), 50);
  }

  /* ---------- карточка клиники и запись ---------- */
  function openModal(html) { $('#m-body').innerHTML = html; $('#modal').hidden = false; }
  function closeModal() { $('#modal').hidden = true; }
  $('#m-close').addEventListener('click', closeModal);
  $('#modal').addEventListener('click', (e) => { if (e.target.id === 'modal') closeModal(); });
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape') closeModal(); });
  function alertBox(msg) { openModal(`<h3 id="m-title">Внимание</h3><p>${esc(msg)}</p>`); }

  document.addEventListener('click', (e) => {
    const o = e.target.closest('[data-open]');
    if (o) { e.preventDefault(); openClinic(+o.dataset.open, o.dataset.s); }
    const b = e.target.closest('[data-book]');
    if (b) openBooking(+b.dataset.book, b.dataset.s);
  });

  function osmUrl(id) {
    const m = /^([nwr])(\d+)$/.exec(id || '');
    return m ? `https://www.openstreetmap.org/${{ n: 'node', w: 'way', r: 'relation' }[m[1]]}/${m[2]}` : '';
  }

  async function openClinic(id, spec) {
    const d = await api(`/clinics/${id}${spec ? '?specialty=' + encodeURIComponent(spec) : ''}`);
    const c = d.clinic;
    openModal(`<h3 id="m-title" style="font-size:24px">${esc(c.name)}</h3>
      <div class="meta"><span class="tag ${c.type === 'gov' ? 'gov' : ''}">${c.type === 'gov' ? 'Гос · ЦСМ' : 'Частная'}</span><span>${esc(c.district)} район, ${esc(c.address)}</span>${c.hours ? `<span>${esc(c.hours)}</span>` : ''}${c.phone ? `<span>${esc(c.phone)}</span>` : ''}${osmUrl(c.osm) ? `<a href="${osmUrl(c.osm)}" target="_blank" rel="noopener">на карте OSM</a>` : ''}</div>
      <h3 style="margin-top:16px">Врачи и цены</h3>
      ${c.services.map((s) => `<div class="svc"><span>${esc(state.specById[s.specialty]?.name)}${s.doctor ? ' · ' + esc(s.doctor) : ''}</span><b>${som(s.price)}</b></div>`).join('')}
      <h3 style="margin-top:16px">Отзывы <span class="star">★</span> ${esc(d.card.rating)}</h3>
      <div class="summary"><b>AI-сводка:</b> ${esc(d.summary.text)}</div>
      ${c.reviews.map((r) => `<div class="review"><b>${'★'.repeat(r.rating)}</b> ${esc(r.text)} <span class="muted">— ${esc(r.author)}</span></div>`).join('')}
      <p class="muted small">Название, адрес и координаты: OpenStreetMap. Цены, отзывы и расписание в прототипе демонстрационные.</p>
      <div class="btns" style="display:flex;gap:8px;flex-wrap:wrap">${c.type === 'gov'
        ? '<a class="btn primary" href="https://mis.med.kg" target="_blank" rel="noopener">Записаться через Sanarip Clinic</a><span class="muted small">Запись в ЦСМ бесплатная, по месту прикрепления.</span>'
        : `<button class="btn primary" type="button" data-book="${c.id}" data-s="${esc(spec || c.services[0].specialty)}">Записаться</button>`}</div>`);
  }

  async function openBooking(id, spec) {
    const d = await api(`/clinics/${id}`);
    const c = d.clinic;
    const options = c.services.map((s) => `<option value="${esc(s.specialty)}" ${s.specialty === spec ? 'selected' : ''}>${esc(state.specById[s.specialty]?.name)} · ${som(s.price)}</option>`).join('');
    openModal(`<h3 id="m-title" style="font-size:24px">Запись: ${esc(c.name)}</h3>
      <label class="small"><b>Врач</b><select id="b-spec">${options}</select></label>
      <div id="b-days" style="margin-top:12px"></div>
      <div class="form2"><input type="text" id="b-name" placeholder="Имя" autocomplete="name"><input type="tel" id="b-phone" placeholder="+996 ___ ___ ___" autocomplete="tel"></div>
      <button class="btn primary big" type="button" id="b-go">Отправить заявку</button>
      <p id="b-err" class="err"></p>
      <p class="muted small">Прототип: заявку видит администратор в разделе «Для клиники», реальная клиника её пока не получает.</p>`);
    let pick = null;
    const loadSlots = async () => {
      pick = null;
      const days = await api(`/clinics/${id}/slots?specialty=${encodeURIComponent($('#b-spec').value)}`);
      $('#b-days').innerHTML = days.map((dd) => `<b class="small">${esc(dd.label)}</b><div class="slots">${dd.times.length ? dd.times.map((t) => `<button type="button" class="slot" data-d="${esc(dd.date)}" data-t="${esc(t)}">${esc(t)}</button>`).join('') : '<span class="muted small">нет мест</span>'}</div>`).join('');
    };
    $('#b-spec').addEventListener('change', loadSlots);
    $('#b-days').addEventListener('click', (e) => {
      const s = e.target.closest('.slot');
      if (!s) return;
      document.querySelectorAll('.slot').forEach((x) => x.classList.toggle('on', x === s));
      pick = { date: s.dataset.d, time: s.dataset.t };
    });
    $('#b-go').addEventListener('click', async () => {
      if (!pick) { $('#b-err').textContent = 'Выберите время'; return; }
      try {
        const b = await api('/bookings', { clinicId: id, specialty: $('#b-spec').value, ...pick, name: $('#b-name').value, phone: $('#b-phone').value });
        $('#m-body').innerHTML = `<div class="ok"><b>Заявка ${esc(b.code)} принята</b>
          <p>${esc(b.clinicName)}, ${esc(state.specById[b.specialty]?.name)}<br>${esc(b.date.split('-').reverse().join('.'))} в ${esc(b.time)}</p>
          <p class="small">Заявка ушла в кабинет клиники. Статус: <b id="b-status">ждёт подтверждения</b></p>
          <button class="btn ghost" type="button" id="b-check" data-code="${esc(b.code)}">Проверить статус</button></div>`;
      } catch (e) { $('#b-err').textContent = e.message; }
    });
    loadSlots();
  }

  const ST = { NEW: 'ждёт подтверждения', CONFIRMED: 'подтверждена', DECLINED: 'отклонена' };
  document.addEventListener('click', async (e) => {
    const c = e.target.closest('#b-check');
    if (!c) return;
    const b = await api('/bookings/' + encodeURIComponent(c.dataset.code));
    $('#b-status').textContent = ST[b.status] + (b.note ? ': ' + b.note : '');
  });

  /* ---------- лекарства ---------- */
  let drugMeta = null, drugTimer = null, drugGroup = '', drugList = [];
  const money = (n) => n == null ? '—' : Math.round(n).toLocaleString('ru-RU') + ' сом';
  const safeUrl = (u) => (u && /^https:\/\//.test(u) ? u : null);
  const safeImg = (u) => (u && /^\/img\/drugs\/[\w.-]+\.jpg$/.test(u) ? u : null);
  const GROUP_COLOR = ['#1d5bd8', '#0f8a5f', '#d6455d', '#b8730a', '#7b4fd6', '#0a8aa8', '#5b6475'];

  // Если фото упаковки нет, рисуем иконку по форме выпуска.
  function formIcon(form, color) {
    const f = (form || '').toLowerCase();
    const c = color || '#1d5bd8';
    let body;
    if (f.startsWith('капсул')) body = `<g transform="rotate(-35 60 60)"><rect x="22" y="46" width="76" height="28" rx="14" fill="#fff" stroke="${c}" stroke-width="4"/><path d="M60 46h24a14 14 0 0 1 0 28H60z" fill="${c}"/></g>`;
    else if (/сироп|суспенз|раствор/.test(f)) body = `<rect x="44" y="18" width="32" height="14" rx="3" fill="${c}"/><rect x="34" y="32" width="52" height="72" rx="12" fill="#fff" stroke="${c}" stroke-width="4"/><rect x="40" y="62" width="40" height="36" rx="6" fill="${c}" opacity=".25"/><rect x="42" y="48" width="36" height="10" rx="3" fill="${c}" opacity=".6"/>`;
    else if (f.startsWith('спрей')) body = `<rect x="50" y="14" width="20" height="16" rx="4" fill="${c}"/><path d="M70 20h14" stroke="${c}" stroke-width="4"/><rect x="38" y="30" width="44" height="76" rx="10" fill="#fff" stroke="${c}" stroke-width="4"/><rect x="44" y="54" width="32" height="26" rx="4" fill="${c}" opacity=".3"/>`;
    else if (f.startsWith('капли')) body = `<path d="M60 12l10 22H50z" fill="${c}"/><rect x="42" y="34" width="36" height="70" rx="10" fill="#fff" stroke="${c}" stroke-width="4"/><path d="M60 58c6 9 9 14 9 18a9 9 0 0 1-18 0c0-4 3-9 9-18z" fill="${c}" opacity=".6"/>`;
    else if (f.startsWith('мазь')) body = `<path d="M24 48h58l14 12-14 12H24z" fill="#fff" stroke="${c}" stroke-width="4"/><rect x="96" y="54" width="10" height="12" rx="2" fill="${c}"/><rect x="34" y="54" width="32" height="12" rx="3" fill="${c}" opacity=".35"/>`;
    else if (f.startsWith('ампул')) body = `<path d="M52 16h16v20c8 6 10 12 10 20v40a10 10 0 0 1-10 10H52a10 10 0 0 1-10-10V56c0-8 2-14 10-20z" fill="#fff" stroke="${c}" stroke-width="4"/><path d="M44 74h32" stroke="${c}" stroke-width="4" opacity=".5"/>`;
    else if (f.startsWith('суппоз')) body = `<path d="M60 18c14 16 18 34 18 52v26H42V70c0-18 4-36 18-52z" fill="#fff" stroke="${c}" stroke-width="4"/>`;
    else if (f.startsWith('порош')) body = `<path d="M30 26h60l-4 74H34z" fill="#fff" stroke="${c}" stroke-width="4"/><path d="M30 38h60" stroke="${c}" stroke-width="4" stroke-dasharray="4 4"/><circle cx="60" cy="70" r="12" fill="${c}" opacity=".35"/>`;
    else body = `<rect x="20" y="30" width="80" height="60" rx="10" fill="#fff" stroke="${c}" stroke-width="4"/>${[0, 1, 2].map((r) => [0, 1].map((k) => `<circle cx="${42 + r * 18}" cy="${50 + k * 20}" r="7" fill="${c}" opacity=".7"/>`).join('')).join('')}`;
    return `<svg viewBox="0 0 120 120" aria-hidden="true">${body}</svg>`;
  }

  function drugCard({ drug: d }) {
    const color = GROUP_COLOR[Math.max(0, (drugMeta.groups || []).indexOf(d.group))];
    return `<button type="button" class="drug-card" data-drug="${esc(d.url)}">
      <div class="drug-pic">${safeImg(d.image) ? `<img src="${safeImg(d.image)}" alt="" loading="lazy">` : formIcon(d.form, color)}</div>
      <div class="drug-info">
        <span class="drug-group" style="color:${color}">${esc(d.group)}</span>
        <b class="drug-name">${esc(d.name)}</b>
        <span class="small muted">${esc(d.inn)}${d.form ? ' · ' + esc(d.form) : ''}</span>
        <span class="drug-price">от ${money(d.minPrice)}</span>
        <span class="small muted">в ${esc(d.pharmacies)} аптеках</span>
      </div>
    </button>`;
  }

  function renderDrugs(list, note) {
    drugList = list;
    $('#drug-note').textContent = note || '';
    $('#drug-out').innerHTML = list.length ? list.map(drugCard).join('') : `<div class="card" style="grid-column:1/-1"><p>В нашем каталоге такого препарата нет. Поищите напрямую:</p><div class="btns"><a class="btn ghost" href="https://neman.kg/" target="_blank" rel="noopener">Искать в «Неман» (neman.kg)</a> <a class="btn ghost" href="https://apteki.kg/" target="_blank" rel="noopener">Открыть apteki.kg</a></div></div>`;
  }

  async function loadDrugs() {
    if (drugMeta) return;
    drugMeta = await api('/drugs/meta');
    $('#drug-groups').innerHTML = ['', ...(drugMeta.groups || [])].map((g) => `<button type="button" class="chip ${g === '' ? 'on' : ''}" data-g="${esc(g)}">${g ? esc(g) : 'Все'}</button>`).join('');
    $('#drug-src').innerHTML = `Цены и фото упаковок: <a href="${esc(drugMeta.sourceUrl)}" target="_blank" rel="noopener">${esc(drugMeta.source)}</a>, снимок от ${esc(drugMeta.collectedAt)}, ${esc(drugMeta.count)} препаратов. Цены и наличие меняются, уточняйте в аптеке.`;
    searchDrugs();
  }
  async function searchDrugs() {
    const q = $('#drug-q').value.trim();
    const list = await api('/drugs?q=' + encodeURIComponent(q.length < 2 ? '' : q) + (drugGroup ? '&group=' + encodeURIComponent(drugGroup) : ''));
    renderDrugs(list, q.length >= 2 ? `Найдено: ${list.length}` : (drugGroup ? '' : 'Самые распространённые в аптеках Бишкека'));
  }

  function openDrug(url) {
    const item = drugList.find((x) => x.drug.url === url);
    if (!item) return;
    const { drug: d, neman: n } = item;
    const color = GROUP_COLOR[Math.max(0, (drugMeta.groups || []).indexOf(d.group))];
    const nemanBtn = n && safeUrl(n.url) ? `<a class="btn primary" href="${esc(n.url)}" target="_blank" rel="noopener">Заказать в «Неман» · ${money(n.price)}</a>` : `<a class="btn ghost" href="https://neman.kg/" target="_blank" rel="noopener">Искать в «Неман» (neman.kg)</a>`;
    openModal(`<div class="drug-modal-head"><div class="drug-pic big">${safeImg(d.image) ? `<img src="${safeImg(d.image)}" alt="Упаковка: ${esc(d.name)}">` : formIcon(d.form, color)}</div>
      <div><h3 id="m-title" style="font-size:22px">${esc(d.name)}</h3><div class="small muted">${esc(d.inn)}${d.form ? ' · ' + esc(d.form) : ''} · ${esc(d.group)}</div>
      <div class="drug-price" style="font-size:24px;margin-top:8px">от ${money(d.minPrice)}${d.maxPrice && d.maxPrice !== d.minPrice ? ` <span class="small muted">до ${money(d.maxPrice)}</span>` : ''}</div>
      <div class="small muted">есть в ${esc(d.pharmacies)} аптеках Бишкека</div></div></div>
      ${d.offers.length ? `<h3 style="margin-top:16px">Где дешевле</h3>${d.offers.map((o) => `<div class="svc"><span>${esc(o.pharmacy)}<br><span class="muted small">${esc(o.address)}</span></span><span style="text-align:right"><b>${money(o.price)}</b>${safeUrl(o.buyUrl) ? `<br><a class="small" href="${esc(safeUrl(o.buyUrl))}" target="_blank" rel="noopener nofollow">${esc(o.buyLabel || 'Купить онлайн')}</a>` : ''}</span></div>`).join('')}` : ''}
      <div class="btns" style="display:flex;gap:8px;flex-wrap:wrap;margin-top:16px">${safeUrl(d.url) ? `<a class="btn ghost" href="${esc(d.url)}" target="_blank" rel="noopener">Все аптеки на apteki.kg</a>` : ''}${nemanBtn}</div>
      <p class="muted small">Принимайте лекарства только по назначению врача.</p>`);
  }

  async function drugFromPhoto(file) {
    if (!window.Tesseract) { alertBox('Распознавание не загрузилось. Введите название вручную.'); return; }
    const setP = (p, t) => { $('#drug-ocr').hidden = false; $('#drug-ocr-bar').style.width = Math.round(p * 100) + '%'; $('#drug-ocr-text').textContent = t; };
    setP(0.02, 'Загружаем распознавание…');
    try {
      const { data } = await Tesseract.recognize(file, 'rus+eng', {
        workerPath: '/vendor/tesseract/worker.min.js', corePath: '/vendor/tesseract/core', langPath: '/vendor/tesseract/lang',
        logger: (m) => setP(m.progress || 0, m.status === 'recognizing text' ? 'Читаем текст на фото… ' + Math.round((m.progress || 0) * 100) + '%' : 'Готовим: ' + m.status),
      });
      const r = await api('/drugs/from-text', { text: data.text });
      setP(1, r.items.length ? `Нашли на фото: ${r.matched.join(', ')}` : 'На фото не нашли препараты из каталога. Попробуйте снять ближе или введите название.');
      $('#drug-q').value = '';
      document.querySelectorAll('#drug-groups .chip').forEach((c) => c.classList.remove('on'));
      if (r.items.length) renderDrugs(r.items, 'Препараты с фото:');
    } catch (e) {
      setP(0, 'Не получилось распознать. Сфотографируйте ровнее и при хорошем свете.');
    }
  }

  $('#drug-q').addEventListener('input', () => { clearTimeout(drugTimer); drugTimer = setTimeout(searchDrugs, 250); });
  $('#drug-groups').addEventListener('click', (e) => {
    const c = e.target.closest('.chip');
    if (!c) return;
    drugGroup = c.dataset.g;
    document.querySelectorAll('#drug-groups .chip').forEach((x) => x.classList.toggle('on', x === c));
    searchDrugs();
  });
  $('#drug-out').addEventListener('click', (e) => { const c = e.target.closest('[data-drug]'); if (c) openDrug(c.dataset.drug); });
  $('#drug-photo').addEventListener('change', (e) => { const f = e.target.files[0]; if (f) drugFromPhoto(f); e.target.value = ''; });

  /* ---------- кабинет клиники ---------- */
  let cabTimer = null;
  async function loadCabinet() {
    if (!$('#cab-clinic').options.length) {
      const list = await api('/clinics?type=private&sort=rating');
      $('#cab-clinic').innerHTML = list.map((c) => `<option value="${c.id}">${esc(c.name)}</option>`).join('');
      try { const saved = localStorage.getItem('mn-cab'); if (saved) $('#cab-clinic').value = saved; } catch (e) { /* ок */ }
    }
    const id = $('#cab-clinic').value;
    const rows = await api('/cabinet/' + id + '/bookings');
    const fresh = rows.filter((r) => r.status === 'NEW').length;
    $('#cab-list').innerHTML = `<h3>Заявки${fresh ? ` <span class="pill u-SOON">${fresh} новых</span>` : ''}</h3>` + (rows.length ? rows.map((r) => `<div class="ref">
        <div><b>${esc(r.code)}</b> · ${esc(state.specById[r.specialty]?.name)} · ${esc(r.date.split('-').reverse().join('.'))} в ${esc(r.time)}</div>
        <div class="small muted">${esc(r.name)}, ${esc(r.phone)} · создана ${esc(r.createdAt)}</div>
        ${r.status === 'NEW' ? `<div class="ref-actions" data-code="${esc(r.code)}">
          <button class="btn primary" type="button" data-st="CONFIRMED">Подтвердить</button>
          <button class="btn ghost" type="button" data-st="DECLINED">Отклонить</button></div>`
          : `<div class="${r.status === 'CONFIRMED' ? 'done' : 'err'}">${ST[r.status]}${r.note ? ': ' + esc(r.note) : ''}</div>`}
      </div>`).join('') : '<p class="muted">Заявок пока нет. Запишитесь в эту клинику с сайта, и заявка появится здесь.</p>');
    clearTimeout(cabTimer);
    if (location.hash === '#cabinet') cabTimer = setTimeout(loadCabinet, 5000);
  }
  $('#cab-clinic').addEventListener('change', () => { try { localStorage.setItem('mn-cab', $('#cab-clinic').value); } catch (e) { /* ок */ } loadCabinet(); });
  $('#cab-list').addEventListener('click', async (e) => {
    const b = e.target.closest('[data-st]');
    if (!b) return;
    const note = b.dataset.st === 'DECLINED' ? 'время занято, клиника перезвонит' : null;
    await api('/bookings/' + encodeURIComponent(b.closest('[data-code]').dataset.code) + '/status', { status: b.dataset.st, note });
    loadCabinet();
  });

  /* ---------- кабинет врача ---------- */
  async function loadDoctor() {
    const [refs, m] = await Promise.all([api('/referrals'), api('/metrics')]);
    const opts = state.specs.map((s) => `<option value="${esc(s.id)}">${esc(s.name)}</option>`).join('');
    $('#referrals').innerHTML = refs.length ? refs.slice(0, 15).map((r) => `<div class="ref">
        <div>«${esc(r.text)}»</div>
        <div class="small muted">${esc(r.time)} · сервис направил: <b>${esc(state.specById[r.predicted]?.name)}</b> (${pct(r.confidence)})</div>
        ${r.doctorLabel ? `<div class="done">Отмечено врачом: ${esc(state.specById[r.doctorLabel]?.name)}</div>` : `<div class="ref-actions" data-ref="${esc(r.id)}">
          <button class="btn ghost" type="button" data-ok="${esc(r.predicted)}">Направили верно</button>
          <select aria-label="Правильный специалист"><option value="">Нужен был другой…</option>${opts}</select>
        </div>`}
      </div>`).join('') : '<p class="muted">Пока нет направлений. Опишите жалобу на главной, и она появится здесь.</p>';
    renderVersions(m);
  }
  function renderVersions(m) {
    $('#versions').innerHTML = m.versions.map((v) => `<div class="vrow"><b>${esc(v.version)}</b>
      <div class="track"><i class="${v.promoted ? '' : 'rej'}" style="width:${v.top1 * 100}%"></i></div><b>${pct(v.top1)}</b>
      <div class="vnote">top-1 · top-3 ${pct(v.top3)} · ${esc(v.doctorExamples)} отметок врачей · ${esc(v.note)}</div></div>`).join('')
      + `<p class="small">Сейчас работает <b>${esc(m.modelVersion)}</b>. Точность считается на отложенных жалобах, которые модель не видела.</p>`;
    $('#fb-count').textContent = `Отметок врачей в обучающих данных: ${m.feedbackCount}`;
  }
  $('#referrals').addEventListener('click', async (e) => {
    const ok = e.target.closest('[data-ok]');
    if (!ok) return;
    await api('/feedback', { referralId: ok.closest('[data-ref]').dataset.ref, correct: ok.dataset.ok });
    loadDoctor();
  });
  $('#referrals').addEventListener('change', async (e) => {
    if (e.target.tagName !== 'SELECT' || !e.target.value) return;
    await api('/feedback', { referralId: e.target.closest('[data-ref]').dataset.ref, correct: e.target.value });
    loadDoctor();
  });
  $('#seed').addEventListener('click', async () => { await api('/feedback/demo-seed', {}); loadDoctor(); });
  $('#retrain').addEventListener('click', async (e) => {
    e.target.disabled = true;
    try { await api('/model/retrain', {}); await loadDoctor(); } finally { e.target.disabled = false; }
  });
  $('#reset').addEventListener('click', async () => { await api('/model/reset', {}); loadDoctor(); });

  /* ---------- метрики ---------- */
  async function loadMetrics() {
    const m = await api('/metrics');
    const t = m.triage, rf = m.redFlags, lb = m.labs;
    $('#metrics-out').innerHTML = `<div class="kpis">
      <div class="card kpi"><b>${pct(t.top1)}</b><span>Жалоба → врач, top-1</span><p>Первый предложенный специалист совпал с правильным, на ${t.n} отложенных жалобах (рус + кыргыз).</p></div>
      <div class="card kpi"><b>${pct(t.top3)}</b><span>top-3</span><p>Правильный специалист среди трёх предложенных.</p></div>
      <div class="card kpi red"><b>${pct(rf.recall)}</b><span>Красные флаги: полнота</span><p>Из ${rf.dangerous} опасных описаний пропущено: ${rf.missed.length}. Ложных тревог на ${rf.safe} безопасных: ${rf.falseAlarms.length}.</p></div>
      <div class="card kpi"><b>${pct(lb.accuracy)}</b><span>Разбор бланков</span><p>${lb.correct} из ${lb.expected} показателей извлечены верно (${Object.entries(lb.perBlank).map(([k, v]) => esc(k) + ': ' + esc(v)).join(', ')}).</p></div>
    </div>
    <div class="doc-grid">
      <div class="card"><h3>Где модель ошибается (модель ${esc(m.modelVersion)})</h3>
        ${t.misses.slice(0, 12).map((x) => `<div class="miss">«${esc(x.text)}» — нужен <b>${esc(state.specById[x.expected]?.name)}</b>, модель: ${esc(state.specById[x.predicted]?.name)}</div>`).join('') || '<p>Ошибок нет.</p>'}
      </div>
      <div class="card"><h3>Как устроено и как меряем</h3>
        <p class="small"><b>Жалоба → специальность.</b> Наивный байесовский классификатор на словах и символьных n-граммах: ловит формы слов на русском и кыргызском без словарей. 20 специальностей. Если уверенность ниже 50%, сервис задаёт уточняющий вопрос.</p>
        <p class="small"><b>Красные флаги.</b> 18 жёстких правил, работают до модели и не зависят от неё. Цель: полнота 100%, лучше лишний раз отправить на 103.</p>
        <p class="small"><b>Анализы.</b> OCR в браузере (Tesseract), затем разбор строк: показатель, значение, референс с бланка, сравнение с нормой, взвешенный выбор врача.</p>
        <p class="small"><b>Врач в контуре.</b> Отметки врачей добавляются к обучающим данным, модель переобучается и выходит, только если точность не упала.</p>
        <p class="small muted">Тестовые наборы написаны отдельно от обучающих. Правила красных флагов настраивались на этом наборе, поэтому для честной оценки нужен новый набор от врачей: собираем на интервью.</p>
      </div>
    </div>`;
  }

  /* ---------- маршруты ---------- */
  const VIEWS = ['home', 'triage', 'labs', 'clinics', 'drugs', 'cabinet', 'doctor', 'metrics'];
  function route() {
    let v = location.hash.slice(1) || 'home';
    if (!VIEWS.includes(v)) v = 'home';
    if (v === 'triage' && !lastTriage) v = 'home';
    VIEWS.forEach((x) => { $('#v-' + x).hidden = x !== v; });
    document.querySelectorAll('.nav a').forEach((a) => a.classList.toggle('on', a.getAttribute('href') === '#' + v));
    closeModal();
    if (v === 'clinics') loadClinics();
    if (v === 'doctor') loadDoctor();
    if (v === 'cabinet') loadCabinet();
    if (v === 'drugs') loadDrugs();
    if (v === 'metrics') loadMetrics();
    window.scrollTo(0, 0);
  }
  window.addEventListener('hashchange', route);

  api('/specialties').then((list) => {
    state.specs = list;
    list.forEach((s) => { state.specById[s.id] = s; });
    $('#f-spec').innerHTML += list.map((s) => `<option value="${esc(s.id)}">${esc(s.name)}</option>`).join('');
    let lang = 'ru';
    try { lang = localStorage.getItem('mn-lang') || 'ru'; } catch (e) { /* ок */ }
    setLang(lang);
    route();
  });
}
