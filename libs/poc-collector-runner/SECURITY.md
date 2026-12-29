# Segurança — poc-collector-runner

Revisão 2026-12-29 (ordem "100% de segurança em todas poc", frente das bibliotecas).

## Controles
- Coleta delega às bibliotecas poc-collector/poc-rss-collector (SSRF, XML,
  tetos e timeouts valem lá); entrada da coleta limitada a 4.096 caracteres.
- Ingestão: lote até 1.000 posts; source/externalId/author/text com tetos;
  permalink só HTTP(S) absoluto sem credenciais (nada de `javascript:`/`data:`).
- Busca paginada (tamanho 1–100), filtros com teto, curingas de LIKE
  escapados e consulta parametrizada (sem SQL injection); listagem limitada
  a 1.000 itens. Escrita no banco com `PreparedStatement` e transação.
- Fixture JSON com teto de 1 MB e raiz objeto obrigatória.
- DELETE exige `X-Runner-Admin-Key` conferida em tempo constante e sem chave
  configurada nada é apagado. Bind padrão em 127.0.0.1; erros sem
  mensagem/stack do servidor.
- Sem senha padrão de banco no código: `DB_PASSWORD` vem do ambiente.
  O `compose.yaml`/`.env.example` trazem valores só de demo local e o
  Postgres do compose escuta só em 127.0.0.1 — troque os valores fora da demo.
- Dependências: Spring Boot 4.1.4, Jackson 3.1.10/2.21.10 via override
  (CVE-2026-142546/142547/150521) e kafka-clients 4.4.0 (CVE-2026-35554+).

## Resíduos declarados
- Ingestão/listagem/busca não têm autenticação própria (só o DELETE tem
  chave): bind loopback por padrão; quem expuser precisa de autenticação e
  rate-limit na frente. Swagger/OpenAPI seguem ligados para uso local; `robots.txt` com
  `Disallow: /` acompanha o jar. Sem página própria: OG/favicon/sitemap/UX
  não se aplicam a esta biblioteca.
