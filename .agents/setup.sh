#!/usr/bin/env bash
set -euo pipefail

# Strip any non-interactive early-return guard from ~/.bashrc so non-interactive
# bash shells receive persisted environment exports.
if [ -f "${HOME}/.bashrc" ]; then
  sed -i '/case \$- in/,/esac/d' "${HOME}/.bashrc" 2>/dev/null || true
fi

# Ensure ANDROID_HOME points to the installed Android SDK and persist it in ~/.bashrc.
if [ -z "${ANDROID_HOME:-}" ] && [ -d "/opt/android-sdk" ]; then
  export ANDROID_HOME="/opt/android-sdk"
fi

if [ -n "${ANDROID_HOME:-}" ] && [ -d "${ANDROID_HOME}" ]; then
  if [ -f "${HOME}/.bashrc" ]; then
    grep -qxF "export ANDROID_HOME=\"${ANDROID_HOME}\"" "${HOME}/.bashrc" || \
      echo "export ANDROID_HOME=\"${ANDROID_HOME}\"" >> "${HOME}/.bashrc"
  fi
  export PATH="${ANDROID_HOME}/cmdline-tools/latest/bin:${ANDROID_HOME}/platform-tools:${PATH}"
  # Install required Android SDK 34 platform and build-tools if missing.
  if [ ! -d "${ANDROID_HOME}/platforms/android-34" ] || [ ! -d "${ANDROID_HOME}/build-tools/34.0.0" ]; then
    if command -v sdkmanager >/dev/null 2>&1; then
      yes | sdkmanager --licenses >/dev/null 2>&1 || true
      sdkmanager --install "platforms;android-34" "build-tools;34.0.0"
    fi
  fi
fi

# In cloud environments where Google Maven and Google's Maven Central mirror are
# reachable, route Aliyun (which can return 502 on uncached artifacts) and
# Maven Central (which can rate-limit shared egress IPs with 429) through them
# via a local Gradle init script without modifying settings.gradle.kts.
if curl -fsS -o /dev/null --max-time 5 \
     "https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/8.5.2/gradle-8.5.2.pom" && \
   curl -fsS -o /dev/null --max-time 5 \
     "https://maven-central.storage-download.googleapis.com/maven2/junit/junit/4.13.2/junit-4.13.2.pom"; then
  mkdir -p "${HOME}/.gradle/init.d"
  cat <<'EOF' > "${HOME}/.gradle/init.d/cloud-mirrors.gradle"
gradle.settingsEvaluated { settings ->
    def rewriteRepos = { repos ->
        repos.all { repo ->
            if (repo instanceof MavenArtifactRepository) {
                def url = repo.url.toString()
                if (url.startsWith("https://maven.aliyun.com/repository/google")) {
                    repo.setUrl("https://dl.google.com/dl/android/maven2/")
                } else if (url.startsWith("https://maven.aliyun.com/repository/public") ||
                           url.startsWith("https://maven.aliyun.com/repository/gradle-plugin") ||
                           url.startsWith("https://repo.maven.apache.org/maven2") ||
                           url.startsWith("https://repo1.maven.org/maven2")) {
                    repo.setUrl("https://maven-central.storage-download.googleapis.com/maven2/")
                }
            }
        }
    }
    rewriteRepos(settings.pluginManagement.repositories)
    rewriteRepos(settings.dependencyResolutionManagement.repositories)
}
EOF
fi

# Pre-warm Gradle wrapper and dependencies, and verify unit tests compile & pass.
./gradlew testDebugUnitTest --no-daemon
