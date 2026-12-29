// E2E localhost (celular + computador): login -> coleta -> item renderizado -> detalhe.
// Uso: subir scripts/local.mjs e rodar com BASE_URL/ADMIN_EMAIL/ADMIN_PASSWORD.
import { createRequire } from 'node:module';
const require = createRequire(new URL('../../frontend/package.json', import.meta.url));
const { chromium } = require('playwright-core');
const base = process.env.BASE_URL || 'http://127.0.0.1:8787';
const email = process.env.ADMIN_EMAIL || 'henriquebatistapaz@gmail.com';
const password = process.env.ADMIN_PASSWORD || 'local-admin-password';
const browser = await chromium.launch();
for(const [name, viewport] of [['desktop',{width:1440,height:1000}],['mobile',{width:390,height:844}]]){
  const page = await browser.newPage({viewport, locale:'pt-BR'});
  await page.goto(base, {waitUntil:'networkidle'});
  await page.locator('input[type="text"]').first().fill(email);
  await page.locator('input[type="password"]').fill(password);
  await page.getByRole('button', {name:/Entrar no workspace/}).click();
  await page.locator('#collection-source').waitFor({timeout:15000});
  await page.locator('#collection-source').selectOption('ALPHA');
  const title = `Item E2E ${name} ${Date.now()}`;
  await page.locator('#collection-input').fill(JSON.stringify({posts:[{id:`e2e-${name}-${Date.now()}`,text:title,url:'https://example.com/e2e',created_at:new Date().toISOString()}]}));
  await page.getByRole('button', {name:/Coletar agora/}).click();
  await page.getByText(title).first().waitFor({timeout:30000});
  await page.getByText(title).first().click();
  await page.waitForTimeout(800);
  await page.screenshot({path:`/tmp/poc-dashboard-e2e-${name}.png`, fullPage:true});
  console.log(`${name}: login+coleta+item+detalhe OK (${title})`);
  await page.close();
}
await browser.close();
