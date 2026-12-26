## ADR-049: 플러그인 도구를 부를 수 있는지는 호출마다 Control Plane 이 판정한다

**플러그인 도구 호출은 `fos-ctx` 의 hook 이 붙잡아 Control Plane 에 묻고, 허용 답을 받은 것만 내보낸다. 답을 받지 못하면 막는다.**

## 왜

플러그인 도구 호출은 Hermes 가 플러그인 프로세스에 직접 보낸다. Control Plane 은 그 길 위에 없다.
그래서 처음에는 모델이 붙은 도구를 모두 받았고, 쓰기 도구도 아무 확인 없이 실행됐다.

예를 들어 사람이 없는 살펴보기 실행이 메일 보내기 도구를 부르면 막아야 한다.
어느 실행인지는 Control Plane 이 알고, 호출을 멈출 수 있는 곳은 Hermes 의 `pre_tool_call` hook 이다. 둘을 이어야 막을 수 있다.

## 정한 것

- **판정하는 곳**: Control Plane 의 순수 함수 하나다. 모델이 쓴 인자나 MCP 서버의 `readOnlyHint` 가 판정을 느슨하게 하지 못한다.
- **정책의 출처**: 플러그인이 `assistant.json` 에 도구마다 위험도를 선언한다. 하한보다 느슨한 선언은 카탈로그에 오르지 않는다.
- **일반 쓰기**: 사람이 연 대화에서는 승인 카드 없이 허용하고 작업 기록을 남긴다. 읽기만 하는 실행에서는 거절한다.
- **돈이 나가는 도구**: `FINANCIAL` 과 `PURCHASE` 는 직접 부를 수 없다. 준비 도구와 승인 카드로만 연다.
- **기본값**: 거절이다. 시간을 넘겼거나, 응답을 읽지 못했거나, 실행 맥락이 없으면 막는다.
- **막는 방법**: 늘 까닭 글이 있는 `block` 을 돌려준다. Hermes 는 글이 없는 `block` 을 통과로 읽는다.
- **도구 이름**: 설치할 때 등록 이름과 원래 이름의 대응을 파일로 적고 hook 은 그 파일에서 찾는다. 접두사를 잘라 짐작하지 않는다.
- **코드 실행 안의 호출**: `execute_code` 안에서 부른 플러그인 도구는 실행 맥락이 없어 막힌다.

## 고르지 않은 방법

- **MCP 서버 앞에 중계 프로세스를 둔다**: hook 이 빠져도 닫히지만 호출마다 프로세스가 하나 더 든다.
- **Hermes 의 내장 승인으로 묻는다**: Hermes 설정 하나로 승인이 생략되고, 승인한 인자와 실행한 인자가 같다는 보장이 없다.
- **쓰기 도구를 빼고 요청 도구 하나로 받는다**: 서비스마다 다른 도구 모양을 범용 도구 하나에 담기 어렵다.
- **등록 이름에서 접두사를 잘라 원래 이름을 얻는다**: Hermes 가 글자를 바꾸고 긴 이름을 줄여서 다른 도구로 읽을 수 있다.
- **판정을 받지 못하면 통과시킨다**: Control Plane 이 잠깐 느릴 때 쓰기가 판정 없이 나간다.

## 감수하는 점

- hook 자체가 적재되지 않으면 호출이 판정 없이 나간다. 그래서 돈이 나가는 도구는 이 판정만 믿고 열지 않는다.
- 도구 호출마다 Control Plane 왕복이 하나 든다. Control Plane 이 멈추면 플러그인 도구도 모두 멈춘다.
- 등록 이름을 만드는 규칙이 Hermes 와 같아야 한다. Hermes 를 올릴 때 다시 확인한다.

## 기록

- **날짜**: 2026-10-01. 일반 쓰기를 승인 카드 없이 실행하는 것은 2026-12-03 에 바꿨다
- **status**: `accepted`
- **정한 사람**: 원문에 없음
- **관련 코드**: [`ToolPolicyDecision`](../../../backend/core/src/main/java/com/bifos/assistant/connector/action/domain/ToolPolicyDecision.java), [`fos-ctx` 의 `connector_policy.py`](../../../hermes/plugins/fos-ctx/connector_policy.py)
- **흐름**: [플러그인 도구 정책과 승인](../../../docs/features/connectors/connector-policy/flow.md), Hermes 의 hook 동작은 [도구 hook 계약](../../../hermes/docs/contract/tool-hooks.md)
