// E2E localhost do primeiro acesso: pedir reset (generico) -> link admin ->
// abrir link -> definir senha -> logar com a nova -> token reusado falha.
// Uso: subir scripts/local.mjs (front buildado) e rodar com BASE_URL/ADMIN_*.
import { createRequire } from 'node:module';
const require = createRequire(new URL('../../frontend/package.json', import.meta.url));
const { chromium } = require('playwright-core');
const base = process.env.BASE_URL || 'http://127.0.0.1:8787';
const email = process.env.ADMIN_EMAIL || 'admin@localhost.test';
const password = process.env.ADMIN_PASSWORD || 'local-admin-password';
const newPassword = process.env.NEW_PASSWORD || 'Nova-Senha-E2E-123';

const generic = await fetch(`${base}/v1/auth/password-reset/request`, {
  method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify({email})});
if (generic.status !== 202) throw new Error(`request generico: ${generic.status}`);
const login = await fetch(`${base}/v1/auth/login`, {
  method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify({email, password})});
if (!login.ok) throw new Error(`login admin: ${login.status}`);
const {accessToken} = await login.json();
const linkRes = await fetch(`${base}/v1/admin/password-reset-link`, {
  method: 'POST', headers: {'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}`},
  body: JSON.stringify({email})});
if (linkRes.status !== 201) throw new Error(`link admin: ${linkRes.status}`);
const {resetUrl} = await linkRes.json();
const localLink = resetUrl.replace(/^https?:\/\/[^/]+/, base);

const browser = await chromium.launch();
for (const [name, viewport] of [['desktop', {width: 1440, height: 1000}], ['mobile', {width: 390, height: 844}]]) {
  const page = await browser.newPage({viewport, locale: 'pt-BR'});
  await page.goto(localLink, {waitUntil: 'networkidle'});
  await page.waitForFunction(() => !window.location.href.includes('token='), null, {timeout: 10000});
  if (page.url().includes('token=')) throw new Error(`${name}: token ficou na URL`);
  await page.locator('#reset-password').fill(newPassword);
  await page.locator('#reset-confirmation').fill(newPassword);
  await page.getByRole('button', {name: /Definir senha/}).click();
  if (name === 'desktop') {
    await page.getByText('Senha definida').waitFor({timeout: 15000});
    await page.screenshot({path: `/tmp/poc-dashboard-reset-${name}.png`, fullPage: true});
    // Logar com a senha nova.
    await page.goto(base, {waitUntil: 'networkidle'});
    await page.locator('#login-email').fill(email);
    await page.locator('#login-password').fill(newPassword);
    await page.getByRole('button', {name: /Entrar no workspace/}).click();
    await page.locator('#collection-source').waitFor({timeout: 15000});
    console.log('desktop: link+definir senha+login novo OK');
  } else {
    // Mesmo token reusado: uso unico, tem que falhar.
    await page.getByText(/expirou ou já foi usado/).waitFor({timeout: 15000});
    await page.screenshot({path: `/tmp/poc-dashboard-reset-${name}.png`, fullPage: true});
    console.log('mobile: token reusado recusado OK');
  }
  await page.close();
}
await browser.close();
