# 사용자 브라우저 이미지다. Control Plane 이 브라우저 proxy 를 거쳐 사용자마다 이 이미지로 컨테이너를 만든다.
# 이미지 구성과 Chromium 실행 인자는 이 저장소가, 우리 환경의 값은 운영 저장소가 갖는다.
# 그 값은 빌드 인자로만 받고 기본값을 두지 않는다. proxy 가 생성 본문의 Env 를 비워 두게 강제하므로 실행할 때 넘길 길이 없다.
# 결정과 근거는 docs/adr/ADR-20261207-browser-image-headful.md 가 갖는다.
# 시작 스크립트와 브라우저 서비스는 TypeScript 이고 node 가 타입 제거로 바로 실행한다. node 버전은 저장소의 .tool-versions 와 같다.
# node 이미지를 기반으로 쓰지 않고 실행 파일만 복사한다. 그 이미지의 npm 과 UID 1000 의 node 사용자를 들이지 않으려는 것이다.
FROM node:26.15.1-trixie-slim@sha256:a74d637856659a6f5bb7e8e815a0c9c0be1901711ae0d0279c1e8a53e8d0c27e AS node

WORKDIR /build
COPY package.json package-lock.json ./
RUN npm ci --omit=dev --ignore-scripts

FROM debian:trixie-slim@sha256:faa19aad47c2bab02ff384beff2e98af8a452d6a089015a639b502e123d48979

# 브라우저 사용자의 UID/GID. 프로필 디렉터리를 만드는 backend 의 실행 사용자와 같아야 한다.
ARG BROWSER_UID
ARG BROWSER_GID
# 컨테이너 안의 프로필 경로. Control Plane 이 사용자별 프로필 디렉터리를 붙이는 자리와 같아야 한다.
ARG BROWSER_PROFILE_DIR
# 포트 계산의 기준값이다. 이 포트에서는 연결을 받지 않는다. Chrome 은 컨테이너 안 loopback 의 다음 포트에서, 브라우저 서비스는 그 다음 포트에서 받는다.
ARG BROWSER_CDP_PORT
# 브라우저 서비스가 받아 주는 유일한 출발 주소(backend 의 고정 IP).
ARG BROWSER_BACKEND_ADDRESS
# 이미지를 빌드한 commit(40자리 소문자 16진수). web 이미지, 커넥터 묶음과 같은 이름과 모양이다. 기본값이 없고 모양이 틀리면 빌드가 멈춘다.
# 운영 배포 검사는 라벨로, Control Plane 은 브라우저 서비스의 ready 응답으로 읽어 배포 commit 과 비교한다(docs/adr/ADR-20261201-publish-images.md).
ARG SOURCE_COMMIT
RUN for name in BROWSER_UID BROWSER_GID BROWSER_PROFILE_DIR BROWSER_CDP_PORT BROWSER_BACKEND_ADDRESS SOURCE_COMMIT; do \
      eval "value=\${$name}"; \
      [ -n "$value" ] || { echo "빌드 인자 $name 이 필요하다" >&2; exit 1; }; \
    done \
    && printf '%s' "$SOURCE_COMMIT" | grep -Eqx '[0-9a-f]{40}' \
      || { echo "빌드 인자 SOURCE_COMMIT 이 40자리 소문자 16진수가 아니다" >&2; exit 1; }
LABEL org.opencontainers.image.revision=${SOURCE_COMMIT}

# xvfb 는 Chromium 을 headless 없이 띄울 가상 디스플레이다. /tmp/.X11-unix 는 root 소유의 sticky 디렉터리로 미리 만든다.
# libc6 은 베이스 digest 에 든 판보다 새 보안 수정판을 빌드에서 받으려고 적는다. 새 digest 에 수정판이 들어오면 digest 를 올리는 다음 갱신 때 함께 정리한다.
# libstdc++6 은 아래에서 복사하는 node 실행 파일이 기대는 라이브러리다. chromium 도 깔지만 그 의존에 기대지 않으려고 적는다.
RUN apt-get update \
    && apt-get install -y --no-install-recommends chromium fonts-noto-cjk libc6 libstdc++6 tzdata xvfb \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -g "$BROWSER_GID" browser \
    && useradd -u "$BROWSER_UID" -g browser -m browser \
    && install -d -m 700 -o browser -g browser "$BROWSER_PROFILE_DIR" \
    && install -d -m 1777 /tmp/.X11-unix
ENV BROWSER_PROFILE_DIR=${BROWSER_PROFILE_DIR}
ENV BROWSER_CDP_PORT=${BROWSER_CDP_PORT}
ENV BROWSER_BACKEND_ADDRESS=${BROWSER_BACKEND_ADDRESS}
ENV SOURCE_COMMIT=${SOURCE_COMMIT}
ENV TZ=Asia/Seoul
# 언어 설정이 없으면 Chromium 이 받은 파일의 한글 이름을 버리고 download 로 저장한다.
ENV LANG=C.UTF-8
COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY entrypoint.ts /usr/local/bin/browser-entrypoint.ts
# 시작 스크립트가 역할마다 나눠 둔 파일이다. 상대 경로로 import 하므로 시작 스크립트 옆에 둔다.
COPY entrypoint/ /usr/local/bin/entrypoint/
# 브라우저 서비스다. 시작 스크립트가 별도 프로세스로 띄운다. 서로 import 하므로 폴더째 둔다.
COPY --from=node /build/node_modules/ /usr/local/lib/browser-service/node_modules/
COPY service/ /usr/local/lib/browser-service/
RUN ln -s ../lib/browser-service /usr/local/bin/service
RUN install -d -m 0755 /etc/chromium/policies /etc/chromium/policies/managed
COPY --chown=0:0 --chmod=0444 password-policy.json /etc/chromium/policies/managed/password-policy.json
USER browser
# --v8-pool-size=1 은 node 의 스레드 수를 줄인다. 까닭은 entrypoint/supervisor.ts 의 NODE_FLAGS 가 갖는다.
ENTRYPOINT ["node", "--v8-pool-size=1", "/usr/local/bin/browser-entrypoint.ts"]
HEALTHCHECK --interval=5s --timeout=3s --start-period=30s CMD ["node", "--v8-pool-size=1", "-e", "fetch('http://127.0.0.1:'+(Number(process.env.BROWSER_CDP_PORT)+2)+'/health',{signal:AbortSignal.timeout(2000)}).then(r=>r.text().then(()=>process.exit(r.ok?0:1)),()=>process.exit(1))"]
