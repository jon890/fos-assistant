# PR1 주인 등급과 기본 켜기 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 기본 도구 목록이 운영 기본값인 설정 | `AgentLifecycleServiceTest`, `AgentAdminServiceTest`, `SpecialistAgentCreatorTest` 의 만들기 뒤 기본 도구 사례 | 만든 뒤 Hermes 쓰기에 기본 도구 전체가 간다. 실행 공간 거절이면 실행 공간 도구만 빠지고 만들기는 성공한다 | 백엔드 H2 통합 테스트, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ2 | `MEMBER` 주인의 비공개 에이전트 | `AgentToolPolicyTest` 의 주인 등급 사례와 `agent-tools.spec.ts` | 주인이 확인 창 없이 다섯 도구를 켜고 끈다. 주인이 아닌 `MEMBER` 는 거절된다 | 백엔드 단위 테스트, 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ3 | `MEMBER` 주인의 비공개 에이전트 | `AgentToolPolicyTest` 의 관리자 등급 거절 사례와 `agent-tools.spec.ts` 의 `MEMBER` 화면 | 남은 관리자 등급은 거절되고 화면에 누를 수 없는 항목과 이유 한 줄이 보인다 | 백엔드 단위 테스트, 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ5 | 셸 계열이 켜진 에이전트, 사진 계열만 켜진 에이전트 | `AgentApiBaseUrlUpdateTest` 의 주인 바꾸기 사례와 `AgentAdminServiceTest` 의 다시 저장 순서 | 거절 없이 주인이 바뀌고 새 주인 키로 실행 공간 쓰기가 간다 | 백엔드 H2 통합 테스트, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ5 | 운영 배포 | 주인을 바꾼 에이전트로 셸 실행 | 새 주인의 작업 폴더가 보이고 옛 주인의 파일은 보이지 않는다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
| REQ8 | 비공개, 그룹 공개, 지운 에이전트와 기존 다시 시도 값 | `AgentPendingToolsetsTest` 의 마이그레이션 사례와 비밀값 요청 스킬 사례 | 비공개 에이전트에만 다섯 도구가 기존 값과 합쳐 들어간다. 비밀값 요청 스킬이 있으면 셸 계열만 빠진다 | 백엔드 H2 통합 테스트, CI 의 MySQL 마이그레이션 | worker | 없음 | PR 전 |
