# rule-90

acp 밖은 ACP 구현에 의존하지 않는다.

검사: [ONLY_ACP_USES_ACP](../../backend/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

## 까닭

실행을 부르는 쪽은 `runtime` 의 port 와 `AgentRuntimes` 만 알고 어느 런타임 구현이 도는지 모른다.
ACP 구현과 그 위의 런타임별 코드(ZeroClaw 의 사용량 기록 읽기 같은 것)가 `acp` 밖으로 새면, 런타임을 더하거나 바꿀 때 부르는 쪽도 함께 고쳐야 한다.

## 예외와 검토 범위

예외는 없다. 테스트 코드는 검사하지 않는다. 가짜 런타임은 `acp` 의 띄우기 경계를 대신한다.
부르는 쪽이 런타임 종류(`RuntimeKind`)로 분기해 구현마다 다른 일을 하는지는 리뷰가 본다. 그런 차이는 port 의 메서드나 `RuntimeKind` 의 성질로 옮긴다.

## 이 저장소의 사례

[ADR-20261121 / acp-runtime](../adr/ADR-20261121-acp-runtime.md)과 [런타임 추상화 설계](../features/runtime-abstraction/design.md)의 「port 규약」 에서 확인한다.
