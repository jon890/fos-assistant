# 대화 계약의 응답 검사

`/api/v1/chat/conversations`, `/api/v1/chat/messages` 처럼 api/v1/chat 으로 시작하는 경로의 응답을 대조한다. 같은 테스트가 다른 영역 경로도 부르므로 `ChatResponseContract` 가 이 경로만 고르고, 그 아래의 기억 영역 경로(`memory-uses`)는 뺀다.
api/v1/chat 밖의 대화 영역 경로(보관함, 끝난 일, 사용 사례, 맡길 일 목록)도 같은 검사가 고른다.
