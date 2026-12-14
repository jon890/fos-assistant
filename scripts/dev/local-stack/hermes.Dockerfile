# 로컬 실제 검증 스택의 Hermes 이미지다. 상류 Hermes 이미지(고정 commit)에 두 실행 파일만 더한다.
# - bun: 플러그인 MCP 서버(connectors/*)를 띄우는 실행 파일. 운영 목록의 FOS_ASSISTANT_CONNECTOR_COMMAND 가 가리킨다
# - PyYAML: 대시보드 plugin 의 python_dependencies. 로컬은 지연 설치를 끄므로(HERMES_DISABLE_LAZY_INSTALLS) 이미지에 넣는다
# - claude: Claude 구독 provider 플러그인이 모델을 부를 때 쓰는 Claude Code CLI
# 빌드는 scripts/dev/local-stack.ts 가 한다. 운영 이미지 구성은 운영 저장소가 갖는다.
ARG HERMES_BASE
ARG BUN_IMAGE
FROM ${BUN_IMAGE} AS bun

FROM ${HERMES_BASE}
# Claude Code 의 버전. provider 플러그인 README 가 모델별 최소 버전을 적는다
ARG CLAUDE_CODE_VERSION=2.1.346
USER root
COPY --from=bun /usr/local/bin/bun /usr/local/bin/bun
# 설치 스크립트가 플랫폼 실행 파일을 놓는다. npm 이 기본으로 막으므로 이 패키지만 허락한다.
# 상류 이미지의 npm prefix 는 PATH 밖이라 플러그인이 찾는 /usr/local/bin 에 링크를 둔다
RUN npm install -g --allow-scripts=@anthropic-ai/claude-code "@anthropic-ai/claude-code@${CLAUDE_CODE_VERSION}" \
    && ln -sf "$(npm config get prefix)/bin/claude" /usr/local/bin/claude \
    && claude --version
# 대시보드 plugin(hermes/plugins/dashboard-profile-api/plugin.yaml)이 요구하는 판이다
RUN /opt/hermes/tools/uv-*/uv pip install --python /opt/hermes/.venv/bin/python "PyYAML==6.0.3" \
    && /opt/hermes/.venv/bin/python -c "import yaml"
