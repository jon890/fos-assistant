# Phase 02. 문서를 지금 동작에 맞춘다

**Execution profile**: standard

## 목표

브리핑 배당 줄의 지금 동작을 책임 문서에 적고 기능 상태를 구현됨으로 바꾼다.

**범위 외**: 코드 변경(phase 01).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/connectors/tossinvest-transactions/design.md` 의 "문서와 ADR" 표

- `docs/features/connectors/tossinvest-connector/README.md` 의 도구 표 `get_briefing_lines` 행(호출하는 경로)과 "브리핑 줄" 절이 줄 모양과 시간 예산을 갖는다.
- `docs/features/proactive/briefing-lines/README.md` 가 토스증권이 내는 줄을 한 줄로 적는다.
- `docs/features/connectors/tossinvest-transactions/README.md` 의 `상태:` 줄과 "지금 동작" 이 REQ7 을 아직 없다고 적는다. 상태를 바꾸면 `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.

## 의도 메모

- 줄의 모양과 예산은 개발 문서 한 곳에 적고, 기능 README 와 브리핑 줄 README 는 그곳을 가리킨다.

## 작업 항목

### 1. `docs/features/connectors/tossinvest-connector/README.md`

도구 표의 `get_briefing_lines` 행에 `GET /api/v1/transactions` 를 더하고, "브리핑 줄" 절에 배당 줄(읽는 범위, 24시간 고르기, 이름, 합치기와 취소, 길이 줄이기, 실패 때 빼기, 이름 조회를 한 번으로 모음)을 더한다.

### 2. `docs/features/proactive/briefing-lines/README.md`

토스증권 줄 설명에 직전 24시간 배당 입금 줄을 더한다.

### 3. `docs/features/connectors/tossinvest-transactions/README.md`

`상태:` 를 구현됨으로, "지금 동작" 에 브리핑 배당 줄을 적고 개발 문서를 가리킨다. 영역 목록을 다시 만든다.

**테스트 예외**: 문서만 바꾼다. 문서 링크와 기능 폴더 검사를 돌린다.

## 검증

```bash
node scripts/docs/move-features.ts
node --test test/repo/doc-files.test.ts test/repo/doc-links.test.ts test/repo/doc-references.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/connectors/tossinvest-connector/README.md` | 수정 |
| `docs/features/proactive/briefing-lines/README.md` | 수정 |
| `docs/features/connectors/tossinvest-transactions/README.md` | 수정 |
| `docs/features/connectors/README.md` | 수정 |
