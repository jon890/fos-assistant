# 기억 런타임 갈아끼우기

상태: 설계까지

covers: `docs/features/memory/memory-runtime/spec.md`

기억을 담고 찾는 구현을 다른 것으로 바꿔도, 그것을 쓰는 비서 도구와 대화, 화면을 고치지 않게 하는 계약이다.
구현은 글을 담고, 읽고, 찾고, 지우기만 한다. 누구의 기억이고 누가 읽어도 되는지는 Control Plane 이 정한다.

아직 구현하지 않았다. 큰 갈림길 넷은 사용자가 [정했고](spec.md#결정), 만드는 순서는 [PR 나눔](design.md#pr-나눔) 이 갖는다. 지금 기억이 어떻게 도는지는 [기억](../memory/README.md) 이 갖는다.

| 볼 것 | 문서 |
| --- | --- |
| 무엇을 지켜야 하는지, 사용자가 정한 것 | [스펙](spec.md) |
| 지금 구조와 바꿀 구조의 그림, 계약, 바깥 제품을 대입한 표, PR 순서 | [기술 설계](design.md) |
| 새 런타임을 붙일 때 만드는 파일과 고치는 곳 | [설계의 예](design.md#새-런타임-하나를-붙이는-예) |
| 바깥 기억 서비스를 켜기 전에 필요한 것 | [설계의 조건](design.md#바깥-런타임을-켜기-전에) |
| `tools/` 로 묶는 법과 고치는 곳 | [설계의 `tools`](design.md#tools-로-묶기) |
| 왜 이렇게 나눴고 무엇을 버렸는지 | [ADR-20261228 / memory-runtime](../../../../backend/docs/adr/ADR-20261228-memory-runtime.md) |

같은 방식으로 먼저 나눈 것은 [실행 런타임](../../platform/runtime-abstraction/README.md) 과 [브라우저](../../browser/browser-runtime/README.md) 다.
