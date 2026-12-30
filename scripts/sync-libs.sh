#!/usr/bin/env bash
# Atualiza libs/ com o codigo das bibliotecas privadas (branch main por padrao).
# Uso: scripts/sync-libs.sh [branch]
# As copias sao substituidas inteiras; o commit e a arvore de cada uma ficam em libs/REVISOES.txt.
# Para conferir depois se alguma copia foi alterada: scripts/verificar-libs.sh.
set -euo pipefail
branch="${1:-main}"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
: > "$tmp/REVISOES.txt"
for repo in poc-collector poc-rss-collector poc-collector-runner poc-collector-oauth; do
  gh repo clone "henriquebatistapaz/${repo}" "$tmp/$repo" -- -q --depth 1 -b "$branch"
  rm -rf "$root/libs/$repo" && mkdir -p "$root/libs/$repo"
  (cd "$tmp/$repo" && git archive HEAD) | tar -x -C "$root/libs/$repo"
  echo "$repo $(git -C "$tmp/$repo" rev-parse HEAD) $(git -C "$tmp/$repo" rev-parse 'HEAD^{tree}')" | tee -a "$tmp/REVISOES.txt"
done
mv "$tmp/REVISOES.txt" "$root/libs/REVISOES.txt"
