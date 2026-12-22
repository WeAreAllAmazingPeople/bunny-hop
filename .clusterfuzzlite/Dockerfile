# Builds the fuzz targets for ClusterFuzzLite (ADR-0017). Every download is checked by sha256.
FROM gcr.io/oss-fuzz-base/base-builder-jvm:latest@sha256:22ef037676ab73e0f72381cafc53adb872c49bc7f219c9c9ba2128b317740ecb

# The base image has Java 17; pulse-core needs 21, to compile and to run (see build.sh).
ENV JDK21 $SRC/jdk-21
RUN curl -fsSL -o /tmp/jdk.tgz "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk_x64_linux_hotspot_21.0.13.1_2.tar.gz" \
    && echo "bb8a93f9ae6e7a693b2b721e85dbeff26ae1a77447985a8d7afcdd9c7cf6222e  /tmp/jdk.tgz" | sha256sum -c - \
    && mkdir -p "$JDK21" && tar xzf /tmp/jdk.tgz --strip-components=1 -C "$JDK21" && rm /tmp/jdk.tgz

# pulse-core's only dependency. No Maven here: that would resolve the whole build from Maven Central
# on every run, without our cache (F-32, F-38).
RUN curl -fsSL --retry 10 --retry-all-errors --retry-delay 10 -o "$SRC/jspecify.jar" \
      https://repo.maven.apache.org/maven2/org/jspecify/jspecify/1.0.0/jspecify-1.0.0.jar \
    && echo "1fad6e6be7557781e4d33729d49ae1cdc8fdda6fe477bb0cc68ce351eafdfbab  $SRC/jspecify.jar" | sha256sum -c -

COPY . $SRC/bunny-hop
WORKDIR $SRC/bunny-hop
COPY .clusterfuzzlite/build.sh $SRC/
