# Segurança — poc-collector-oauth

Revisão 2026-12-29 (ordem "100% de segurança em todas poc", frente das bibliotecas).

## Controles
- OAuth2 authorization_code com `state` aleatório de uso único (TTL 10 min,
  comparação em tempo constante) e PKCE S256 (Mastodon 4.3+); o
  `code_verifier` fica só no servidor. Escopo mínimo:
  `read:search write:statuses write:favourites`.
- `redirect_uri` só HTTPS ou loopback, sem credenciais/fragmento, e é o mesmo
  registrado no app e enviado na troca do código (comparação é da instância).
- Instância informada pelo usuário: só HTTPS público na porta 443 (host
  interno, IP privado/loopback/metadata/NAT64 e nomes .local/.internal são
  recusados) ou HTTP loopback para desenvolvimento. Redirects nunca são
  seguidos, para o token não sair para outro host.
- Token e client_secret nunca em log, erro, URL ou `toString`; token só no
  servidor, em memória, atrás de id de sessão opaco (256 bits) em cookie
  HttpOnly + SameSite=Lax (+ Secure com `COOKIE_SECURE=true`); escritas
  exigem `X-Requested-With` (CSRF) e CORS é só a origem exata do frontend
  com credenciais. API escuta só em 127.0.0.1, corpo até 16 KB, erros
  genéricos, `no-store` + `nosniff`.
- Tetos: 1.000 logins pendentes, 10.000 sessões, 100 instâncias registradas;
  respostas da instância com teto de tamanho, timeout e User-Agent próprio;
  429 vira erro sem retry imediato.
- Dependências: Jackson 2.21.10 (CVE-2026-142546/142547/150521).

## Resíduos declarados
- Token de sessão fica em memória em claro (não persiste em disco); cifrar
  com chave efêmera no mesmo processo não protegeria de quem lê a memória.
- Nome de instância público que resolve para IP privado (DNS rebinding) não
  é barrado aqui: o HttpClient resolve ao conectar. Quem for expor a API
  além do loopback deve restringir as instâncias aceitas (allowlist).
- Instâncias Mastodon anteriores à 4.3 ignoram o PKCE; state e client_secret
  continuam valendo.
