# 예약 작업의 쓰기 허용

상태: 일부 구현

covers: `docs/features/proactive/scheduled-write-permission/spec.md`, `docs/features/proactive/scheduled-write-permission/flow.md`, `docs/features/proactive/scheduled-write-permission/design.md`

지금 예약 작업은 바깥 서비스를 읽기만 한다. 이 기능은 사용자가 예약하며 직접 시킨 일 가운데 되돌릴 수 있는 것을 묻지 않고 하게 한다.
메일 보관과 휴지통, 라벨, 메일 초안, 내 일정이 그 예다. 시키지 않은 쓰기는 지금처럼 할 일로 남긴다.

플러그인의 선언 칸(`scheduled_write`)과 판정, 시킨 쓰기 읽기, 모델 안내, 이 서비스의 화면 조작 막기, 서버가 주는 한 일 목록과 되살린 것의 거절을 구현했다. 선언한 플러그인이 아직 없어 예약 작업은 지금처럼 읽기만 한다.
한 일 목록과 되돌리기의 화면, 화면의 지시 확인, Gmail 과 캘린더 열기가 남았다.

- 요구와 정한 규칙: [스펙](spec.md)
- 지금 흐름과 바꿀 흐름의 그림, 실제 모델로 확인할 칸: [흐름](flow.md)
- 저장할 값, 판정, 한 일 목록과 PR 순서: [설계](design.md)
- 예약 작업의 시각과 발화: [예약 작업 기능](../schedule/README.md)
- 읽기만 하는 기준과 까닭: [ADR-20261203 / unattended-tools](../../../adr/ADR-20261203-unattended-tools.md)
