# Diário de progresso

## Resumo das etapas

| Etapa | Estado | Observação |
|---|---|---|
| 0 — Repositório e execução local | **Concluída e verificada localmente** | Fundação executável, migração, health check, testes, Docker, Makefile, CI e documentação |
| 1 — Fluxo transacional vertical | Não iniciada | Aguardando a resposta da entrevista antes de avançar |
| 2 — Corridas, expiração e recuperação | Não iniciada | Depende da Etapa 1 |
| 3 — Localização e seleção | Não iniciada | Depende das etapas anteriores |
| 4 — Mensageria e resiliência | Não iniciada | Depende das etapas anteriores |
| 5 — Painel e simulação interativa | Não iniciada | Depende das etapas anteriores |
| 6 — Portfólio, observabilidade e carga | Não iniciada | Depende das etapas anteriores |
| 7 — Extensões para entrevista Staff | Não iniciada | Depende das etapas anteriores |

Legenda de verificação: **passou** significa comando executado nesta sessão com saída de sucesso observada; **não executado** não é tratado como sucesso.

## Registro da etapa 0

- **Data:** 2026-12-24 (America/Sao_Paulo)
- **Etapa:** 0 — Repositório e execução local
- **Estado:** concluída para os critérios de aceite verificáveis localmente.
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
| `compose.yaml` | PostgreSQL 17.6 + backend; health checks, volume nomeado, portas em loopback e dependências saudáveis |
| `.env.example` | Valores locais de exemplo; `.env` não é versionado |
| `.gitignore`, `.gitattributes` | Excluem segredos, build e IDEs; normalizam fins de linha e mantêm `mvnw` com LF |
| `Makefile` | Atalhos de execução, parada, health, build e dois caminhos de verificação |
| `.github/workflows/ci.yml` | CI em Ubuntu 24.04 com Java 21, Maven Wrapper `verify`, actions fixadas por SHA e artefato de relatórios |
| `README.md` | Pré-requisitos, portas, reprodução em Bash/PowerShell/WSL, verificação, persistência e diagnóstico de falhas |
| `docs/adr/0001-fundacao-executavel.md` | ADR da fundação, alternativas descartadas e consequências |
| `docs/progress.md` | Este diário |

### Decisão registrada

ADRs: [0001 — Fundação executável](adr/0001-fundacao-executavel.md). Resumo: monólito modular Spring Boot 3.5.16/Java 21, PostgreSQL 17.6 via Compose com volume nomeado, API em `127.0.0.1:8088` no host (pois `8080`/`8081` estavam ocupadas), build Docker com imagens fixadas e testes de integração com Testcontainers em banco descartável. A migração inicial já contém as tabelas e restrições da seção 5; nenhum endpoint de negócio foi antecipado.

### Comandos executados e resultados observados

Todos os comandos de projeto abaixo foram executados dentro do Ubuntu no WSL, a partir de `/mnt/c/projeto/smart-delivery-dispatch`.

| Verificação | Comando | Resultado observado | Situação |
|---|---|---|---|
| Teste de fumaça no host | `make verify` → `cd backend && ./mvnw --batch-mode --no-transfer-progress verify` | `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`; `BUILD SUCCESS` via Maven Wrapper 3.3.4 | **Passou** |
| Teste em contêiner | `make verify-docker` | Mesmo Maven Wrapper na imagem Maven 3.9.16; `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`; `BUILD SUCCESS` | **Passou** |
| Subida completa | `make up` | Imagem do backend construída; PostgreSQL e backend `healthy`; API em `127.0.0.1:8088` | **Passou** |
| Health geral | `make health` | HTTP 200, corpo `{"status":"UP","groups":["liveness","readiness"]}` | **Passou** |
| Health PowerShell → WSL | `wsl -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch health` | Mesmo JSON `UP`, código de saída 0 | **Passou** |
| Probes | `curl -fsS http://127.0.0.1:8088/actuator/health/liveness` e `/readiness` | Ambos `{"status":"UP"}` | **Passou** |
| Estado dos contêineres | `make ps` | backend e postgres com status `healthy`; portas publicadas apenas em `127.0.0.1` | **Passou** |
| Validação do Compose | `docker compose config --quiet` | Sem erros | **Passou** |
| Lint do workflow | `docker run --rm -v "$PWD:/repo:ro" -w /repo rhysd/actionlint:1.7.7 -color` | Sem avisos (saída vazia, código 0) | **Passou** |
| Migração no banco do Compose | Consulta a `flyway_schema_history` | `version=1`, `description=initial schema`, `success=t`; sete tabelas de domínio criadas | **Passou** |
| Fuso do banco | `SHOW timezone; SELECT pg_typeof(CURRENT_TIMESTAMP);` | `UTC`; `timestamp with time zone` | **Passou** |
| Runtime não-root e ferramentas | `docker compose exec -T backend id` e checagens no contêiner | `uid=100(app) gid=101(app)`; `wget` em `/usr/bin/wget`; Java 21.0.9 | **Passou** |
| Persistência sem apagar volume | Inserção de um `drivers` temporário → `make down` → `make up` → consulta | Volume `smart-delivery-dispatch-postgres-data` continuou existindo; o registro temporário e a linha da migração reapareceram; marcador removido depois | **Passou** |
| Isolamento de testes | `make verify` / `make verify-docker` | Testcontainers iniciou PostgreSQL 17.6 descartável; nenhuma linha de teste foi gravada no volume do Compose | **Passou** |
| Execução do CI no GitHub Actions | Workflow `CI` do GitHub Actions | 1ª execução (run 51672388330) falhou no download do Maven pelo wrapper `only-script`; correção publicada e nova execução em acompanhamento | **Falhou na 1ª tentativa; correção em verificação** |

### Detalhes dos testes de integração

`ApplicationPlatformIT`, executado pelo Failsafe no ciclo `verify`, contra PostgreSQL 17.6 real e efêmero:

1. `healthEndpointReportsApplicationAndDatabaseUp` — health geral em `UP` e componente `db` em `UP`.
2. `flywayMigrationCreatesSchemaAndRequiredIndexes` — existência das sete tabelas de domínio e dos índices exigidos (`uq_driver_active_delivery`, `uq_accepted_offer_per_round`, dentre outros).
3. `databaseRejectsActiveDeliveryWithoutDriverAndSecondActiveDeliveryForSameDriver` — `ck_deliveries_active_driver` e `uq_driver_active_delivery` rejeitam dados inválidos no próprio PostgreSQL.
4. `databaseRejectsTwoAcceptedOffersForTheSameDeliveryRound` — `uq_accepted_offer_per_round` permite somente uma oferta aceita por entrega/rodada.

Essas verificações comprovam a fundação de persistência, não regras de aplicação: os casos de uso de oferta, aceite, retirada, conclusão, idempotência e autorização ainda não existem.

### Falhas encontradas durante a validação e correções

1. **Checksum do Maven Wrapper incompatível com `only-script` sem `unzip`.** Na primeira configuração, foi adicionado manualmente `distributionSha256Sum` referente ao `.zip`; o `mvnw` 3.3.4, sem `unzip`, baixou o `.tar.gz` e validou o hash contra esse arquivo, então o verify falhou. A configuração foi ajustada para o wrapper tipo `bin`, com `maven-wrapper.jar` versionado e checksum SHA-256 do `.zip`, que é o artefato efetivamente baixado pelo wrapper. O download limpo com `MAVEN_USER_HOME=/tmp/sdd-mvn-bin-check ./mvnw --version` passou.
2. **CI run 51672388330 falhou no download do Maven no runner.** O log da etapa mostrou `wget: Failed to fetch ...apache-maven-3.9.16-bin.zip` no wrapper `only-script`. Correção: regenerado o Maven Wrapper como tipo `bin` (`./mvnw ... -Dtype=bin`), versionando `.mvn/wrapper/maven-wrapper.jar`; o wrapper passou a baixar Maven via Java em vez de `wget`. A validação local com `make verify` continuou passando; a nova execução no Actions é registrada abaixo após o push da correção.
3. **Build Docker com wrapper `bin`: `Unknown lifecycle phase "/root/.m2"`.** A imagem oficial do Maven define `MAVEN_CONFIG=/root/.m2`, e o wrapper tipo `bin` a repassa na linha de comando; no `RUN` com cache do BuildKit isso chegou ao Maven como uma fase inválida. Correção: o `RUN` do Dockerfile executa `env -u MAVEN_CONFIG ./mvnw ...`; o repositório Maven continua em `/root/.m2`. `make build`, `make up` e `make verify-docker` passaram depois do ajuste.
4. **Build Docker inicial lento por `dependency:go-offline`.** O primeiro build baixou muitos plugins e levou cerca de 160 s nessa etapa, sem benefício proporcional para um projeto pequeno. Correção: removido `dependency:go-offline` e adicionado cache BuildKit de `/root/.m2` no `RUN` do estágio de build. O build seguinte observado levou cerca de 17 s na etapa Maven (cache local); isso é tempo de build observado, não benchmark de desempenho.
5. **`make health` durante `health: starting`.** Uma chamada concorrente de health, enquanto os contêineres tinham acabado de ser recriados, retornou `curl: (56) Connection reset by peer` e código 2 no Make. Não era um estado saudável estabelecido: após os contêineres ficarem `healthy` (e após `make up`, que aguarda `--wait`), `make health` retornou `UP` com código 0, inclusive pelo caminho PowerShell → WSL.
6. **Comandos auxiliares de verificação no shell.** A primeira consulta SQL com aspas aninhadas falhou por erro de aspas do roteiro, e a limpeza do marcador temporário falhou porque `$$` foi expandido pelo Bash antes de chegar ao psql. As consultas foram refeitas com heredoc de delimitador citado; a linha temporária foi removida (`DELETE 1`, contagem final 0). Nenhuma dessas falhas veio da aplicação ou da migração.
7. **`actionlint` antes de inicializar o Git.** O primeiro comando retornou “no project was found” porque o diretório ainda não tinha `.git`; após `git init -b main`, o lint passou sem avisos.

### Decisões operacionais e limites desta etapa

- O volume do PostgreSQL foi mantido; nenhum `docker compose down -v` foi executado.
- O arquivo `.env` foi criado localmente pelo Makefile e está ignorado pelo Git; nenhum segredo real foi versionado.
- A porta `8088` é a porta pública da API neste ambiente; a aplicação continua ouvindo `8080` dentro do contêiner.
- Não foram executados: build do frontend (não existe nesta etapa), teste de carga k6, testes de concorrência T1–T10, Playwright, Kafka/Redis, imagens de observabilidade, push de imagem para registry ou deploy. O workflow de CI foi validado localmente com actionlint, mas não foi possível observar uma execução real do GitHub Actions antes de finalizar o registro.
- Não foram inventados números de desempenho; os únicos tempos citados são tempos de build/validação observados.

### Pendências

- Nenhuma pendência bloqueante da Etapa 0 no âmbito local.
- Confirmar, após o push, a execução do workflow no GitHub Actions (não observada nesta sessão).
- Itens explicitamente fora do escopo desta etapa permanecem nas etapas seguintes do guia (Etapas 1 a 7), incluindo o aceite de negócio “reiniciar a aplicação preserva a entrega” e a idempotência de conclusão, que exigem o fluxo transacional da Etapa 1.

### Próximo passo

**Etapa 1 — Fluxo transacional vertical:** implementar cadastro, disponibilidade, entrega, oferta, aceite, recusa, retirada, conclusão, desistência, cancelamento e histórico; usar seleção determinística em memória apenas no perfil inicial; persistir ofertas, prazos, idempotência e outbox desde o início; criar roteiro HTTP que demonstre o caminho completo com um entregador e um pedido. O aceite exige reinício preservando a entrega e repetição da conclusão com a mesma chave sem duplicar histórico ou evento.

Aguardo a resposta à pergunta de entrevista antes de iniciar a próxima etapa.
