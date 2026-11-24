FROM eclipse-temurin:25-jdk AS build
WORKDIR /build/backend
COPY backend/mvnw backend/mvnw.cmd backend/.mvn backend/pom.xml ./
RUN chmod +x mvnw
COPY backend/src ./src
COPY api ../api
RUN ./mvnw -B -DskipTests package

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /build/backend/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
