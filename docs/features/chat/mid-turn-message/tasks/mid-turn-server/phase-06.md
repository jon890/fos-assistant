# Phase 06. 테스트 대역과 품질 묶음, 결정 기록과 문서 개정

**Execution profile**: standard

## 목표

**테스트 대역과 품질 묶음**

Control Plane 테스트 대역과 E2E 가짜 Hermes 가 판정 profile 실행에 정한 결과를 내고, 품질 묶음 `mid-turn-message` 에 맡긴 일 세 문항을 둔다. 묶음 형식에 차례 칸 `afterAnswer` 와 `requires` 의 기능 설정 종류를 더한다.

**범위 외**: 브라우저 테스트(화면 PR).

**결정 기록과 문서 개정, 계획서 정리**

설계 "문서 개정" 표를 서버 PR 에서 반영하고 운영 확인 항목(REQ11)의 근거 문서를 맞춘다. 끝에 이 계획 폴더를 지운다.

**범위 외**: 바로 올리는 말풍선 문서(화면 PR).

## 컨텍스트

**테스트 대역과 품질 묶음**

**요구사항**: REQ7, REQ10

**근거 문서**: `docs/features/chat/mid-turn-message/design.md` 의 "검증 전략", "품질 묶음", `docs/features/admin/agent-quality/design.md` 의 "묶음 파일"

- `backend/core/src/testFixtures/java/com/bifos/assistant/hermes/StubHermesRunsClient.java` 는 steer 결과와 `pending_steer` 를 낸다.
- `test/e2e/fake-hermes/run-routes.ts`, `run-input.ts` 는 steer 검사 입력으로 연 실행만 steer 를 받는다. 판정 profile 실행에는 새 글 끝의 테스트 표식(`[[judge:steer]]`, `[[judge:new]]`, `[[judge:stop]]`, `[[judge:stop+]]`, `[[judge:fail]]`)에 따라 결과 JSON 을 내고 표식이 없으면 `new` 를 낸다. 대시보드 가짜는 `kind: judge` 생성과 준비 확인을 받는다(`test/e2e/fake-hermes/dashboard.ts`).
- E2E 와 브라우저 테스트 서버는 기능 설정을 끈 채 뜬다(`test/e2e/run.ts`, `web/test/browser/fixtures.ts`). 지금 이전 steer 설정을 켜는 값을 지우고 E2E steer 시나리오는 phase 01 의 테스트 지원 경로로 그 사용자만 켠다.
- 품질 묶음: `backend/core/src/main/resources/quality/bundles/`, 형식 `quality/domain/EvalBundle.java`, 읽기 `quality/application/EvalBundles.java`, 실행기, `EvalBundlesTest`.

**결정 기록과 문서 개정, 계획서 정리**

**요구사항**: REQ11

**근거 문서**: `docs/features/chat/mid-turn-message/design.md` 의 "문서 개정", "결정 기록 연결", "운영 확인과 켜기", `docs/adr/INDEX.md` 의 작성 규칙

**테스트 예외**: 문서만 바꾼다. 문서 구조 검사(`test/repo/*.test.ts`)와 빠른 로컬 검사가 형식을 본다.

## 작업 항목

### 테스트 대역과 품질 묶음

#### 1. `StubHermesRunsClient`

판정 profile 대상 실행에 정한 JSON, 오류, 시간 초과를 낼 수 있게 한다. phase 02, 05 의 테스트가 쓴다(이미 쓰고 있으면 여기서 정리만).

#### 2. E2E 가짜 Hermes 와 기동 값

위 표식과 판정 profile 생성, 준비 확인. steer 설정 값을 지운다.

#### 3. 묶음 형식

차례 칸 `afterAnswer`(참이면 앞 답만 끝나면 보내고 맡긴 일을 기다리지 않음), 둘째 차례를 보낼 때 그 대화에 끝나지 않은 카드가 없으면 "건너뜀". `requires` 에 `{"setting": "chat.mid-turn"}` 을 받아 그 평가 사용자에게 기능이 꺼졌으면 "건너뜀".

#### 4. 묶음 `mid-turn-message.json`

설계 "품질 묶음" 표의 세 문항.

#### 5. 테스트

`EvalBundlesTest` 형식 검사, `EvalRunnerTest`(`afterAnswer`, 끝난 카드면 건너뜀, 설정 꺼짐이면 건너뜀), E2E steer 시나리오(`test/e2e/scenarios/chat-steer.ts`)와 브라우저 테스트(`web/test/browser/chat-steer.spec.ts`)를 테스트 지원 경로로 그 사용자만 켜고 판단 표식을 쓰게 옮긴다. 브라우저 테스트는 로컬에서 데스크톱과 모바일로 돌린다.

### 결정 기록과 문서 개정, 계획서 정리

#### 1. 새 ADR `docs/adr/ADR-20261207-mid-turn-intent.md`(공통 층)

`orch queue reserve --kind adr` 는 이 저장소 설정(`adr.dirs`)이 비어 거절한다. ADR 은 날짜와 슬러그 이름이라 `docs/adr/INDEX.md` 규칙대로 직접 만든다.

"답 중 글의 의도는 Control Plane 이 판정 전용 profile 로 부른 모델이 정하고, 코드는 판단할 글과 중지의 실행, 애매하면 넣기만 정한다". 기각한 대안(비서에게만 맡김, 규칙 기반 분류, 판단 없이 모두 넣기), ADR-002 와의 관계(판정 profile 을 함께 써도 session 을 판단마다 새로 만들고 지움), run-steer 의 운영 결정과 "대기 줄이 비어 있을 때만" 조건 대체. `docs/adr/INDEX.md` 목록에 넣는다.

#### 2. 개정

- `docs/adr/ADR-20261116-run-steer.md` 의 "운영 결정 대체 (2026-11-21)" 아래 대체 줄.
- `docs/features/chat/chat/README.md` 의 "응답 중 대기열", "응답 중에 보낼 때", "도는 실행에 끼워 넣기".
- `docs/features/chat/chat/design.md` 맨 위 대체 줄.
- `docs/features/agent/delegated-ask/design.md` 의 "비서 쪽에 보이는 것".
- `hermes/docs/contract/runs-api.md` 의 steer 절(v0.23.5 다시 읽은 결과와 설정 이름).
- `backend/docs/data-schema.md` 의 `chat_message.steer_state`, `sent_parts.line`, 대기 줄 칸과 버전 3, `agent_execution.login_judge` 의 넓힌 뜻과 에이전트 없는 판단 줄, `execution_event` 새 종류.
- `docs/features/chat/mid-turn-message/design.md` 의 "판단 호출" 표에 판정 profile 을 저장하지 않는 `Agent` 값으로 기존 길에 태운 구현 방식과, "맡긴 일 하나 그만두기" 에 포트 구현체가 `DelegatedTaskStop` 인 까닭.
- `docs/features/chat/mid-turn-message/README.md` 의 상태와 구현 범위, `node scripts/docs/move-features.ts`.

#### 3. 계획 폴더 지우기

`docs/features/chat/mid-turn-message/tasks/` 를 지운다. 오래 남을 것은 위 문서로 옮겼는지 먼저 본다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*EvalBundles*' --tests '*EvalRunner*'
orch slot heavy -- pnpm --dir web test:browser chat-steer.spec.ts
pnpm --dir test/e2e exec tsc --noEmit -p .
```

```bash
node scripts/dev/check-local.ts --fast
node --test test/repo/adr-index.test.ts test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/testFixtures/java/com/bifos/assistant/hermes/StubHermesRunsClient.java` | 수정 |
| `test/e2e/fake-hermes/run-routes.ts` | 수정 |
| `test/e2e/fake-hermes/dashboard.ts` | 수정 |
| `test/e2e/run.ts` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/domain/EvalBundle.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalBundles.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalRunnerTest.java` | 수정 |
| `test/e2e/scenarios/chat-steer.ts` | 수정 |
| `test/e2e/fake-hermes/run-input.ts` | 수정 |
| `web/test/browser/fixtures.ts` | 수정 |
| `web/test/browser/chat-steer.spec.ts` | 수정 |
| `docs/features/chat/mid-turn-message/design.md` | 수정 |
| `backend/core/src/main/resources/quality/bundles/mid-turn-message.json` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` | 수정 |

| `docs/adr/ADR-20261207-mid-turn-intent.md` | 신규 |
| `docs/adr/INDEX.md` | 수정 |
| `docs/adr/ADR-20261116-run-steer.md` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
| `docs/features/chat/chat/design.md` | 수정 |
| `docs/features/agent/delegated-ask/design.md` | 수정 |
| `hermes/docs/contract/runs-api.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/chat/mid-turn-message/README.md` | 수정 |
