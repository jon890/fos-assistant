# Phase 04. 설정의 「아침 브리핑」 화면과 문서

**Execution profile**: standard

## 목표

설정에 「아침 브리핑」 을 두어 켜짐과 시각을 보고 바꾸게 하고, 브리핑이 바꾼 규칙을 기능 문서와 ADR 에 옮긴 뒤 이 계획서를 지운다.

**범위 외**: 설정 묶음 전체 개편(PR1b 가 「대화」 묶음을 만든다).

## 컨텍스트

**요구사항**: REQ11, REQ12

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「아침 브리핑」 과 「PR 나눔」 의 PR5 행, `docs/adr/ADR-20261130-morning-briefing.md`

- 설정 묶음은 `web/src/components/shell/settings-area.ts` 의 배열 하나다. 지금 「알림」 묶음에 「아침 브리핑」(`/settings/briefing`)을 둔다. PR1b 가 「대화」 묶음으로 옮긴다.
- 화면 본보기는 `web/src/components/agent/agent-proactive-schedule-section.tsx`(읽기, 저장, 오류 글)와 서버 라우트 `web/src/app/api/agents/[code]/proactive-check/schedule/route.ts`(rule-55) 다.
- 웹 알림 종류는 `web/src/lib/notification.ts` 의 `NotificationKind` 다.
- 브라우저 테스트는 `web/test/browser/push-settings.spec.ts` 처럼 `/api/*` 를 route 로 대역한다.

## 작업 항목

### 1. 화면

- `web/src/app/api/briefing/route.ts`(새): `GET`, `PUT` 을 `/api/v1/briefing` 으로 넘긴다.
- `web/src/lib/briefing.ts`(새): 응답 형태와 읽기·저장 함수.
- `web/src/components/settings/briefing-settings.tsx`(새): 「아침 브리핑 받기」 스위치, 시각 입력, 저장 단추, 다음 시각 안내, 「22시부터 7시 사이에 끝난 브리핑은 푸시를 보내지 않아요」 안내.
- `web/src/app/settings/briefing/page.tsx`(새), `settings-area.ts` 에 줄 추가, `notification.ts` 에 `MORNING_BRIEFING`.
- `web/test/browser/briefing-settings.spec.ts`(새, 360px 와 넓은 화면): 켜짐 07:00 으로 보임, 08:30 으로 바꾸면 그 값을 보냄, 끄면 꺼짐으로 보냄.

### 2. 문서

- `docs/features/proactive.md`: 계기 `BRIEFING`, 기본값 예외, 기본 대화에서 도는 것, 읽기 경계와 맡기기, 상한 없음, 결과와 푸시.
- `docs/features/memory.md`: 바로 저장 판정의 조건 5 에서 브리핑 루트를 뺀다.
- `docs/features/attention.md`: 알림 종류 `MORNING_BRIEFING`.
- `backend/docs/data-schema.md`: `task.kind` 의 `BRIEFING` 과 `briefing_owner_user_id`, `proactive_check.trigger_type` 의 `BRIEFING`, `task_run.reason` 의 새 값.
- ADR-080, ADR-083, ADR-20261105 / event-watch 의 결정 바로 아래에 브리핑 예외를 적고, `ADR-20261130-morning-briefing.md` 의 「대체된 부분」 을 구현됨으로 고친다. 고친 뒤 ADR 검사를 돌린다.
- `docs/features/single-chat-ui/design.md` 의 「아침 브리핑」 이 구현과 다르면 고친다.
- 이 계획 폴더 `docs/features/single-chat-ui/tasks/pr5/` 를 지운다.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:browser test/browser/briefing-settings.spec.ts
node --test test/repo/doc-files.test.ts
scripts/dev/check-local.sh --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/briefing/route.ts` | 신규 |
| `web/src/lib/briefing.ts` | 신규 |
| `web/src/components/settings/briefing-settings.tsx` | 신규 |
| `web/src/app/settings/briefing/page.tsx` | 신규 |
| `web/src/components/shell/settings-area.ts` | 수정 |
| `web/src/lib/notification.ts` | 수정 |
| `web/test/browser/briefing-settings.spec.ts` | 신규 |
| `docs/features/proactive.md` | 수정 |
| `docs/features/memory.md` | 수정 |
| `docs/features/attention.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/adr/ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md` | 수정 |
| `docs/adr/ADR-083-커넥터는-사용자가-한-번-연결하고-자기-에이전트에-여럿-붙여-그-에이전트가-도구를-직접-부른다.md` | 수정 |
| `docs/adr/ADR-20261105-event-watch.md` | 수정 |
| `docs/adr/ADR-20261130-morning-briefing.md` | 수정 |
