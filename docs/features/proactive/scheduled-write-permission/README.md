# 예약 작업의 쓰기 허용

상태: 일부 구현

covers: `docs/features/proactive/scheduled-write-permission/spec.md`, `docs/features/proactive/scheduled-write-permission/flow.md`, `docs/features/proactive/scheduled-write-permission/design.md`

지금 예약 작업은 바깥 서비스를 읽기만 한다. 이 기능은 사용자가 예약하며 직접 시킨 일 가운데 되돌릴 수 있는 것을 묻지 않고 하게 한다.
메일 보관과 휴지통, 라벨, 메일 초안, 내 일정이 그 예다. 시키지 않은 쓰기는 지금처럼 할 일로 남긴다.

플러그인의 선언 칸(`scheduled_write`)을 읽는 것까지 구현했다. 선언해도 예약 작업은 아직 읽기만 한다.

- 요구와 정한 규칙: [스펙](spec.md)
- 지금 흐름과 바꿀 흐름의 그림, 실제 모델로 확인할 칸: [흐름](flow.md)
- 저장할 값, 판정, 한 일 목록과 PR 순서: [설계](design.md)
- 예약 작업의 시각과 발화: [예약 작업 기능](../schedule/README.md)
- 읽기만 하는 기준과 까닭: [ADR-20261203 / unattended-tools](../../../adr/ADR-20261203-unattended-tools.md)
