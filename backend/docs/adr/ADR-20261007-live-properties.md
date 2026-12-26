## ADR-20261007 / live-properties: 실행 중에 쓰는 설정은 `LiveProperties` 로 그때그때 읽는다

**요청을 처리하면서 읽는 설정은 설정 객체를 직접 주입받지 않고 `LiveProperties<T>` 의 `current()` 로 읽는다.**
운영에서는 값이 바뀌지 않는다. 테스트가 서버를 새로 띄우지 않고 설정을 바꾸기 위한 구조다.

## 왜

테스트마다 설정 값이 조금씩 달랐고, 값이 다르면 Spring 컨텍스트를 새로 띄워야 했다.
2026-10-07 측정에서 컨텍스트 38개의 대부분이 설정 값만 달랐고, 닫힌 컨텍스트가 메모리에 남아 힙이 찼다.

예를 들어 동시 위임 수를 2로 줄여 확인하는 테스트는 이제 그 값만 바꾸고, 끝나면 원래 값으로 되돌린다.

## 정한 것

- **대상**: `LiveProperties` 빈으로 등록한 설정이다. 목록은 맨 아래에 링크한 두 설정 클래스가 갖는다.
- **직접 주입 금지**: 대상 설정을 필드로 쥐면 테스트가 바꾼 값을 보지 못해, 테스트가 엉뚱하게 통과할 수 있다.
- **쥐는 시간**: 한 요청 안에서 여러 번 쓸 값은 처음 읽은 것을 지역 변수로 쥔다. 요청을 넘겨 쥐지 않는다.
- **계산해 둔 값**: 가격표처럼 설정에서 만들어 둔 값은 바탕이 된 설정 값이 바뀌었을 때만 다시 계산한다.
- **Hermes 설정**: 실행 시간 상한 둘과 확인 간격만 이렇게 읽는다. Hermes 클라이언트를 만들 때 한 번 읽는 상한은 예외다.
- **대상이 아닌 것**: cron 식과 스레드 풀 크기처럼 기동 때 한 번만 쓰는 값은 바꿔도 소용이 없어 그대로 둔다.

## 고르지 않은 방법

- **설정마다 인터페이스 두기**: 하는 일이 같은데 설정 수만큼 타입과 구현이 는다.
- **Spring Cloud 의 `@RefreshScope`**: 의존성이 늘고, record 로 만든 설정은 제자리에서 다시 바인딩되지 않는다.
- **Hermes 설정 전체를 바꾸기**: 고칠 곳이 22곳인데 테스트가 바꾸는 값은 몇 개뿐이다.
- **테스트가 리플렉션으로 값 바꾸기**: record 는 바꿀 수 없고, 테스트가 운영 빈의 내부를 건드리게 된다.

## 감수하는 점

- **손으로 맞추는 목록**: 직접 주입을 막는 구조 규칙은 대상 목록을 따로 갖는다. 빈을 더할 때 그 목록에도 더해야 막힌다.
- **빠진 대상**: 지금은 규칙의 목록에 없는 대상 설정이 있다. 그 설정은 리뷰가 봐야 한다.

---

- **status**: `accepted`
- **날짜**: 2026-10-07
- **정한 사람**: 기록 없음
- **관련 코드**: [`LivePropertiesConfig`](../../core/src/main/java/com/bifos/assistant/LivePropertiesConfig.java), [`QualityLivePropertiesConfig`](../../quality/src/main/java/com/bifos/assistant/quality/config/QualityLivePropertiesConfig.java)
- **막는 규칙**: [rule-24](../../../docs/code-rules/rule-24.md) 와 [`ArchitectureRules`](../../app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) 의 `LIVE_SETTINGS`
- **관련 결정**: [통합 테스트가 컨텍스트 하나를 함께 쓰기](ADR-20261007-test-context-base.md)
- **테스트에서 쓰는 법**: [backend 구조 문서](../code-architecture.md)
