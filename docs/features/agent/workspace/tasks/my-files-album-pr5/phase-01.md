# Phase 01. 탭, 사진 격자, 골라 지우기

**Execution profile**: standard

## 목표

"내 파일" 위에 사진과 파일 탭을 두고, 사진 탭은 날짜 구분 아래 정사각 격자, 두 탭 모두 "선택" 으로 골라 한꺼번에 지운다.

**범위 외**: 큰 사진 보기(phase 02), 대화의 사진 보기(phase 03), 서버와 계약.

## 컨텍스트

**요구사항**: REQ22, REQ23, REQ25, REQ26

**근거 문서**: `docs/features/agent/workspace/spec.md`, `docs/features/agent/workspace/design.md` 의 "PR4, PR5: 사진 앨범과 골라 지우기"

- 서버의 `POST /api/v1/artifact-vault/bulk-delete` 와 `kind=FILE` 은 PR4 가 이미 냈다(`contracts/control-plane/chat.yaml` 의 `VaultBulkDeleteRequest`, `VaultBulkDeleteView`).
- 브라우저는 서버 라우트와 `web/src/lib/artifact-vault-api.ts` 도우미를 거친다(rule-55). 기존 라우트 `web/src/app/api/artifact-vault/route.ts` 의 `readJsonBody`, `callControlPlane`, `errorResponse` 모양을 따른다.
- 목록 읽기는 `web/src/components/files/use-my-files.ts` 하나를 쓰고 `kind` 만 바꾼다. 날짜 구분은 `web/src/lib/my-files.ts` 의 `groupByDate` 를 쓴다.

## 의도 메모

- 탭은 `localStorage` 를 읽은 뒤에 주소를 `view` 로 바꾸고 첫 목록을 요청한다. 탭을 정하기 전에는 `useMyFiles` 가 요청하지 않게 `kind` 가 정해지지 않은 상태(`enabled` 거짓)를 둔다.
- "선택" 단추는 서버 컴포넌트인 페이지 머리 대신 화면 안 탭 줄 오른쪽에 둔다. 상태를 가진 쪽이 클라이언트 컴포넌트라서다.
- 고르기 규칙은 순수 함수로 두고 `node --test` 로 본다. 화면은 그 결과만 그린다.
- 고르기 모드에서도 휴대폰 뒤로 가기가 고르기만 끝내도록 `history.pushState` 한 칸을 넣는다(스펙 DECISION44).

## 작업 항목

### 1. `web/src/app/api/artifact-vault/bulk-delete/route.ts`

`POST` 가 본문의 `ids` 가 정수 배열인지만 보고 Control Plane 에 그대로 넘긴다. 상한 검사는 Control Plane 이 한다.

### 2. `web/src/lib/artifact-vault-api.ts`

`VaultKind` 에 `FILE` 을 더하고 `bulkDeleteVaultItems(ids)` 와 응답 타입 `VaultBulkDeleteResult` 를 더한다.

### 3. `web/src/lib/my-files.ts`, `web/src/lib/my-files-selection.ts`

- 탭 타입 `FilesView`(`photos`, `files`), 저장소 key, 탭의 `kind` 를 정한다.
- 고르기 순수 함수: `toggle`, `selectGroup`(남은 자리만큼 앞에서부터, 상한에 닿았는지), `clearGroup`, `allSelected`, 상한 `SELECTION_LIMIT = 100`.

### 4. `web/src/components/files/`

- `my-files.tsx`: 탭, 고르기 상태, 바뀌는 조건마다 비우기, 아래 막대, 여러 개 지우기와 안내.
- `my-files-photo-grid.tsx`: 날짜 구분마다 세 칸(휴대폰)과 `auto-fill`(넓은 폭) 정사각 격자, `loading="lazy"`, `decoding="async"`.
- `my-files-parts.tsx`: 종류 고르기 선택지를 "전체(FILE)", "문서", "표" 로, 빈 안내에 사진 탭 문구, 여러 개 지우기 확인 창.
- `my-file-row.tsx`: 고르는 동안 체크박스, 내려받기와 지우기를 그리지 않음.
- `use-my-files.ts`: 여러 번호를 목록에서 빼고 응답의 용량으로 바꾸는 `removedMany(ids, usage)` 를 더한다. 탭이 정해지기 전에는 요청하지 않는 `enabled` 를 받는다.

### 5. 테스트

- `web/test/unit/my-files-selection.test.ts`: 100개 상한, 모두 고르기의 남은 자리, 모두 풀기.
- `web/test/browser/my-files.spec.ts`: 기존 사례를 탭 구조에 맞게 고치고, 가짜 목록이 `FILE`(그림이 아닌 것 전부)을 필터링하며, 종류가 없는 옛 보관본을 하나 넣는다. 새 사례는 탭과 마지막 탭, 탭을 정하기 전에 목록 요청이 없음, 격자에 제목과 크기 글자가 없음, 넓은 폭에서 세 칸보다 많음, 360px 세 칸 격자, 고르기와 "N개를 지울까요?" 확인 뒤 한꺼번에 지우기, 모두 지우면 고르기 끝, 일부 실패와 연결 실패 안내, 120장 구분의 모두 고르기와 상한 안내, 모두 풀기, 검색어와 대화 필터와 종류를 바꾸면 비움, 고르는 동안 줄 단추 숨김, 뒤로 가기로 고르기 끝내기.

## 검증

```bash
cd web && node --test test/unit/my-files-selection.test.ts test/unit/my-files.test.ts
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm test:browser my-files.spec.ts page-frame.spec.ts workspace-files.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/artifact-vault/bulk-delete/route.ts` | 신규 |
| `web/test/browser/page-frame.spec.ts` | 수정(`/files` 의 주소와 빈 안내) |
| `web/test/browser/workspace-files.spec.ts` | 수정(`/files` 주소에 `view` 가 붙음) |
| `web/src/lib/artifact-vault-api.ts` | 수정 |
| `web/src/lib/my-files.ts` | 수정 |
| `web/src/lib/my-files-selection.ts` | 신규 |
| `web/src/components/files/my-files.tsx` | 수정 |
| `web/src/components/files/my-files-photo-grid.tsx` | 신규 |
| `web/src/components/files/my-files-parts.tsx` | 수정 |
| `web/src/components/files/my-file-row.tsx` | 수정 |
| `web/src/components/files/use-my-files.ts` | 수정 |
| `web/test/unit/my-files-selection.test.ts` | 신규 |
| `web/test/unit/my-files.test.ts` | 수정(탭 key 를 확인) |
| `web/test/browser/my-files.spec.ts` | 수정 |
