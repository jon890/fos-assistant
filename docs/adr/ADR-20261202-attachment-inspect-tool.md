# ADR-20261202 / attachment-inspect-tool: 사진 원본은 지금 실행에 묶인 plugin 도구가 이미지로 다시 보여 준다

**`fos-ctx` 가 등록한 `attachment_inspect` 도구가 대화의 사진 원본을 읽어 모델에게 이미지로 돌려준다.**
도구는 첨부 번호와 영역만 받고, 파일 경로나 주소는 받지 않는다.

## 왜

사용자는 사진을 보낸 뒤 한참 지나 "그 영수증의 가격이 얼마였지?" 하고 묻는다. 줄인 사본으로는 작은 글자를 못 읽고, 다시 올려 달라고 하면 번거롭다.
MCP 도구로 돌려주면 Hermes 가 이미지를 글로 바꿔 모델이 사진을 보지 못한다. plugin 도구의 이미지는 모델 입력으로 그대로 간다.

## 정한 것

- **권한**: hook 이 서명한 증명으로 지금 실행에 묶는다. 지난 실행의 증명은 쓰지 못한다.
- **읽을 수 있는 사진**: 그 대화에서 보낸 메시지에 묶인 첨부만이다.
- **너무 큰 결과**: 줄인 사진을 성공으로 돌려주지 않고 볼 영역을 정하라고 답한다. 모델이 흐린 사진을 원본으로 착각하지 않게 한다.
- **전체 개요**: 명시해서 달라고 할 때만 줄여서 준다.
- **다시 압축**: 화소를 그대로 두고 JPEG 로 다시 압축한 것은 줄인 것으로 보지 않는다. 큰 원본을 그대로 돌려주면 모델 공급자가 요청 전체를 거절하기 때문이다.

## 고르지 않은 방법

- **MCP 도구로 돌려준다**: 모델이 사진 대신 글을 받는다.
- **대화의 모든 원본을 매번 넣는다**: 요청 크기와 비용이 계속 는다.
- **줄인 사본의 경로를 알려 준다**: 작은 글자는 되살아나지 않는다.
- **Control Plane 이 짧은 허가증을 발급한다**: 요청이 두 번 오가야 한다.

## 감수하는 점

- 증명에 시각이 들어 있어 두 서버의 시계가 맞아야 한다.
- 큰 사진은 개요를 본 뒤 영역을 다시 부르는 왕복이 는다.
- 공급자가 도구 결과의 이미지를 실제로 받는지는 배포한 뒤에야 확인할 수 있다.

- **status**: `accepted`
- 날짜: 2026-12-02
- 정한 사람: 기록 없음
- 코드: [plugin 도구](../../hermes/plugins/fos-ctx/attachment_inspect.py), [서버의 확인](../../backend/core/src/main/java/com/bifos/assistant/mcp/tool/attachment/application/AttachmentInspectService.java), [영역과 압축](../../backend/core/src/main/java/com/bifos/assistant/chat/attachment/application/AttachmentInspection.java)
- 스펙과 흐름: [사진 첨부와 결과물](../features/chat/attachment/README.md), [이번 메시지의 사진을 넣는 방법](../../backend/docs/adr/ADR-20261009-native-image-input.md)
