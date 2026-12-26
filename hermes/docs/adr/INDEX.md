# hermes ADR 목록

Hermes 에 설치하는 plugin 과 profile 틀(`hermes/`)의 코드가 지키는 결정이다.
여러 플러그인에 걸친 결정은 [`connectors/docs/adr/`](../../../connectors/docs/adr/INDEX.md) 에 둔다. 아직 옮기지 않은 것은 아래 목록에 있다.
무엇을 ADR 로 두는지와 문서의 모양, 둘 곳은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.

<!-- adr-list begin: scripts/docs/adr-index.ts 가 만든다. 고치지 말고 ADR 을 고친 뒤 그 스크립트를 돌린다. -->

## 결정 목록

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-088](ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-테스트로-확인한다.md) | 대시보드 plugin 은 Hermes 의 인증 함수를 바꿔 끼우고, 기대는 Hermes 내부를 계약 테스트로 확인한다 | 공개 확장점만으로는 필요한 검사를 할 수 없어 Hermes 내부에 기대는 것을 받아들인다. | Accepted |
| [ADR-20261008 / execute-code-unattended](ADR-20261008-execute-code-unattended.md) | Docker 실행 공간 안의 코드와 셸은 Hermes 승인을 기다리지 않는다 | 대시보드 plugin 이 셸을 Docker 실행 공간으로 설정할 때 Hermes 의 승인 대기도 함께 끈다. | Accepted |

<!-- adr-list end -->
