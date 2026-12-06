# syntax=docker.io/docker/dockerfile:1

# Base image for Jib (see build.gradle), which can't add operating system packages itself:
# libheif's heif-convert turns uploaded HEIC/HEIF images into JPEG, since browsers cannot show them.
# CI publishes it as bloomper/spexregister-server-base:25 before each image build, so the JRE gets security updates.
FROM eclipse-temurin:25-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends libheif-examples libheif-plugin-libde265 \
    && rm -rf /var/lib/apt/lists/*
