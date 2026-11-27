# Multi-stage build: compile with Maven, run on a slim JRE as a non-root user.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 finai
WORKDIR /app
COPY --from=build /src/target/ai-finance-*.jar app.jar
USER finai
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
