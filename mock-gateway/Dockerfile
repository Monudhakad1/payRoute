FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
RUN apt-get update && apt-get install -y --no-install-recommends maven && rm -rf /var/lib/apt/lists/*
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
USER app
COPY --from=build /src/target/mock-gateway.jar /app/mock-gateway.jar
EXPOSE 9001
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/mock-gateway.jar"]
