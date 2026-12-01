# 결과를 모르는 승인 카드 확인 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | `UNKNOWN` 일반 승인 줄과 `UNKNOWN` 원고 저장 줄이 있는 대화 | 대화를 열고 「할 일」 탭을 본다(`web/test/browser/approval-card.spec.ts`, `content-snapshot-save.spec.ts`) | 두 카드에 「확인했어요」 가 있고 「닫기」 가 없다. 원고 카드는 접히지 않는다. 안내 글이 스펙 DECISION7 과 같다 | 브라우저 테스트(가짜 Control Plane 응답) | worker | 없음 | PR 전 |
| REQ2 | 주인의 `UNKNOWN` 줄 | 확인 API 를 부르고 줄을 다시 읽는다(`ConnectorActionServiceTest`), 화면에서 단추를 누르고 목록을 다시 읽는다(`approval-card.spec.ts`) | 상태 `UNKNOWN`, 확인 시각이 차 있다. 카드가 사라지고 다시 읽어도 그려지지 않는다 | 백엔드 통합 테스트 DB, 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ3 | 보관함 대화의 확인한 `UNKNOWN`, 확인하지 않은 `UNKNOWN`, `PENDING` | 기본 대화로 다른 대화 셈과 맡긴 일 카드를 읽는다(`ElsewhereWaitsTest`, `DelegatedTaskCardsTest`) | 확인한 줄만 셈과 「확인 필요」 에서 빠진다 | 백엔드 통합 테스트 DB | worker | 없음 | PR 전 |
| REQ4 | 확인한 금융 `UNKNOWN`, 확인한 재시도 식별자 `UNKNOWN` | 같은 의도의 새 준비, 같은 식별자의 호출을 보낸다(`FinancialConditionalProducerRoundTripTest`, `ConnectorActionServiceTest`) | 새 준비는 거절되고, 같은 식별자 호출은 새 승인을 기다린다 | 백엔드 통합 테스트 DB | worker | 없음 | PR 전 |
| REQ5 | 남의 줄, `PENDING` 줄, 이미 확인한 줄 | 각각 확인 API 를 부른다(`ConnectorActionServiceTest`) | `CONNECTOR_ACTION_NOT_FOUND`, `CONNECTOR_ACTION_NOT_PENDING`, 성공과 처음 시각 유지 | 백엔드 통합 테스트 DB | worker | 없음 | PR 전 |
| REQ1, REQ3 | 운영에 `UNKNOWN` 승인 카드가 있는 사용자 | 배포 뒤 실제 화면에서 「확인했어요」 를 한 번 누르고 기본 대화의 「다른 대화에서 기다리는 것」 을 본다 | 카드가 닫히고 그 대화의 승인 수가 줄어든다 | 배포한 운영 화면 | 코디네이터 | 배포 | PR 뒤 |
