FROM eclipse-temurin:21-jdk AS build
WORKDIR /build
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
COPY src/main src/main
RUN ./gradlew --no-daemon bootJar

FROM eclipse-temurin:21-jre
RUN useradd --system --no-create-home shop
COPY --from=build /build/build/libs/*.jar /shop.jar
USER shop
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/shop.jar"]
