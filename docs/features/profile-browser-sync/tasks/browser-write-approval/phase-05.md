# Phase 05. 지금 동작 문서와 ADR 의 구현 표시

**Execution profile**: standard

## 목표

설계의 「함께 고칠 문서」 대로 지금 동작을 적은 문서를 구현에 맞추고, ADR 의 「아직 구현하지 않았다」 표시를 지운다.

**범위 외**: 세 번째 PR 의 LinkedIn 지침과 기능 파일 `profile-browser-sync.md` 의 LinkedIn 절.

## 컨텍스트

**요구사항**: REQ26, REQ27

**근거 문서**: `docs/features/profile-browser-sync/design.md` 의 「함께 고칠 문서」, [rule-53](../../../../code-rules/rule-53.md)

## 의도 메모

- 문서는 지금 동작만 적는다. 「바뀔 예정」 문단은 구현한 만큼 지운다.
- 설계에서 이름 열쇠를 `plan` 에 적는다고 한 문장은 「승인 지문을 확인한 화면에서 다시 얻는다」 로 고친다.

## 작업 항목

### 1. 기능 파일과 그 스펙·설계

- `docs/features/agent-browser.md` 의 「도구」(새 도구, 열기·닫기, 읽기 칸, 고르기와 문단 나눔, 이어 가기), 「사람 몫 자동 멈춤」, 「뒤에 할 것」(고르기 줄 지우기, 배포 뒤 확인 더하기). covers 줄에서 지운 실행기를 뺀다.
- `docs/features/agent-browser/spec.md` 의 REQ3, REQ4, REQ6, DECISION1, DECISION8, DECISION10, DECISION13 과 `docs/features/agent-browser/design.md` 의 「PR1 도구」, 「PR3 화면 묶음 조작」 에 바뀐 결정을 가리키는 줄.

### 2. 정책과 개념 문서

- `docs/features/connector-policy.md` 의 「플러그인 승인」 의 Control Plane 동작 줄과 연속 상한 문장.
- `docs/features/service-concepts/spec.md` DECISION21 에 브라우저 승인 카드 예외.
- `docs/features/mcp.md` 의 브라우저 도구 두 줄.

### 3. ADR 과 설계

- `docs/adr/ADR-20261128-agent-browser.md`, `docs/adr/ADR-080-*.md`, `backend/docs/adr/ADR-040-*.md`, `backend/docs/adr/ADR-20261201-browser-*.md` 의 「아직 구현하지 않았다」 표시를 지운다.
- `docs/features/profile-browser-sync/design.md` 의 이름 열쇠 문장과 「옛 카드는 번호로 찾는다」 문장, 트리와 깨우기 설정을 보는 판정의 자리(`BrowserApprovalWake`), `checkOf` 를 `isCheckTree` 로.
- `docs/adr/INDEX.md`, `backend/docs/adr/INDEX.md` 의 「아직 구현하지 않았다」 표시.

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
| `docs/features/mcp.md` | 수정 |
| `docs/features/profile-browser-sync/design.md` | 수정 |
| `docs/adr/ADR-20261128-agent-browser.md` | 수정 |
| `docs/adr/INDEX.md` | 수정 |
| `backend/docs/adr/INDEX.md` | 수정 |
| `backend/docs/adr/ADR-20261201-browser-write-approval.md` | 수정 |
| `backend/docs/adr/ADR-20261201-browser-approval-wake.md` | 수정 |
