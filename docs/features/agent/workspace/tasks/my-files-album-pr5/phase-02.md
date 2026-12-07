# Phase 02. 공용 큰 사진 보기와 내 파일의 사진 열기

**Execution profile**: standard

## 목표

화면을 채운 큰 사진 보기 컴포넌트를 만들고 사진 탭과 `item` 링크가 그것으로 연다.

**범위 외**: 대화의 사진(phase 03).

## 컨텍스트

**요구사항**: REQ22, REQ24

**근거 문서**: `docs/features/agent/workspace/spec.md`, `docs/features/agent/workspace/design.md` 의 "큰 사진 보기", "화면의 탭과 주소"

- `Dialog` 는 `web/packages/shared/src/components/ui/dialog.tsx` 다. `DialogContent` 의 `className` 으로 화면 전체를 덮는다.
- 지우기 확인 창은 `my-files-parts.tsx` 의 `DeleteFileDialog`, 하나 지우기 API 는 `deleteVaultItem` 이다.

## 의도 메모

- 밀기는 pointer 이벤트로 직접 한다(설계 DECISION16). 확대 중(`visualViewport.scale > 1`)에는 넘기지 않는다.
- 열 때 `history.pushState` 로 한 칸을 넣고, 닫는 길마다 설계의 표대로 그 칸을 다룬다.
- 링크로 연 사진이 읽은 목록에 없으면 그 한 장만으로 연다(설계 DECISION17).

## 작업 항목

### 1. `web/src/components/media/photo-viewer.tsx`

받는 것: `photos`, `index`, `onIndexChange`, `onReachEnd`, `actions`, `details`, `onClose`. 화살표 키, 앞뒤 단추(처음과 끝에서 숨김), 밀기, `touch-action: pinch-zoom`, 뒤로 가기 칸.

### 2. `web/src/components/files/my-files.tsx`

사진 칸을 누르면 큰 보기를 연다. `onReachEnd` 는 다음 쪽을 읽는다. 지우기는 확인 뒤 하나 지우기 API 를 부르고 다음, 앞 사진, 닫기 순서로 간다. `item` 링크는 항목을 읽어 그림이면 사진 탭과 큰 보기, 아니면 파일 탭과 미리보기를 열고 주소를 `view` 로 바꾼다.

### 3. `web/test/browser/my-files.spec.ts`

옛 주소 `tab=vault` 는 지금처럼 무시한다. 링크로 들어오기(그림과 PDF), 화면 폭을 채움, 끝에서 다음 쪽을 읽어 이어 넘기기, 마지막을 지우면 앞 사진과 하나도 없으면 닫힘, 대화를 열 수 없는 사진은 글자만, Esc 와 닫기 단추, 대화 열기 뒤 뒤로 가기 한 번이면 열기 전 화면, 밀기와 화살표로 넘기기, 큰 보기에서 지우면 다음 사진, 첫 쪽 밖 사진의 한 장 보기와 닫은 뒤 최신 사진, 뒤로 가기로 닫기.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm test:browser my-files.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/media/photo-viewer.tsx` | 신규 |
| `web/src/components/files/my-files.tsx` | 수정 |
| `web/src/components/files/use-my-files.ts` | 수정 |
| `web/test/browser/my-files.spec.ts` | 수정 |
