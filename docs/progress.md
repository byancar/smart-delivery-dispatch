# Diário de progresso

[English](progress.en.md)

## Resumo das etapas

| Etapa | Estado | Observação |
|---|---|---|
| 0 — Repositório e execução local | **Concluída; CI verde** | Fundação executável, migração, health check, testes, Docker, Makefile, CI e documentação |
| Incremento adicional — frontend mobile simulado | **Concluído; CI verde** | Solicitado pelo usuário após a Etapa 0; protótipo visual sem integração com API |
| 1 — Fluxo transacional vertical | **Concluída localmente** | [Implementação e verificações](#etapa-1--fluxo-transacional-vertical) |
| 2 — Corridas, expiração e recuperação | Não iniciada | Próxima etapa |
| 3 — Localização e seleção | Não iniciada | Depende das etapas anteriores |
| 4 — Mensageria e resiliência | Não iniciada | Depende das etapas anteriores |
| 5 — Painel e simulação interativa | Não iniciada | Depende das etapas anteriores |
| 6 — Portfólio, observabilidade e carga | Não iniciada | Depende das etapas anteriores |
| 7 — Extensões para entrevista Staff | Não iniciada | Depende das etapas anteriores |

Legenda de verificação: **passou** significa comando executado nesta sessão com saída de sucesso observada; **não executado** não é tratado como sucesso.

## Registro da etapa 0

- **Data:** 2026-12-24 (America/Sao_Paulo)
- **Etapa:** 0 — Repositório e execução local
- **Estado:** concluída e verificada localmente; CI do commit `79981c5` passou na execução `51673116013`.
- **Escopo do guia:** seções 1, 4, 5 (persistência e restrições), 9 (Etapa 0) e 10 (base de testes). As regras de negócio em Java e os endpoints da seção 6 ficam para a Etapa 1.

### Inspeção inicial do ambiente

| Item | Observação |
|---|---|
| Repositório | `C:\projeto\smart-delivery-dispatch` estava vazio e sem `.git`; não havia `AGENTS.md`, `CLAUDE.md` nem instruções locais adicionais |
| Guia | `C:\projeto\smart-delivery-dispatch.md` lido integralmente (294 linhas); é insumo externo e não é versionado neste repositório |
| Windows | Java Temurin 21.0.9, Git 2.52.0, Node 24.15.0; `docker` e `make` ausentes no PATH do Windows |
| WSL | Ubuntu 26.04 LTS; Docker Engine 29.10.1 e Docker Compose v5.8.0 funcionando; sem JDK, Maven, Make ou `unzip` inicialmente |
| Recursos | 16 CPUs e ~8 GiB de memória visíveis no WSL; portas `8080` e `8081` ocupadas por outro projeto (`distributed-order-processing`); `8088` e `5432` livres |
| Git remoto | `https://github.com/byancar/smart-delivery-dispatch.git` acessível e sem refs no início; `git ls-remote` retornou sucesso e saída vazia |
| Ferramentas instaladas para verificar | No WSL: `make` 4.4.1 e `openjdk-21-jdk-headless` 21.0.13.1 via `apt-get` (mudança de ambiente, não do repositório) |

### Arquivos criados

| Arquivo | Finalidade |
|---|---|
| `backend/pom.xml` | Projeto Maven com Spring Boot 3.5.16, Java 21, Actuator, JDBC, Flyway, PostgreSQL, Testcontainers e Failsafe |
| `backend/mvnw`, `backend/mvnw.cmd`, `backend/.mvn/wrapper/maven-wrapper.properties`, `backend/.mvn/wrapper/maven-wrapper.jar` | Maven Wrapper 3.3.4 tipo `bin` apontando para Maven 3.9.16, com JAR versionado e checksum SHA-256 da distribuição; `mvnw` marcado como executável no índice Git |
| `backend/src/main/java/com/smartdelivery/dispatch/SmartDeliveryDispatchApplication.java` | Classe principal Spring Boot |
| `backend/src/main/resources/application.yml` | Configuração de datasource, Hikari em UTC, Flyway, Actuator, probes e porta interna 8080 |
| `backend/src/main/resources/db/migration/V1__initial_schema.sql` | Migração inicial com sete tabelas, FKs, checks, unicidades e índices parciais |
| `backend/src/test/java/com/smartdelivery/dispatch/ApplicationPlatformIT.java` | Quatro testes de integração contra PostgreSQL real via Testcontainers |
| `backend/src/test/resources/application-test.yml` | Perfil de teste isolado; expõe detalhes de health somente nos testes |
| `backend/Dockerfile` | Build multi-stage com Maven Wrapper e cache BuildKit; runtime Alpine como usuário `app` |
| `backend/.dockerignore` | Exclui build, Git, logs e documentação do contexto Docker |
| `compose.yaml` | PostgreSQL 17.6 + backend + frontend; health checks, volume nomeado, portas em loopback e dependências saudáveis |
| `.env.example` | Valores locais de exemplo; `.env` não é versionado |
| `.gitignore`, `.gitattributes` | Excluem segredos, build e IDEs; normalizam fins de linha e mantêm `mvnw` com LF |
| `Makefile` | Atalhos de execução, parada, health, build e verificação de backend e frontend |
| `.github/workflows/ci.yml` | CI em Ubuntu 24.04 com jobs de backend (Java 21 + Maven Wrapper) e frontend (Node 24 + npm ci/test/build), actions fixadas por SHA |
| `README.md` | Pré-requisitos, portas, reprodução em Bash/PowerShell/WSL, verificação, persistência, frontend e diagnóstico de falhas |
| `docs/adr/0001-fundacao-executavel.md` | ADR da fundação, alternativas descartadas e consequências |
| `docs/progress.md` | Este diário |

### Decisão registrada

ADRs: [0001 — Fundação executável](adr/0001-fundacao-executavel.md) e [0002 — Bootstrap de um frontend mobile simulado](adr/0002-bootstrap-frontend-mobile.md). Resumo: monólito modular Spring Boot 3.5.16/Java 21, PostgreSQL 17.6 via Compose com volume nomeado, API em `127.0.0.1:8088` no host (pois `8080`/`8081` estavam ocupadas), build Docker com imagens fixadas e testes de integração com Testcontainers em banco descartável. A migração inicial já contém as tabelas e restrições da seção 5; nenhum endpoint de negócio foi antecipado. O frontend mobile é um protótipo React/TypeScript/Vite servido por Nginx em `127.0.0.1:8089`, com estado e dados locais fictícios.

### Comandos executados e resultados observados

Todos os comandos de projeto abaixo foram executados dentro do Ubuntu no WSL, a partir de `/mnt/c/projeto/smart-delivery-dispatch`.

| Verificação | Comando | Resultado observado | Situação |
|---|---|---|---|
| Teste de fumaça no host | `make verify` → `cd backend && ./mvnw --batch-mode --no-transfer-progress verify` | `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`; `BUILD SUCCESS` via Maven Wrapper 3.3.4 | **Passou** |
| Teste em contêiner | `make verify-docker` | Mesmo Maven Wrapper na imagem Maven 3.9.16; `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`; `BUILD SUCCESS` | **Passou** |
| Subida completa | `make up` | Imagens do backend e do frontend construídas; PostgreSQL, backend e frontend `healthy`; API em `127.0.0.1:8088` e app mobile em `127.0.0.1:8089` | **Passou** |
| Health geral | `make health` | HTTP 200, corpo `{"status":"UP","groups":["liveness","readiness"]}` | **Passou** |
| Health PowerShell → WSL | `wsl -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch health` | Mesmo JSON `UP`, código de saída 0 | **Passou** |
| Probes | `curl -fsS http://127.0.0.1:8088/actuator/health/liveness` e `/readiness` | Ambos `{"status":"UP"}` | **Passou** |
| Estado dos contêineres | `make ps` | backend, postgres e frontend com status `healthy`; portas publicadas apenas em `127.0.0.1` | **Passou** |
| Validação do Compose | `docker compose config --quiet` | Sem erros | **Passou** |
| Lint do workflow | `docker run --rm -v "$PWD:/repo:ro" -w /repo rhysd/actionlint:1.7.7 -color` | Sem avisos (saída vazia, código 0) | **Passou** |
| Migração no banco do Compose | Consulta a `flyway_schema_history` | `version=1`, `description=initial schema`, `success=t`; sete tabelas de domínio criadas | **Passou** |
| Fuso do banco | `SHOW timezone; SELECT pg_typeof(CURRENT_TIMESTAMP);` | `UTC`; `timestamp with time zone` | **Passou** |
| Runtime não-root e ferramentas | `docker compose exec -T backend id` e checagens no contêiner | `uid=100(app) gid=101(app)`; `wget` em `/usr/bin/wget`; Java 21.0.9 | **Passou** |
| Persistência sem apagar volume | Inserção de um `drivers` temporário → `make down` → `make up` → consulta | Volume `smart-delivery-dispatch-postgres-data` continuou existindo; o registro temporário e a linha da migração reapareceram; marcador removido depois | **Passou** |
| Isolamento de testes | `make verify` / `make verify-docker` | Testcontainers iniciou PostgreSQL 17.6 descartável; nenhuma linha de teste foi gravada no volume do Compose | **Passou** |
| Execução do CI no GitHub Actions | Workflow `CI` do GitHub Actions | 1ª execução (run 51672388330) falhou no download do Maven pelo wrapper `only-script`; após a correção para wrapper `bin`, a execução 51673116013 (commit `79981c5`) passou | **Passou após correção** |

### Detalhes dos testes de integração

`ApplicationPlatformIT`, executado pelo Failsafe no ciclo `verify`, contra PostgreSQL 17.6 real e efêmero:

1. `healthEndpointReportsApplicationAndDatabaseUp` — health geral em `UP` e componente `db` em `UP`.
2. `flywayMigrationCreatesSchemaAndRequiredIndexes` — existência das sete tabelas de domínio e dos índices exigidos (`uq_driver_active_delivery`, `uq_accepted_offer_per_round`, dentre outros).
3. `databaseRejectsActiveDeliveryWithoutDriverAndSecondActiveDeliveryForSameDriver` — `ck_deliveries_active_driver` e `uq_driver_active_delivery` rejeitam dados inválidos no próprio PostgreSQL.
4. `databaseRejectsTwoAcceptedOffersForTheSameDeliveryRound` — `uq_accepted_offer_per_round` permite somente uma oferta aceita por entrega/rodada.

Essas verificações comprovam a fundação de persistência, não regras de aplicação: os casos de uso de oferta, aceite, retirada, conclusão, idempotência e autorização ainda não existem.

### Falhas encontradas durante a validação e correções

1. **Checksum do Maven Wrapper incompatível com `only-script` sem `unzip`.** Na primeira configuração, foi adicionado manualmente `distributionSha256Sum` referente ao `.zip`; o `mvnw` 3.3.4, sem `unzip`, baixou o `.tar.gz` e validou o hash contra esse arquivo, então o verify falhou. A configuração foi ajustada para o wrapper tipo `bin`, com `maven-wrapper.jar` versionado e checksum SHA-256 do `.zip`, que é o artefato efetivamente baixado pelo wrapper. O download limpo com `MAVEN_USER_HOME=/tmp/sdd-mvn-bin-check ./mvnw --version` passou.
2. **CI run 51672388330 falhou no download do Maven no runner.** O log da etapa mostrou `wget: Failed to fetch ...apache-maven-3.9.16-bin.zip` no wrapper `only-script`. Correção: regenerado o Maven Wrapper como tipo `bin` (`./mvnw ... -Dtype=bin`), versionando `.mvn/wrapper/maven-wrapper.jar`; o wrapper passou a baixar Maven via Java em vez de `wget`. A execução seguinte no Actions, run 51673116013 (commit `79981c5`), passou no job de backend.
3. **Build Docker com wrapper `bin`: `Unknown lifecycle phase "/root/.m2"`.** A imagem oficial do Maven define `MAVEN_CONFIG=/root/.m2`, e o wrapper tipo `bin` a repassa na linha de comando; no `RUN` com cache do BuildKit isso chegou ao Maven como uma fase inválida. Correção: o `RUN` do Dockerfile executa `env -u MAVEN_CONFIG ./mvnw ...`; o repositório Maven continua em `/root/.m2`. `make build`, `make up` e `make verify-docker` passaram depois do ajuste.
4. **Build Docker inicial lento por `dependency:go-offline`.** O primeiro build baixou muitos plugins e levou cerca de 160 s nessa etapa, sem benefício proporcional para um projeto pequeno. Correção: removido `dependency:go-offline` e adicionado cache BuildKit de `/root/.m2` no `RUN` do estágio de build. O build seguinte observado levou cerca de 17 s na etapa Maven (cache local); isso é tempo de build observado, não benchmark de desempenho.
5. **`make health` durante `health: starting`.** Uma chamada de health enquanto os contêineres estavam em `health: starting` (logo após o ambiente ser retomado) retornou `curl: (56) Connection reset by peer` e código 2 no Make. Não era um estado saudável estabelecido: após os contêineres ficarem `healthy` (e após `make up`, que aguarda `--wait`), `make health` retornou `UP` com código 0, inclusive pelo caminho PowerShell → WSL.
6. **Comandos auxiliares de verificação no shell.** A primeira consulta SQL com aspas aninhadas falhou por erro de aspas do roteiro, e a limpeza do marcador temporário falhou porque `$$` foi expandido pelo Bash antes de chegar ao psql. As consultas foram refeitas com heredoc de delimitador citado; a linha temporária foi removida (`DELETE 1`, contagem final 0). Nenhuma dessas falhas veio da aplicação ou da migração.
7. **`actionlint` antes de inicializar o Git.** O primeiro comando retornou “no project was found” porque o diretório ainda não tinha `.git`; após `git init -b main`, o lint passou sem avisos.
8. **CI run 51674843458 falhou por rate limit do Maven Central.** No commit de documentação `67e752c`, o job de backend recebeu `HTTP 429` ao baixar `apache-maven-3.9.16-bin.zip`; o job de frontend passou. Para reduzir essa flutuação externa, o workflow passou a cachear `~/.m2/wrapper` com `actions/cache` fixada por SHA e ganhou uma etapa de preparo do Maven Wrapper com até três tentativas e backoff antes do `verify`. A validação local do workflow com `actionlint 1.7.7` passou novamente; o resultado da execução seguinte é registrado após o push.

### Decisões operacionais e limites desta etapa

- O volume do PostgreSQL foi mantido; nenhum `docker compose down -v` foi executado.
- O arquivo `.env` foi criado localmente pelo Makefile e está ignorado pelo Git; nenhum segredo real foi versionado.
- As portas públicas neste ambiente são `8088` (API), `8089` (frontend) e `5432` (PostgreSQL), todas em loopback; a aplicação continua ouvindo `8080` e o Nginx `80` dentro dos contêineres.
- Não foram executados: teste de carga k6, testes de concorrência T1–T10, uma suíte Playwright versionada no repositório, Kafka/Redis, imagens de observabilidade, GPS real/Leaflet/SSE, push de imagem para registry ou deploy. O workflow de CI foi executado no GitHub Actions: o backend passou na run 51673116013 (commit `79981c5`); a execução final `51674439223` (commit `250bd1c`) passou nos jobs de backend e frontend.
- Não foram inventados números de desempenho; os únicos tempos citados são tempos de build/validação observados.

### Pendências

- Nenhuma pendência bloqueante da Etapa 0 no âmbito local.
- CI verificada e verde na execução `51674439223`; não há pendência de CI desta etapa.
- Itens explicitamente fora do escopo desta etapa permanecem nas etapas seguintes do guia (Etapas 1 a 7), incluindo o aceite de negócio “reiniciar a aplicação preserva a entrega” e a idempotência de conclusão, que exigem o fluxo transacional da Etapa 1.

### Próximo passo

**Etapa 1 — Fluxo transacional vertical:** implementar cadastro, disponibilidade, entrega, oferta, aceite, recusa, retirada, conclusão, desistência, cancelamento e histórico; usar seleção determinística em memória apenas no perfil inicial; persistir ofertas, prazos, idempotência e outbox desde o início; criar roteiro HTTP que demonstre o caminho completo com um entregador e um pedido. O aceite exige reinício preservando a entrega e repetição da conclusão com a mesma chave sem duplicar histórico ou evento.

## Incremento adicional — bootstrap do frontend mobile simulado

- **Data:** 2026-12-24 (America/Sao_Paulo)
- **Pedido do usuário:** “faça o bootstrap de um frontend simples que simule um celular”
- **Estado:** implementado e verificado localmente; CI verde na execução `51674439223` (commit `250bd1c`), com os jobs de backend e frontend aprovados.
- **ADRs:** [0002 — Bootstrap de um frontend mobile simulado](adr/0002-bootstrap-frontend-mobile.md)
- **Relação com o roteiro:** é um incremento pedido pelo usuário durante a Etapa 0; a Etapa 1 continua não iniciada e o protótipo não é apresentado como painel operacional da Etapa 5.

### Entregue

- Aplicação **React 19.3.1 + TypeScript 5.9.3 + Vite 8.4.6** em `frontend/`, com `package-lock.json` (npm 11) e Node fixado em `.nvmrc` na versão `24.15.0`.
- Moldura de celular no desktop e tela cheia em viewport móvel; status bar e notch simulados; disponibilidade online/offline; mapa ilustrativo em SVG; oferta de 20 s com contagem regressiva; ações locais de aceitar, recusar, expirar, confirmar retirada, concluir entrega e iniciar nova oferta demo; abas Início, Ofertas, Ganhos e Perfil.
- Dados fictícios e aviso visível “Dados simulados”. Nenhum GPS, tile, API, SSE ou serviço externo é chamado pelo frontend nesta etapa.
- Build multi-stage com `node:24.15.0-alpine3.22` e runtime `nginx:1.30.9-alpine3.24`, health check `/healthz` e cabeçalhos `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY` e `Referrer-Policy: no-referrer`.
- Serviço `frontend` no Compose, publicando somente em `127.0.0.1:${WEB_PORT:-8089}`, dependente do backend saudável; `WEB_PORT=8089` adicionado a `.env.example`.
- Novos alvos `make health-web`, `make build-backend`, `make build-frontend`, `make verify-web` e `make verify-all`; `make build` agora constrói backend e frontend.
- Job `Frontend React com Node 24` no GitHub Actions com `actions/setup-node` fixada por SHA, `npm ci`, `npm test` e `npm run build`.
- Captura real da interface versionada em [docs/images/mobile-preview.png](images/mobile-preview.png) e incorporada ao README.

### Arquivos do incremento

| Arquivo | Finalidade |
|---|---|
| `frontend/package.json`, `frontend/package-lock.json`, `frontend/.nvmrc` | Dependências fixadas, scripts e versão do Node; lockfile gerado em contêiner Linux |
| `frontend/tsconfig.json`, `frontend/vite.config.ts`, `frontend/index.html` | TypeScript estrito, plugin React, configuração do Vitest/jsdom e HTML inicial |
| `frontend/src/App.tsx` | Shell do aplicativo, estado local, contagem regressiva, fluxos de oferta/entrega e abas |
| `frontend/src/styles.css` | Layout da moldura de celular, responsividade, componentes visuais e acessibilidade |
| `frontend/src/demoData.ts`, `frontend/src/icons.tsx`, `frontend/src/main.tsx` | Dados fictícios, ícones SVG próprios e ponto de entrada React |
| `frontend/src/App.test.tsx`, `frontend/src/test/setup.ts` | Seis testes de componente com Testing Library e jest-dom |
| `frontend/Dockerfile`, `frontend/nginx.conf`, `frontend/.dockerignore` | Build Vite em contêiner Node, runtime Nginx, health check e arquivos excluídos do contexto |
| `compose.yaml`, `.env.example`, `Makefile`, `.gitignore` | Serviço frontend, porta 8089, atalhos e exclusões de build |
| `.github/workflows/ci.yml` | Job adicional de frontend ao lado do job de backend |
| `docs/adr/0002-bootstrap-frontend-mobile.md` | Contexto, decisão, alternativas e consequências do bootstrap |
| `docs/images/mobile-preview.png` | Captura real em viewport 390 × 844, densidade 2×, usada como prévia no README |

### Verificações do frontend

| Verificação | Comando | Resultado observado | Situação |
|---|---|---|---|
| Lockfile | `docker run --rm -v .../frontend:/workspace -w /workspace node:24.15.0-alpine3.22 npm install --package-lock-only --no-audit --no-fund` | `package-lock.json` criado com as versões fixadas | **Passou** |
| Testes e build em contêiner | `make verify-web` | `Test Files 1 passed (1)`, `Tests 6 passed (6)`; Vite 8.4.6 produziu o bundle de produção | **Passou** |
| Subida completa | `make up` | PostgreSQL, backend e frontend `healthy`; app em `127.0.0.1:8089` | **Passou** |
| Health do frontend | `make health-web` | resposta `ok` em `/healthz` | **Passou** |
| Cabeçalhos HTTP | `curl -sSI http://127.0.0.1:8089/` | HTTP 200, servidor Nginx e cabeçalhos de segurança esperados | **Passou** |
| Viewport móvel real | verificação ad-hoc com Chrome + `playwright-core` fora do repositório | `innerWidth=390`, `innerHeight=844`, `docScrollWidth=390`, `.phone` 390 × 844, sem erros de console | **Passou** |
| Fluxo no navegador real | Playwright ad-hoc: `Aceitar oferta` → `Confirmar retirada` → `Concluir entrega` | Títulos observados: “Entrega em andamento”, “A caminho do destino”, “Entrega concluída” | **Passou** |
| Inspeção visual | Chrome headless/Playwright, capturas desktop e mobile | Layout conferido; prévia mobile versionada em `docs/images/mobile-preview.png` | **Passou** |
| CI com o job de frontend | GitHub Actions, run `51674439223` (commit `250bd1c`) | Concluída com sucesso: jobs “Backend com Java 21” e “Frontend React com Node 24” aprovados em todas as etapas | **Passou** |
| Checkout limpo do remoto | `git clone --depth 1` para `/tmp/sdd-fresh-checkout2`; `make up`; `make health`; `make health-web`; `make verify-all` | Sem `smart-delivery-dispatch.md` e sem `.env` no clone; três contêineres saudáveis; API `UP`; `/healthz` `ok`; 4 testes de backend e 6 de frontend passaram | **Passou** |

### Testes de componente

`frontend/src/App.test.tsx`, executado por `vitest run` na imagem Node 24.15.0, com jsdom e Testing Library:

1. mostra o celular com oferta pendente, contador de 20 s, disponibilidade online e aviso de dados simulados;
2. aceita a oferta e avança localmente por entrega em andamento → a caminho do destino → entrega concluída → nova oferta demo;
3. recusa a oferta e permite simular novamente;
4. pausa a oferta ao ficar offline e retoma ao voltar online;
5. expira a oferta quando o contador chega a zero;
6. navega entre as abas Início, Ofertas, Ganhos e Perfil.

### Ajustes durante a validação do frontend

1. **Mapa SVG com preenchimento preto inesperado.** A primeira captura mostrou áreas pretas nas ruas curvas: os `path` do grupo de ruas tinham `fill` padrão preto. Correção: adicionado `fill="none"` ao grupo de ruas; o mapa foi recapturado e conferido.
2. **Teste de expiração com timers falsos.** Avançar 20 s em um único `act` executou apenas o primeiro tick, pois o efeito do React precisa rodar entre os ticks para agendar o próximo `setTimeout`. Correção: o teste avança 1 s por `act`, 20 vezes; os seis testes passaram.
3. **Captura mobile enganosa no Chrome headless.** `chrome --headless --window-size=390,844` impôs uma largura mínima de janela maior e recortou a captura; não era overflow da aplicação. A verificação com Playwright em viewport real 390 × 844 confirmou documento com 390 px de largura, sem rolagem horizontal e sem erros de console. A captura versionada foi gerada nesse viewport real.
4. **`.env` anterior sem `WEB_PORT`.** O Compose usa `${WEB_PORT:-8089}` como padrão para não quebrar arquivos `.env` já existentes; `.env.example` e o README foram atualizados com a nova porta.

### Limites do incremento

- O frontend não chama `/api/v1`, não recebe eventos SSE, não usa Leaflet e não persiste dados; recarregar a página reinicia a simulação local. O mapa é ilustrativo e os dados são fictícios.
- A verificação Playwright foi ad-hoc com Chrome já instalado e `playwright-core` em diretório temporário fora do repositório; não foi adicionada como dependência nem como suíte E2E versionada. A futura suíte Playwright do painel continua pertencendo às Etapas 5/6.
- `make verify-web` não precisa de Node no host; usa volumes nomeados para `node_modules` e cache npm, e escreve o build em `/tmp` dentro do contêiner.
- O arquivo `smart-delivery-dispatch.md` não faz parte do repositório nem do histórico Git publicado; permanece apenas como insumo externo em `C:\projeto\smart-delivery-dispatch.md`.

A próxima etapa continua sendo a **Etapa 1 — Fluxo transacional vertical**, ainda não iniciada. Aguardo a resposta à pergunta de entrevista antes de avançar.

## Etapa 1 — Fluxo transacional vertical

- **Data:** 2026-12-25 (America/Sao_Paulo).
- **Estado:** implementada e verificada localmente.
- **Decisão:** [ADR 0003](adr/0003-demo-dispatch.md).
- **Arquivos:** `backend/src/main/java/com/smartdelivery/dispatch/local/` contém a API, as identidades, os comandos e o worker. A migração `V2__local_driver_credentials.sql` adiciona hashes de credenciais. A configuração Spring e o Compose ativam o perfil demo. `LocalDeliveryFlowIT.java` cobre HTTP e persistência. `scripts/demo.py` executa o [roteiro HTTP](demo.md).
- **Passou:** `./mvnw --batch-mode --no-transfer-progress verify` no Ubuntu WSL com PostgreSQL real pelo Testcontainers. Seis testes passaram, com zero falhas, erros ou testes pulados.
- **Passou:** `docker compose up -d --build --wait` em pilha isolada, com três serviços saudáveis. `/healthz` respondeu `ok`; o OpenAPI gerou sete caminhos e o esquema bearer.
- **Passou:** `python3 scripts/demo.py --port 18088 --restart` percorreu SEARCHING → ASSIGNED → PICKED_UP → DELIVERED e repetiu a conclusão após reinício. O teste de integração confirmou uma entrada de conclusão no histórico e um evento correspondente na outbox.
- **Tentativa bloqueada:** o Maven Wrapper no Windows não conseguiu baixar o Maven dentro do sandbox. A verificação foi concluída no WSL.
- **Pendências:** concorrência entre duas instâncias, ofertas paralelas configuráveis e os cenários T1–T6 pertencem à Etapa 2. Carga, Compose nativo no Windows e CI remota ficaram sem execução neste incremento.
- **Próximo passo:** Etapa 2 — ampliar o worker de oferta única e validar decisões concorrentes em dois backends ligados ao mesmo PostgreSQL.
- **Pergunta de entrevista:** Por que o aceite deve consultar `clock_timestamp()` depois dos locks e o que aconteceria se usasse o horário de início da transação no PostgreSQL?
