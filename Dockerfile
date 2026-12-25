# Stage 1: build the jar. This stage has Maven, the JDK and the source code.
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

# Download libraries first. Docker reuses this layer until pom.xml changes.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

# Only the app code. Tests need a running Redis, so they run outside the image build.
COPY src/main src/main
RUN mvn -B -q package

# Stage 2: the image we actually run. Only a Java runtime and the jar.
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

# Run as a normal user, so a break-in does not start with root rights.
RUN addgroup -S app && adduser -S app -G app
COPY --from=build /build/target/*.jar app.jar
USER app

EXPOSE 8080
# The [ ] form makes Java the main process, so "docker stop" reaches it directly.
ENTRYPOINT ["java", "-jar", "app.jar"]
