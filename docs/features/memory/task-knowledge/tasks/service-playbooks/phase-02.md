# Phase 02. 관리자 파일 화면과 기억 화면 연결

**Execution profile**: standard

## 목표

관리자 파일 화면과 기억 화면 연결를 완료한다.

**범위 외**: 공용 제안, 정리 후보와 운영 배포.

## 컨텍스트

**요구사항**: REQ4, REQ9, REQ13

**근거 문서**: `docs/features/memory/task-knowledge/spec.md`, `docs/features/memory/task-knowledge/design.md`

## 의도 메모

- 사용 기록과 편집 이력의 갱신 경로를 분리한다.

## 작업 항목

### 1. 웹 관리자 패키지에 사이트와 파일 목록, 원문 편집, 이력과 되돌리기를 만든다. 충돌하면 현재 본문과 작성 중인 글을 함께 보이고 확인 뒤 다시 저장할 수 있다.
### 2. 기억 화면은 공용 파일과 이력을 읽는다. 개인 요령의 수정과 삭제는 기존 화면을 쓴다. 품질 화면은 주별 변경일을 보인다.
### 3. 관리자 파일 편집과 기억 브라우저 테스트를 데스크톱과 모바일로 돌린다. 원문 저장, 충돌, 이력, 되돌리기, 일반 사용자 읽기를 확인한다.

## 검증

```bash
orch slot heavy -- pnpm --dir web test:browser admin-task-knowledge.spec.ts admin-area.spec.ts admin-quality.spec.ts memory-capture.spec.ts
orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `web/src/**` | 신규/수정 |
| `web/packages/admin/**` | 신규/수정 |
| `web/test/browser/memory-capture.spec.ts` | 수정 |
| `web/test/browser/admin-quality.spec.ts` | 수정 |
| `docs/features/admin/**` | 신규/수정 |
| `web/test/browser/admin-task-knowledge.spec.ts` | 신규 |
| `web/test/browser/admin-area.spec.ts` | 수정 |
