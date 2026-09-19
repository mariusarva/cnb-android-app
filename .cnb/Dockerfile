# Self-contained Android build environment. The CNB public image
# cnbcool/android-sdk is not available, so install the exact SDK pieces
# required by this project during the image build.
# Android SDK command-line tools and build-tools are distributed for Linux
# amd64. Keep the build image architecture explicit so local Apple Silicon
# builds and CNB runners use the same toolchain.
FROM --platform=linux/amd64 debian:bookworm-slim

ARG ANDROID_SDK_ROOT=/opt/android-sdk
ARG ANDROID_CMDLINE_TOOLS_VERSION=11076708

ENV DEBIAN_FRONTEND=noninteractive
ENV ANDROID_HOME=${ANDROID_SDK_ROOT}
ENV ANDROID_SDK_ROOT=${ANDROID_SDK_ROOT}
ENV JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
ENV PATH=${ANDROID_SDK_ROOT}/cmdline-tools/latest/bin:${ANDROID_SDK_ROOT}/platform-tools:${ANDROID_SDK_ROOT}/build-tools/34.0.0:${JAVA_HOME}/bin:${PATH}

RUN apt-get update \
    && apt-get install --no-install-recommends -y \
        ca-certificates \
        curl \
        git \
        openjdk-17-jdk-headless \
        unzip \
    && rm -rf /var/lib/apt/lists/*

RUN mkdir -p "${ANDROID_SDK_ROOT}/cmdline-tools" \
    && curl --fail --silent --show-error --location \
        --retry 5 --retry-all-errors --retry-delay 3 \
        --connect-timeout 20 --max-time 300 \
        "https://dl.google.com/android/repository/commandlinetools-linux-${ANDROID_CMDLINE_TOOLS_VERSION}_latest.zip" \
        --output /tmp/android-commandline-tools.zip \
    && test -s /tmp/android-commandline-tools.zip \
    && unzip -q /tmp/android-commandline-tools.zip -d /tmp/android-commandline-tools \
    && mv /tmp/android-commandline-tools/cmdline-tools "${ANDROID_SDK_ROOT}/cmdline-tools/latest" \
    && rm -rf /tmp/android-commandline-tools /tmp/android-commandline-tools.zip \
    && yes | sdkmanager --sdk_root="${ANDROID_SDK_ROOT}" --licenses >/dev/null \
    && sdkmanager --sdk_root="${ANDROID_SDK_ROOT}" \
        "platform-tools" \
        "platforms;android-34" \
        "build-tools;34.0.0" \
    && rm -rf /root/.android

WORKDIR /workspace

COPY gradle/wrapper/gradle-wrapper.jar gradle/wrapper/gradle-wrapper.jar
COPY gradle/wrapper/gradle-wrapper.properties gradle/wrapper/gradle-wrapper.properties
COPY gradlew ./gradlew
COPY gradle.properties settings.gradle.kts build.gradle.kts ./
COPY app/build.gradle.kts app/build.gradle.kts

# Resolve plugin and app dependencies into the build image. Source files are
# intentionally excluded so Kotlin/Compose edits do not invalidate this layer.
# 预热的只是依赖缓存，不生成 BuildConfig，因此显式传入占位符，
# 让 CNB_OAUTH_CLIENT_ID 的「缺失即失败」校验只作用于真正打包的 stage。
# 否则镜像层会在没有密钥的 docker build 环境里直接失败（PR #10 的回归）。
# Maven Central 对公共构建出口限流（HTTP 429），settings.gradle.kts 已配置镜像回退；
# 这里再对预热做有限次重试，避免偶发限流直接导致镜像构建失败。
ARG CNB_OAUTH_CLIENT_ID=YOUR_CLIENT_ID
ARG CNB_UPDATE_API_BASE_URL=https://auth.maimaioo.top/
ENV CNB_OAUTH_CLIENT_ID=${CNB_OAUTH_CLIENT_ID}
ENV CNB_UPDATE_API_BASE_URL=${CNB_UPDATE_API_BASE_URL}

RUN chmod +x ./gradlew \
    && for attempt in 1 2 3; do \
        echo "==> Gradle dependency warm-up attempt ${attempt}/3" \
        && if ./gradlew --no-daemon :app:dependencies; then \
            exit 0; \
        fi; \
        if [ "${attempt}" -lt 3 ]; then \
            echo "==> warm-up failed, retrying in 20s" >&2; \
            sleep 20; \
        fi; \
    done; \
    echo "==> Gradle dependency warm-up failed after 3 attempts" >&2; \
    exit 1
