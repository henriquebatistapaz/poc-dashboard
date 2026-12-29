// Gera dist/worker.js: Worker + assets do front embutidos (fallback quando o
// upload de static assets nao esta disponivel pelo conector). Com wrangler,
// prefira [assets] do wrangler.toml (estatico sem invocar o Worker).
import { readFileSync, readdirSync, statSync, mkdirSync, writeFileSync, existsSync } from 'node:fs';
const dist = new URL('../../frontend/dist/', import.meta.url).pathname.replace(/\/$/,'');
if(!existsSync(dist)) throw new Error('frontend/dist ausente: rode npm run build em frontend/');
const assets = {};
const walk = (dir, prefix='') => { for(const name of readdirSync(dir)){
  const full = `${dir}/${name}`;
  if(statSync(full).isDirectory()) walk(full, `${prefix}/${name}`);
  else if(name !== '_headers') assets[`${prefix}/${name}`] = {body: readFileSync(full).toString('base64')};
}};
walk(dist);
const worker = readFileSync(new URL('../src/worker.mjs', import.meta.url), 'utf8');
mkdirSync(new URL('../dist/', import.meta.url), {recursive:true});
const out = `globalThis.__POC_ASSETS__=${JSON.stringify(assets)};\n${worker}`;
writeFileSync(new URL('../dist/worker.js', import.meta.url), out);
console.log(`dist/worker.js ${out.length} bytes, ${Object.keys(assets).length} assets`);
