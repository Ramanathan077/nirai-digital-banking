FROM eclipse-temurin:21-jre-alpine AS builder
WORKDIR /build
COPY target/*.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --application-filename app.jar --destination extracted

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=builder /build/extracted/lib/ ./lib/
COPY --from=builder /build/extracted/app.jar ./app.jar
EXPOSE 8082
ENTRYPOINT ["java", "-Xms16m", "-Xmx112m", "-XX:MaxMetaspaceSize=128m", "-XX:ReservedCodeCacheSize=20m", "-XX:MaxDirectMemorySize=20m", "-Xss256k", "-XX:+UseSerialGC", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=25", "-XX:TieredStopAtLevel=1", "-Djdk.nio.maxCachedBufferSize=65536", "-XX:+ExitOnOutOfMemoryError", "-jar", "app.jar"]
