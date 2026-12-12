# Phase 04. 웹 연결, 품질 묶음, 문서

**Execution profile**: standard

## 목표

옛 웹이 새 단계를 그리지 못하는 일이 없게 웹의 단계 타입과 응답 검사를 맞추고, 품질 묶음 문항과 기능 문서를 고친다.

**범위 외**: 접힌 줄의 글과 사이트 거부 카드 모양(PR11b).

## 컨텍스트

**요구사항**: REQ37, REQ38

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR11 나눔과 다른 문서"

## 작업 항목

### 1. 품질 묶음과 문서

`in-chat-login` 묶음에 문항, 기능 README 와 flow.md 에 접는 카드와 사이트 거부 카드.

웹의 단계 타입과 응답 검사, 새 단계의 작은 연결은 계약과 함께 바뀌어야 웹 빌드의 계약 칸 검사가 통과하므로 phase 1 에서 했다.

## 검증

```bash
cd web && node --test test/unit/handoff-login.test.ts test/node/handoff-login-route.test.ts
pnpm --dir web test:browser login-screen-script.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/quality/bundles/in-chat-login.json` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `docs/features/browser/in-chat-login/flow.md` | 수정 |
