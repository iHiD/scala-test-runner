# A "light" image: sbt is installed, nothing is warmed. Every warmed variant
# names a Scala version in its tag and none of them names 3.9.0 yet, but sbt
# resolves `scalaVersion` from build.sbt either way - the warmed compiler would
# go unused, and the tag would be one more thing to re-pin at the next bump.
FROM sbtscala/scala-sbt:eclipse-temurin-25.0.5_8_2.x@sha256:ba9cdb179d54fb9f2afc0b0d3cab592fdc4814b7696b519476050c2fa9366d9b AS builder

WORKDIR /build

COPY project/ project/
COPY src/ src/
COPY build.sbt build.sbt

# `test` shares the sbt launch with `assembly`, so running the unit tests here
# costs a couple of seconds and no image can be built with a red test suite.
RUN sbt test assembly

# bin/checkpoint.sh uses the track's exercises to warm up the JVM. We download them
# in this stage to keep them out of the final image.
ADD --unpack=true https://github.com/exercism/scala/archive/refs/heads/main.tar.gz /track/

# Build the rewriter that makes a program report each line it runs (see line-trace/README.md).
# The runner's image has no JDK, so it is built here.
FROM sbtscala/scala-sbt:eclipse-temurin-25.0.5_8_2.x@sha256:ba9cdb179d54fb9f2afc0b0d3cab592fdc4814b7696b519476050c2fa9366d9b AS line-trace
COPY line-trace /line-trace
RUN sh /line-trace/build.sh /line-trace.jar

# Build the agent that sends each print of a program with its line (see docs/programs/stdout_per_line.md).
# The runner's image has no JDK, so it is built here.
FROM sbtscala/scala-sbt:eclipse-temurin-25.0.5_8_2.x@sha256:ba9cdb179d54fb9f2afc0b0d3cab592fdc4814b7696b519476050c2fa9366d9b AS stdout-per-line
COPY stdout-per-line /stdout-per-line
RUN sh /stdout-per-line/build.sh /stdout-per-line.jar

# This image includes CRaC, which lets us save a warm JVM during the build and start
# each student's run from it. Read bin/checkpoint.sh for details.
FROM azul/zulu-openjdk:25-jre-crac@sha256:cdb36cca0975a72ec56b864a5c04d3a908d6fe72b4b7f4d364e96f1f4e9aff05 AS runner

# Without a UTF-8 locale, Java would garble non-ASCII characters in the output.
ENV LANG=C.UTF-8 LC_ALL=C.UTF-8

# The compiler every solution is built with. build.sbt pins the same version for
# the runner's own jar, and the two are read by different tools, so they are
# spelled out separately - but nothing else in the image repeats either of them.
ARG SCALA_VERSION=3.9.0

WORKDIR /opt/test-runner

ADD --unpack=true https://github.com/scala/scala3/releases/download/${SCALA_VERSION}/scala3-${SCALA_VERSION}.tar.gz /opt/
RUN apt-get update && apt-get install -y --no-install-recommends jq && rm -rf /var/lib/apt/lists/*
RUN ln -s "/opt/scala3-${SCALA_VERSION}" /opt/scala

# Named after neither the Scala version nor its own: one jar under one name the
# scripts keep across a version bump. Were the glob to match anything but the
# assembly jar, the build would stop here rather than ship a wrong classpath.
COPY --from=builder /build/target/scala-*/TestRunner-assembly-*.jar ./target/test-runner.jar
COPY --from=line-trace /line-trace.jar ./line-trace.jar
COPY --from=stdout-per-line /stdout-per-line.jar ./stdout-per-line.jar
COPY bin/ bin/

RUN --mount=type=bind,from=builder,source=/track/scala-main/exercises,target=/tmp/track \
    bin/checkpoint.sh

ENTRYPOINT ["/opt/test-runner/bin/run.sh"]
