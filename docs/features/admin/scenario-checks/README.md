# 시나리오 검증

상태: 일부 구현

사용자가 거치는 대화와 카드, 외부 서비스, 브리핑, 휴대폰 화면을 평가 전용 환경에서 확인하는 기능이다. 검증 범위와 인수 조건은 [스펙](spec.md)이 갖는다.

covers: `backend/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java`, `backend/src/main/java/com/bifos/assistant/quality/application/QualityRunSlot.java`

지금은 시나리오와 묶음 평가가 함께 쓸 설치 단위 실행 슬롯까지 들어갔다. 묶음 평가가 이 슬롯을 쓰고, 동작은 [에이전트 품질](../agent-quality/README.md)의 "묶음 평가" 가 적는다. 정리 기한이 지나 격리한 실행의 관리자 알림은 아직 없고 경고 로그만 남는다. 시나리오 실행과 결과 화면은 다음 PR 에 들어온다.
