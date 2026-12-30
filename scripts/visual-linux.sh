#!/usr/bin/env bash
# Roda as capturas visuais do painel em Linux, na mesma imagem usada pelo CI (precisa de Docker).
# Uso: scripts/visual-linux.sh              compara com frontend/e2e/__screenshots__/linux
#      scripts/visual-linux.sh --atualizar  regrava todas as capturas de Linux
set -euo pipefail
case "${1:-}" in
  '') argumentos='' ;;
  --atualizar) argumentos='--update-snapshots=all' ;;
  *) echo "Uso: scripts/visual-linux.sh [--atualizar]" >&2; exit 2 ;;
esac
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
versao="$(sed -n 's/.*"@playwright\/test": "\([0-9.]*\)".*/\1/p' "$root/frontend/package.json")"
imagem="mcr.microsoft.com/playwright:v${versao}-noble"
# node_modules e dist ficam em volumes do container: os do host sao de outro sistema.
docker run --rm --init --ipc=host \
  -v "$root/frontend:/app" -v /app/node_modules -v /app/dist -w /app \
  -e CI=1 "$imagem" \
  bash -c "npm ci --no-audit --no-fund && npm run build && npx playwright test --config=playwright.visual.config.ts $argumentos"
