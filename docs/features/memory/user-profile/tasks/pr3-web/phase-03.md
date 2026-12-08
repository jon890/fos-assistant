# Phase 03. 기억 화면에 프로필로 옮기는 중인 기억의 표시를 달고 문서를 맞춘다

**Execution profile**: standard

## 목표

기억 목록 응답의 `profileMoving` 으로 기억 줄에 표시를 단다.
`whole` 이 참이고 칸이 있으면 "프로필로 옮기는 중, 비서에게 넣지 않음", 거짓이면 칸마다 "호칭은 프로필로 옮기는 중" 처럼 보인다. `whole` 이 참이고 칸이 비었으면 "프로필로 옮기지 못해 비서에게 넣지 않음, 고치면 다시 나눈다" 다.
칸이 있는 표시는 `/settings/profile?confirm=<키>` 링크다.

**범위 외**: 기억 목록의 "늘 아는 것" 묶음 계산은 서버(PR2)가 한다. 화면에는 그 묶음이 없다.

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/memory/user-profile/spec.md`(REQ7, DECISION33, DECISION35), `docs/features/memory/user-profile/design.md` 의 "기억 화면 표시(PR2 서버, PR3 화면)"

- 계약은 `contracts/control-plane/memory.yaml` 의 `ProfileMovingView` 다.
- 기억 줄의 짧은 표시(`web/src/components/memory/memory-meta.tsx`)는 펼치기 단추 안이라 링크를 둘 수 없다. 표시는 `expandable-row.tsx` 에 단추 밖 자리를 더해 그린다. 브라우저 테스트는 `memory.spec.ts` 의 `showStubMemories` 로 목록을 가짜로 준다.

## 작업 항목

### 1. `web/src/components/memory/profile-moving.tsx`

표시와 링크. `memory-item.tsx` 가 `expandable-row.tsx` 의 새 자리(제목 줄 아래, 단추 밖)에 그린다. 칸 이름은 `web/src/lib/user-profile.ts` 의 것을 쓴다.
### 2. 테스트

표시 문구는 phase 1 의 `web/test/unit/user-profile.test.ts` 가 본다. 브라우저 `web/test/browser/memory.spec.ts` 에 세 표시와 링크 이동. 넓은 화면과 모바일.
### 3. 문서

기능 `README.md` 의 상태와 본문, `web/docs/code-architecture.md` 의 화면 목록에 `/settings/profile`.
### 4. 이 계획 폴더를 지운다(머지 전).

## 검증

```bash
cd web && pnpm typecheck && pnpm lint
cd web && node --test test/unit/user-profile.test.ts
cd web && pnpm test:browser memory.spec.ts profile.spec.ts onboarding.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/memory/profile-moving.tsx` | 신규 |
| `web/src/components/memory/expandable-row.tsx` | 수정 |
| `web/src/components/memory/memory-item.tsx` | 수정 |
| `web/test/browser/memory.spec.ts` | 수정 |
| `docs/features/memory/user-profile/README.md` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
