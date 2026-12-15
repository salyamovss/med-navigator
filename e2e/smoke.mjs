// Сквозная проверка интерфейса в браузере: все роли, оба языка, ПК и телефон.
// Запуск: приложение на BASE (по умолчанию http://localhost:8080), затем `node e2e/smoke.mjs`.
// Нужен Playwright (npm i -D playwright && npx playwright install chromium).
import { chromium, devices } from 'playwright';
import fs from 'node:fs';

const BASE = process.env.BASE || 'http://localhost:8080';
const SHOTS = process.env.SHOTS || 'e2e/screens';
fs.mkdirSync(SHOTS, { recursive: true });

const problems = [];
let step = '';
const log = (s) => { step = s; console.log('•', s); };
function expect(cond, msg) { if (!cond) { problems.push(`${step}: ${msg}`); console.log('  ✗', msg); } }

async function newPage(browser, opts = {}) {
  const ctx = await browser.newContext({ viewport: { width: 1360, height: 900 }, ...opts });
  // Плитки карты из интернета в проверке не нужны.
  await ctx.route(/tile\.openstreetmap\.org|fonts\.(googleapis|gstatic)\.com/, (r) => r.abort());
  const page = await ctx.newPage();
  page.on('pageerror', (e) => problems.push(`${step}: JS error ${e.message}`));
  page.on('console', (m) => { if (m.type() === 'error' && !/ERR_FAILED|net::/.test(m.text())) problems.push(`${step}: console ${m.text()}`); });
  return page;
}
const shot = (page, name, full = false) => page.screenshot({ path: `${SHOTS}/${name}.png`, fullPage: full });
/** Чат подбора: отвечаем первым вариантом, пока не появится итог. */
async function finishChat(page) {
  for (let i = 0; i < 8; i++) {
    await page.waitForSelector('#chat-log .ans:not([disabled]), #chat-result .spec-hero', { timeout: 30000 });
    if (await page.locator('#chat-result .spec-hero').count()) return;
    await page.locator('#chat-log .ans:not([disabled])').first().click();
    await page.waitForTimeout(300);
  }
  await page.waitForSelector('#chat-result .spec-hero');
}
async function go(page, hash) { await page.goto(BASE + '/' + hash); await page.waitForLoadState('networkidle'); }
async function demo(page, role) {
  await go(page, '#/login');
  await page.click(`#demo [data-role="${role}"]`);
  await page.waitForFunction(() => !location.hash.includes('login'));
  await page.waitForLoadState('networkidle');
}
async function logout(page) {
  await page.click('#acc-btn');
  await page.click('#logout');
  await page.waitForTimeout(300);
}
async function setLang(page, lang) {
  await page.click(`#lang [data-lang="${lang}"]`);
  await page.waitForLoadState('networkidle');
  await page.waitForTimeout(200);
}
// В кыргызском режиме не должно остаться русских слов интерфейса.
const RU_WORDS = ['Клиники', 'Лекарства', 'Анализы', 'Подобрать', 'Записаться', 'Корзина', 'Войти', 'Подробнее', 'Найдено', 'Государственная', 'Частная', 'приём', 'Отменить', 'Выбрать', 'Сохранено', 'специалист', 'Регион', 'Пароль'];
async function noRussianUi(page, where) {
  const text = await page.evaluate(() => {
    const clone = document.body.cloneNode(true);
    clone.querySelectorAll('.clinic h3, .meta, .rev, .name, .reviews, h2, .offers, .tbl td:first-child, .kv, textarea, input, select option, .footer, .leaflet-control-container').forEach((n) => n.remove());
    return clone.innerText;
  });
  const found = RU_WORDS.filter((w) => new RegExp('(^|[^А-Яа-яЁё])' + w, 'u').test(text));
  expect(!found.length, `${where}: русские слова в КЫР режиме: ${found.join(', ')}`);
}

const browser = await chromium.launch();
try {
  const api = async (path, body, token) => {
    const r = await fetch(BASE + '/api' + path, { method: body ? 'POST' : 'GET', headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) }, body: body ? JSON.stringify(body) : undefined });
    return r.json();
  };
  const clinicDemo = (await api('/auth/demo', { role: 'CLINIC' })).user;

  /* ---------- гость, русский, ПК ---------- */
  const p = await newPage(browser);
  log('главная');
  await go(p, '');
  await shot(p, 'd-ru-home');
  expect(await p.locator('#mainnav a.active').count() === 1, 'в меню подсвечен не один пункт');

  log('подбор врача');
  await p.fill('#complaint', 'болит зуб и опухла десна');
  await p.click('#go');
  await p.waitForSelector('#chat-log .ans');
  await shot(p, 'd-ru-chat');
  await finishChat(p);
  await p.waitForSelector('#tr-clinics .clinic');
  expect(await p.locator('#chat-result .cond').count() >= 1, 'нет карточки состояния');
  expect((await p.textContent('.spec-hero h2')).includes('Стоматолог'), 'зуб → не стоматолог');
  await shot(p, 'd-ru-triage', true);

  log('опасные симптомы');
  await go(p, '');
  await p.fill('#complaint', 'давит в груди, отдаёт в левую руку, холодный пот');
  await p.click('#go');
  await p.waitForSelector('.emergency');
  await shot(p, 'd-ru-emergency');

  log('клиники по регионам');
  await go(p, '#/clinics');
  await p.waitForSelector('#cl-list .clinic');
  const all = await p.locator('#cl-list .clinic').count();
  await p.selectOption('#f-region', 'Ош');
  await p.waitForSelector('#cl-list .clinic');
  const osh = await p.locator('#cl-list .clinic').count();
  expect(osh > 0 && osh < all, `фильтр по Ошу: ${osh} из ${all}`);
  await p.selectOption('#f-region', 'Чуйская область');
  await p.waitForSelector('#f-city:not([hidden])');
  await p.selectOption('#f-city', 'Токмок');
  await p.waitForTimeout(400);
  expect(await p.locator('#cl-list .clinic').count() >= 1, 'нет клиник в Токмоке');
  await p.selectOption('#f-region', 'Бишкек');
  await p.waitForSelector('#f-district:not([hidden])');
  await p.selectOption('#f-spec', 'cardiologist');
  await p.waitForTimeout(400);
  await shot(p, 'd-ru-clinics');
  await p.click('#cl-list [data-open]');
  await p.waitForSelector('#book-area .btn, #book-area .note');
  expect(await p.locator('#go-login').count() === 1 || await p.locator('#book-area a[href*="sanarip"], #book-area a').count() >= 1, 'гостю не предложили войти для записи');
  await shot(p, 'd-ru-clinic-guest');

  log('анализы');
  await go(p, '#/labs');
  await p.click('#lab-samples .chip');
  await p.click('#lab-go');
  await p.waitForSelector('#lab-out table');
  await shot(p, 'd-ru-labs', true);

  log('лекарства и корзина');
  await go(p, '#/drugs');
  await p.waitForSelector('.drug');
  await p.fill('#dq', 'парацетамол');
  await p.waitForTimeout(600);
  await p.click('.drug [data-add]');
  await p.fill('#dq', 'омепразол');
  await p.waitForTimeout(600);
  await p.click('.drug [data-add]');
  await p.click('.drug .qty [data-q="1"]');
  expect((await p.textContent('#cart-count')) === '3', 'в корзине не 3 упаковки');
  await p.fill('#dq', '');
  await p.waitForTimeout(600);
  await shot(p, 'd-ru-drugs');
  await p.click('.drug .name');
  await p.waitForSelector('#modal:not([hidden]) .offers');
  await shot(p, 'd-ru-drug-modal');
  await p.click('#modal .modal-x');
  await go(p, '#/cart');
  await p.waitForSelector('.ph-opt');
  await p.check('.ph-opt input[value="ph1"]').catch(() => {});
  await shot(p, 'd-ru-cart', true);
  await p.click('#o-go');
  await p.waitForSelector('#demo');
  expect(p.url().includes('#/login'), 'гость отправил заказ без входа');

  log('пациент: заказ в несколько аптек');
  await p.click('#demo [data-role="PATIENT"]');
  await p.waitForSelector('.ph-opt');
  const chosen = await p.locator('.ph-opt input:checked').count();
  if (!(await p.isChecked('.ph-opt input[value="ph1"]'))) await p.check('.ph-opt input[value="ph1"]');
  expect(chosen >= 2, 'по умолчанию выбрано меньше двух аптек');
  await p.fill('#o-phone', '+996 555 123 456');
  await p.click('#o-go');
  await p.waitForSelector('#me-body .item');
  const reqs = await p.locator('#me-body .item').first().locator('.req').count();
  expect(reqs >= 2, `заказ ушёл в ${reqs} аптек`);
  await shot(p, 'd-ru-me-orders', true);

  log('пациент: запись в клинику');
  await go(p, '#/clinics');
  await p.selectOption('#f-region', 'Бишкек');
  await p.selectOption('#f-spec', '');
  await p.evaluate((id) => { location.hash = '#/clinics'; }, clinicDemo.clinicId);
  await p.waitForSelector('#cl-list .clinic');
  await p.click(`#cl-list .clinic[data-id="${clinicDemo.clinicId}"] [data-open]`);
  await p.waitForSelector('#b-slots .slot');
  await p.click('#b-slots .slot');
  await p.fill('#b-phone', '+996 555 123 456');
  await p.click('#b-go');
  await p.waitForSelector('#book-area .note.ok');
  await shot(p, 'd-ru-booked');
  await p.click('#modal .modal-x');
  await go(p, '#/me');
  await p.waitForSelector('#me-body .item');
  await shot(p, 'd-ru-me-bookings');

  log('чужие разделы закрыты пациенту');
  await go(p, '#/admin');
  expect((await p.textContent('#view')).includes('другого типа'), 'пациент открыл админку');
  await logout(p);

  log('клиника подтверждает запись');
  await demo(p, 'CLINIC');
  await p.waitForSelector('#cp-list .item');
  await shot(p, 'd-ru-clinic-panel');
  await p.click('#cp-list [data-st^="CONFIRMED"]');
  await p.waitForSelector('#cp-list .tag.ok');
  await logout(p);

  log('аптека отвечает');
  await demo(p, 'PHARMACY');
  await p.waitForSelector('#pp-list .item');
  await shot(p, 'd-ru-pharmacy-panel');
  await p.click('#pp-list [data-ans="AVAILABLE"]');
  await p.waitForTimeout(500);
  await logout(p);

  log('пациент выбирает аптеку');
  await demo(p, 'PATIENT');
  await go(p, '#/me?tab=orders');
  await p.waitForSelector('[data-choose]');
  await p.click('[data-choose]');
  await p.waitForTimeout(500);
  expect((await p.textContent('#me-body')).includes('аптека выбрана'), 'статус выбора не обновился');
  await go(p, '#/me');
  await p.waitForSelector('#me-body .tag.ok');
  await logout(p);

  log('аптека собирает и выдаёт');
  await demo(p, 'PHARMACY');
  await p.click('[data-adv="READY"]');
  await p.waitForSelector('[data-adv="ISSUED"]');
  await p.click('[data-adv="ISSUED"]');
  await p.waitForTimeout(400);
  await logout(p);

  log('регистрация врача → проверка администратором');
  await go(p, '#/register');
  await p.click('#rp [data-r="DOCTOR"]');
  await p.waitForSelector('#r-license');
  const email = `doc${Date.now()}@test.kg`;
  await p.fill('#r-name', 'Айгуль Тестова');
  await p.fill('#r-email', email);
  await p.fill('#r-phone', '+996700111222');
  await p.fill('#r-pass', 'secret-pass-1');
  await p.fill('#r-license', 'KG-2024-1234');
  await p.selectOption('#r-spec', 'neurologist');
  await shot(p, 'd-ru-register-doctor');
  await p.click('#rf button[type=submit]');
  await p.waitForSelector('.empty');
  expect((await p.textContent('#view')).includes('проверяет'), 'непроверенный врач не увидел экран ожидания');
  await shot(p, 'd-ru-doctor-pending');
  await logout(p);
  await demo(p, 'ADMIN');
  await p.waitForSelector('#adm table');
  await shot(p, 'd-ru-admin-users');
  await p.locator('tr', { hasText: email }).locator('[data-us$="ACTIVE"]').click();
  await p.waitForTimeout(500);
  await go(p, '#/admin?tab=stats');
  await p.waitForSelector('.stat');
  await shot(p, 'd-ru-admin-stats', true);
  await go(p, '#/admin?tab=ai');
  await p.waitForSelector('#m-demo');
  await shot(p, 'd-ru-admin-ai', true);
  await logout(p);
  await go(p, '#/login');
  await p.fill('#l-email', email);
  await p.fill('#l-pass', 'secret-pass-1');
  await p.click('#lf button');
  await p.waitForSelector('#retrain');
  await p.click('[data-ref] [data-ok]');
  await p.waitForTimeout(500);
  await shot(p, 'd-ru-doctor', true);
  await logout(p);

  /* ---------- кыргызский, ПК ---------- */
  log('КЫР: главная и подбор');
  await go(p, '');
  await setLang(p, 'kg');
  await shot(p, 'd-kg-home');
  await noRussianUi(p, 'главная');
  await p.fill('#complaint', 'тишим ооруйт');
  await p.click('#go');
  await finishChat(p);
  await p.waitForSelector('#tr-clinics .clinic, #tr-clinics .empty');
  await shot(p, 'd-kg-triage', true);
  await noRussianUi(p, 'подбор');
  for (const [hash, sel, name] of [['#/clinics', '#cl-list .clinic', 'clinics'], ['#/labs', '#lab-samples .chip', 'labs'], ['#/drugs', '.drug', 'drugs'], ['#/login', '#demo', 'login']]) {
    log('КЫР: ' + name);
    await go(p, hash);
    await p.waitForSelector(sel);
    await shot(p, 'd-kg-' + name);
    await noRussianUi(p, name);
  }
  log('КЫР: кабинет пациента');
  await p.click('#demo [data-role="PATIENT"]');
  await p.waitForSelector('#me-body');
  await go(p, '#/me?tab=orders');
  await p.waitForSelector('#me-body .item');
  await shot(p, 'd-kg-me-orders');
  await noRussianUi(p, 'заказы');
  await logout(p);
  await setLang(p, 'ru');

  /* ---------- телефон ---------- */
  const m = await newPage(browser, { ...devices['iPhone 13'] });
  for (const [hash, sel, name] of [['', '#complaint', 'home'], ['#/clinics', '#cl-list .clinic', 'clinics'], ['#/drugs', '.drug', 'drugs'], ['#/labs', '#lab-text', 'labs'], ['#/login', '#demo', 'login']]) {
    log('телефон: ' + name);
    await go(m, hash);
    await m.waitForSelector(sel);
    await shot(m, 'm-ru-' + name);
    const overflow = await m.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow <= 1, `горизонтальная прокрутка на ${overflow}px`);
    expect(await m.isVisible('#tabbar'), 'нет нижнего меню');
  }
  log('телефон: подбор и карточка клиники');
  await go(m, '');
  await m.fill('#complaint', 'ребенку 3 года, температура и сыпь');
  await m.click('#go');
  await finishChat(m);
  await m.waitForSelector('#tr-clinics [data-open]');
  expect((await m.textContent('.spec-hero h2')).includes('Педиатр'), 'ребёнок → не педиатр');
  await shot(m, 'm-ru-triage', true);
  await m.click('#tr-clinics [data-open]');
  await m.waitForSelector('#book-area');
  await shot(m, 'm-ru-clinic-modal');
  await m.click('#modal .modal-x');
  log('телефон: КЫР');
  await go(m, '#/clinics');
  await setLang(m, 'kg');
  await m.waitForSelector('#cl-list .clinic');
  await shot(m, 'm-kg-clinics');
  await noRussianUi(m, 'телефон клиники');
  await go(m, '');
  await shot(m, 'm-kg-home');
  await demo(m, 'PHARMACY');
  await m.waitForSelector('#pp-list');
  await shot(m, 'm-kg-pharmacy', true);
} catch (e) {
  problems.push(`${step}: ${e.message.split('\n')[0]}`);
  for (const ctx of browser.contexts()) for (const pg of ctx.pages()) await pg.screenshot({ path: `${SHOTS}/FAIL-${ctx.pages().indexOf(pg)}.png` }).catch(() => {});
} finally {
  await browser.close();
}

if (problems.length) {
  console.log('\nПРОБЛЕМЫ (' + problems.length + '):');
  problems.forEach((x) => console.log(' - ' + x));
  process.exit(1);
}
console.log('\nВсё прошло. Скриншоты: ' + SHOTS);
