# Segurança — poc-collector

Revisão 2026-12-29 (ordem "100% de segurança em todas poc", frente das bibliotecas).

## Controles
- Feed arbitrário (Google News/WordPress): só HTTPS público na porta 443, sem
  credenciais/fragmento; DNS resolvido e conferido (faixas privadas, loopback,
  link-local, metadata, CGNAT, documentação, 6to4, NAT64) e conexão fixada no
  IP validado com SNI + verificação de hostname (anti DNS rebinding).
- Redirect de feed não é seguido (3xx é erro); timeout de conexão/leitura;
  teto de 1 MB, de cabeçalhos, de chunks e de itens; `Accept-Encoding: identity`
  (sem descompressão); Content-Type de feed conferido; User-Agent identificável.
- XML (StAX): DTD e entidades externas desligados, resolver externo recusado.
- REST JSON: hosts oficiais fixos (entrada nunca escolhe host), URL montada
  conferida contra a origem do endpoint, redirects nunca seguidos, timeout,
  teto de 2 MB antes e depois do gzip, Content-Type JSON exigido, 429 sem
  retry imediato (backoff é do agendador/chamador), teto de 1.000 itens.
- API: Bearer conferido em tempo constante, chave mínima de 32 bytes, corpo
  até 8 KB, erros genéricos sem stack/dado sensível, `Cache-Control: no-store`,
  `X-Content-Type-Options: nosniff`, bind padrão em 127.0.0.1, porta validada.
- Entrada de feed agendado guardada cifrada (AES-256-GCM, nonce aleatório) em
  arquivo com permissão restrita; segredos só por variável de ambiente.
- Dependências: Jackson 2.21.10 (CVE-2026-142546/142547/150521) e
  kafka-clients 4.4.0 (CVE-2026-35554 e seguintes).

## Resíduos declarados
- HTTP loopback no cliente REST existe só como seam de teste (classe
  package-private; endpoints de produção são os oficiais HTTPS).
- Sem rate-limit próprio na API: ela é autenticada e local por padrão; quem
  expuser precisa colocar limite na frente.
