# Smart Delivery Dispatch

[![CI](https://github.com/byancar/smart-delivery-dispatch/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/byancar/smart-delivery-dispatch/actions/workflows/ci.yml)

Backend de distribuição de entregas em Java 21, com PostgreSQL real, e um bootstrap de frontend mobile, executáveis localmente com Docker. Este repositório está na **Etapa 0 — Repositório e execução local** do roteiro de implementação do projeto.

> **Escopo atual:** a fundação executável (aplicação, banco, migração, health check, testes, Docker e CI) está pronta, junto com um protótipo visual de app mobile para entregadora. Ainda não existem endpoints de negócio, autenticação, fila de ofertas ou integração entre frontend e API; o fluxo transacional vertical é a Etapa 1. A migração inicial já cria as tabelas e as principais restrições descritas na seção 5 do guia.

<img src="docs/images/mobile-preview.png" alt="Prévia do app mobile simulado: oferta da Cantina da Praça com contagem regressiva, mapa ilustrativo e botões Recusar e Aceitar" width="320" />

## Pré-requisitos

O caminho recomendado neste ambiente Windows 11 é executar os comandos dentro do **Ubuntu no WSL 2**, onde o Docker Engine está disponível. As versões abaixo foram observadas na verificação local; não use tags `latest`.

| Ferramenta | Versão observada | Necessária para |
|---|---|---|
| Ubuntu (WSL 2) | 26.04 LTS | Terminal Linux e Docker |
| Docker Engine + plugin Compose | 29.10.1 / v5.8.0 | `make up`, `make down` e Testcontainers |
| GNU Make | 4.4.1 | Atalhos do [Makefile](Makefile) |
| JDK 21 | OpenJDK 21.0.13.1 (Temurin 21 no CI) | `make verify` no host |
| Node.js (opcional no host) | 24.15.0 (imagem fixada no Docker) | Desenvolvimento local do frontend; os atalhos usam contêiner |
| `curl` | disponível no Ubuntu | `make health` |

Para instalar Make, JDK 21 e `curl` no Ubuntu (o Docker Engine deve estar previamente instalado e funcionando):

```bash
sudo apt-get update
sudo apt-get install -y --no-install-recommends make openjdk-21-jdk-headless curl
```

`make up`, `make verify-docker` e `make verify-web` não precisam de JDK nem Node no host. A primeira execução baixa imagens, Maven, npm e dependências; é necessária conectividade com Docker Hub, Maven Central e npm registry.

## Subir a aplicação

### Bash (Ubuntu no WSL)

```bash
cd /mnt/c/projeto/smart-delivery-dispatch
make up
make health
make health-web
```

`make up` copia [.env.example](.env.example) para `.env` **somente se o arquivo ainda não existir**, constrói as imagens do backend e do frontend e sobe PostgreSQL, backend e frontend. O alvo só termina quando os três contêineres ficam saudáveis. Abra o app mobile em <http://127.0.0.1:8089>.

Saída esperada de `make health`:

```json
{"status":"UP","groups":["liveness","readiness"]}
```

`make health-web` responde `ok` (rota `/healthz` do Nginx). A interface mobile fica em <http://127.0.0.1:8089>.

### PowerShell (Windows 11, chamando o WSL)

```powershell
wsl -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch up
wsl -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch health
wsl -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch health-web
```

Ajuste `/mnt/c/projeto/smart-delivery-dispatch` se o checkout estiver em outro diretório. O Docker CLI deste ambiente está no Ubuntu do WSL; por isso os comandos PowerShell o invocam via `wsl`.

O mesmo padrão vale para qualquer alvo do Makefile, por exemplo `wsl -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch down`.

### Equivalentes diretos com Docker Compose (no WSL)

Depois de criar `.env` uma vez com `cp .env.example .env`:

```bash
docker compose up -d --build --wait
docker compose ps
docker compose down
```

## Portas e dados

| Variável em `.env` | Valor padrão | Uso |
|---|---:|---|
| `APP_PORT` | `8088` | API no host, publicada apenas em `127.0.0.1`; dentro do contêiner ela escuta em `8080` |
| `WEB_PORT` | `8089` | Frontend no host, publicado apenas em `127.0.0.1`; dentro do contêiner Nginx ele escuta em `80` |
| `POSTGRES_PORT` | `5432` | PostgreSQL no host, publicado apenas em `127.0.0.1`; dentro da rede do Compose ele atende em `postgres:5432` |

O padrão `8088` foi escolhido porque `8080` e `8081` já estavam ocupadas por outro projeto local durante a inspeção. Para trocar, edite `.env` antes de `make up`, por exemplo `APP_PORT=18080`.

O banco usa o volume nomeado `smart-delivery-dispatch-postgres-data`. Credenciais de exemplo em [.env.example](.env.example) servem apenas para desenvolvimento local; `.env` é ignorado pelo Git. Não versione segredos.

## Frontend mobile (bootstrap)

O diretório [frontend/](frontend/) contém um protótipo de aplicativo de entregadora que simula um celular:

- no desktop, a interface aparece em uma moldura de telefone; em viewport de até 520 px, ocupa a tela inteira, sem rolagem horizontal;
- inclui status bar e notch simulados, disponibilidade online/offline, mapa ilustrativo em SVG, oferta com contagem regressiva de 20 s, aceite, recusa, expiração, confirmação de retirada, conclusão da entrega e abas de ofertas, ganhos e perfil;
- todo o estado é **local e em memória** no React; o mapa é desenhado em SVG e não usa tiles, GPS, Leaflet, SSE ou chamadas à API nesta etapa;
- os dados exibidos são fictícios e identificados como “Dados simulados” na própria interface. Nenhum pedido real é criado ou alterado.

O bundle estático é gerado por Vite e servido por Nginx em um contêiner separado, com health check próprio em `/healthz` e cabeçalhos básicos de segurança (`nosniff`, `DENY`, `no-referrer`). As imagens estão fixadas em `node:24.15.0-alpine3.22` (build) e `nginx:1.30.9-alpine3.24` (runtime).

Para verificar o frontend sem instalar Node no host:

```bash
make verify-web
```

Esse alvo executa `npm ci --no-audit --no-fund && npm test && npm run build` na imagem Node fixada, usando volumes nomeados para `node_modules` e cache do npm. A verificação local observou `Test Files 1 passed (1)`, `Tests 6 passed (6)` e build de produção concluído com Vite 8.4.6. Os seis testes em [App.test.tsx](frontend/src/App.test.tsx) cobrem a oferta pendente, o fluxo aceite → retirada → conclusão, recusa, pausa/retomada offline, expiração pelo contador e navegação entre abas.

O serviço `frontend` no [compose.yaml](compose.yaml) só inicia depois que o backend fica saudável. O protótipo ainda não consome a API; essa dependência existe para preparar a integração das próximas etapas. A decisão está registrada em [docs/adr/0002-bootstrap-frontend-mobile.md](docs/adr/0002-bootstrap-frontend-mobile.md).

## Health checks

```bash
curl -fsS http://127.0.0.1:8088/actuator/health
curl -fsS http://127.0.0.1:8088/actuator/health/liveness
curl -fsS http://127.0.0.1:8088/actuator/health/readiness
```

- `/actuator/health` é o health check geral e inclui o indicador do PostgreSQL; responde `503` quando o conjunto não está saudável.
- `/actuator/health/liveness` e `/actuator/health/readiness` são os grupos de probe do Spring Boot.
- Em execução normal os detalhes dos componentes não são expostos (`show-details: never`); somente o perfil de teste mostra detalhes.
- A aplicação roda como usuário não-root `app` no contêiner e escuta apenas na rede interna; a publicação de portas fica restrita ao loopback do host.

## Verificações

No Ubuntu do WSL:

```bash
cd /mnt/c/projeto/smart-delivery-dispatch
make verify
```

Isso executa `backend/mvnw --batch-mode --no-transfer-progress verify` com Maven Wrapper 3.3.4 (tipo `bin`, `maven-wrapper.jar` versionado) e Maven 3.9.16. Requer JDK 21 e um Docker daemon acessível, pois os testes de integração usam **Testcontainers** para iniciar um PostgreSQL real e descartável. O banco e o volume do Compose não são tocados pelos testes.

Resultado observado na verificação local: `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0` e `BUILD SUCCESS`. Os testes em [ApplicationPlatformIT.java](backend/src/test/java/com/smartdelivery/dispatch/ApplicationPlatformIT.java) cobrem:

1. health check geral com aplicação e componente `db` em `UP`;
2. criação das sete tabelas de domínio e dos índices únicos parciais pelo Flyway;
3. rejeição, pelo próprio PostgreSQL, de entrega ativa sem entregador e de segunda entrega ativa para o mesmo entregador;
4. rejeição de duas ofertas aceitas para a mesma entrega e rodada.

Alternativa sem JDK no host:

```bash
make verify-docker
```

Esse alvo executa o mesmo Maven Wrapper dentro da imagem fixada `maven:3.9.16-eclipse-temurin-21`, monta o socket do Docker e configura o acesso do Testcontainers ao host. Requer apenas Docker e Make no WSL.

A CI em [.github/workflows/ci.yml](.github/workflows/ci.yml) foi validada localmente com `actionlint 1.7.7` e está verde na execução [51674439223](https://github.com/byancar/smart-delivery-dispatch/actions/runs/51674439223), no commit `250bd1c`, com os jobs **Backend com Java 21** e **Frontend React com Node 24** aprovados.

O job de backend usa cache de `~/.m2/wrapper` com `actions/cache` fixada por SHA e tenta preparar o Maven Wrapper até três vezes, com backoff, antes do `verify`. Essa proteção absorve respostas transitórias `429` do Maven Central sem mascarar falhas dos testes: se o download continuar indisponível, a etapa de preparo falha explicitamente.

Para rodar as verificações de backend e frontend em sequência:

```bash
make verify-all
```

O job `Frontend React com Node 24` da CI usa o mesmo `.nvmrc`, executa `npm ci`, `npm test` e `npm run build`. Os jobs de backend e frontend são independentes; a validação local do workflow também passou pelo `actionlint`.

Um clone limpo do remoto nesse commit, sem `.env` e sem o guia externo, executou `make up` (três contêineres saudáveis, `make health` e `make health-web`) e `make verify-all` (4 testes de backend + 6 testes de frontend) com sucesso.

## Parar, retomar e preservar dados

```bash
make down
# o volume smart-delivery-dispatch-postgres-data continua existindo
make up
make health
```

`make down` executa `docker compose down`: remove contêineres e a rede, mas **não** remove o volume nomeado. `make up` recria os contêineres usando os dados existentes.

Para apagar os dados locais de propósito, seria necessário `docker compose down -v` (ou remover o volume). Esse comando é destrutivo e não foi executado nas verificações desta etapa. Para simplesmente parar, use `make down`.

> A Etapa 0 verificou a persistência do volume do PostgreSQL e do histórico do Flyway após `make down` / `make up`. A prova de negócio “reiniciar a aplicação preserva a entrega” pertence à Etapa 1, quando o fluxo de entregas existir.

## Comandos do Makefile

| Comando | Efeito |
|---|---|
| `make help` | Lista os alvos disponíveis |
| `make env` | Cria `.env` a partir de `.env.example` se ainda não existir |
| `make up` | Constrói a imagem do backend, sobe PostgreSQL + backend e aguarda ficarem saudáveis |
| `make down` | Remove contêineres e rede; preserva o volume `smart-delivery-dispatch-postgres-data` |
| `make ps` | Mostra o estado dos contêineres |
| `make logs` | Acompanha os logs dos serviços |
| `make health` | Consulta o health check geral usando `APP_PORT` |
| `make health-web` | Consulta `/healthz` do frontend usando `WEB_PORT` |
| `make build` | Constrói as imagens do backend e do frontend |
| `make build-backend` | Constrói somente a imagem do backend |
| `make build-frontend` | Constrói somente a imagem do frontend |
| `make verify` | Executa o Maven Wrapper com `verify` no host (JDK 21 + Docker) |
| `make verify-docker` | Executa o Maven Wrapper com `verify` em contêiner (somente Docker) |
| `make verify-web` | Executa testes e build do frontend no contêiner Node 24 (somente Docker) |
| `make verify-all` | Executa `verify` e `verify-web` em sequência |

## Estrutura do repositório

```text
.
├── .env.example
├── .github/workflows/ci.yml
├── backend/
│   ├── .mvn/wrapper/maven-wrapper.properties
│   ├── .mvn/wrapper/maven-wrapper.jar
│   ├── Dockerfile
│   ├── mvnw / mvnw.cmd
│   ├── pom.xml
│   └── src/
│       ├── main/java/com/smartdelivery/dispatch/SmartDeliveryDispatchApplication.java
│       ├── main/resources/application.yml
│       ├── main/resources/db/migration/V1__initial_schema.sql
│       └── test/java/com/smartdelivery/dispatch/ApplicationPlatformIT.java
├── compose.yaml
├── docs/
│   ├── adr/0001-fundacao-executavel.md
│   ├── adr/0002-bootstrap-frontend-mobile.md
│   ├── images/mobile-preview.png
│   └── progress.md
├── frontend/
│   ├── .nvmrc
│   ├── Dockerfile
│   ├── nginx.conf
│   ├── package.json / package-lock.json
│   ├── tsconfig.json / vite.config.ts
│   ├── index.html
│   └── src/
│       ├── App.tsx / App.test.tsx
│       ├── demoData.ts / icons.tsx / main.tsx / styles.css
│       └── test/setup.ts
├── Makefile
└── README.md
```

As pastas futuras `dashboard/` (painel operacional), `simulator/`, `infra/` e `load-tests/` ainda não existem; serão adicionadas nas etapas correspondentes, sem código vazio ou adaptadores fictícios.

## O que ainda não está implementado

A Etapa 0 entrega a fundação e o bootstrap visual mobile:

- não há endpoints `/api/v1`, autenticação, idempotência de negócio, ofertas, rodadas ou workers;
- o frontend não chama a API, não persiste dados, não usa GPS real, Leaflet ou SSE;
- não há Redis, Kafka, simulador, observabilidade opcional nem testes de carga;
- não há teste de negócio que dependa de um método vazio ou de resposta fixa.

A próxima etapa é o **fluxo transacional vertical da Etapa 1**: cadastro, disponibilidade, entrega, oferta, aceite, recusa, retirada, conclusão, desistência, cancelamento e histórico, com roteiro HTTP reproduzível. O estado detalhado e as evidências estão em [docs/progress.md](docs/progress.md); as decisões de arquitetura estão em [docs/adr/0001-fundacao-executavel.md](docs/adr/0001-fundacao-executavel.md) e [docs/adr/0002-bootstrap-frontend-mobile.md](docs/adr/0002-bootstrap-frontend-mobile.md).

## Diagnóstico de falhas comuns

| Sintoma | Causa provável | Ação |
|---|---|---|
| `ports are not available` / `address already in use` | Porta do host ocupada por outro serviço | Escolha outra `APP_PORT`, `WEB_PORT` ou `POSTGRES_PORT` no `.env` e rode `make up` |
| `Cannot connect to the Docker daemon` | Docker desligado ou usuário sem acesso ao socket | Confirme `docker info` no Ubuntu do WSL; inicie o Docker ou ajuste a associação do usuário ao grupo `docker` |
| `make: command not found` | Make não instalado no WSL | `sudo apt-get install -y make` |
| `java: command not found` ou versão diferente de 21 em `make verify` | JDK ausente/incorreto no host | Instale OpenJDK 21 ou use `make verify-docker` |
| Testcontainers não encontrou Docker | Daemon indisponível ou socket fora do caminho esperado | Verifique `docker info`; em `make verify-docker`, o socket `/var/run/docker.sock` e o `host.docker.internal` são montados pelo alvo |
| Backend não fica saudável e os logs mostram falha de autenticação no PostgreSQL | O volume já foi inicializado com outras credenciais; a imagem do PostgreSQL aplica usuário/senha somente na primeira criação | Restaure os valores anteriores no `.env`. Se for aceitável descartar os dados locais, remova o volume com `docker compose down -v` e suba novamente |
| Flyway aponta checksum inválido após editar uma migração já aplicada | Migração aplicada foi alterada | Não edite migração aplicada; crie uma nova versão. Para descartar dados locais descartáveis, remova o volume antes de subir |
| Download Maven falhou | Sem rede, proxy ou indisponibilidade temporária | Confirme acesso a `repo.maven.apache.org` e execute `make verify` novamente |
| `npm ci` falhou no build do frontend | Sem acesso temporário ao npm registry ou lockfile divergente | Verifique acesso a `registry.npmjs.org`; atualize o lockfile com `npm install --package-lock-only` apenas ao mudar dependências |
| Logo após retomar o WSL, `make health` ou `make health-web` falha com conexão recusada | Os contêineres estão em `health: starting` enquanto o ambiente é retomado | Execute `make up` (que aguarda `--wait`) e repita `make health` / `make health-web` |

Para inspecionar a aplicação sem apagar nada:

```bash
make ps
make logs
set -a; source .env; set +a
docker compose exec -T postgres psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT version, success FROM flyway_schema_history;"
```
