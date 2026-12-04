# Phase 05. 문서와 품질 묶음

**Execution profile**: standard

## 목표

켠 동작을 기능 README, 설계, 스펙의 새 사용자 결정, 함께 고치는 문서, ADR-20261121 / delegate-wait 의 부분 대체에 적고, 품질 묶음 `multi-task-card` 에 스펙 REQ1 의 세 문장을 문항으로 더한다.

**범위 외**: 화면(PR2)과 브라우저 차례(PR3)의 문서.

## 컨텍스트

**요구사항**: REQ1

**근거 문서**: `docs/features/agent/multi-task-card/design.md` 의 "함께 고치는 문서", "결정"

- 함께 고치는 문서 표의 PR1 행 가운데 앞 단계가 고치지 않은 것만 고친다. 각 문서에서 `multi-task-card` 를 이미 가리키는지 먼저 본다.
- 함께 진행 중인 넘기기 고침(브랜치 `jon890/handoff-stop-target`, #1282)이 `docs/features/browser/in-chat-login/README.md`, `docs/features/chat/mobile-default-chat/design.md`, 이 기능의 `design.md` 를 고친다. 그 파일은 필요한 줄만 짧게 고쳐 충돌을 줄인다.
- 묶음 파일 형식은 `docs/features/admin/agent-quality/design.md` 의 "묶음 파일" 이 갖는다.

## 의도 메모

- ADR-20261121 / delegate-wait 은 본문을 고치지 않고 개정 줄로 "맡긴 답은 일 단위로 기다린다" 를 적어 이 설계를 가리킨다(rule-53).
- 묶음 문항은 평가 사용자의 위임 대상(`{otherAgentName}`)에 맡기는 말로 써서, 맡길 에이전트가 없으면 건너뛴다.

## 작업 항목

### 1. 기능 문서

- `spec.md` 결정 표에 DECISION31(사용자 2026-12-04): `/` 스킬로 맡긴 일의 카드는 그 스킬 질문 메시지 바로 아래에 붙고, 진행 중인 카드가 화면 밖이면 대화 끝에도 보인다.
- `design.md`: 머리말에 PR1-5 구현을 적고, "카드 응답" 의 `/` 스킬 카드 자리 문장을 DECISION31 로 바꾸고, 결정 표의 delegate-wait 부분 대체 행을 적었다로 고친다.
- `README.md`: 일을 만드는 길이 켜졌다는 지금 동작으로 고친다. `상태:` 줄을 바꾸면 `node scripts/docs/move-features.ts` 를 돌린다.

### 2. ADR 과 함께 고치는 문서

- `backend/docs/adr/ADR-20261121-delegate-wait.md` 에 부분 대체 개정 줄, `backend/docs/adr/INDEX.md` 나 목록에 대체 표시가 필요하면 함께.
- `docs/features/agent/agent-skill/README.md` 의 "다른 에이전트에게 맡기기" 도구 표에 `agent_delegate_steps` 와 새 인자.
- `docs/features/browser/in-chat-login/README.md` 의 하위 작업 로그인 끝, `hermes/plugins/fos-ctx/README.md` 와 `hermes/docs/contract/delegation.md` 의 맡긴 답 기다림 문장 가운데 아직 옛 동작을 적은 줄.

### 3. 품질 묶음

`backend/src/main/resources/quality/bundles/multi-task-card.json` 에 문항 셋을 더한다. 결과가 하나로 모이는 일은 `agent_delegate_steps` 를 부르고(`tools`), 독립된 두 일은 `agent_delegate` 를 부르고 `agent_delegate_steps` 를 부르지 않는다(`noTools`).

### 4. 이 phase 를 검증하는 테스트

`backend/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` 가 바뀐 묶음 파일을 읽는다. 문서 검사는 `test/repo/doc-files.test.ts` 와 `check-local --fast` 가 본다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*EvalBundlesTest'
node --test test/repo/doc-files.test.ts
HEAVY_SLOTS=2 orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/agent/multi-task-card/spec.md` | 수정 |
| `docs/features/agent/multi-task-card/design.md` | 수정 |
| `docs/features/agent/multi-task-card/README.md` | 수정 |
| `docs/features/agent/README.md` | 수정 |
| `docs/features/agent/agent-skill/README.md` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `backend/docs/adr/ADR-20261121-delegate-wait.md` | 수정 |
| `backend/docs/adr/INDEX.md` | 수정 |
| `hermes/plugins/fos-ctx/README.md` | 수정 |
| `hermes/docs/contract/delegation.md` | 수정 |
| `backend/src/main/resources/quality/bundles/multi-task-card.json` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` | 수정 |
