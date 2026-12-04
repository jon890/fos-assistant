## ADR-20261204 / tossinvest-decimal-values: 토스증권의 금액과 수량은 API 가 준 10진수 글 그대로 둔다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-20261008 / tossinvest-connector](archive/ADR-20261008-tossinvest-connector.md)

### 결정

도구 결과의 금액과 수량은 API 가 준 10진수 문자열과 `null` 을 그대로 둔다. 숫자로 바꾸거나 반올림하지 않는다.

### 이유와 결과

미국 주식의 달러 금액과 소수점 수량이 있어 정수나 부동소수점으로 바꾸면 값이 바뀐다. 대신 계산이 필요한 모델이나 스크립트가 문자열을 직접 다룬다.

현재 동작은 [플러그인 선언](../../assistant.json) 의 도구 설명과 [응답 처리](../../src/official-response.ts) 에 있다.
