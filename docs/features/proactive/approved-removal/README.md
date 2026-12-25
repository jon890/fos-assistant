# 예약 작업의 승인한 제거

상태: 스펙만

covers: `docs/features/proactive/approved-removal/spec.md`, `docs/features/proactive/approved-removal/flow.md`

예약 작업은 바깥 서비스를 읽기만 한다. 이 기능은 사용자가 화면에서 직접 허락한 제거 하나만 그 예약 작업에 열어 준다.
첫 대상은 Gmail 메일을 휴지통으로 옮기는 일이다. 매일 아침 광고 메일을 비서가 치우고, 사용자는 옮긴 메일의 제목만 훑어본다.

아직 구현하지 않았고, 스펙은 사용자 확인 전이다.

- 요구와 결정, 사용자가 정할 것: [스펙](spec.md)
- 지금 흐름과 바꿀 흐름의 그림, 실제 모델로 확인할 칸: [흐름](flow.md)
- 예약 작업의 시각과 발화: [예약 작업 기능](../schedule/README.md)
- 읽기만 하는 기준과 까닭: [ADR-20261203 / unattended-tools](../../../adr/ADR-20261203-unattended-tools.md)
- 휴지통 도구: [Gmail 플러그인](../../connectors/gmail-connector/README.md)
