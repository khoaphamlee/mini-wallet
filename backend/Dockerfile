FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /build
# Without unzip, mvnw downloads another archive of Maven, which does not match the checksum in
# maven-wrapper.properties.
RUN apt-get update && apt-get install -y --no-install-recommends unzip && rm -rf /var/lib/apt/lists/*
# The libraries change less often than the code, so they get their own layer: a build without code
# downloads them. (dependency:go-offline does the same, but takes minutes and downloads much more.)
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Maven Central sometimes refuses downloads for a while (HTTP 429). A new try keeps what is already there.
RUN for pause in 10 30 60 0; do \
        ./mvnw -B -q package -Dmaven.test.skip=true -Dspring-boot.repackage.skip=true && break; \
        [ "$pause" != 0 ] || exit 1; \
        sleep "$pause"; \
    done; rm -rf target
COPY src src
# CI has run the tests before, and they need Docker.
RUN ./mvnw -B -q package -Dmaven.test.skip=true \
    && mv target/wallet-*.jar application.jar \
    && java -Djarmode=tools -jar application.jar extract --layers --destination extracted

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S wallet && adduser -S -G wallet wallet
WORKDIR /app
# From rarely to often changed: a new version of the code only adds the small last layer.
COPY --from=build /build/extracted/dependencies/ ./
COPY --from=build /build/extracted/spring-boot-loader/ ./
COPY --from=build /build/extracted/snapshot-dependencies/ ./
COPY --from=build /build/extracted/application/ ./
# The files belong to root, so the application cannot change its own code.
USER wallet
EXPOSE 8080
# By default Java takes only a quarter of the memory of the container for objects. After an
# OutOfMemoryError it is in an unknown state, so it stops and Docker starts it again.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-XX:+ExitOnOutOfMemoryError", "-jar", "application.jar"]
