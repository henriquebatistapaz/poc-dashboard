# Paridade Java <-> Cloudflare — poc-dashboard

Regra do Henrique (2026-12-29): **o código Java não se perde** e **os dois lados
ficam sempre atualizados**. A reescrita Worker/D1 vive em `cloudflare/`, ao lado
do Java/Spring + `libs/` + Postgres, que seguem intactos no repo e no histórico.

## Checklist obrigatório em toda entrega

- [ ] Mudou funcionalidade/endpoint/fonte/regra em um lado? Mudar o outro na mesma entrega.
- [ ] Mesmo contrato de API: rotas, payloads, códigos de erro e auth.
- [ ] Testes dos dois lados rodados (Java `./mvnw test`, Worker `cloudflare/ npm test`, front `frontend/ npm test`).
- [ ] Divergência de plataforma declarada aqui, nunca silenciosa.
- [ ] Mapa abaixo atualizado com o que foi espelhado.

## Mapa de paridade

| Java | Worker (`cloudflare/src/worker.mjs`) | Estado |
|---|---|---|
| `api/AuthController` + `security/*` (JWT HS256 900s, scopes, X-API-Key) | login/JWT/scopes/API key + lockout 5 falhas/15min | espelhado (+lockout) |
| Primeiro acesso/redefinição (`PasswordResetService`, Flyway V8): `POST /v1/auth/password-reset/request` genérico c/ rate limit, `POST /v1/auth/password-reset/confirm`, `POST /v1/admin/password-reset-link` (admin), token só hash SHA-256, 30 min, uso único, invalida anteriores, `token_version` derruba JWT antigo, auditoria sem segredo | idem (`handlePasswordReset`, D1 `0002_password_reset.sql`) | espelhado |
| Senha BCrypt | PBKDF2-SHA256 100k via WebCrypto | divergência declarada: CPU do Free (10ms) não comporta BCrypt/600k |
| `api/ItemController` (lista/filtro/página/detalhe/delete+auditoria) | idem + ETag/304 | espelhado |
| `api/CollectionController` (coleta async, histórico, agendamento) | idem, async via `waitUntil`, agendamento via dispatcher oportunista (cron sem slot no Free) | espelhado |
| `api/UserAdminController` | idem | espelhado |
| `api/MastodonIntegrationController` + `libs/poc-collector-oauth` | connect/callback/connection/search/post, AES-GCM | espelhado |
| `libs/poc-collector` + `poc-rss-collector` + `poc-collector-runner` (15 fontes + ISSUU off) | `collect()` com as mesmas fontes/URLs/limites | espelhado |
| Migrations Flyway V1–V8 (Postgres) | `cloudflare/migrations/0001_init.sql` + `0002_password_reset.sql` (D1) | espelhado |
| Outbox + publisher Kafka (`DASHBOARD_EVENTS_ENABLED`) | outbox gravada igual; sem publisher Kafka no Free | divergência declarada: Kafka não roda em Worker Free; desligado por padrão nos dois |
| Swagger springdoc público | `/v3/api-docs` + `/swagger-ui.html` próprios, sem CDN | espelhado (UI simplificada) |
| SSRF: resolve DNS e bloqueia IP privado | bloqueia literal privado/loopback/metadata, credenciais, redirect revalidado | divergência declarada: Worker não resolve DNS p/ checar IP; literal IPv6 recusado |
| Front Vue + nginx proxy `/v1/` | Front Vue como assets do mesmo Worker, mesma origem | espelhado |
| Polling do front 500ms→3s | Polling 2s→10s com backoff, para ao concluir | divergência declarada: economia de cota Free |

## Economia de cota Free (100 mil req/dia somando todos os Workers)

- Estático como static assets (`wrangler.toml [assets]`, `run_worker_first` só
  `/v1/*`, `/v3/*`, `/swagger-ui*`): arquivo estático não invoca o Worker quando
  publicado com assets de verdade. No deploy pelo conector (sem header de sessão
  de assets), o fallback embute os assets no Worker — aí cada arquivo conta
  1 request, mitigado por `Cache-Control: immutable` nos arquivos com hash.
- Sem refresh automático; polling de coleta 2s→10s e para ao concluir/sair.
- Cron: a conta já usa os 5 triggers do Free (provado no deploy, erro 10072);
  agendamentos rodam via dispatcher oportunista quando o painel consulta o
  histórico — sem gastar request extra. Se liberar slot, `*/5 * * * *`.
- Listas paginadas, ETag/304, índices D1, queries em lote, coleta com teto
  1000 itens/1–2MB/timeout 10s.
- Estimativa honesta por uso (sem medição inventada): abrir painel logado
  ≈ 3–6 requests de API (login, itens, histórico) + estáticos em cache;
  coletar ≈ 2 + polls até concluir (tipicamente 1–4); listar/filtrar = 1.

## Seguranca 2026-12-29 (frente D, pacote completo)

| Item | Java | Worker | Estado |
|---|---|---|---|
| JWT usuario removido/desativado; scope do papel atual no banco | validator rejeita inexistente; converter le papel do banco | `auth()` idem | espelhado |
| Desativar usuario derruba JWT | `deactivate()` tokenVersion++ | `token_version+1` | espelhado |
| Criar usuario senha forte | `PasswordResetService.isStrongPassword` | `isStrongPassword` | espelhado |
| Teto de corpo 16KB | filtro Content-Length 413 | streaming + Content-Length 413 | espelhado (chunked so Worker) |
| Coleta https-only, porta padrao, sem downgrade, content-type de feed | libs sincronizadas (frente C) + rss-validator https-only no Dashboard | https-only + porta 443 + redirect revalidado + content-type | espelhado |
| Fetch com teto em streaming | libs (bounded) | `fetchBounded` streaming com corte | espelhado |
| LIKE escapado, from/to validados | criteria `like ... escape` + `Instant` tipado | `ESCAPE '\'` + validacao ISO 400 | espelhado |
| Swagger/OpenAPI protegido | login/API key leitura | idem; front busca com token e abre blob | espelhado |
| Health `/v1/health` | `HealthController` SELECT 1 | idem D1 | espelhado |
| Headers de seguranca completos | Spring headers + nginx | SEC_HEADERS + `_headers` nos static assets | espelhado |
| Mastodon PKCE S256 + escopo minimo | lib oauth (PKCE; escopo inclui write:favourites porque a lib expoe favourite/delete) + verifier cifrado (V9) | PKCE S256, verifier cifrado (D1 0003), escopo `read:search write:statuses` (front nao tem favourite) | divergencia de escopo declarada |
| Erro monitorado | log JSON health; excecoes do Spring | log JSON `internal-error` sem query/segredo + `/v1/health` (Workers Logs, Free) | declarado |
| Analytics | nao se aplica: ferramenta interna, sem terceiro, sem cookie; so logs/health | idem | nao se aplica |
| Backup banco | Postgres: fora do caminho Cloudflare | D1 automatico oportunista 1x/dia cifrado AES-GCM sem segredo, retencao 7d/4sem/6mes, alerta log sem spam, restauracao provada em teste; fora da Cloudflare pronto (`backup-d1.mjs`+age+rclone B2/Hetzner) esperando chave age dele | provado local; offsite esperando chave |
| PWA/LGPD | front compartilhado (Java nao tem tela propria): SW so estatico, nunca /v1//v3; `/privacidade.html` | idem (mesmo front) | front compartilhado |
| /definir-senha sem token | front compartilhado: aviso role=alert imediato pt-BR/en/es, envio desabilitado | idem | front compartilhado |
| robots | robots.txt proprio Disallow:/ + X-Robots-Tag/meta noindex; o Managed Robots da zona h7.app.br prepende Allow:/ (Bot Preference Sync, zona inteira) — nao desligar sem coordenar impacto nos outros sites | idem | pendente coordenador/zona |
| libs/ sincronizadas | frente C mergeada (collector/rss/runner/oauth) copiada reconciliada; contagem .java 215 -> 223 (+1 HealthController, +7 sync de biblioteca) | n/a | declarado; mvn verify pendente no Mac (VM sem Java) |
