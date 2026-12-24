# rule-11

mcp는 실행을 직접 부르지 않고, 다른 기능은 Hermes와 ACP의 실행 구현에, orchestration은 ChatService에 의존하지 않는다.

검사: [MCP_DOES_NOT_CALL_HERMES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ORCHESTRATION_DOES_NOT_CALL_CHAT_SERVICE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ONLY_HERMES_USES_HERMES_RUN_TYPES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ONLY_ACP_USES_ACP](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

실행은 대상의 런타임 종류로 고른 구현을 거친다. 기능이 실행 구현을 직접 부르면 그 실행은 다른 런타임으로 갈 수 없고, 런타임을 더하거나 바꿀 때 부르는 쪽도 함께 고쳐야 한다. 금지하는 타입의 목록은 검사 코드가 갖는다.

- mcp는 실행 권한만 판정하고 실제 호출은 실행 흐름에 맡긴다. HermesProfileName 같은 이름 규칙 값과 `runtime`의 값 타입은 허용한다.
- hermes 밖에서 런타임 구현을 직접 주입받으면 `AgentRuntimes`의 선택을 건너뛴다. profile, 플러그인, 스킬, toolset, 모델 목록처럼 Hermes에만 있는 기능의 타입은 대상이 아니다.
- acp 밖은 예외 없이 ACP 구현을 쓰지 않는다. 테스트 코드는 검사하지 않는다. 부르는 쪽이 `RuntimeKind`로 분기해 구현마다 다른 일을 하는지는 리뷰가 보고, 그런 차이는 port의 메서드로 옮긴다.
- orchestration이 ChatService를 부르지 않아야 대화 처리와 실행 제어의 순환이 생기지 않는다.

port 규약은 [런타임 추상화 설계](../features/platform/runtime-abstraction/design.md)와 [ADR-20261121 / acp-runtime](../adr/ADR-20261121-acp-runtime.md)이, 중지의 상태 전이와 결과 보존은 [chat 기능 문서](../features/chat/chat/README.md)가 갖는다.
