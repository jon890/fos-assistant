연결마다 전문 에이전트를 만드는 `POST /api/v1/connections/{connectorId}/specialist` 를 없애고, 연결 응답의 `autoSpecialist` 를 붙였는지(`status`)와 붙이지 못한 까닭(`reason`)만 담는 `attachment` 로 바꾼다. 붙일 일이 없었으면 null 이다.
