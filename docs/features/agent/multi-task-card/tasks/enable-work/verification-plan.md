# 큰 작업 카드 PR1-5 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 사람 turn 루트 실행과 맡길 에이전트 셋 | `McpWorkToolsTest` 로 `/mcp` 에 `agent_delegate_steps` 셋(셋째가 앞 둘 뒤)을 보내고 같은 호출을 다시 보낸다 | 일 하나에 줄 셋, 셋째의 `depends_on` 이 앞 둘, 두 번째 호출이 같은 일 번호 | 격리된 Spring Boot 와 H2, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ1 | 같은 준비 | 9개, 순환, 없는 `key`, 다른 대화의 `work_id` 로 부른다(`McpWorkToolsTest`, `WorkDelegationsTest`) | 모두 거절 글이고 줄이 늘지 않는다. 9개는 "더 크게 묶어" 안내 | 격리된 Spring Boot 와 H2 | worker | 없음 | PR 전 |
| REQ1 | 사람 turn 루트와 하위 작업 실행 | `agent_delegate` 를 사람 turn 루트에서, `agent_delegate_steps` 를 하위 작업 실행에서 부른다 | 앞은 하위 작업 하나인 일과 `work_id`, 뒤는 "하위 작업 안에서는 agent_delegate" 거절 | 격리된 Spring Boot 와 H2, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ1 | 스킬이 켜진 전문 에이전트 | `SkillDelegationTest` 로 `/` 스킬을 맡긴다. 사용자 자리를 모두 채운 상태도 본다 | 하위 작업 하나인 일이 저장되고 `USER_BUSY` 가 없으며 첫 실행이 질문에 연결된다 | 격리된 Spring Boot 와 H2, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ1 | 배포된 운영 | 관리자 "품질" 화면이나 `scripts/dev/run-eval.ts --bundle multi-task-card` 로 묶음을 돌린다 | 결과가 하나로 모이는 문항은 `agent_delegate_steps`, 독립된 두 일은 `agent_delegate` 로 맡긴다. 통과 비율 0.85 이상 | 운영 Control Plane 과 평가 전용 사용자 | 코디네이터 | 배포: 이 PR 을 운영에 배포 | PR 뒤 |
| REQ2 | 스킬로 맡긴 일 카드가 있는 대화 | `pnpm --dir web test:browser skill-delegation.spec.ts` 를 데스크톱과 모바일로 돌린다 | 카드가 스킬 질문 바로 아래에 보이고 대화 끝에 같은 카드가 겹쳐 보이지 않는다 | 로컬 Next.js 와 모의 API | worker | 없음 | PR 전 |
| REQ6 | 기다림 상한을 켠 설정과 곧 끝나는 하위 작업 둘 | `McpWorkWaitTest` 로 `agent_delegate_steps` 를 부르고 끝난 뒤 다음 turn 을 본다 | 도구 응답에 줄마다 결과가 있고 결과 답 자동 turn 과 알림 줄이 없다 | 격리된 Spring Boot 와 H2, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ6 | 같은 설정과 로그인 넘기기를 남기는 하위 작업 | `McpWorkWaitTest` 로 맡긴다 | 기다림이 상한 전에 끝나고 응답이 카드에서 확인을 기다린다고 안내한다 | 격리된 Spring Boot 와 H2, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ7 | 진행 중인 일과 그 대화의 다른 일 | `McpWorkToolsTest` 로 `agent_stop` 의 `subtask_id`, `replaces`, 다른 대화의 번호를 부른다 | 그 줄과 뒤 줄만 `STOPPED`, `replaces` 는 같은 일에 새 줄을 더하고 그 사이 마무리되지 않으며, 다른 대화 번호는 없는 번호와 같은 응답 | 격리된 Spring Boot 와 H2, 가짜 Hermes | worker | 없음 | PR 전 |
