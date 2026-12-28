`GET /api/v1/chat/model-tiers` 의 `sharedQuota` 에 `whenExhausted` 를 더한다. 오늘 공용 사용량을 다 썼으면 그 에이전트의 새 부탁이 자기 구독으로 이어 가는지(`SWITCH` 와 그 범주 id) 멈추는지(`STOP`)이고, 다 쓰지 않았으면 null 이다
