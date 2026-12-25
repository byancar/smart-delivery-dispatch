FROM maven:3.9.16-eclipse-temurin-21 AS build

WORKDIR /workspace

COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
# The Maven image sets MAVEN_CONFIG=/root/.m2. The binary wrapper passes it
# as a command-line argument, which Maven interprets as a lifecycle phase.
# Unset it for this invocation. The local repository stays in /root/.m2.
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
