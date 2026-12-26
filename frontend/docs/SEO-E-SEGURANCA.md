# SEO e segurança — Coleta — POC Dashboard (2026-12-17)

Pacote OG/favicon/sitemap/robots + segurança, sem deploy.

## O que entrou
- `frontend/index.html`: description (≤160), `noindex, nofollow` (sistema com login/uso interno),
  canonical relativo `/`, theme-color `#2463eb`, Open Graph 1200×630, Twitter
  `summary_large_image`, favicon SVG/PNG 32/ICO, apple-touch-icon 180 e manifest.
- `frontend/public/`: `icon.svg` e `og.svg` (1200×630) na identidade própria do projeto
  (fundo `#0f172a`, destaque `#2463eb`), `robots.txt` (`Disallow: /`), `sitemap.xml`,
  `site.webmanifest` e `_headers` (CSP, HSTS, nosniff, Referrer-Policy, X-Frame-Options,
  Permissions-Policy, COOP/CORP, X-Robots-Tag).
- Headers de segurança servidos pelo `_headers` acima (Cloudflare Pages/Workers).
- `frontend/scripts/gerar-icones.mjs`: gera os binários (`icon-32.png`, `apple-touch-icon.png`,
  `icon-192.png`, `icon-512.png`, `favicon.ico`, `og.png` 1200×630) sem dependências;
  roda no `prebuild` (binário não vai por push_files) e via `npm run gerar-icones`.
- `.github/dependabot.yml`: npm (frontend), Maven e GitHub Actions, semanal.
- `.gitignore`: `.env*`/`*.pem`/`*.key` fora do repo (exemplos liberados).
- Teste `seo-seguranca` no frontend cobrindo meta/OG/favicon/manifest/robots/headers.

## Deploy
Sem deploy. Alvo (decisão do Henrique, 2026-12-26): Cloudflare primeiro —
front estático em Pages/Workers; API Java/coletores + Postgres pendentes de
decisão dele. Detalhe em `DEPLOY.md` (raiz do repo). Ambiente develop consta
sem deploy em 22/11/2026; estado atual [PENDENTE confirmar].

## Pendências
- [PENDENTE] Domínio público absoluto para canonical/OG/sitemap (hoje relativos a `/`; não inventar domínio).
- [PENDENTE] Confirmar se o sistema deve mesmo ficar `noindex` (presumido por ser login/uso interno).
- [PENDENTE] Rodar a suíte completa local/CI e conferir cobertura 100% front/back antes de qualquer deploy.
- [PENDENTE] Auditoria profunda de backend (auth/CORS/cookies/validação/deps) com checkout completo;
  nesta frente a inspeção foi pelos arquivos lidos via GitHub, sem expor segredos.
