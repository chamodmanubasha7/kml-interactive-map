# ---------------------------------------------------------------------
#  Build stage: compile, test and package the application (Java 21 JDK)
# ---------------------------------------------------------------------
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

# Maven Wrapper and pom.xml first, so Docker can reuse the downloaded
# libraries (cached in /root/.m2) until pom.xml changes.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw

COPY src/ src/
# "package" also runs the unit tests: a failing test stops the build.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -ntp package

# ---------------------------------------------------------------------
#  Runtime stage: only the Java 21 runtime and the application
# ---------------------------------------------------------------------
FROM eclipse-temurin:21-jre

# Run as an unprivileged user, never as root.
RUN groupadd --system app \
 && useradd --system --gid app --home-dir /app --no-create-home app \
 && mkdir -p /app/data/uploads /app/data/profile-pictures /app/data/documents \
 && chown -R app:app /app

WORKDIR /app
COPY --from=build --chown=app:app /workspace/target/kml-interactive-map.jar app.jar
USER app

EXPOSE 8080
# Use at most 75 % of the container's memory for the Java heap and stop
# (so Docker restarts the app) instead of running on in a broken state.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=4 \
  CMD curl -fsS http://localhost:8080/api/health/live > /dev/null || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
