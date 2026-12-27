# 기억 계약의 응답 검사

기억 경로는 MockMvc 테스트가 `OpenApiResponseContract` 로 대조한다.
개인 작업 지식 경로(`/api/v1/task-knowledge`)는 HTTP 통합 테스트(`McpKnowledgeToolTest`)가 대조한다. 같은 테스트가 도구 호출 경로도 부르므로 이 경로만 고른다.
