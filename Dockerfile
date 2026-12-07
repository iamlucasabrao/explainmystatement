# syntax=docker/dockerfile:1

# ---- Build stage ----
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app

# Copy build files first so dependency downloads are cached across source changes.
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
RUN chmod +x gradlew && ./gradlew --no-daemon dependencies > /dev/null 2>&1 || true

COPY src ./src
RUN ./gradlew installDist --no-daemon -x test

# ---- Runtime stage ----
FROM eclipse-temurin:21-jre
RUN groupadd --system app && useradd --system --gid app --no-create-home app
WORKDIR /app
COPY --from=build --chown=app:app /app/build/install/explainmystatement ./

ENV PORT=8080 \
    HOST=0.0.0.0 \
    SECURE_COOKIES=true \
    JAVA_OPTS="-XX:MaxRAMPercentage=75"

USER app
EXPOSE 8080
ENTRYPOINT ["bin/explainmystatement"]
