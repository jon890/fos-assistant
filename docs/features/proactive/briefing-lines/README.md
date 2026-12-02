# 브리핑 줄

상태: 구현됨

연결한 플러그인마다 아침 브리핑에 그 서비스의 소식 한 줄을 낼 수 있게 하고, 사용자가 플러그인마다 브리핑에 넣을지 켜고 끄는 공통 장치다. 합의한 변경과 단계는 [스펙](spec.md)과 [기술 설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `backend/src/main/java/com/bifos/assistant/task/application/BriefingTargets.java`, `hermes/connectors/tossinvest/src/briefing-tools.ts`, `hermes/connectors/tossinvest/src/briefing-orders.ts`, `hermes/connectors/tossinvest/src/briefing-common.ts`

## 요구

공통 장치(스펙의 PR1)와 토스증권의 줄 도구와 뉴스 안내(PR2)를 구현했다.

- 공통 장치의 현재 동작은 [아침 브리핑](../proactive/README.md#아침-브리핑)이, 선언 형식은 [플러그인 계약](../../../../hermes/connectors/README.md#브리핑-선언)이 갖는다.
- 토스증권은 줄 도구 `get_briefing_lines` 로 자산 변동 참고 줄 하나와 직전 24시간에 발동한 조건주문 줄을 내고, 선언의 안내로 브리핑을 쓰는 모델이 보유 종목의 새 뉴스를 웹 검색으로 찾아 요약하게 한다. 줄의 모양과 시간 예산은 [토스증권 플러그인 개발 문서](../../connectors/tossinvest-connector/README.md)의 "브리핑 줄" 이 갖는다.
- 첫 실제 확인(배포 뒤 소유자의 브리핑에 자산 줄과 뉴스 요약이 보이는지)은 배포 뒤 코디네이터가 한다. 확인 방법은 `fos-home-infra` 가 갖는다.
