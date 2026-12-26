# 예약 작업의 쓰기 허용

상태: 일부 구현

covers: `docs/features/proactive/scheduled-write-permission/spec.md`, `docs/features/proactive/scheduled-write-permission/flow.md`, `docs/features/proactive/scheduled-write-permission/design.md`

예약 작업은 바깥 서비스를 읽기만 한다. 이 기능은 사용자가 1회, 24시간, 영구 가운데 하나를 골라 예약 작업의 쓰기를 열게 한다.
첫 쓰임은 볼 필요 없는 메일을 Gmail 휴지통으로 옮기는 일이다.

플러그인의 선언 칸(`scheduled_write`) 읽기, 도구 판정과 허용의 저장까지 구현했다. 선언한 플러그인이 없고 허용을 켜는 화면과 API 도 없어 예약 작업은 아직 읽기만 한다.

- 요구와 결정: [스펙](spec.md)
- 지금 흐름과 바꿀 흐름의 그림, 도구 선언의 사실, 실제 모델로 확인할 칸: [흐름](flow.md)
- 저장, 판정, 카드와 PR 순서: [설계](design.md)
- 예약 작업의 시각과 발화: [예약 작업 기능](../schedule/README.md)
- 읽기만 하는 기준과 까닭: [ADR-20261203 / unattended-tools](../../../adr/ADR-20261203-unattended-tools.md)
