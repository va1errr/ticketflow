FROM eclipse-temurin:25-jdk-jammy AS build
WORKDIR /app

COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src/main src/main
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    ./mvnw -B -ntp -s .mvn/docker-settings.xml -Dmaven.test.skip=true package

FROM eclipse-temurin:25-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /app/target/ticketflow-1.0.0.jar ticketflow.jar

USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "ticketflow.jar"]
