# hermes ADR 목록

Hermes 에 설치하는 plugin 과 profile 틀, 커넥터(`hermes/`) 한 층의 코드가 지키는 결정이다.
커리어 플러그인(`connectors/career/`)은 Hermes 에 설치하는 서비스 전용 플러그인이라 그 결정도 여기 둔다. ADR-122 부터 ADR-148 까지는 삭제한 fos-agents 저장소 career-os 에서 번호를 그대로 옮긴 것이다.
여러 모듈에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-064](ADR-064-범용-커넥터는-이-저장소의-hermes-connectors-에-두고-저장소가-유지보수한다.md) | 범용 커넥터는 이 저장소의 `hermes/connectors/` 에 두고 저장소가 유지보수한다 | Accepted. ADR-043 의 plugin 가운데 누구나 쓸 수 있는 것의 자리를 정한다. 운영 값이 있어야 도는 플러그인은 그 서비스의 저장소에 두고 원격 MCP 로 받는다([ADR-20261026 / remote-mcp-plugin](ADR-20261026-remote-mcp-plugin.md)). 디렉터리 자리 `hermes/connectors/` 는 [ADR-20261201 / connectors-root](../../../docs/adr/ADR-20261201-connectors-root.md) 가 루트 `connectors/` 로 대체한다 |
| [ADR-066](ADR-066-gmail-커넥터는-직접-만든-mcp-서버와-gmail-modify-scope-하나로-돌고-휴지통은-서버가-막는다.md) | Gmail 커넥터는 직접 만든 MCP 서버와 `gmail.modify` scope 하나로 돌고 휴지통은 서버가 막는다 | Accepted. 서버와 scope 는 ADR-084 로 부분 대체했다 |
| [ADR-084](ADR-084-gmail-typescript-filters.md) | Gmail 커넥터는 TypeScript 묶음 파일로 실행하고 필터 권한을 따로 받는다 | Accepted. ADR-066 의 서버와 단일 scope 를 대체한다. 실행 파일 커밋과 대조 검사는 [ADR-20261011 / connector-source-build](ADR-20261011-connector-source-build.md) 가 대체한다 |
| [ADR-088](ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-시험으로-확인한다.md) | 대시보드 plugin 은 감싸는 경로의 바꿔 끼우기를 두고, 기대는 Hermes 내부 지점을 계약 시험으로 확인한다 | Accepted. ADR-041 의 plugin 을 기능 모듈로 나누는 경계를 정한다 |
| [ADR-130](ADR-130-면접-연습의-후보자-맥락은-memory-공급자-경계로-읽는다.md) | 면접 연습의 후보자 맥락은 memory 공급자 경계로 읽는다 | Accepted. fos-agents career-os 에서 옮겼다. `backend` 공급자는 career-os ADR-147(옮기지 않음)이 대체한다 |
| [ADR-138](ADR-138-plugin-로컬-실행기는-scripts-원본을-번들해-부르고-작업본-위치는-설정으로-받는다.md) | plugin 로컬 실행기는 scripts 원본을 번들해 부르고 작업본 위치는 설정으로 받는다 | Accepted. fos-agents career-os 에서 옮겼다. 공고·공부 실행기의 실행 폴더와 저장 자리는 ADR-146 이, 작업본 위치의 기본값과 동기화 설정은 ADR-148 이 대체한다 |
| [ADR-142](ADR-142-먼저-살펴보기의-공고-제외-판정은-수집기와-같은-코드가-하고-식별-불가는-보류한다.md) | 먼저 살펴보기의 공고 제외 판정은 수집기와 같은 코드가 하고 식별 불가는 보류한다 | Accepted. fos-agents career-os 에서 옮겼다. 제외 규칙의 저장 자리는 ADR-146 이, 판정을 MCP 도구가 하는 조항은 career-os ADR-147(옮기지 않음)이 대체한다 |
| [ADR-146](ADR-146-커리어-표-데이터는-에이전트-작업-폴더의-sqlite-가-갖는다.md) | 커리어 표 데이터는 에이전트 작업 폴더의 SQLite 가 갖는다 | Accepted. fos-agents career-os 에서 옮겼다 |
| [ADR-148](ADR-148-지원-준비는-비서의-셸-실행-공간에서-하고-작업본-동기화와-노트북-전용-스킬을-두지-않는다.md) | 지원 준비는 비서의 셸 실행 공간에서 하고 작업본 동기화와 노트북 전용 스킬을 두지 않는다 | Accepted. fos-agents career-os 에서 옮겼다 |
| [ADR-20261008 / connector-output-files](ADR-20261008-connector-output-files.md) | 커넥터는 계산할 목록을 그 에이전트 실행 공간에 읽기 전용으로 붙는 파일로 내고, 계산은 스크립트가 한다 | Accepted. ADR-086 의 실행 공간에 커넥터 출력 디렉터리를 더한다 |
| [ADR-20261008 / execute-code-unattended](ADR-20261008-execute-code-unattended.md) | docker 실행 공간을 쓰는 profile 은 API 경로의 `execute_code` 를 승인 없이 컨테이너에서 돌린다 | Accepted. ADR-086 의 실행 공간 설정에 `approvals.unattended_mode` 를 더한다. local 로 되돌릴 때 지우는 경로는 [ADR-20261120 / no-local-shell](../../../docs/adr/ADR-20261120-no-local-shell.md) 로 없어졌다 |
| [ADR-20261008 / tossinvest-connector](ADR-20261008-tossinvest-connector.md) | 토스증권 커넥터는 읽기 도구만 두고, 토큰은 프로세스 메모리에서 한 번에 하나만 다시 받는다 | Accepted. [ADR-20261008 / connector-binding-guards](../../../docs/adr/ADR-20261008-connector-binding-guards.md) 의 두 선언을 쓴다 |
| [ADR-20261009 / naver-blog-overwrite](ADR-20261009-naver-blog-overwrite.md) | 네이버 블로그 임시저장 글 덮어쓰기는 원본 사본을 먼저 남기고, 승인 카드의 지문과 바뀌는 내용을 작업이 다시 대조한다 | Accepted. [ADR-20261009 / naver-blog-primitives](ADR-20261009-naver-blog-primitives.md) 의 읽기 도구 위에 쓰기 도구를 더한다 |
| [ADR-20261009 / naver-blog-primitives](ADR-20261009-naver-blog-primitives.md) | 네이버 블로그 커넥터는 임시저장 글을 읽는 기본 도구를 갖고, 글을 어떻게 쓸지는 모델과 Memory 가 정한다 | Accepted. [ADR-20261007 / naver-blog-connector](../../../docs/adr/ADR-20261007-naver-blog-connector.md) 에 읽기 도구를 더하고, 문체를 비공개 스킬로 둔다는 부분을 Memory 로 바꾼다 |
| [ADR-20261011 / connector-source-build](ADR-20261011-connector-source-build.md) | 커넥터 실행 파일은 소스로 빌드하고 Git 으로 추적하지 않는다 | Accepted. ADR-084 의 실행 파일 커밋과 대조 검사를 부분 대체한다 |
| [ADR-20261011 / content-snapshot-compiler](ADR-20261011-content-snapshot-compiler.md) | 원고 compiler는 별도 private process로 호출한다 | Accepted |
| [ADR-20261012 / bodyless-request-diagnostics](ADR-20261012-bodyless-request-diagnostics.md) | 관리 bootstrap이 요청 진단 writer를 본문 없는 writer로 교체한다 | Accepted, 운영 미연결(2026-10-13). ADR-001의 관리 entrypoint 내부 교체 예외와 일반 writer 계약을 정하고, 운영 연결은 upstream 공식 설정이 생길 때까지 보류한다 |
| [ADR-20261026 / plugin-standard-format](ADR-20261026-plugin-standard-format.md) | 플러그인은 Claude Code·Codex 플러그인 형식을 그대로 읽고, assistant 전용 정보는 `assistant.json` 하나에 덧붙인다 | Accepted. ADR-043 의 선언 파일 이름과 manifest 읽기 규칙을 바꾼다. `assistant.json` 이 없는 플러그인의 기본값은 [ADR-20261101 / plugin-without-assistant-json](ADR-20261101-plugin-without-assistant-json.md) 이 정한다 |
| [ADR-20261026 / remote-mcp-plugin](ADR-20261026-remote-mcp-plugin.md) | 원격 MCP 플러그인은 운영자가 믿은 주소에만 붙고, 사용자의 토큰은 헤더로만 간다 | Accepted. 옮기는 순서의 1, 2, 4단계를 구현했다. 2단계(금융 워크벤치 전환)로 [ADR-20261025 / connector-operator-base-url](archive/ADR-20261025-connector-operator-base-url.md) 을 대체했다 |
| [ADR-20261101 / plugin-without-assistant-json](ADR-20261101-plugin-without-assistant-json.md) | `assistant.json` 이 없는 표준 플러그인도 받고, 그 도구는 모두 호출마다 사람이 승인한다 | Accepted. [ADR-20261026 / plugin-standard-format](ADR-20261026-plugin-standard-format.md) 의 기본값과 원격 MCP ADR 「옮기는 순서」 의 4단계를 정한다. 1단계(카탈로그와 판정)를 구현했다 |
| [ADR-20261103 / connector-vault-key](ADR-20261103-connector-vault-key.md) | 커넥터 보관 파일은 Control Plane KEK 와 다른 key 로 대시보드 plugin 이 암호화한다 | Accepted. ADR-083 의 보관 파일을 평문으로 두던 것을 바꾼다. profile `.env` 사본은 스펙 REQ6, REQ7 의 다음 PR 이 없앤다. 결정 전체를 [ADR-20261202 / connector-secrets](../../../docs/adr/ADR-20261202-connector-secrets.md) 가 대체한다(아직 구현하지 않았다) |
| [ADR-20261118 / web-search-backend](ADR-20261118-web-search-backend.md) | 웹 검색 서비스는 값을 정하지 않고 Hermes 자동 선택을 유지하며 OpenAI 내장 검색은 쓰지 않는다 | Accepted |
| [ADR-20261120 / plugin-agent-skills](ADR-20261120-plugin-agent-skills.md) | 플러그인의 에이전트용 스킬은 붙이기로 설치하고, 실행기가 필요한 스킬은 운영이 셸 env 를 준 profile 에만 둔다 | Accepted. ADR-086 의 비밀 경계를 바꾸지 않고, 그 「감당할 것」 의 커리어 실행 공간을 쓴다. 「실행기는 운영이 붙인다」 는 [ADR-20261201 / plugin-sandbox-mount](ADR-20261201-plugin-sandbox-mount.md) 가 대체한다 |
| [ADR-20261121 / sandbox-default-policy](ADR-20261121-sandbox-default-policy.md) | 실행 공간 정책에 목록 밖 named profile 을 위한 기본 설정을 둔다 | Accepted. 운영이 켜면 목록 밖 named profile 도 공통 Docker 설정으로 격리한다 |
| [ADR-20261201 / plugin-sandbox-mount](ADR-20261201-plugin-sandbox-mount.md) | 대시보드 plugin 이 붙인 플러그인의 설치본을 실행 공간에 읽기 전용으로 붙이고 그 자리를 `CLAUDE_PLUGIN_ROOT` 로 준다 | Accepted. [ADR-20261120 / plugin-agent-skills](ADR-20261120-plugin-agent-skills.md) 의 실행기 부분을 대체한다. 아직 구현하지 않았다 |
| [ADR-20261202 / application-profile-source](ADR-20261202-application-profile-source.md) | 지원서 공통 프로필의 원본은 fos-assistant 기억 하나이고 커리어 저장소에 복제하지 않는다 | Accepted. [ADR-136](archive/ADR-136-지원서-공통-프로필은-fos-assistant-memory에서-서비스-토큰으로-읽는다.md) 의 오래 남길 결정을 지금 코드에 맞춰 옮겼다 |
| [ADR-20261202 / career-context-basis](ADR-20261202-career-context-basis.md) | 공부 추천의 기준 버전은 관심사 문서에서 계산하고, 후보 조회가 문서 본문과 기준 버전을 함께 준다 | Accepted. [ADR-131](archive/ADR-131-후보자-맥락은-backend-문서로-두고-공부-추천-기준-버전을-문서-버전에서-계산한다.md) 의 오래 남길 결정을 지금 코드에 맞춰 옮겼다 |
| [ADR-20261202 / career-exclusion-source](ADR-20261202-career-exclusion-source.md) | 회사 근거와 개인 공고 제외 규칙은 커리어 저장소의 테이블이 원본이고, 제외 규칙은 통째로 바꾼다 | Accepted. [ADR-123](archive/ADR-123-회사-근거와-개인-제외-정책은-backend가-소유한다.md) 의 오래 남길 결정을 지금 코드에 맞춰 옮겼다 |
| [ADR-20261202 / career-query-unit-writes](ADR-20261202-career-query-unit-writes.md) | 커리어 저장소는 필요한 행만 질의로 읽고 바뀐 행만 쓰며, 동시 쓰기의 안전은 저장소 잠금에 둔다 | Accepted. [ADR-122](archive/ADR-122-추천-상태는-질의-단위로-읽고-쓴다.md) 의 오래 남길 결정을 지금 코드에 맞춰 옮겼다 |

## 보관

결정 전체가 대체되거나 퇴역한 ADR 이다. 파일은 `archive/` 에 있다.

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-122](archive/ADR-122-추천-상태는-질의-단위로-읽고-쓴다.md) | 추천 상태는 질의 단위로 읽고 쓴다 | Superseded ([ADR-20261202 / career-query-unit-writes](ADR-20261202-career-query-unit-writes.md)) |
| [ADR-123](archive/ADR-123-회사-근거와-개인-제외-정책은-backend가-소유한다.md) | 회사 근거와 개인 제외 정책은 Backend가 소유한다 | Superseded ([ADR-20261202 / career-exclusion-source](ADR-20261202-career-exclusion-source.md)) |
| [ADR-131](archive/ADR-131-후보자-맥락은-backend-문서로-두고-공부-추천-기준-버전을-문서-버전에서-계산한다.md) | 후보자 맥락은 Backend 문서로 두고 공부 추천 기준 버전을 문서 버전에서 계산한다 | Superseded ([ADR-20261202 / career-context-basis](ADR-20261202-career-context-basis.md)) |
| [ADR-136](archive/ADR-136-지원서-공통-프로필은-fos-assistant-memory에서-서비스-토큰으로-읽는다.md) | 지원서 공통 프로필은 fos-assistant Memory 에서 서비스 토큰으로 읽는다 | Superseded ([ADR-20261202 / application-profile-source](ADR-20261202-application-profile-source.md)) |
| [ADR-139](archive/ADR-139-plugin-의-대화용-스킬과-claude-code-전용-스킬을-디렉터리로-나눈다.md) | plugin 의 대화용 스킬과 Claude Code 전용 스킬을 디렉터리로 나눈다 | Superseded (career-os ADR-147, 옮기지 않음). fos-agents career-os 에서 옮겼다 |
| [ADR-141](archive/ADR-141-일반-에이전트가-읽는-스킬은-plugin-의-agent-skills-에-두고-따로-올린다.md) | 일반 에이전트가 읽는 스킬은 plugin 의 agent-skills 에 두고 따로 올린다 | Superseded ([ADR-20261120 / plugin-agent-skills](ADR-20261120-plugin-agent-skills.md), [ADR-148](ADR-148-지원-준비는-비서의-셸-실행-공간에서-하고-작업본-동기화와-노트북-전용-스킬을-두지-않는다.md)) |
| [ADR-20261025 / connector-operator-base-url](archive/ADR-20261025-connector-operator-base-url.md) | 공개 오픈소스 서비스의 커넥터는 운영자가 띄운 그 서비스의 기준 주소 하나만 운영 값으로 받는다 | Superseded ([ADR-20261026 / remote-mcp-plugin](ADR-20261026-remote-mcp-plugin.md)) |
| [ADR-20261110 / korail-ktx-connector](archive/ADR-20261110-korail-ktx-connector.md) | 코레일 KTX 는 내 브라우저의 코레일 화면을 고정 단계로 눌러 한 번 조회하고, 약관 위험은 사용자가 감수한다 | Retired. 코레일의 매크로 탐지로 플러그인을 제거했다(사용자 결정 2026-11-29) |
