# 브라우저를 다른 곳에서 띄우기

상태: 설계까지

covers: `docs/features/browser/browser-runtime/spec.md`

브라우저를 우리 서버의 Docker 가 아닌 곳에서 띄워도 비서의 코드를 고치지 않게 하는 계약이다. 비서의 코드는 안을 볼 수 없는 번호 하나로 브라우저를 가리키고, 그 번호가 컨테이너인지 다른 서버인지 외부 업체의 세션인지는 구현만 안다.

클라우드 브라우저 구현은 만들지 않는다. 계약과, 지금 Docker 구현을 그 계약 뒤로 옮기는 순서만 정했다.

| 볼 것 | 문서 |
| --- | --- |
| 무엇을 지켜야 하는지, 누가 정했는지 | [스펙](spec.md) |
| 계약의 메서드, 세 가지 배치 대입, 보안 조건, 계약 테스트, PR 나눔 | [기술 설계](design.md) |
| 지금 구조와 바꿀 구조의 그림 | [흐름](flow.md) |
| 왜 이렇게 나눴고 무엇을 버렸는지 | [ADR-20261226 / browser-host-contract](../../../../browser-image/docs/adr/ADR-20261226-browser-host-contract.md) |

지금 브라우저가 켜지고 꺼지는 동작은 [사용자 브라우저](../user-browser/README.md) 가, 화면을 다루는 서비스는 [브라우저 서비스](../browser-service/README.md) 가 갖는다.
