#!/bin/sh
set -eu

IMAGE="maven:3.9.9-eclipse-temurin-21"
PROJECT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
M2_DIR="${HOME}/.m2"

mkdir -p "${M2_DIR}"

exec docker run --rm \
  -v "${PROJECT_DIR}":/workspace \
  -v "${M2_DIR}":/root/.m2 \
  -w /workspace \
  "${IMAGE}" mvn "$@"
