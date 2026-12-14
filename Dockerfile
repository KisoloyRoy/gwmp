# syntax=docker/dockerfile:1

# 1. Build the React app.
FROM node:22.24.0-alpine3.24 AS web
WORKDIR /src/web
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
RUN npm run build

# 2. Build one jar with the web app inside it as static resources.
FROM eclipse-temurin:25.0.5.1_2-jdk-noble AS build
WORKDIR /src/server
COPY server/ ./
COPY --from=web /src/web/dist/ src/main/resources/static/
RUN --mount=type=cache,target=/root/.m2 sh ./mvnw -B -DskipTests package

# 3. Slim runtime: JRE only, non-root user, no secrets (configuration comes from the environment at run time).
FROM eclipse-temurin:25.0.5.1_2-jre-noble
RUN groupadd --system --gid 10001 app \
 && useradd --system --uid 10001 --gid app --no-create-home --shell /usr/sbin/nologin app
WORKDIR /app
COPY --from=build /src/server/target/*.jar /app/app.jar
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
