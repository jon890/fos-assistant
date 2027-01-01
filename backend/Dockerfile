# Stage 1: build
FROM gradle:9.5-jdk25-alpine AS builder

WORKDIR /app

COPY build.gradle.kts settings.gradle.kts gradle.properties ./
COPY gradle ./gradle
# 의존성만 먼저 받아 소스 변경과 레이어를 나눈다. include 된 프로젝트 디렉터리는 이 단계에 있어야 한다.
RUN mkdir -p shared user core quality admin app \
 && gradle :app:dependencies --no-daemon || true

COPY shared ./shared
COPY user ./user
COPY core ./core
COPY quality ./quality
COPY admin ./admin
COPY app ./app
# compileJava 가 계약에서 응답 record 를 만든다. 저장소의 계약을 로컬 개발과 같은 상대 경로(backend 옆)에 둔다.
# 이 Dockerfile 은 저장소 root 를 repo 문맥으로 주어야 빌드된다(build-contexts: repo=.).
COPY --from=repo contracts /contracts
COPY --from=repo browser/service/synthetic/synthetic-stores.json /browser/service/synthetic/synthetic-stores.json
# 게시 때 받은 SHA 는 gradle 이 검사해 JAR 안에 기록한다. 로컬 빌드는 빈 값으로 둔다.
ARG SOURCE_COMMIT
RUN gradle :app:bootJar --no-daemon "-PsourceCommit=$SOURCE_COMMIT"

# Stage 2: runtime
# glibc 이미지다. 파일 읽기와 결과물 저장이 SecureDirectoryStream(openat+O_NOFOLLOW)으로 링크 바꿔치기 경쟁을
# 막으려면 glibc 가 있어야 한다(musl 은 SecureDirectoryStream 을 주지 않는다). #359.
FROM eclipse-temurin:25-jre

WORKDIR /app

# uid 100, gid 101 은 앞선 Alpine 이미지(addgroup/adduser -S)가 주던 값이다. 운영 저장소가 이 id 로 마운트를
# 소유해 번호를 그대로 고정한다. curl 은 HEALTHCHECK 가 쓴다.
# 기본 이미지는 보안 수정보다 늦게 다시 만들어진다. 빌드할 때마다 우분투가 고친 패키지를 받는다.
# pebble 은 우분투 이미지에 패키지 없이 든 서비스 관리자다. 쓰지 않고 apt 로 고칠 수도 없어 지운다.
RUN apt-get update \
 && apt-get upgrade -y \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* /usr/bin/pebble \
 && groupadd -r -g 101 assistant \
 && useradd -r -u 100 -g 101 -M -s /usr/sbin/nologin assistant

COPY --from=builder /app/app/build/libs/*.jar app.jar

USER assistant:assistant

EXPOSE 8080

# 메모리 여유가 적은 환경에서도 JVM 힙은 호스트 전체 메모리 대신 컨테이너 한도를 기준으로 잡는다.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC"

# 운영 이미지에서만 표준 출력 로그를 JSON 한 줄 한 항목으로 낸다(application-prod.yml). 로컬 bootRun 은 평문 그대로다
ENV SPRING_PROFILES_ACTIVE=prod

HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
  CMD curl -fsS http://127.0.0.1:8080/actuator/health || exit 1

# 컨테이너에 준 인자를 앱에 넘긴다. --check-instructions 를 주면 서버 대신 지시문만 확인하고 끝난다
# (docs/features/admin/shared-instructions/design.md 의 「배포 전 확인 부르기」). 마지막 원소는 sh 의 $0 자리다
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar \"$@\"", "app"]
