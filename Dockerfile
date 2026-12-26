FROM maven:3.9.12-eclipse-temurin-21 AS build
WORKDIR /app
ARG MODULE
COPY pom.xml .
COPY subscription-service subscription-service
COPY event-service event-service
COPY delivery-service delivery-service
COPY demo-receiver demo-receiver
RUN mvn -B -pl ${MODULE} -am package -DskipTests

FROM eclipse-temurin:21-jre
ARG MODULE
RUN useradd --system --no-create-home app
COPY --from=build /app/${MODULE}/target/${MODULE}-*.jar /app/app.jar
USER app
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
