# ADR 0002 — Bootstrap de um frontend mobile simulado

[English](0002-bootstrap-frontend-mobile.en.md)

- **Status:** Aceito
- **Data:** 2026-12-24
- **Contexto:** pedido adicional do usuário durante a Etapa 0

## Contexto

Depois da fundação da Etapa 0, o usuário pediu um bootstrap simples de frontend que simulasse um celular. O backend ainda não expõe endpoints de negócio; portanto, não havia API real de ofertas, GPS ou autenticação para consumir. O guia do projeto prevê React, TypeScript, mapa Leaflet e SSE no painel, mas isso pertence à Etapa 5 e depende do fluxo transacional das etapas anteriores.

## Decisão

1. Criar uma aplicação **React 19 + TypeScript 5.9 + Vite 8** em `frontend/`, com `package-lock.json` versionado e Node fixado em `.nvmrc` (`24.15.0`).
2. Entregar uma **experiência mobile de entregadora** dentro de uma moldura de celular no desktop e em tela cheia em viewports móveis. A interface tem status bar e notch simulados, cabeçalho com disponibilidade online/offline, mapa ilustrativo em SVG, oferta com contagem regressiva, aceite, recusa, retirada, conclusão, expiração, estados offline e abas de ofertas, ganhos e perfil.
3. Manter o estado da simulação somente em memória no React e identificar os dados como fictícios na interface. O mapa é um SVG ilustrativo, não Leaflet, e não há chamadas ao backend, SSE ou GPS real nesta etapa.
4. Servir o bundle estático com **Nginx 1.30.9 Alpine** fixado em `frontend/Dockerfile`, em build multi-stage com `node:24.15.0-alpine3.22`. O Compose publica o frontend somente em `127.0.0.1:${WEB_PORT:-8089}` e usa `/healthz` como health check.
5. Testar com **Vitest + Testing Library + jsdom** (seis testes de componente) e incluir `make verify-web` com Node em contêiner, além de um job de frontend no GitHub Actions.
6. Não adicionar uma biblioteca de UI ou de mapas para este bootstrap: CSS próprio mantém o bundle pequeno, evita telas externas quebradas e deixa a troca por Leaflet para a etapa em que houver dados reais de localização.

## Alternativas descartadas

| Alternativa | Motivo |
|---|---|
| Página HTML estática sem build | Não exercita TypeScript, componentes, testes nem o empacotamento que será reutilizado nas próximas etapas |
| Tailwind, biblioteca de componentes ou kit mobile | Acrescentaria dependências e configuração sem necessidade para uma tela de demonstração |
| Implementar já o painel operacional com Leaflet e SSE | Depende de API, eventos e localização ainda inexistentes; produziria integração fictícia difícil de validar |
| Simular celular apenas com um `iframe`/CSS sem estado | Não permitiria demonstrar os fluxos locais de aceitar, recusar, expirar e concluir que dão sentido ao protótipo |
| Usar `latest` para Node ou Nginx | Prejudicaria reprodutibilidade; imagens foram fixadas em versões verificadas |

## Consequências

- O frontend é executável junto com o restante do stack em `make up`, mas é um **protótipo visual**: os dados e as transições não persistem e não representam regras de negócio da API.
- Quando a Etapa 1 expuser os endpoints, o estado local de oferta/entrega deverá ser substituído por chamadas à API; até lá, a interface não deve ser apresentada como sistema funcional de ponta a ponta.
- O mapa ilustrativo funciona offline e não depende de tiles externos. Leaflet, SSE e mapa real continuam pendentes para a Etapa 5.
- O job de frontend no CI exige Node 24.15.0 (via `.nvmrc`) e `npm ci`; localmente, `make verify-web` usa a imagem Node fixada e não exige Node no host.
