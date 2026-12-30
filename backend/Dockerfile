# Imagem do backend (ADR-0001 seção 6, S2 do ADR-0002). O contexto é a RAIZ do repositório (o Maven Wrapper mora lá):
#   docker build -f backend/Dockerfile -t fintrack-backend:local .      (é o que `task image` faz)
# O estágio de build compila o jar e o utilitário do HEALTHCHECK; o runtime é distroless (sem shell, sem curl), não-root.

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY mvnw ./
COPY .mvn .mvn
COPY backend/pom.xml backend/pom.xml
COPY backend/config backend/config
COPY backend/src/main backend/src/main
# O cache de /root/.m2 poupa os downloads do build local; o runner do CI não o preserva, e lá vale a nova tentativa.
RUN --mount=type=cache,target=/root/.m2,sharing=locked sh .mvn/aquecer.sh && ./mvnw -B -q -f backend/pom.xml -DskipTests package \
    && cp backend/target/fintrack-backend-*.jar /src/app.jar
COPY docker/healthcheck/Healthcheck.java /src/healthcheck/Healthcheck.java
RUN javac -d /src/healthcheck/classes /src/healthcheck/Healthcheck.java
# A pasta dos comprovantes: o runtime não tem shell, e ela nasce aqui para ser copiada com o dono certo.
RUN mkdir /src/anexos

FROM gcr.io/distroless/java21-debian13:nonroot
WORKDIR /app
COPY --from=build --chown=nonroot:nonroot /src/app.jar /app/app.jar
COPY --from=build --chown=nonroot:nonroot /src/healthcheck/classes /app/healthcheck
# o volume nomeado do compose herda o dono do que a imagem tem neste caminho
COPY --from=build --chown=nonroot:nonroot /src/anexos /var/lib/fintrack/anexos
USER nonroot
EXPOSE 8080 8081
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 CMD ["/usr/bin/java", "-cp", "/app/healthcheck", "Healthcheck"]
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
