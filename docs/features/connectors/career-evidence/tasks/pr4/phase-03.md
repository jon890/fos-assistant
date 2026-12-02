# Phase 03. 연결 완료 안내의 시작 단추와 셸 안내

**Execution profile**: standard

## 목표

연결 완료 안내가 플러그인이 고른 시작 사례의 제목으로 단추를 그리고, 셸이 필요한 플러그인의 전문 에이전트에 셸이 켜졌으면 셸 경고를, 스킬이 빠졌으면 기능 제한을 알린다.

**범위 외**: Control Plane 응답(phase 02).

## 컨텍스트

**요구사항**: REQ12, REQ13

**근거 문서**: `docs/features/connectors/career-evidence/design.md` 의 "전문 에이전트의 셸", "시작 단추", 스펙 DECISION38, DECISION39

- 안내는 `web/src/components/connector/connector-connected-notice.tsx`(붙인 줄 `AttachedLine`)와 만들기 제안의 결과 `web/src/components/agent/specialist-agent-offer.tsx` 가 그린다. 판정은 `web/src/lib/connector-onboarding.ts` 가 갖는다. 안내는 `web/src/components/connector/connector-connection-panel.tsx` 가 연결 요약(`connector`)과 내 연결(`connection.bindings`)로 띄운다.
- 응답 칸은 `web/src/lib/connection-route.ts` 의 `safeSummary`, `safeBindings` 가 골라 옮기고, 타입은 `web/src/lib/connection.ts` 의 `ConnectorSummary`, `BoundAgent` 다.
- 사용 사례 탭의 "시작하기" 는 `sessionStorage` 의 `USE_CASE_PROMPT_KEY` 에 글을 넣고 `/` 로 간다(`web/src/components/use-cases/use-case-list.tsx`). 기본 대화가 `use-use-case-handoff.ts` 로 꺼내 보낸다.
- 빠진 스킬 문구는 `web/src/lib/skipped-skill.ts` 의 `skippedSkillMessages`, 에이전트 도구 상태는 `fetchAgentTools(code, false)`(`web/src/lib/agent-api.ts`)의 `toolsets[].enabled` 다. 셸 경고 문구는 도구 확인 창의 터미널 설명(`agent-tools-section.tsx` 의 `confirmationDescription("terminal")`)과 연결 위험 문구(`CONNECTION_RISK_MESSAGE`)다. 둘을 `web/src/lib/agent-connection.ts` 로 옮겨 도구 확인 창과 새 안내가 같은 상수를 쓴다. 전문 에이전트에는 연결이 늘 붙어 있으므로 둘 다 보인다.

## 의도 메모

- 단추는 붙은 바인딩의 안내가 "바로 쓸 수 있어요"(`READY`, 재시작 대기 없음, 반영 실패 없음)이고 실행 공간 까닭(`sandbox_unregistered`, `sandbox_env_missing`, `terminal_off`)으로 빠진 스킬이 없을 때만 누를 수 있다. 보이는 동안 계속 그린다(DECISION38).
- 도구 상태는 셸이 필요한 플러그인(`needsShell`)의 안내에서만 읽는다. 읽지 못하면 경고와 셸 없음 안내를 모두 내지 않고 빠진 스킬 문구만 보인다.

## 작업 항목

### 1. `web/src/lib/connection.ts`, `web/src/lib/connection-route.ts`

`BoundAgent` 에 `skippedSkills?: SkippedSkill[]`, `ConnectorSummary` 에 `startUseCase?: { title: string; prompt: string } | null` 와 `needsShell?: boolean` 을 더한다. `safeBindings` 는 옛 응답을 빈 목록으로, `safeSummary` 는 제목이나 글이 빈 시작 사례를 null 로 옮긴다.

### 2. `web/src/lib/connector-onboarding.ts`

- `startReady(binding): boolean`: 위 의도 메모의 조건.
- `specialistLimits({ skipped, terminalOn }): { shellWarning: boolean; messages: string[] }`: `terminalOn` 이 참이면 셸 경고, 빠진 스킬이 있고 `terminalOn` 이 거짓이면 "이 에이전트에는 셸이 없어 일부 기능을 쓸 수 없어요", 켜졌는데 빠졌으면 `skippedSkillMessages` 문구들(겹친 문구는 한 번), `terminalOn` 이 null(모름)이면 빠진 스킬 문구만.

### 3. `web/src/components/connector/specialist-start.tsx`(신규)

붙은 전문 에이전트 하나의 셸 안내와 시작 단추를 그린다. 입력은 에이전트 번호, 바인딩 상태, `startUseCase`, `needsShell`. `needsShell` 이면 `fetchAgentTools` 로 `terminal` 이 켜졌는지 읽는다. 단추는 `startReady` 가 거짓이면 `disabled` 이고, 누르면 `USE_CASE_PROMPT_KEY` 에 글을 넣고 `/` 로 간다.

### 3-1. 셸 경고 문구 옮기기

`agent-tools-section.tsx` 의 터미널 확인 설명과 `CONNECTION_RISK_MESSAGE` 를 `web/src/lib/agent-connection.ts` 의 export 상수로 옮기고 두 화면이 그것을 쓴다.

### 4. 안내에 끼우기

`ConnectorConnectedNotice` 가 `startUseCase`, `needsShell` 을 받아 `AttachedLine`(붙였어요, 쓰고 있어요, 다시 만들기 결과)에, `SpecialistAgentOffer` 가 만든 결과에 `SpecialistStart` 를 둔다(`SpecialistAgentOffer` props 에 `startUseCase`, `needsShell` 을 더하고, 바인딩은 `bindings.find(...) ?? created.connection` 으로 고른다). `connector-connection-panel.tsx` 가 `connector?.startUseCase`, `connector?.needsShell` 을 넘긴다.

### 5. 테스트

- `web/test/unit/connector-onboarding.test.ts`: `startReady`(준비 전, 재시작 대기, 반영 실패, 실행 공간 까닭으로 빠진 스킬, 이름 겹침만 빠진 스킬은 누를 수 있음), `specialistLimits`(셸 켜짐 경고, 셸 꺼짐 안내, 켜졌는데 `sandbox_env_missing`, 모름).
- `web/test/node/connector-catalog-route.test.ts`: 시작 사례, `needsShell`, 카탈로그와 내 연결 응답 바인딩의 `skippedSkills` 를 옮기고 옛 응답은 null, 거짓, 빈 목록이다.
- `web/test/browser/connector-onboarding.spec.ts`: 붙인 안내에 시작 단추가 준비 전에 비활성이고 준비되면 눌러 기본 대화 입력으로 글이 가며, 셸이 켜진 전문 에이전트에 경고, 셸이 꺼지고 스킬이 빠졌으면 셸 없음 안내가 보이는지 본다. 단추 연결로 돌아온 경우(자동 만들기 결과 없음, 막 연결함)도 같은 안내가 보이는지, 시작 사례가 없으면 단추가 없는지 본다. 검사용 플러그인(`demo-notes`)에는 시작 사례와 `sandbox_env` 가 없으므로 기존 테스트처럼 `route.fetch()` 로 받은 연결 요약, 내 연결의 `bindings[].skippedSkills`, `/api/agents/{code}/tools` 응답을 고쳐 돌려준다.

### 6. 품질 묶음

`backend/src/main/resources/quality/bundles/career-evidence.json` 에 시작 단추의 글을 그대로 보낸 문항(`start-button`)을 더한다. 시작 단계 질문(찾는 직무, 회사, 근거)을 묻는지 본다.

## 검증

```bash
cd web && pnpm typecheck && pnpm lint && node --test test/unit/connector-onboarding.test.ts test/node/connector-catalog-route.test.ts
cd web && pnpm test:browser connector-onboarding
cd backend && ./gradlew test --tests 'com.bifos.assistant.quality.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/connection.ts` | 수정 |
| `web/src/lib/connection-route.ts` | 수정 |
| `web/src/lib/connection-start.ts` | 신규 (시작 사례와 빠진 스킬 파싱, `connection-route.ts` 의 길이 상한 400줄) |
| `web/test/node/agent-connection-route.test.ts` | 수정 (의존 지도) |
| `web/test/node/connector-action-route.test.ts` | 수정 (의존 지도) |
| `web/test/node/connector-oauth-route.test.ts` | 수정 (의존 지도) |
| `web/test/node/connector-tools.test.ts` | 수정 (의존 지도) |
| `web/test/node/financial-limits-route.test.ts` | 수정 (의존 지도) |
| `web/src/lib/connector-onboarding.ts` | 수정 |
| `web/src/components/connector/specialist-start.tsx` | 신규 |
| `web/src/components/connector/connector-connected-notice.tsx` | 수정 |
| `web/src/components/connector/connector-connection-panel.tsx` | 수정 |
| `web/src/components/agent/specialist-agent-offer.tsx` | 수정 |
| `web/src/components/agent/agent-tools-section.tsx` | 수정 (경고 문구를 공용 상수로) |
| `web/src/lib/agent-connection.ts` | 수정 |
| `web/test/unit/connector-onboarding.test.ts` | 수정 |
| `web/test/node/connector-catalog-route.test.ts` | 수정 |
| `web/test/browser/connector-onboarding.spec.ts` | 수정 |
| `backend/src/main/resources/quality/bundles/career-evidence.json` | 수정 |
| `docs/features/connectors/connector/README.md` | 수정 (화면의 셸 안내와 시작 단추) |
| `docs/features/connectors/career-evidence/README.md` | 수정 (지금 동작) |
