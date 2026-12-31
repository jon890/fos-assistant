FROM debian:bookworm-slim

RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates curl git gnupg unzip xz-utils zip libatomic1 libstdc++6 procps lsof \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --create-home --shell /bin/bash developer

# 로컬과 Codespaces에서 내려받는 실행 파일을 아키텍처별로 검증한다.
ARG MISE_VERSION=2026.12.23
RUN case "$(dpkg --print-architecture)" in \
    arm64) arch=arm64; digest=48eadba755372e3598eda52a8069df946ac03ff7a443d2129690948baff5d197 ;; \
    amd64) arch=x64; digest=de056bf64d652e1c35b1454f1ac17f4eea1ca03338aa05ec25aaba031509291b ;; \
    *) exit 1 ;; esac \
    && curl -fsSL --retry 3 "https://github.com/jdx/mise/releases/download/v${MISE_VERSION}/mise-v${MISE_VERSION}-linux-${arch}" -o /usr/local/bin/mise \
    && echo "$digest  /usr/local/bin/mise" | sha256sum -c - \
    && chmod 755 /usr/local/bin/mise

USER developer
ENV PATH="/home/developer/.local/share/mise/shims:${PATH}"
WORKDIR /home/developer
COPY --chown=developer:developer .tool-versions ./
RUN mise install && mise reshim && java -version && node -v && pnpm -v && bun -v && python -V
