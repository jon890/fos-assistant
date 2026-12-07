# Phase 03. 대화의 사진 보기

**Execution profile**: standard

## 목표

대화의 에이전트 그림과 사용자가 보낸 사진을 공용 큰 사진 보기로 열고 같은 메시지 안에서 넘긴다.

**범위 외**: 넣기 도구의 파일 줄(`put-files.tsx`)은 바꾸지 않는다(스펙 REQ3).

## 컨텍스트

**요구사항**: REQ27

**근거 문서**: `docs/features/agent/workspace/spec.md`, `docs/features/agent/workspace/design.md` 의 "대화의 사진 보기", `docs/features/chat/generated-image/spec.md`

- 에이전트 그림은 `web/src/components/chat/artifact/generated-images.tsx` 의 크게 보기 `Dialog`, 보낸 사진은 `web/src/components/chat/message-media.tsx` 의 `Photo` 가 새 탭 링크다.

## 의도 메모

- 지운 그림(`deleted`)과 `visible` 이 거짓인 사진은 사진 목록에 넣지 않는다.
- 보낸 사진의 길게 누르기 답장 메뉴와 "이 사진으로 답장" 단추를 지킨다. 길게 누른 뒤의 클릭이 큰 보기를 열지 않게 한다.
- 공용 보기는 `testId` 와 닫기 단추 이름을 받아 기존 테스트가 찾는 `generated-image-viewer`, "크게 보기 닫기" 를 그대로 쓴다.
- `generated-image.spec.ts` 의 `/files?tab=vault&item=12` 사례는 그림이므로 사진 탭과 큰 보기를 기대하도록 고친다.
- "내 파일에서 보기" 는 `router.replace` 로 이동해 넣은 이력 칸을 덮는다.

## 작업 항목

### 1. `generated-images.tsx`

크게 보기를 `PhotoViewer` 로 바꾸고 답장, 내 파일에서 보기, 보관은 `actions`, 지시문은 `details` 로 넘긴다.

### 2. `message-media.tsx`

사진을 누르면 같은 메시지의 볼 수 있는 사진으로 `PhotoViewer` 를 연다. 단추는 내려받기뿐이다.

### 3. 테스트

`web/test/browser/generated-image.spec.ts`, `web/test/browser/chat-attachment.spec.ts` 가 큰 보기로 열리고 화면 폭을 채우며 같은 메시지 안에서 넘어가고 새 탭이 열리지 않음, 보낸 사진의 제목이 원래 파일 이름이고 단추가 내려받기뿐임, 볼 수 없는 그림은 건너뜀을 본다.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm test:browser generated-image.spec.ts chat-attachment.spec.ts my-files.spec.ts chat-reply.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/artifact/generated-images.tsx` | 수정 |
| `web/src/components/chat/message-media.tsx` | 수정 |
| `web/test/browser/generated-image.spec.ts` | 수정 |
| `web/test/browser/chat-attachment.spec.ts` | 수정 |
