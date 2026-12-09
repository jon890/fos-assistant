# 기능 문서

<!-- scripts/docs/move-features.ts 가 만든다. 고치지 말고 기능 README 를 고친 뒤 그 스크립트를 돌린다. -->

기능은 영역 폴더 아래 기능 폴더 하나씩이다. 기능 폴더의 `README.md` 가 핵심과 볼 곳을, `flow.md` 가 Mermaid 그림 중심의 흐름을, `spec.md` 와 `design.md` 가 합의한 변경과 구조를 갖는다.
아직 `flow.md` 로 나누지 않은 기능은 README 가 흐름도 갖는다. 여러 기능을 거치는 여정은 [흐름 목록](../flows/INDEX.md) 이 갖는다.
자리 규칙은 [ADR-20261201 / feature-areas](../adr/ADR-20261201-feature-areas.md) 와 [ADR-20261206 / flow-docs](../adr/ADR-20261206-flow-docs.md) 가 갖는다.

| 영역 | 기능 수 |
| --- | --- |
| [대화](chat/README.md) | 21 |
| [에이전트와 실행](agent/README.md) | 17 |
| [플러그인과 연결](connectors/README.md) | 16 |
| [내 브라우저](browser/README.md) | 10 |
| [기억](memory/README.md) | 4 |
| [예약과 먼저 살펴보기, 브리핑](proactive/README.md) | 9 |
| [관리와 품질, 사용량](admin/README.md) | 9 |
| [실행 기반과 비밀값, 사용자](platform/README.md) | 9 |
