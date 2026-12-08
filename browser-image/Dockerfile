# 사용자 브라우저 이미지다. Control Plane 이 브라우저 proxy 를 거쳐 사용자마다 이 이미지로 컨테이너를 만든다.
# 이미지 구성과 Chromium 실행 인자는 이 저장소가, 우리 환경의 값은 운영 저장소가 갖는다.
# 그 값은 빌드 인자로만 받고 기본값을 두지 않는다. proxy 가 생성 본문의 Env 를 비워 두게 강제하므로 실행할 때 넘길 길이 없다.
# 결정과 근거는 docs/adr/ADR-20261207-browser-image-headful.md 가 갖는다.
FROM python:3.15-slim-trixie@sha256:08a4c22c92b79ec821a7ad49768480039ee5b7accac3955228e75366e30abc8e

# 브라우저 사용자의 UID/GID. 프로필 디렉터리를 만드는 backend 의 실행 사용자와 같아야 한다.
ARG BROWSER_UID
ARG BROWSER_GID
# 컨테이너 안의 프로필 경로. Control Plane 이 사용자별 프로필 디렉터리를 붙이는 자리와 같아야 한다.
ARG BROWSER_PROFILE_DIR
# 브라우저 망에서 CDP 중계가 받는 포트. Chrome 은 컨테이너 안 loopback 의 다음 포트에서 받는다.
ARG BROWSER_CDP_PORT
# CDP 중계가 받아 주는 유일한 출발 주소(backend 의 고정 IP).
ARG BROWSER_BACKEND_ADDRESS
RUN for name in BROWSER_UID BROWSER_GID BROWSER_PROFILE_DIR BROWSER_CDP_PORT BROWSER_BACKEND_ADDRESS; do \
      eval "value=\${$name}"; \
      [ -n "$value" ] || { echo "빌드 인자 $name 이 필요하다" >&2; exit 1; }; \
    done

# xvfb 는 Chromium 을 headless 없이 띄울 가상 디스플레이다. /tmp/.X11-unix 는 root 소유의 sticky 디렉터리로 미리 만든다.
RUN apt-get update \
    && apt-get install -y --no-install-recommends chromium fonts-noto-cjk xvfb \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -g "$BROWSER_GID" browser \
    && useradd -u "$BROWSER_UID" -g browser -m browser \
    && install -d -m 700 -o browser -g browser "$BROWSER_PROFILE_DIR" \
    && install -d -m 1777 /tmp/.X11-unix
ENV BROWSER_PROFILE_DIR=${BROWSER_PROFILE_DIR}
ENV BROWSER_CDP_PORT=${BROWSER_CDP_PORT}
ENV BROWSER_BACKEND_ADDRESS=${BROWSER_BACKEND_ADDRESS}
COPY entrypoint.py /usr/local/bin/browser-entrypoint.py
COPY cdp-relay.py /usr/local/bin/cdp-relay.py
RUN install -d -m 0755 /etc/chromium/policies /etc/chromium/policies/managed
COPY --chown=0:0 --chmod=0444 password-policy.json /etc/chromium/policies/managed/password-policy.json
USER browser
ENTRYPOINT ["python3", "/usr/local/bin/browser-entrypoint.py"]
HEALTHCHECK --interval=5s --timeout=3s --start-period=30s CMD python3 -c "import os,urllib.request; urllib.request.urlopen('http://localhost:'+str(int(os.environ['BROWSER_CDP_PORT'])+1)+'/json/version',timeout=2).read()"
