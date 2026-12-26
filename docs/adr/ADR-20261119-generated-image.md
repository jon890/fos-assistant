# ADR-20261119 / generated-image: 비서가 만든 그림은 fos-ctx 가 Control Plane 에 올려 대화의 결과물로 만든다

**`image_generate` 가 그림을 만들면 `fos-ctx` 의 결과 hook 이 파일을 읽어 Control Plane 에 올린다.**
Control Plane 은 그 실행의 사용자와 대화를 확인해 결과물 폴더에 쓰고 답에 묶는다.

## 왜

Hermes 는 그림을 자기 캐시 폴더에 쓰고 모델에게 그 경로를 알려 준다. 우리가 쓰는 `/v1/runs` 는 이 경로를 그림으로 바꾸지 않아, 사용자는 그림 대신 경로 글자를 봤다.
Control Plane 은 그 폴더를 읽지 못하고, 모델에게 옮기라고 맡기면 빠뜨릴 수 있다. 그림이 생기는 자리에 있는 plugin 이 올리는 것이 확실하다.

## 정한 것

- **누구의 그림인가**: 요청 본문이 정하지 못한다. Control Plane 이 서명한 호출 맥락의 시작 실행에서 사용자와 대화를 읽는다.
- **서명하는 내용**: 호출 맥락과 함께 그림, 제목, 지시문의 해시를 묶는다. 올리는 중에 내용을 바꿀 수 없다.
- **모델이 받는 결과**: 경로가 없는 글로 바꾼다.
- **제목**: 모델이 지시문 첫 줄에 적은 제목을 plugin 이 떼어 쓴다. 적지 않으면 날짜와 시각이 제목이다.
- **저장**: 다른 결과물처럼 파일과 행으로 둔다. 지시문은 암호화한다.
- **답에 남은 경로**: 저장한 답은 고치지 않고, 화면에 내보낼 때 경로를 가린다.

## 고르지 않은 방법

- **`artifact_write` 가 그림 바이트를 받는다**: 큰 글자 덩어리가 모델 문맥을 지나고, 모델이 옮기기를 빠뜨리면 그림이 보이지 않는다.
- **Hermes 가 결과물 폴더에 직접 복사한다**: 누구의 대화인지를 Hermes 쪽에서 정하게 된다.
- **답에 적힌 경로를 Control Plane 이 읽는다**: 모델이 적은 경로를 믿어야 하고 Hermes 의 캐시 폴더도 열어야 한다.
- **OpenAI 호환 경로로 바꾼다**: 실행 사건과 중지, 승인이 모두 `/v1/runs` 위에 있다.
- **제목을 받는 그림 도구를 따로 만든다**: Hermes 의 내부 함수를 직접 불러야 하고 비슷한 도구가 둘 보인다.

## 감수하는 점

- hook 이 돌지 못하면 모델이 경로를 받아 답에 적을 수 있다. 화면에 내보낼 때 정해 둔 모양의 경로만 가린다.

- **status**: `accepted`
- 날짜: 2026-11-19
- 정한 사람: 답의 경로를 가리는 것과 요구는 사용자(2026-11-19)
- 코드: [plugin 의 올리기](../../hermes/plugins/fos-ctx/generated_image.py), [서버의 받기](../../backend/core/src/main/java/com/bifos/assistant/mcp/tool/image/application/GeneratedImageUploadService.java)
- 스펙과 흐름: [스펙](../features/chat/generated-image/spec.md), [흐름](../features/chat/generated-image/flow.md), [답에 결과물을 묶는 방법](ADR-027-에이전트가-만든-html-은-대화별-폴더에-두고-스크립트-없이-보인다.md)
