FROM maven:3.9.16-eclipse-temurin-21 AS build

WORKDIR /workspace

COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
# A imagem oficial do Maven define MAVEN_CONFIG=/root/.m2. O wrapper tipo bin
# também o repassa na linha de comando; no RUN com cache do BuildKit isso é
# interpretado como uma fase do Maven. Removemos a variável só neste comando;
# o repositório local continua em /root/.m2.
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    env -u MAVEN_CONFIG ./mvnw --batch-mode --no-transfer-progress -Dmaven.test.skip=true package

FROM eclipse-temurin:21.0.9_10-jre-alpine-3.22

RUN addgroup -S app && adduser -S -G app app
WORKDIR /app
COPY --from=build --chown=app:app /workspace/target/smart-delivery-dispatch-*.jar /app/app.jar

USER app
EXPOSE 8080

HEALTHCHECK --interval=10s --timeout=3s --start-period=15s --retries=6 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
