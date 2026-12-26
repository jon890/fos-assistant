# ADR-20261120 / image-source: 모델은 바탕 사진을 가리키기만 하고 fos-ctx 가 Control Plane 에서 받아 온다

**모델은 파일 경로 대신 `attachment:<번호>` 나 `generated:<제목>` 같은 가리킴만 적는다.**
`fos-ctx` 가 Control Plane 에서 그 사진을 받아 임시 사본으로 바꿔 넘긴다.

## 왜

실행 공간에는 그 사용자의 모든 대화의 사진이 붙어 있다. 경로를 그대로 받으면 모델이 지금 대화와 상관없는 가족 사진을 바탕으로 쓸 수 있다.
비서가 만든 그림은 Control Plane 의 결과물 폴더에 있어 Hermes 가 읽을 수도 없다. 가리킴을 Control Plane 이 풀면 두 문제가 함께 없어진다.

## 정한 것

- **쓸 수 있는 사진**: 요청자가 그 대화에 보낸 사진과 그 대화에서 만든 그림이다. 사용자와 대화는 서명한 호출 맥락에서 읽는다.
- **링크**: `link:` 가리킴은 [사용자가 보낸 링크](ADR-20261120-link-image-source.md)와 [비서가 찾은 주소](ADR-20261121-found-link-image-source.md)의 확인을 거친다.
- **가리킴이 아닌 값**: 경로, 주소, data URL 이 섞이면 호출을 막는다.
- **하나라도 못 받으면**: 그림을 만들지 않고 사진마다 까닭을 모델에게 알린다.
- **넘기는 방법**: 그 profile 의 임시 폴더에 파일로 쓰고, 도구가 끝나면 지운다.
- **그림 다시 보기**: 만든 그림이나 사진을 검수하는 `vision_analyze` 도 같은 길로 받는다.

## 고르지 않은 방법

- **실행 공간의 경로를 받고 다른 대화의 것만 뺀다**: plugin 이 첨부 저장 구조를 알아야 하고, 만든 그림은 여전히 읽지 못한다.
- **data URL 로 넘긴다**: 큰 글자 덩어리가 도구 사건과 hook 을 모두 지난다.
- **바탕 사진을 미리 입력에 넣는다**: 모델이 어느 사진을 고를지 먼저 알 수 없다.
- **사진을 받는 그림 도구를 따로 만든다**: Hermes 의 내부 함수를 직접 불러야 하고 비슷한 도구가 둘 보인다.

## 감수하는 점

- Hermes 가 임시 폴더의 파일을 읽는 동작에 기댄다. Hermes 를 올릴 때 계약 검사로 다시 본다.
- 결과 hook 이 돌지 못하면 사본이 다음에 사진을 받을 때까지 임시 폴더에 남는다.

- **status**: `accepted`
- 날짜: 2026-11-20
- 정한 사람: 요구는 사용자가 확인했다(2026-11-19)
- 코드: [plugin 의 받기](../../hermes/plugins/fos-ctx/image_source.py), [서버의 확인](../../backend/core/src/main/java/com/bifos/assistant/mcp/tool/image/application/ImageSourceService.java)
- 스펙과 흐름: [스펙](../features/chat/generated-image/spec.md), [흐름](../features/chat/generated-image/flow.md), [첨부의 사용자 경계](ADR-091-사진-첨부는-사용자별로-저장하고-실행-공간에는-그-사용자만-붙인다.md)
