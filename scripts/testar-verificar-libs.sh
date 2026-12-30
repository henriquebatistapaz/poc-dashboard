#!/usr/bin/env bash
# Prova que verificar-libs.sh aceita a copia fiel e acusa cada tipo de divergencia, num repositorio descartavel.
set -euo pipefail
origem="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
repo="$tmp/repo"; mkdir -p "$repo/scripts" "$repo/libs/lib-a/src" "$tmp/bin"
cp "$origem/verificar-libs.sh" "$repo/scripts/"
echo 'target/' > "$repo/.gitignore"
echo 'um' > "$repo/libs/lib-a/src/A.java"
printf 'cmd\r\n' > "$repo/libs/lib-a/mvnw.cmd"
git -C "$repo" init -q
git -C "$repo" -c core.autocrlf=false add .
git -C "$repo" config core.autocrlf input # como em maquinas que convertem CRLF
arvore="$(git -C "$repo" write-tree --prefix=libs/lib-a/)"
registro="lib-a 1111111111111111111111111111111111111111"
echo "$registro $arvore" > "$repo/libs/REVISOES.txt"

# gh de mentira: devolve a arvore e a main definidas pelo teste.
cat > "$tmp/bin/gh" <<'G'
#!/usr/bin/env bash
[ "${GH_FALHA:-}" = 1 ] && exit 1
case "$2" in */git/commits/*) echo "$GH_ARVORE" ;; */commits/main) echo "$GH_MAIN" ;; esac
G
chmod +x "$tmp/bin/gh"
export PATH="$tmp/bin:$PATH" GH_ARVORE="$arvore" GH_MAIN="1111111111111111111111111111111111111111"

espera() { # descricao, codigo, trecho, argumentos...
  local nome="$1" codigo="$2" trecho="$3"; shift 3
  local saida rc=0
  saida="$("$repo/scripts/verificar-libs.sh" "$@" 2>&1)" || rc=$?
  if [ "$rc" != "$codigo" ] || ! grep -q -- "$trecho" <<<"$saida"; then
    echo "FALHOU: $nome (codigo $rc, esperado $codigo)"; echo "$saida"; exit 1
  fi
  echo "ok: $nome"
}

espera "copia fiel" 0 "^ok .*lib-a"
espera "remoto em dia" 0 "^ok .*lib-a" --remoto
GH_MAIN=2222222222222222222222222222222222222222 espera "main da origem andou" 1 ATRASADA --remoto
GH_ARVORE=outra espera "registro adulterado" 1 REGISTRO --remoto
GH_FALHA=1 espera "sem acesso ao GitHub" 2 "Sem acesso" --remoto
espera "opcao invalida" 2 "Uso:" --errada
mkdir "$repo/libs/lib-a/target"; echo x > "$repo/libs/lib-a/target/x.class"
espera "saida de build ignorada" 0 "^ok .*lib-a"
echo 'dois' > "$repo/libs/lib-a/src/A.java"
espera "arquivo alterado" 1 DIVERGENTE
echo 'um' > "$repo/libs/lib-a/src/A.java"; echo novo > "$repo/libs/lib-a/src/B.java"
espera "arquivo novo" 1 DIVERGENTE
rm "$repo/libs/lib-a/src/B.java"; mv "$repo/libs/lib-a/src/A.java" "$tmp/"
espera "arquivo apagado" 1 DIVERGENTE
mv "$tmp/A.java" "$repo/libs/lib-a/src/"; mkdir "$repo/libs/lib-b"; echo x > "$repo/libs/lib-b/x"
espera "pasta sem registro" 1 "SEM REGISTRO lib-b"
rm -r "$repo/libs/lib-b"; echo "$registro" > "$repo/libs/REVISOES.txt"
espera "registro sem arvore" 1 "SEM ARVORE"
rm "$repo/libs/REVISOES.txt"
espera "registro ausente" 2 "Falta"
[ -z "$(git -C "$repo" diff --cached --name-only --diff-filter=D)" ] || { echo "FALHOU: o indice real mudou"; exit 1; }
echo "Todos os casos passaram."
