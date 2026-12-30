#!/usr/bin/env bash
# Confere se libs/ continua igual ao codigo de origem registrado em libs/REVISOES.txt.
# Uso: scripts/verificar-libs.sh            compara os arquivos com a arvore registrada (sem rede)
#      scripts/verificar-libs.sh --remoto   confere tambem o registro com o GitHub e se a main andou (usa gh)
# Sai com 0 se estiver tudo igual, 1 se houver divergencia e 2 se nao der para conferir.
set -euo pipefail
modo="${1:-}"
if [ -n "$modo" ] && [ "$modo" != "--remoto" ]; then
  echo "Uso: scripts/verificar-libs.sh [--remoto]" >&2; exit 2
fi
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
revisoes="$root/libs/REVISOES.txt"
[ -s "$revisoes" ] || { echo "Falta $revisoes; rode scripts/sync-libs.sh" >&2; exit 2; }
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT

# Indice temporario: le os arquivos do disco sem mexer no que esta em stage.
# Os objetos novos vao para a pasta temporaria, e nao para o repositorio.
objetos="$(cd "$root" && cd "$(git rev-parse --git-path objects)" && pwd)"
mkdir "$tmp/objetos"
export GIT_INDEX_FILE="$tmp/index" GIT_OBJECT_DIRECTORY="$tmp/objetos" GIT_ALTERNATE_OBJECT_DIRECTORIES="$objetos"
# autocrlf desligado: senao a configuracao de cada maquina mudaria o hash de arquivos CRLF (mvnw.cmd).
git -C "$root" -c core.autocrlf=false add -- libs

falhas=0
registradas=" "
while read -r repo commit arvore; do
  [ -n "$repo" ] || continue
  registradas="$registradas$repo "
  if [ -z "${arvore:-}" ]; then
    echo "SEM ARVORE  $repo: registro antigo; rode scripts/sync-libs.sh"; falhas=1; continue
  fi
  atual="$(git -C "$root" write-tree --prefix="libs/$repo/" 2>/dev/null || true)"
  if [ "$atual" != "$arvore" ]; then
    echo "DIVERGENTE  $repo: a copia nao e igual a ${commit:0:7}. Corrija na origem e rode scripts/sync-libs.sh"
    falhas=1; continue
  fi
  if [ "$modo" = "--remoto" ]; then
    origem="$(gh api "repos/henriquebatistapaz/$repo/git/commits/$commit" --jq .tree.sha)" || { echo "Sem acesso a $repo no GitHub" >&2; exit 2; }
    main="$(gh api "repos/henriquebatistapaz/$repo/commits/main" --jq .sha)" || { echo "Sem acesso a $repo no GitHub" >&2; exit 2; }
    if [ "$origem" != "$arvore" ]; then
      echo "REGISTRO    $repo: a arvore registrada nao e a do commit ${commit:0:7}"; falhas=1; continue
    fi
    if [ "$main" != "$commit" ]; then
      echo "ATRASADA    $repo: a main esta em ${main:0:7} e a copia em ${commit:0:7}"; falhas=1; continue
    fi
  fi
  echo "ok          $repo ${commit:0:7}"
done < "$revisoes"

for pasta in "$root"/libs/*/; do
  nome="$(basename "$pasta")"
  case "$registradas" in
    *" $nome "*) ;;
    *) echo "SEM REGISTRO $nome: pasta fora de libs/REVISOES.txt"; falhas=1 ;;
  esac
done
exit "$falhas"
