# 에이전트 도구 기본 열기

상태: 일부 구현

covers: `docs/features/agent/open-agent-tools/spec.md`, `docs/features/agent/open-agent-tools/design.md`, `backend/core/src/main/java/com/bifos/assistant/worklog/`, `web/src/app/settings/work-log/`

에이전트가 쓸 수 있는 도구를 기본으로 모두 열고, 위험은 사용자마다 격리된 실행 공간으로 막는 기능이다. 같은 사용자의 에이전트끼리는 파일과 작업 공간을 함께 쓰고 위임으로 일을 넘긴다.
주인 등급과 기본 켜기(PR1), 그룹 공개 에이전트 전용 공간(PR2), 사람이 없는 실행의 셸 허용과 위임 규칙(PR3), 작업 기록(PR5)의 기록 쓰기와 본인 조회가 들어갔다. 돈만 승인(PR4)은 아직이다.
도구 등급과 실행 공간, 작업 기록, 도구로 쓰기의 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 [스펙](spec.md), 모듈 책임과 PR 마다의 구조는 [설계](design.md) 가 갖는다. 등급 표와 저장 규칙은 [`agent-skill`](../agent-skill/flow.md) 의 "에이전트 도구" 가 갖는다.

처음 볼 곳은 이렇다.

- 작업 기록: `backend/core/src/main/java/com/bifos/assistant/worklog/application/WorkLogWriter.java`, 조회는 `backend/core/src/main/java/com/bifos/assistant/worklog/application/WorkLogReads.java`
- 작업 기록 화면: `web/src/app/settings/work-log/`
