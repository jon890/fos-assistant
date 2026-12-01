# Phase 05. 지금 동작 문서 맞추기

**Execution profile**: standard

## 목표

설계의 「함께 고칠 문서」 를 구현한 동작으로 고치고, 이 계획 폴더를 지운다.

**범위 외**: 세 번째 PR 의 기능 파일 LinkedIn 절.

## 컨텍스트

**요구사항**: REQ26, REQ27

**근거 문서**: `docs/features/profile-browser-sync/design.md` 의 「함께 고칠 문서」, rule-53

## 작업 항목

### 1. 기능 파일

`docs/features/agent-browser.md` 의 「도구」, 「사람 몫 자동 멈춤」, 「뒤에 할 것」. `docs/features/agent-browser/spec.md` 의 REQ3, REQ4, REQ6, DECISION1, DECISION8, DECISION10, DECISION13 과 `docs/features/agent-browser/design.md` 의 「PR1 도구」, 「PR3 화면 묶음 조작」 에 이 PR 이 바꾼 부분을 적는다.

### 2. 정책 문서

phase 04 를 했을 때만: `docs/features/connector-policy.md` 의 Control Plane 동작 줄과 연속 상한 문장, `docs/features/service-concepts/spec.md` DECISION21 의 브라우저 승인 카드 예외, 클래스 주석의 「알림 줄로만 남는다」(`ControlPlaneApprovals`, `ConnectorActionDetails`, `ControlPlaneActions`, `BrowserPageActRunner`).

### 3. 계획 폴더

이 계획 폴더 `docs/features/profile-browser-sync/tasks/browser-act/` 를 지운다.

## 검증

```bash
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/agent-browser.md` | 수정 |
| `docs/features/agent-browser/spec.md` | 수정 |
| `docs/features/agent-browser/design.md` | 수정 |
| `docs/features/connector-policy.md` | 수정 |
| `docs/features/service-concepts/spec.md` | 수정 |
