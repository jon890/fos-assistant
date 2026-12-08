# 첨부 화면 PR 계획: 하루 지나 지워진 첨부를 빼고 다시 보낸다

스펙 REQ7, DECISION8 과 설계 "화면이 그 파일만 빼고 보내는 방법" 의 화면 몫이다. 이 계획서는 구현 PR 에서 지운다.

## 작업

1. BFF: `web/src/app/api/chat/route.ts` 의 오류 응답이 `goneAttachmentIds` 를 버리지 않게 `readControlPlaneResult` 와 `errorResponse` 가 그 칸을 옮긴다. 스트림 경로는 Control Plane 본문과 SSE 를 그대로 넘기므로 고치지 않는다.
2. 보내기 hook(`use-conversation-send.ts`): HTTP 오류나 `started` 전 `error` 사건이 `ATTACHMENT_GONE` 과 보낸 번호를 담으면 그 번호를 보낼 목록과 내 말풍선에서 빼고 같은 보내기 안에서 한 번만 다시 요청한다. 두 번째 거절은 일반 실패다.
3. 입력창(`use-composer-outgoing.ts`): hook 이 알린 번호를 받아 안내 "올린 지 하루가 지나 빠진 파일이에요. 다시 올려 주세요" 를 입력창 위에 보이고, 보내기가 실패해 내 메시지로 되돌릴 때 그 첨부를 뺀다. "다시 보내기" 도 같은 길을 지난다.
4. 테스트: 판정 도우미 단위 테스트, `composer-send-flow.spec.ts` 브라우저 테스트(빼고 보냄, 다시 보내기, 두 번째 거절에서 멈춤).

## 검증

```bash
# cwd: web/
pnpm lint && pnpm typecheck && pnpm test:node
pnpm test:browser composer-send-flow.spec.ts
```
