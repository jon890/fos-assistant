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

기능 README 와 flow.md 에 접는 카드와 사이트 거부 카드, 설계에 알림 줄이 모델 입력에 들어가지 않는다는 확인 결과와 새 까닭 코드. 품질 묶음 문항은 더하지 않는다. 접기와 사이트 거부는 실제 사이트 계정과 Control Plane 의 카드에서만 보이고 알림 줄은 모델 입력에 들어가지 않아, 평가 전용 사용자의 대화로 볼 수 없다. README 의 "배포 뒤 확인" 에 사람 계정 확인을 둔다.

구현하며 웹의 접힌 줄 글을 설계 표에 맞추고, 저장 목록 기록에 새 까닭 두 개의 글을 더한다.

웹의 단계 타입과 응답 검사, 새 단계의 작은 연결은 계약과 함께 바뀌어야 웹 빌드의 계약 칸 검사가 통과하므로 phase 1 에서 했다.

## 검증

```bash
cd web && node --test test/unit/handoff-login.test.ts test/unit/saved-logins.test.ts test/node/handoff-login-route.test.ts
pnpm --dir web test:browser login-card.spec.ts saved-logins.spec.ts login-screen-script.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 |
| `docs/features/browser/in-chat-login/flow.md` | 수정 |
| `web/src/lib/handoff-login.ts` | 수정 |
| `web/src/lib/saved-logins.ts` | 수정 |
| `web/test/unit/handoff-login.test.ts` | 수정 |
| `web/test/unit/saved-logins.test.ts` | 수정 |
