FROM cnbcool/android-sdk:latest

WORKDIR /workspace

COPY gradle/wrapper/gradle-wrapper.jar gradle/wrapper/gradle-wrapper.jar
COPY gradle/wrapper/gradle-wrapper.properties gradle/wrapper/gradle-wrapper.properties
COPY gradlew ./gradlew
COPY gradle.properties settings.gradle.kts build.gradle.kts ./
COPY app/build.gradle.kts app/build.gradle.kts

# Resolve plugin and app dependencies into the cache image. Source files are
# intentionally excluded because they must not invalidate dependency caching.
RUN ./gradlew --no-daemon :app:dependencies
