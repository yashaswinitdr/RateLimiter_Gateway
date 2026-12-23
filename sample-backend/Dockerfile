FROM eclipse-temurin:17-jdk-alpine AS build
WORKDIR /build
COPY ProductServer.java .
RUN javac ProductServer.java

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S app && adduser -S app -G app
COPY --from=build /build/*.class .
USER app
EXPOSE 8081
ENTRYPOINT ["java", "ProductServer"]
