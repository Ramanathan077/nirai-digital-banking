FROM eclipse-temurin:21-jre-alpine AS builder
WORKDIR /build
COPY target/*.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --application-filename app.jar --destination extracted

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=builder /build/extracted/lib/ ./lib/
COPY --from=builder /build/extracted/app.jar ./app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-Djava.net.preferIPv4Stack=true", "-Dreactor.netty.ioWorkerCount=2", "-Djdk.nio.maxCachedBufferSize=65536", "-Xms16m", "-Xmx96m", "-XX:MaxMetaspaceSize=104m", "-XX:ReservedCodeCacheSize=20m", "-XX:MaxDirectMemorySize=24m", "-Xss256k", "-XX:+UseSerialGC", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=25", "-XX:TieredStopAtLevel=1", "-XX:+ExitOnOutOfMemoryError", "-jar", "app.jar"]
