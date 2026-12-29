# Bau-Umgebung: JDK, Gradle und Android-SDK. Auf dem Mac selbst wird nichts installiert.
FROM ghcr.io/cirruslabs/android-sdk:36 AS sdk

FROM gradle:9.9.4-jdk21
ENV ANDROID_HOME=/opt/android-sdk
COPY --from=sdk /opt/android-sdk-linux/licenses $ANDROID_HOME/licenses
COPY --from=sdk /opt/android-sdk-linux/build-tools $ANDROID_HOME/build-tools
COPY --from=sdk /opt/android-sdk-linux/platforms $ANDROID_HOME/platforms
WORKDIR /src
