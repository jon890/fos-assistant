# 에이전트 도구와 실행 공간

상태: 설계까지

에이전트가 셸, 파일, 코드 실행을 사용자별 격리된 실행 공간에서 쓰는 기능이다.

covers: `hermes/plugins/dashboard-profile-api/sandbox.py`, `hermes/plugins/dashboard-profile-api/sandbox_approvals.py`, `hermes/plugins/dashboard-profile-api/toolconfig.py`, `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentSandboxSweep.java`

지금 도구 등급과 도구 저장의 흐름은 [`agent-skill.md`](../agent-skill/flow.md) 의 "에이전트 도구" 가 갖는다.
셸을 모든 에이전트의 기본으로 켜는 변경은 [스펙](spec.md) 이 갖는다. 남은 PR3~PR5 는 [에이전트 도구 기본 열기 스펙](../open-agent-tools/spec.md)이 넘겨받았고, 셸 계열을 주인 등급으로 내리고 모든 에이전트에 기본으로 켜는 부분은 그 기능의 PR1 로 들어갔다.

## 사람이 없는 실행

먼저 살펴보기, 매일 깨우기, 사건 실행은 에이전트에 켜진 셸, 프로세스, 파일, 코드 실행 도구를 쓸 수 있다. 이 도구는 profile 에 설정된 Docker 실행 공간에서 돌며, 실행 공간이 없는 profile 에서는 꺼진다.

맡긴 하위 작업은 맡은 에이전트의 profile 로 실행된다. 맡은 에이전트에 셸과 실행 공간이 있으면 그 공간에서 셸을 쓸 수 있다. 바깥 쓰기와 결제는 실행 계기에 따른 제한과 승인 규칙을 따르고, 셸 호출은 작업 기록에 남는다.

이 동작은 2026-12-03 에 정했고 사용자가 2026-12-17 에 다시 확인했다. [사람이 없는 실행의 도구 결정](../../../adr/ADR-20261203-unattended-tools.md)
