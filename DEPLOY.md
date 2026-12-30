# Deploy — poc-dashboard (Cloudflare primeiro)

Decisão do Henrique (2026-12-26): **Cloudflare é o padrão** de deploy; o provedor
anterior está fora. Vercel só onde já está ou fizer sentido — não é o caminho
deste projeto.

> Estado (2026-12-29/30): **publicado na Cloudflare Free** em
> `https://poc-dashboard.h7.app.br/` — Worker + D1 + static assets
> (`run_worker_first` só para a API; estático não invoca Worker), rota +
> registro A sem AAAA (sem custom domain). Login, coleta real e fluxo de
> definir senha provados no ar; conferência enxuta refeita em 2026-12-30
> (home 200 com headers/noindex, `/v1/collections` sem auth 401).
> Deploy só do commitado na `main`, com solicitação do Henrique para a
> entrega. A versão Java/Postgres segue intacta no repo, em paridade
> (`PARIDADE.md`), sem hospedagem própria decidida.

Build Java: OpenJDK 27.0.1.0.3, Spring Boot 4.1.2 e Maven 3.9 ou superior.

Dois ambientes: **develop** (branch `develop`) e **production** (branch `main`).

## Arquitetura alvo

| Peça | Onde roda | Estado |
|---|---|---|
| Front (`frontend/`, Vue + Vite) | Worker com static assets (`cloudflare/`) | Publicado em `poc-dashboard.h7.app.br` |
| API Java (Spring Boot, raiz do repo) + coletores (`libs/`) | Não roda em Pages/Workers (é JVM) | Hospedagem [PENDENTE decisão do Henrique] |
| Postgres | Junto da decisão da API | [PENDENTE decisão do Henrique] |

### Front na Cloudflare

- Build: em `frontend/`, `npm run build` (o `prebuild` gera os ícones);
  saída estática em `frontend/dist`.
- Headers de segurança já vão no build via `frontend/public/_headers`
  (formato Cloudflare Pages/Workers). Ver `frontend/docs/SEO-E-SEGURANCA.md`.
- O front chama a API na mesma origem: `/v1/*`, `/swagger-ui` e
  `/v3/api-docs` precisam ser encaminhados para a API. Hoje quem faz isso é o
  nginx (`frontend/nginx.conf`, variável `API_UPSTREAM`); no Pages/Workers o
  equivalente é o próprio Worker em `cloudflare/` (mesma origem,
  `run_worker_first` só `/v1/*`, `/v3/*`, `/swagger-ui*`) — implementado e
  no ar; login e chamadas à API funcionam no front publicado.
- DNS/rota/custom domain no `h7.app.br` entram na Cloudflare antes do
  conteúdo, para o nome propagar enquanto o deploy não sai.

### API Java, coletores e Postgres — pendente

A API é Spring Boot (JVM) com coletores das bibliotecas privadas em `libs/`
(`poc-collector`, `poc-rss-collector`, `poc-collector-runner`) e depende de
Postgres. Pages/Workers não executam JVM, então a hospedagem da API + banco
**aguarda decisão do Henrique** — esta doc não inventa provedor, plano nem URL.
Quando decidir, registrar aqui: onde roda, como o front alcança a API
(mesma origem via proxy, acima) e onde ficam as variáveis/segredos.

## Variáveis da API

Valem para a hospedagem que for decidida; valores diferentes em develop e
production, principalmente `DASHBOARD_JWT_SECRET` e `DASHBOARD_API_KEY`.
Segredos nunca em texto puro no repo — cofre/variáveis do provedor escolhido.

| Variável | Valor |
|---|---|
| `DB_URL` | `jdbc:postgresql://<host>:<porta>/<banco>` do Postgres do ambiente |
| `DB_USER` | usuário do Postgres do ambiente |
| `DB_PASSWORD` | senha do Postgres do ambiente |
| `DASHBOARD_API_KEY` | chave longa e aleatória (`openssl rand -hex 24`) |
| `DASHBOARD_ADMIN_EMAIL` | e-mail do administrador |
| `DASHBOARD_ADMIN_PASSWORD` | senha do admin; ou `DASHBOARD_ADMIN_PASSWORD_HASH` com hash BCrypt |
| `DASHBOARD_JWT_SECRET` | segredo de 32+ bytes (`openssl rand -hex 32`), diferente em cada ambiente |
| `DASHBOARD_SCHEDULE_KEY` | só se agendamentos forem usados; preservar a mesma chave para não perder agendamentos pendentes |
| `SERVER_ADDRESS` / `PORT` | conforme a hospedagem decidida (escutar na interface/porta que ela expõe) |

## Build dos coletores

O código das bibliotecas privadas (`poc-collector`, `poc-rss-collector`, `poc-collector-runner`) fica em `libs/`, então o build não precisa de token. Para atualizar `libs/` com o `main` das bibliotecas:

```bash
scripts/sync-libs.sh
```

`libs/` é cópia: ajuste feito só ali se perde na próxima sincronização. Para conferir se alguma cópia mudou (sem rede) e se a `main` da origem andou:

```bash
scripts/verificar-libs.sh
scripts/verificar-libs.sh --remoto
```

## Publicação

[PENDENTE] — sem passo a passo fechado até a decisão da API/Postgres. Regras
que já valem quando for publicar:

- Testes 100% front/back validados e caminho real conferido em localhost
  (login, navegação, dado renderizado) antes de merge/deploy; conferência
  enxuta no ar depois.
- `develop` primeiro; `main`/production só com solicitação do Henrique para
  aquela entrega.
- QA pesado (E2E, axe, Lighthouse, screenshots) contra build local/preview,
  não contra produção.

## Verificação (quando houver deploy)

- API: `GET https://<api>/v3/api-docs` responde 200.
- Login: `POST https://<web>/v1/auth/login` com as credenciais do administrador.
- Painel: `https://<web>/` carrega a tela de login.

## Revisão de segurança antes de production

- Use Postgres, `DASHBOARD_JWT_SECRET` (32+ bytes) e `DASHBOARD_API_KEY` fortes, exclusivos para production; nunca reutilize valores de develop.
- Configure exatamente uma credencial do admin: `DASHBOARD_ADMIN_PASSWORD` com 12–72 bytes ou `DASHBOARD_ADMIN_PASSWORD_HASH` BCrypt. O bootstrap falha se a configuração estiver incompleta ou inválida.
- Confirme que nenhum serviço está usando os valores locais padrão de banco; configure `DB_URL`, `DB_USER` e `DB_PASSWORD` do Postgres production.
- Configure `DASHBOARD_SCHEDULE_KEY` apenas se agendamentos forem usados; preserve a mesma chave para não perder agendamentos pendentes.
- Web e API na mesma origem via proxy do front; CORS não é necessário. O frontend envia bearer JWT, não cookies; a API é stateless e CSRF fica desativado.
- Faça login como admin, confirme expiração do JWT de 15 minutos, acesso negado sem token e bloqueio de operações de admin para `OPERATOR`.
- Revise variáveis e logs sem revelar os valores. Este checklist não confirma os valores configurados; a inspeção de production deve ocorrer antes da promoção.

## Regra de nome de subdomínio (domínio h7.app.br)

Se o deploy usar domínio próprio, o subdomínio leva o nome do projeto no formato `<projeto>-<ambiente>`, ex.: `poc-dashboard-develop.h7.app.br`, não só `develop.h7.app.br`. Assim projetos diferentes não colidem nos ambientes develop e production.

## Estado dos ambientes

- Registro anterior (22/11/2026): ambiente develop sem deploy da API e do web.
- Estado atual de DNS/domínios e de qualquer publicação: [PENDENTE confirmar]
  na Cloudflare antes de afirmar qualquer URL no ar.

## Limpeza pendente na subida

Ferramenta/config do provedor anterior, **a remover na subida** desta
mudança (não editados nesta doc):

- `Dockerfile` e `frontend/Dockerfile`
- `railway.toml` e `frontend/railway.toml`
- `scripts/railway-deploy.sh`, `scripts/railway-deploy-develop.sh` e
  `scripts/railway-deploy-production.sh`

## Atualização 2026-12-29 — publicado na Cloudflare (Free), Java preservado

Decisão do Henrique: publicar tudo na Cloudflare editando o que fosse preciso,
sem perder o código Java e mantendo os dois lados atualizados (ver
`PARIDADE.md` e `AGENTS.md`). O caminho Java/Spring + Postgres acima segue
válido e intacto; ao lado dele entrou o caminho Cloudflare:

| Peça | Onde roda |
|---|---|
| Front Vue | assets do Worker `poc-dashboard` (mesma origem) |
| API | Worker `cloudflare/src/worker.mjs` (espelho do contrato `/v1/*` do Java) |
| Banco | D1 `poc-dashboard`, migração `cloudflare/migrations/0001_init.sql` |
| Domínio | https://poc-dashboard.h7.app.br/ |
| Cron | sem slot no Free (5/5 usados); dispatcher oportunista no histórico |

Segredos do Worker (valores só como secrets da Cloudflare, nunca no repo):
`JWT_SECRET`, `API_KEY`, `SCHEDULE_KEY`, `ADMIN_EMAIL`, `ADMIN_PASSWORD_HASH`.
Variáveis públicas: `EVENTS_ENABLED=false`,
`MASTODON_ALLOWED_INSTANCES`, `MASTODON_RETURN_URL`.

Rodar local: `cd frontend && npm run build`, depois
`cd ../cloudflare && npm run dev` (SQLite local via `node:sqlite`, admin de
desenvolvimento por variáveis de ambiente). Testes: `npm test` em
`cloudflare/` e em `frontend/`; E2E local em `cloudflare/scripts/e2e-local.mjs`.

Economia de cota Free: ver seção própria em `PARIDADE.md`.

## Primeiro acesso / redefinição de senha (2026-12-29)

Mesmo contrato nos dois lados (ver `PARIDADE.md`): pedido público
`POST /v1/auth/password-reset/request` responde sempre genérico (202, sem
revelar se a conta existe, rate limit silencioso 3/h por e-mail e 10/h por IP)
e nunca devolve o token. O link de primeiro acesso é gerado pelo endpoint
interno autenticado `POST /v1/admin/password-reset-link` (admin) e entregue
fora da API, só no e-mail do dono da conta. Token aleatório de 32 bytes, só o
hash SHA-256 gravado (D1 `0002_password_reset.sql` / Flyway V8), validade de
30 minutos, uso único, pedido novo invalida os anteriores. O link usa
fragmento (`/definir-senha#token=...`) p/ o token nunca chegar ao servidor,
log ou referrer; a tela limpa o token da barra de endereço ao carregar.
Definir a senha troca o hash, incrementa `token_version` (JWTs antigos deixam
de valer nos dois lados) e registra auditoria sem segredo (`auth_audit`).
Política de senha: 12–72 bytes misturando pelo menos dois tipos de caractere.

## Backup do D1 (2026-12-29, reforco do Henrique)

- **Automatico frequente, Free:** oportunista no dispatcher (historico de
  coletas/`scheduled`), no maximo 1x/dia — os 5 cron triggers do Free ja
  estao usados, entao nao ha cron novo nem gasto de cota extra relevante
  (1 leitura + 1 escrita no D1 por dia).
- **Cifrado e sem segredo:** payload sem `password_hash`, `token_hash` nem
  `encrypted_*`, cifrado com AES-GCM (`SCHEDULE_KEY`) em `backup_snapshot`
  (migracao `0004`). Dump nunca vai para repo nem chat.
- **Retencao em camadas:** diario 7 dias, semanal 4 semanas, mensal 6 meses,
  poda automatica no ato do backup.
- **Alerta sem spam:** falha gera 1 log estruturado `backup-failed` por
  tentativa diaria (Workers Logs); `/v1/health` segue como checagem externa.
- **Limite honesto:** a copia automatica fica no proprio D1 — protege contra
  erro humano/migracao, nao contra perda do banco.
- **Fora da Cloudflare (pronto, esperando a chave age dele):**
  `cloudflare/scripts/backup-d1.mjs` exporta sem segredos pelo caminho Free;
  depois, com a chave publica age do Henrique:
  `age -r <chave-publica-age> -o backup.json.age backup.json` e
  `rclone copy backup.json.age b2:<bucket>/poc-dashboard/` (B2 imutavel com
  Object Lock) + `rclone copy backup.json.age hetzner:<storage-box>/poc-dashboard/`.
  Passo que falta dele: fornecer a chave publica age e confirmar bucket/
  storage box (nada contratado sem ele).
- **Restauracao provada:** `cloudflare/scripts/restore-backup.mjs` restaura
  num SQLite temporario conferindo contagens (teste automatico na suite do
  Worker: backup -> decifra -> restaura -> contagens iguais).
