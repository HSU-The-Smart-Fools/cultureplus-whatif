# syntax=docker/dockerfile:1.7
# Backend2 Spring Boot 앱 이미지 (B1 + B2 모듈이 들어간 bootJar 하나).
# build context = backend/ (Gradle 멀티 모듈 루트). 제외 목록은 같은 폴더의 Dockerfile.dockerignore.
#   docker build -f deploy/backend2/Dockerfile backend        (저장소 루트에서)
# 설정·비밀번호는 이미지에 넣지 않는다. 실행 시 환경변수(DB_URL, DB_USER, DB_PASSWORD, WHATIF_*)로 받는다.

# ---- build: JDK 21 + Gradle wrapper. 최종 이미지에는 들어가지 않는다 ----
FROM eclipse-temurin:21-jdk@sha256:23cc5734ff46e776f51ce66eb9ee08444fd47caabec0a95b7eb6e94be2d3696d AS build
WORKDIR /workspace
COPY . .
# Windows 체크아웃(autocrlf)에서 gradlew가 CRLF일 수 있다.
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew
# Gradle 캐시는 BuildKit 캐시 마운트로 빌드 사이에 재사용한다. 테스트는 이미지 빌드에서 돌리지 않는다(CI·로컬에서 따로 실행).
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon --console=plain :app:bootJar -x test \
 && find backend2/app/build/libs -name 'app-*.jar' ! -name '*-plain.jar' -exec cp {} /app.jar \;

# ---- runtime: JRE 21만 ----
FROM eclipse-temurin:21-jre@sha256:227118764cccd3c3294617061aaa93a08309c63a395eefa83e6b35032992ea99
RUN groupadd --system whatif && useradd --system --gid whatif --home-dir /app --no-create-home whatif
WORKDIR /app
COPY --from=build --chown=whatif:whatif /app.jar /app/app.jar
USER whatif
EXPOSE 8080
ENV JAVA_OPTS=""
# actuator가 없어 가장 가벼운 공개 조회(P01, DB·AI 미사용)로 HTTP 기동 여부만 본다.
HEALTHCHECK --interval=5s --timeout=3s --start-period=60s --retries=12 \
    CMD curl -fsS -o /dev/null http://127.0.0.1:8080/api/v1/planner/options || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
