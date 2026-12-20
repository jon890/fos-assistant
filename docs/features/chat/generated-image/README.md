# 비서가 만든 이미지

상태: 구현됨

사용자가 대화로 부탁한 그림을 비서가 만들어 답 안에 보이고 「내 파일」 에 남기는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/agent/**/AgentPendingToolsets*`, `backend/core/src/main/java/com/bifos/assistant/agent/**/PendingToolsetOutcome*`, `hermes/plugins/dashboard-profile-api/image_service.py`, `backend/core/src/main/java/com/bifos/assistant/chat/**/GeneratedImage*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/MediaPathMask*`, `backend/core/src/main/java/com/bifos/assistant/mcp/**/GeneratedImage*`, `backend/core/src/main/java/com/bifos/assistant/mcp/**/ImageSource*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/DraftImageCopies*`, `hermes/plugins/fos-ctx/generated_image.py`, `hermes/plugins/fos-ctx/image_source.py`, `web/src/components/chat/artifact/generated-images.tsx`, `web/src/lib/media-path.ts`

요구와 결정은 스펙 [`generated-image/spec.md`](spec.md), 구조는 설계 [`generated-image/design.md`](design.md), 결정의 근거는 [ADR-20261119 / generated-image](../../../adr/ADR-20261119-generated-image.md), [ADR-20261119 / image-gen-defaults](../../../adr/ADR-20261119-image-gen-defaults.md), [ADR-20261120 / image-source](../../../adr/ADR-20261120-image-source.md), [ADR-20261120 / generated-image-draft](../../../adr/ADR-20261120-generated-image-draft.md) 가 갖는다.

모든 사용자의 기본 비서에 "그림 만들기" 가 켜지고, 만든 그림이 답 안에 보이고 보관함에 남는다. 지금 대화의 사진과 그림을 바탕으로 고치고, 만든 그림을 다시 열어 검수하거나 블로그 원고의 사진 자리에 넣는다.

부탁부터 그림 저장과 보관, 원고에 넣기까지의 실제 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 그림 올리기와 받기: [`fos-ctx` README](../../../../hermes/plugins/fos-ctx/README.md) 의 "만든 그림을 올린다"
- 그림 규칙 글: `ArtifactService.IMAGE_RULES`
- 답 글의 경로 가리기: `MediaPathMask`, `web/src/lib/media-path.ts`

## 배포 뒤 확인

가짜 Hermes 는 올리기 본문을 fos-ctx 와 같은 모양으로 보내지만 실제 이미지 서비스와 실제 모델의 답은 흉내만 낸다.
대시보드 plugin 과 fos-ctx, Control Plane 을 배포한 뒤 가족의 기본 비서에서 그림 한 장을 만들어 아래를 본다. 절차는 운영 저장소가 갖는다.
대시보드 plugin 을 Control Plane 보다 먼저 배포한다. 옛 plugin 은 이미지 서비스를 넣으라는 칸을 거절한다.

- 관리자가 아닌 사용자의 기본 비서에 「그림 만들기」 가 켜져 있고 그림이 만들어진다. 그 profile 에 ChatGPT 구독 로그인이 없으면 설정이 있어도 도구가 보이지 않는다
- 답에 그림이 보이고 경로 글자가 없다
- 제목이 비서가 붙인 것이고 지시문이 사용자의 부탁보다 자세하다
- 「내 파일」 에 그림이 남는다. 가로나 세로가 긴 그림에서 「보관 실패」 가 나오는지 본다(설계의 「검증 전략」)
- 휴대폰에서 그림을 크게 보고 두 손가락으로 확대한다
- 사진 한 장을 올리고 일부만 바꿔 달라고 하면 고친 새 그림이 보이고 올린 사진은 그대로다. fos-ctx 를 Control Plane 보다 먼저 배포한다. 옛 fos-ctx 는 가리킴을 파일 경로로 읽다 실패한다
- 사람 여럿이 나오는 그림이 가로로 만들어지고 「그림 지시문 보기」 에 인물 수와 사람별 줄이 있다. 같은 인물의 다음 장면을 부탁하면 생김새와 옷이 이어진다

- 그림을 만들고 검수해 달라고 부탁하면 `vision_analyze` 로 만든 그림을 직접 확인한다. 품질 평가의 `generated-image` 묶음이 이 흐름을 확인한다.
