# Segurança — poc-rss-collector

Revisão 2026-12-29 (ordem "100% de segurança em todas poc", frente das bibliotecas).

## Controles
- URL de feed: HTTP(S) público por contrato (feeds legados em HTTP), sem
  credenciais/fragmento, até 2.048 caracteres e só na porta padrão do esquema
  (80/443) — nada de varrer portas arbitrárias de IPs públicos.
- Host literal e DNS conferidos contra faixas privadas, loopback, link-local,
  metadata, CGNAT, documentação e, em IPv6, fora do unicast global
  (inclui NAT64 e 6to4), antes de cada conexão e de cada redirect.
- Redirect manual: no máximo 3, destino revalidado e sem rebaixar HTTPS→HTTP.
- Timeout de 5 s, teto de 1 MB, `Accept-Encoding: identity` (resposta
  comprimida é recusada, sem descompressão), Content-Type de feed conferido,
  429 sem retry imediato, User-Agent identificável.
- XML (DOM): DOCTYPE proibido, entidades externas e XInclude desligados,
  acesso externo a DTD/schema vazio, processamento seguro ligado, tetos de
  documento (1 MB) e de itens (1.000). SQL do outbox parametrizado.
- API sem autenticação própria: bind padrão em 127.0.0.1
  (`SERVER_ADDRESS` para mudar), erros sem mensagem/stack do servidor.
  Não exponha sem autenticação e rate-limit na frente — cadastro/refresh
  fazem requisições de saída a URLs do cliente.
- Dependências: Spring Boot 4.1.4, Jackson 3.1.10/2.21.10 via override
  (CVE-2026-142546/142547/150521) e kafka-clients 4.4.0 (CVE-2026-35554+).

## Resíduos declarados
- DNS rebinding: o destino é resolvido e conferido imediatamente antes da
  conexão, mas o `HttpURLConnection` resolve de novo ao conectar (TOCTOU).
  A porta restrita ao padrão e a revalidação por redirect reduzem o impacto;
  eliminar de vez exige conexão fixada no IP validado, como no poc-collector.
- Swagger/OpenAPI seguem ligados para uso local (bind loopback por padrão);
  `robots.txt` com `Disallow: /` acompanha o jar. Sem página própria:
  OG/favicon/sitemap/UX não se aplicam a esta biblioteca.
