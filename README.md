# POC Dashboard

Java 27 / Maven backend that embeds `poc-collector-runner` to collect RSS/Atom, supported source feeds and synthetic social fixtures, persist normalized items and query them. PostgreSQL/Flyway owns the canonical schema. Lombok reduces entity/constructor boilerplate; request/response models use records.

## Vue panel — Portuguese, English and Spanish

The local panel at `http://localhost:8085` includes administrator login, a feed test form, source selection, real RSS/Atom examples, new/duplicate counts, recent asynchronous collection history (including tracking a pending run again after login), filtered/paginated items and a detail dialog linking to the original. Paste a public RSS/Atom URL and select **Collect now**: the Vue app calls the authenticated Dashboard endpoint, which embeds the runner and uses the existing `poc-rss-collector` library. Successful collection refreshes the list automatically.

All user-facing labels, validation, errors, dates and counts support `pt-BR`, `en` and `es`. Change language on the login screen or in the workspace without reloading. Only the selected locale is saved in browser storage. JWT and login credentials remain in memory; reloading, signing out or session expiration requires a new login. Source inputs are not persisted in the browser.

See [frontend/README.md](frontend/README.md) for development, browser tests and translation conventions. The backend remains Java/Maven; Node.js 22.12+ is needed only for frontend development/builds. Compose builds the UI with Node 24 and serves it through Nginx, proxying API calls on the same origin without a permissive CORS rule.

## Working flow

1. Log in through `POST /v1/auth/login` using the runtime-configured administrator.
2. Send `POST /v1/collections` with a Bearer JWT, a `source` enum and `input` string.
3. The embedded runner calls the existing RSS/source/social libraries and commits new items to PostgreSQL.
4. Query `GET /v1/items` or `GET /v1/items/{id}` using the JWT or a read-only `X-API-Key`.

No separate runner HTTP server is needed. Dashboard migrations own `collected_item`. To import historical rows from `social_posts` when both tables are in the same PostgreSQL database, review and run [`scripts/migrate-social-posts.sql`](scripts/migrate-social-posts.sql); it is idempotent and skips existing `(source, external_id)` pairs. The target model does not retain the legacy author field. See [SPEC.md](SPEC.md) for the target architecture and remaining phases.

### Collection request

```json
{"source":"GOOGLE_NEWS","input":"Java Spring Boot"}
```

Sources: `RSS` (public RSS/Atom URL), `GOOGLE_NEWS` (query; conditional public RSS route), `WORDPRESS` (public HTTPS feed URL), `MASTODON`, `LEMMY`, `DEV_TO`, `HACKER_NEWS`, `STACK_EXCHANGE`, `GITHUB`, `TABNEWS`, `WIKIPEDIA`, `GITLAB` and `LOBSTERS` (public REST APIs), plus `ALPHA`/`BETA` (synthetic fixtures). `ISSUU` remains disabled. Source inputs are limited to 4,096 characters; a synchronous run supports at most 1,000 items. Requests use enum names exactly as shown.

Response: `source`, `fetched`, `inserted`, `duplicates`. Duplicates use `(source, external_id)` and preserve the first stored item. RSS IDs additionally include a feed URL hash namespace. The complete batch rolls back if persistence fails. Calls are synchronous; there is no background job or persistent run history yet.

Errors: 400 invalid input/item fields, 401 missing/invalid credentials, 403 a read-only key attempts collection, 422 disabled/unconfigured source, 502 upstream collection failure, 503 storage unavailable or admin login not configured. Secret input is not reflected in collection errors.

### Queries and Swagger

`GET /v1/items` accepts `source`, case-insensitive title query `q`, collection instants `from`/`to`, zero-based `page` and `size` (default 20, clamped to 1–100). Results sort by collection time and ID descending. Reversed date ranges return 400. Detail returns 404 for an unknown ID.

Swagger UI: `/swagger-ui.html`; OpenAPI: `/v3/api-docs`. Both require the read API key or an admin JWT, like the rest of the API. Swagger Authorize supports both.

## Postman

Import both files from [`postman/`](postman/), select the `poc-dashboard (local)` environment and fill the secret variables `usuario` and `senha`. Run `POST /v1/auth/login` first: the collection keeps the 15-minute token and sends it on the other requests. `OpenApiContractTest` fails if the collection and the OpenAPI document diverge.

## Mastodon com conta própria (OAuth)

O painel conecta a conta Mastodon de cada usuário pelo login OAuth da biblioteca `poc-collector-oauth` (instalada no Maven local). Depois de conectar, a busca usa o token do próprio usuário e grava os posts públicos com `source = mastodon-oauth`, deduplicados por `(source, external_id)`.

- Endpoints: `POST /v1/integrations/mastodon/connect`, `GET /v1/integrations/mastodon/callback`, `GET|DELETE /v1/integrations/mastodon/connection`, `POST /v1/integrations/mastodon/search`.
- O token e o `client_secret` ficam cifrados com `DASHBOARD_SCHEDULE_KEY`. Sem essa chave, os endpoints respondem 503.
- Instâncias são limitadas a `DASHBOARD_MASTODON_ALLOWED_INSTANCES` (padrão `https://mastodon.social`), sempre em HTTPS, exceto loopback para testes.
- `DASHBOARD_PUBLIC_URL` (padrão `http://localhost:8084`) define o `redirect_uri`; `DASHBOARD_MASTODON_RETURN_URL` (padrão `http://localhost:8085/`) é para onde o callback volta ao painel.

Como o JWT fica só em memória, depois do retorno do Mastodon o usuário precisa entrar de novo para ver o status da conexão.

## Build the public libraries

Clone all four public repositories as siblings: `poc-collector`, `poc-rss-collector`, `poc-collector-runner`, `poc-dashboard`. From this repository:

```sh
./scripts/build-local.sh
```

It runs Maven installs in dependency order (collector, RSS, runner), then packages the dashboard. Alternative locations can be supplied with `COLLECTOR_REPO`, `RSS_REPO` and `RUNNER_REPO`. Java 27 and Maven are required. Artifacts resolve through the local Maven repository; no private Maven package registry is configured.

## Local credentials

Copy `.env.example` to `.env` and fill it locally (the file is ignored). Generate separate random values for `DB_PASSWORD`, `DASHBOARD_API_KEY` and `DASHBOARD_JWT_SECRET`, for example with `openssl rand -hex 32`. Set `DASHBOARD_ADMIN_EMAIL` and generate a BCrypt password hash interactively:

```sh
./scripts/hash-admin-password.sh
```

Paste the printed hash as a single-quoted `.env` value, e.g. `DASHBOARD_ADMIN_PASSWORD_HASH='$2a$...'`. The helper prompts without echo; it does not accept the password as a command argument. Passwords must contain 1–72 UTF-8 bytes. The first administrator is bootstrapped into `user_account`; public registration is disabled. Administrators can create `ADMIN` and `OPERATOR` accounts with `POST /v1/admin/users`, list accounts with `GET /v1/admin/users`, and deactivate another account with `POST /v1/admin/users/{id}/deactivate`. Passwords are stored as BCrypt hashes and never returned by the API.

Login returns `accessToken`, `tokenType=Bearer`, `expiresIn=900`. JWTs use HS256 and verify issuer, signature and expiration. `DASHBOARD_JWT_SECRET` must contain at least 32 UTF-8 bytes. Login returns 503 until the database has an enabled user and JWT signing is configured. A missing/incorrect/unconfigured API key never grants access. API keys cannot run collections.

Reddit stays disabled by default. Only configure `REDDIT_API_ACCESS_APPROVED`, `REDDIT_CLIENT_ID`, `REDDIT_CLIENT_SECRET`, `REDDIT_REFRESH_TOKEN`, `REDDIT_USERNAME` after official access approval. Credentials are passed at runtime and are never committed.

## Run with Docker Compose

After building the jar and setting local `.env` values:

```sh
docker compose up --build -d
```

Open the Vue panel at `http://localhost:8085` or Swagger at `http://localhost:8084/swagger-ui.html`. Compose starts PostgreSQL 16, the Dashboard with the embedded runner, and the Vue/Nginx frontend. Database and API ports bind to loopback; ports default to 15432 (database), 8084 (API) and 8085 (panel). Set `FRONTEND_PORT` to change the panel port. A named database volume preserves collected items. `docker compose down` stops the stack without deleting that volume.

Alternatively start only PostgreSQL with `docker compose up -d postgres`; export `DB_URL=jdbc:postgresql://localhost:15432/dashboard`, `DB_USER=dashboard`, `DB_PASSWORD` and the dashboard credential variables, then run `./mvnw spring-boot:run -Dspring-boot.run.profiles=dev,local`. Maven does not load `.env` automatically. The Java application defaults to listening on loopback. In the local profile, use `local` / `local`.

## Verification

```sh
./mvnw test
# Requires Docker; runs actual HTTP + PostgreSQL integration tests.
./mvnw -Ppostgres-it verify
```

Ordinary tests use H2. PostgreSQL tests use the real Flyway migration, real HTTP login/collection/query endpoints, actual runner and parsers; upstream fetches/DNS use deterministic fixtures. They cover RSS/Atom, Google News, WordPress, the ten public REST sources and Alpha/Beta; source restrictions remain active. Fixture-based tests do not prove live upstream service availability.

A local Compose smoke run collected real BBC RSS, XKCD Atom, Google News and WordPress feeds (79 items in that run). Repeating each collection inserted zero duplicates, and authenticated queries returned the stored items. External feed contents/counts can change.

Docker API defaults to 1.44 in the integration profile (`-Ddocker.api.version=...` overrides it).

## Pending

Historical social-row migration and public deployment review. Scheduling is available when `DASHBOARD_SCHEDULE_KEY` is configured with 64 hexadecimal characters; scheduled inputs are encrypted at rest.

## Eventos de coleta

Ative `DASHBOARD_EVENTS_ENABLED=true` e configure `KAFKA_BOOTSTRAP_SERVERS` para publicar itens novos de coleta, incluindo RSS via runner, em `collector.items`. A outbox PostgreSQL usa a mesma transação que grava o item. Duplicatas e itens já existentes não geram novos eventos. O tópico pode ser alterado com `DASHBOARD_EVENTS_TOPIC`.

Use `DASHBOARD_EVENTS_RSS_LOCATION` apenas em uma instalação cujas coletas RSS correspondem a um mesmo local conhecido. Esse valor vira `payload.location.query` para a geocodificação automática. Sem configuração, os eventos RSS saem sem localização.

## Cloudflare (Worker + D1) — ao lado do Java

Além do backend Java/Spring acima (preservado), o mesmo contrato `/v1/*` roda
na Cloudflare Free em `cloudflare/` (Worker + D1 + front como assets), em
https://poc-dashboard.h7.app.br/. Paridade obrigatória entre os dois lados:
ver `PARIDADE.md`. Local: build do front e `npm run dev` em `cloudflare/`.

## Primeiro acesso / redefinição de senha

`POST /v1/auth/password-reset/request` (resposta sempre genérica, sem revelar
se a conta existe), `POST /v1/auth/password-reset/confirm` (token de uso
único, 30 min, só o hash gravado) e `POST /v1/admin/password-reset-link`
(admin autenticado gera o link p/ entrega no e-mail do dono). Tela em
`/definir-senha#token=...`. Mesmo contrato no Java e no Worker — ver
`PARIDADE.md` e `DEPLOY.md`.
