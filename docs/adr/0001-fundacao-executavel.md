# ADR 0001 — Fundação executável: Spring Boot, PostgreSQL e Docker Compose

[English](0001-fundacao-executavel.en.md)

- **Status:** Aceito
- **Data:** 2026-12-24
- **Etapa:** 0 — Repositório e execução local

## Contexto

O repositório começou vazio. A Etapa 0 exige um backend Java 21 com PostgreSQL, migrações, health check, testes isolados, CI e execução local reproduzível. O ambiente de inspeção tem Windows 11 com Docker Engine acessível somente dentro do Ubuntu no WSL 2; as portas `8080` e `8081` já estavam ocupadas por outro projeto local. O requisito explícito do usuário é que o projeto seja executável com Docker e que as verificações sejam feitas no WSL.

## Decisão

1. Usar um monólito modular Spring Boot **3.5.16** com Java **21**, localizado em `backend/`. Na Etapa 0 há apenas o contexto da aplicação, Actuator, Flyway e JDBC; os domínios serão adicionados na Etapa 1.
2. Executar a aplicação e o PostgreSQL pelo `compose.yaml` com imagens fixadas:
   - `postgres:17.6-alpine3.22`;
   - build com `maven:3.9.16-eclipse-temurin-21` e Maven Wrapper 3.3.4 do tipo `bin`, com `maven-wrapper.jar` versionado;
   - runtime com `eclipse-temurin:21.0.9_10-jre-alpine-3.22`, usuário `app` não-root.
3. Persistir o banco no volume nomeado `smart-delivery-dispatch-postgres-data`. `make down` usa `docker compose down` sem `-v`, preservando o volume.
4. Publicar API e banco apenas em `127.0.0.1`. A API usa a porta padrão do host **8088** (configurável por `APP_PORT`), porque `8080` e `8081` já estavam em uso; o PostgreSQL usa `5432` (configurável por `POSTGRES_PORT`).
5. Guardar credenciais locais somente em `.env`, ignorado pelo Git. `.env.example` contém placeholders; `make up` cria `.env` na primeira execução.
6. Aplicar a migração `V1__initial_schema.sql` com Flyway, incluindo as tabelas e os índices únicos parciais da seção 5 do guia. As regras de negócio em Java continuam fora do escopo da Etapa 0.
7. Testar com Testcontainers e PostgreSQL real descartável, usando o perfil `test` e `@ServiceConnection`. `make verify` usa o Maven Wrapper no host; `make verify-docker` executa o mesmo wrapper na imagem Maven fixada, para quem não tem JDK local.
8. Configurar CI no GitHub Actions com `ubuntu-24.04`, JDK 21, Maven Wrapper `verify`, actions fixadas por SHA e publicação dos relatórios.

## Alternativas descartadas

| Alternativa | Por que foi descartada |
|---|---|
| H2 ou banco em memória nos testes | Não exercita os `CHECK`, índices únicos parciais e tipos do PostgreSQL real; mascararia diferenças de concorrência e SQL |
| Usar o mesmo PostgreSQL do Compose nos testes | Compartilha estado, depende de ordem e pode apagar dados de desenvolvimento; Testcontainers oferece isolamento por execução |
| Subir apenas o PostgreSQL no Compose e a aplicação sempre via Maven | Não atende ao requisito de execução completa com Docker e exigiria JDK até para o caminho principal de execução |
| Adicionar Redis, Kafka, painel e simulador já na Etapa 0 | Aumenta memória e superfície operacional sem contribuir para o aceite desta etapa; cada componente entra quando houver fluxo real a validar |
| Banco sem volume nomeado ou com volume efêmero | Perderia dados em `docker compose down`; o guia pede parada sem apagar dados |
| Usar `latest` ou tags móveis | Prejudica reprodutibilidade; versões foram fixadas e verificadas no ambiente |
| API na porta padrão `8080` no host | Porta já ocupada neste ambiente; manter o padrão faria o primeiro `make up` falhar. A porta interna do contêiner continua `8080` |

## Consequências

- `make up` exige Docker Engine com Compose no WSL e acesso à rede na primeira execução para baixar imagens e dependências. O build do backend usa cache de Maven do BuildKit e roda como estágio separado.
- Os testes de integração exigem Docker (Testcontainers) mesmo quando executados via `make verify`. Sem Docker, o build falha de forma explícita em vez de fingir sucesso com banco em memória.
- A escolha de porta `8088` é uma configuração local, não uma regra de domínio: outra pessoa pode usar `APP_PORT=8080` se a porta estiver livre.
- Alterar `POSTGRES_USER`, `POSTGRES_DB` ou `POSTGRES_PASSWORD` depois que o volume foi inicializado não altera o banco existente; será preciso restaurar as credenciais ou descartar o volume de forma intencional.
- A migração já antecipa o esquema descrito no guia, mas a Etapa 0 não implementa nenhum caso de uso de despacho. A próxima etapa parte deste banco e adiciona o fluxo transacional vertical e seu roteiro HTTP.
