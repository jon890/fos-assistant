# Phase 03. 통과한 CI 의 화면 사진을 올리고 팔레트 결정 문서를 바꾼다

**Execution profile**: standard

## 목표

통과한 브라우저 검사의 `warm-*.png` 를 CI 산출물로 남기고, 새 팔레트 결정과 강조 색 쓰임을 ADR, rule-56, 화면 구조 문서에 적는다.

**범위 외**: 화면 PR(PR2, PR3, PR4)의 스크린샷 테스트.

## 컨텍스트

**요구사항**: REQ1, REQ2

**근거 문서**: `docs/features/chat/warm-companion/design.md` 의 "스크린샷 기준", "PR 나눔" PR1 줄, "결정" 표와 DECISION1, DECISION2, DECISION3, DECISION7, DECISION10, DECISION11, DECISION12, DECISION13.

- Playwright `outputDir` 은 `os.tmpdir()` 아래 `fos-assistant-playwright-results-<포트>` 다(`web/test/browser/playwright.config.ts`). CI 의 실패 산출물 단계가 같은 경로를 쓴다.
- Playwright 는 실행을 시작할 때 결과 폴더를 비운다. `scripts/ci/browser-stability.mjs` 의 바뀐 spec 반복 단계가 같은 폴더를 다시 쓰므로, 올라가는 사진은 바뀐 spec 이 든 shard 에서 반복 단계가 찍은 것이다. 설계 "스크린샷 기준" 에 이 조건을 한 줄 적는다.
- ADR 이름은 날짜와 슬러그다(`docs/adr/INDEX.md` 의 작성 규칙). ADR-051 은 일부만 대체되므로 옮기지 않고 결정 바로 아래에 대체된 부분 줄을 단다.

## 작업 항목

### 1. `.github/workflows/ci.yml`

`browser` job 의 "브라우저 JSON 결과" 단계 뒤에 `if: success()` 단계 "통과한 브라우저 검사의 화면 사진" 을 더한다. 이름 `warm-screenshots-${{ matrix.project }}-${{ matrix.shard }}-attempt-${{ github.run_attempt }}`, 경로 `/tmp/fos-assistant-playwright-results-*/**/warm-*.png`, `if-no-files-found: ignore`, `retention-days: 7`. action 은 같은 파일의 고정 해시를 쓴다.

### 2. `web/test/browser/design-tokens.spec.ts`

"다섯 화면의 바탕과 주 단추" 테스트가 `/new` 에서 두 밝기의 화면을 `testInfo.outputPath(\`warm-palette-${theme}.png\`)` 로 남긴다(`animations: "disabled"`).

### 3. 문서

- 새 `web/docs/adr/ADR-20261203-warm-palette.md`: 결정(따뜻한 동반자, 주색을 사람 말풍선에도 쓴다), 맥락, 대안 기각, 결과(감당할 것: `muted` 가 바탕과 거의 같아 상태를 `accent` 로 보인다, 옅은 바탕 위 보조 글은 `foreground-soft`, 링크는 글자색에 밑줄, 고르지 않은 선택지와 닫힌 카드의 투명도 예외), 팔레트 표, 강조 색을 쓰는 곳 표, 모서리 표, 그림자 표. 움직임은 ADR-051 을 가리킨다.
- `web/docs/adr/ADR-051-...md`: status 아래에 대체된 부분(팔레트, 강조 색을 쓰는 곳, 모서리) 줄. `web/docs/adr/INDEX.md` 의 ADR-051 상태 칸과 새 줄.
- `web/docs/code-architecture.md` 의 "색과 간격은 테마 토큰이 소유한다" 와 "우리 화면의 정체성": 팔레트 이름, 토큰 표, 비서 얼굴 바탕(`primary-soft`).
- `docs/code-rules/rule-56.md`: primary 쓰임에 사람 말풍선을 더한다.
- `docs/features/chat/warm-companion/README.md`: `상태: 일부 구현`, `covers:` 에 바꾼 부품. `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.

## 검증

```bash
node scripts/docs/move-features.ts
node --test test/repo/adr-index.test.ts test/repo/doc-files.test.ts
cd web && pnpm test:node && pnpm typecheck && pnpm lint && pnpm format:check
cd web && pnpm test:browser test/browser/design-tokens.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `.github/workflows/ci.yml` | 수정 (화면 사진 올리기) |
| `web/test/browser/design-tokens.spec.ts` | 수정 (warm-palette 사진) |
| `web/docs/adr/ADR-20261203-warm-palette.md` | 신규 |
| `web/docs/adr/ADR-051-화면-색은-새벽-보라로-바꾸고-강조-색은-누를-것과-고른-것과-초점에만-쓴다.md` | 수정 |
| `web/docs/adr/INDEX.md` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
| `docs/code-rules/rule-56.md` | 수정 |
| `docs/features/chat/warm-companion/README.md` | 수정 |
| `docs/features/chat/warm-companion/design.md` | 수정 (스크린샷 기준의 반복 단계 조건) |
| `docs/features/chat/README.md` | 수정 (move-features 결과) |
