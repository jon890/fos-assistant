# 에이전트 주인 바꾸기 제거

사용자 결정(2026-12-05): "에이전트 주인을 바꾸는 기능은 현재 단계에서 너무 복잡한 것 같아. 주인을 바꿀 수 없도록 하자."

PR #1288(그룹 공개 에이전트 전용 공간)이 머지된 뒤 `origin/main` 위에서 구현한다. 아래 목록은 #1288 머지 전 main 기준이므로, 구현을 시작할 때 다시 대조한다.

## 동작 기준

- 관리자 수정 API(`PATCH` 관리자 에이전트)는 `ownerEmail` 을 받지 않는다. 지금 주인은 항상 유지된다.
- 공개 범위(`GROUP`, `PRIVATE`)와 사용 여부, 주소, 런타임 수정은 그대로 둔다.
- 에이전트 만들기(`create`)의 `ownerEmail` 은 남긴다. 만들 때 주인을 정하는 것은 주인 바꾸기가 아니다.
- 사용자 정리가 그룹 공개 에이전트를 관리자에게 넘기는 일(`AgentUserPurge.transferGroupAgents`)은 사용자 요청이 아니라 시스템 동작이라 남긴다. 이 경로의 실행 공간 다시 쓰기가 #1288 에서 어떻게 바뀌는지 확인한다. 주인이 실제로 바뀌므로 그쪽 처리는 남긴다. 구현 때 코디네이터에게 알린다.

## 손댈 파일과 지울 경로(머지 전 main 기준)

| 파일 | 할 일 |
| --- | --- |
| `admin/agent/application/dto/AgentUpdateCommand.java` | `ownerEmail` 칸과 Javadoc 삭제 |
| `admin/agent/presentation/AgentAdminDtos.java` | 수정 요청 DTO 의 `ownerEmail` 삭제(생성 요청 DTO 는 유지) |
| `admin/agent/presentation/AgentAdminController.java` | 수정 호출에서 `request.ownerEmail()` 전달 삭제 |
| `admin/agent/application/AgentAdminService.java` | `nextOwner`, `ownerChanges`, `AGENT_HAS_CONNECTIONS` 분기, `rewriteSandboxForOwner` 호출, `previousSandboxOwner` 삭제. `update` 의 잠금 조건은 "PRIVATE 에서 GROUP 으로 바꿀 때" 만 남긴다. `ownerId` 도우미는 `create` 만 쓴다 |
| `agent/application/AgentLifecycleService.java` | `rewriteSandboxForOwner`, `restoreSandbox` 삭제. `AGENT_SANDBOX_UNAVAILABLE` 이 다른 곳에서 쓰이는지 확인 |
| `agent/application/AgentSandboxRelocation.java`(#1288 이 추가) | 주인 바꾸기에만 쓰이면 삭제. 공개 범위 전환의 공간 옮기기에도 쓰이면 남긴다 |
| `shared/error/ErrorCode.java` | `AGENT_HAS_CONNECTIONS` 삭제(다른 사용처가 없을 때). 웹의 `error-message.ts` 매핑도 함께 |
| `connector/connection/**` | 주인 변경 막기만을 위한 코드가 있으면 정리. `DetachTarget` 과 `ConnectorBindingRepository` 는 #1288 변경과 대조 |
| `backend/src/test/**/agent/**` | 주인 바꾸기 테스트(`AgentAdminServiceTest`, `AgentSandboxOwnerTest`, `AgentSandboxRelocationTest` 일부, `AgentLifecycleServiceTest`) 삭제. "ownerEmail 을 보내도 주인이 바뀌지 않는다" 테스트 추가 |
| `web/src/components/agent/agent-admin-panel.tsx`, `agent-admin-section.tsx` | 수정 요청의 `ownerEmail` 전달 삭제 |
| `web/test/browser/admin.spec.ts`, `fixtures.ts` | 수정 요청 본문에서 `ownerEmail` 삭제. 생성 요청은 유지 |
| `web/src/components/admin/agent-form.tsx` | 생성 폼이므로 유지 |

## 고칠 문서와 결정

| 문서 | 고칠 것 |
| --- | --- |
| `docs/adr/ADR-20261203-open-tool-tiers.md` | "주인을 바꿀 수 있고 새 주인의 공간으로 다시 저장한다" 를 대체한다고 적는다. 새 결정(주인을 바꿀 수 없다, 사용자 2026-12-05)을 덧붙인다. 번호가 붙는 새 ADR 이 필요하면 `orch queue reserve --kind` 로 예약한다 |
| `docs/adr/ADR-20261204-connector-binding.md` | "붙은 에이전트는 주인을 바꾸지 못한다" 줄에서 주인 바꾸기 자체가 없어졌다고 정정 |
| `docs/adr/ADR-20261007-connector-owner-attachments.md` | `AGENT_HAS_CONNECTIONS` 근거 줄 정정 |
| `docs/adr/ADR-086-...` | 2026-12-03 개정 줄을 "주인 바꾸기 자체가 없다" 로 갱신 |
| `docs/features/agent/open-agent-tools/{README,spec,design}.md` | REQ5, PR1 의 주인 바꾸기, 설계의 `requireOwnerChangeSafe` 와 Hermes 쓰기 사이 창 설명 삭제. DECISION 표에 새 결정 추가 |
| `docs/features/agent/agent-tools/{spec,design}.md` | REQ7, DECISION9, DECISION14 의 주인 바꾸기 부분을 폐기 표시 |
| `docs/features/connectors/connector/README.md` | 관리자 수정 표의 `AGENT_HAS_CONNECTIONS` 줄 삭제 |
| `docs/features/agent/agent-skill/README.md`, `admin/claude-subscription/{README,design}.md`, `platform/runtime-abstraction/design.md`, `platform/users/README.md` | "주인 변경" 이 관리자 수정 경로를 전제한 곳을 정정. 사용자 정리의 그룹 에이전트 넘기기 서술은 유지 |

이미 적용된 마이그레이션은 고치지 않는다.

## 검증

- 백엔드: 관리자 에이전트 수정, 사용자 정리, 연결 바인딩 대상 테스트를 `orch slot heavy` 로 돌린다.
- 화면: 바꾼 화면의 브라우저 테스트(`admin.spec.ts` 등)를 데스크톱과 모바일로 돌려 PR 본문에 적는다.
- `node scripts/dev/check-local.ts --fast`
- 위험 라벨은 `node scripts/pr/pr-risk-labels.ts` 로 확인한다. 나오면 PR 을 열기 전 독립 verify 를 요청한다.
