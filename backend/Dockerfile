FROM eclipse-temurin:21.0.13_9-jdk-noble AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.lockfile ./
COPY gradle gradle
RUN ./gradlew dependencies --no-daemon > /dev/null
COPY src src
RUN ./gradlew bootJar --no-daemon

FROM eclipse-temurin:21.0.13_9-jre-noble
RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg \
    && rm -rf /var/lib/apt/lists/*
RUN useradd --system --uid 10001 app \
    && install -d -o app -g app /thumbnails/live /channel-images /recordings /video-images
# PATH에서 /usr/bin보다 앞이라 앱이 부르는 ffmpeg·ffprobe가 이 스크립트를 거친다
COPY --chmod=755 docker/ffmpeg docker/ffprobe /usr/local/bin/
WORKDIR /app
COPY --from=build /src/build/libs/app.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
