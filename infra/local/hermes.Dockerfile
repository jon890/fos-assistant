# 로컬 실제 검증 스택의 Hermes 이미지다. 운영과 같은 순서로 상류 Hermes(hermes_contract.py 의 고정 commit) 위에 더한다.
# - Python 패키지: 대시보드 plugin 과 도구가 import 하는 것. 지연 설치를 끄므로 이미지에 넣는다
# - Claude Code CLI: Claude 구독 provider 플러그인이 모델을 부를 때 쓴다. 자동 갱신은 끈다
# - managed 설정: 토큰이 없는 profile 의 Claude 요청을 거절한다(isolate_profile_logins)
# - bun: 플러그인 MCP 서버(connectors/*)를 띄우는 실행 파일
# - Langfuse SDK: Langfuse 를 켰을 때 쓰는 plugin 의 의존성(README 의 「Langfuse」)
# 상류 이미지는 compose 의 hermes-base 서비스가 상류 저장소에서 빌드한다. 운영 이미지 구성은 운영 저장소가 갖는다.
FROM oven/bun:1.4.5-slim AS bun

FROM hermes-base
# Claude Code 의 버전. provider 플러그인 README 가 모델별 최소 버전을 적는다
ARG CLAUDE_CODE_VERSION=2.1.355
USER root
ENV DISABLE_AUTOUPDATER=1
ENV HERMES_DISABLE_LAZY_INSTALLS=1
COPY --from=bun /usr/local/bin/bun /usr/local/bin/bun
# 대시보드 plugin(hermes/plugins/dashboard-profile-api/plugin.yaml)이 요구하는 PyYAML 버전과, 도구가 import 하는 패키지다. 버전을 고정한다
RUN /opt/hermes/tools/uv-*/uv pip install --python /opt/hermes/.venv/bin/python \
      "PyYAML==6.0.3" "beautifulsoup4==4.15.0" "soupsieve==4.1.4" "numpy==2.5.5" "pandas==3.1.2" \
    && /opt/hermes/.venv/bin/python -c "import yaml, mcp, cryptography, bs4, numpy, pandas"
# Langfuse plugin(카탈로그 plugin, local-stack/langfuse.ts 의 LANGFUSE_PLUGIN)이 쓰는 SDK 다. 켰을 때만 plugin 이 부른다
RUN /opt/hermes/tools/uv-*/uv pip install --python /opt/hermes/.venv/bin/python "langfuse==4.15.2" \
    && /opt/hermes/.venv/bin/python -c "import langfuse"
# 설치 스크립트가 플랫폼 실행 파일을 놓는다. npm 이 기본으로 막으므로 이 패키지만 허락한다.
# 상류 이미지의 npm prefix 는 PATH 밖이라 플러그인이 찾는 /usr/local/bin 에 링크를 둔다
RUN npm install -g --allow-scripts=@anthropic-ai/claude-code "@anthropic-ai/claude-code@${CLAUDE_CODE_VERSION}" \
    && ln -sf "$(npm config get prefix)/bin/claude" /usr/local/bin/claude \
    && claude --version
RUN install -d -m 0755 /etc/hermes \
    && printf '%s\n' \
      'plugins:' \
      '  entries:' \
      '    claude-subscription-directsdk-experimental:' \
      '      settings:' \
      '        isolate_profile_logins: true' \
      > /etc/hermes/config.yaml
