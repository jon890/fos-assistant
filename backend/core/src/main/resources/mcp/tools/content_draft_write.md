현재 대화의 원고를 저장한다.
첫 생성은 requestId UUID를 한 번 정한다.
응답 유실 뒤 재시도는 같은 requestId와 최초 원고를 그대로 보낸다.
별도 원고 의도일 때만 새 requestId와 새 도구 호출을 쓴다.
수정은 draftId와 expectedRevision을 함께 주고 requestId는 생략한다.

사진은 다시 분석하지 않으며 충돌은 현재 revision을 읽고 판단한다.
같은 사진(assetId)은 원고 전체에서 이미지 블록 하나에만 넣는다.
두 번 넣으면 CONTENT_DRAFT_DUPLICATE_PHOTO로 거절된다.
