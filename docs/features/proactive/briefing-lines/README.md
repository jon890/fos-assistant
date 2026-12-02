# 브리핑 줄

상태: 일부 구현

연결한 플러그인마다 아침 브리핑에 그 서비스의 소식 한 줄을 낼 수 있게 하고, 사용자가 플러그인마다 브리핑에 넣을지 켜고 끄는 공통 장치다. 합의한 변경과 단계는 [스펙](spec.md)과 [기술 설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `backend/src/main/java/com/bifos/assistant/task/application/BriefingTargets.java`

## 요구

아직 구현하지 않았다. 스펙과 기술 설계를 마쳤고 다음은 PR1(공통 장치)의 계획이다. 지금 아침 브리핑은 연결한 서비스를 보고 무엇을 넣을지 모델이 모두 고르고, 플러그인마다 켜고 끄는 설정은 없다. 아침 브리핑의 지금 동작은 [먼저 살펴보기](../proactive/README.md) 의 「아침 브리핑」 이 갖는다.

공통 장치의 현재 동작은 [아침 브리핑](../proactive/README.md#아침-브리핑)이, 선언 형식은 [플러그인 계약](../../../../hermes/connectors/README.md#브리핑-선언)이 갖는다.
