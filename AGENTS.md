# AGENTS.md — poc-dashboard

- **Java preservado:** nunca apagar/substituir o código Java/Spring, `libs/`, pom
  ou testes Java. A versão Cloudflare vive ao lado, em `cloudflare/`.
- **Paridade sempre:** funcionalidade/correção/endpoint/fonte/regra existe nos
  DOIS lados (Java+Postgres e Worker+D1), mesmo contrato de API, na mesma
  entrega. Checklist e mapa em `PARIDADE.md` — atualizar a cada entrega.
- **Free e mínimo de Worker:** plano Free da Cloudflare, sem Workers Paid;
  estático sem invocar Worker quando possível, sem polling agressivo, cron
  enxuto declarado, QA pesado em localhost e conferência enxuta no ar.
- **Testes:** 100% front e back (ou equivalente declarado), localhost primeiro
  logado clicando a navegação real, celular + computador, antes de merge/deploy.
- **GitHub antes de subir:** commit+push antes de qualquer deploy; develop
  primeiro, main/deploy só com solicitação do Henrique p/ aquela entrega.
- Segredos nunca em texto puro no repo/chat; nenhum GitHub Actions.
