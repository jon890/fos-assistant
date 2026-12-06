# 에이전트 도구와 실행 공간

상태: 설계까지

에이전트가 셸, 파일, 코드 실행을 사용자별 격리된 실행 공간에서 쓰는 기능이다.

covers: `hermes/plugins/dashboard-profile-api/sandbox.py`, `hermes/plugins/dashboard-profile-api/sandbox_approvals.py`, `hermes/plugins/dashboard-profile-api/toolconfig.py`, `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentSandboxSweep.java`

지금 도구 등급과 도구 저장의 흐름은 [`agent-skill.md`](../agent-skill/README.md) 의 「에이전트 도구」 가 갖는다.
셸을 모든 에이전트의 기본으로 켜는 변경은 [스펙](spec.md) 이 갖는다. 남은 PR3~PR5 는 [에이전트 도구 기본 열기 스펙](../open-agent-tools/spec.md)이 넘겨받았고, 셸 계열을 주인 등급으로 내리고 모든 에이전트에 기본으로 켜는 부분은 그 기능의 PR1 로 들어갔다.
