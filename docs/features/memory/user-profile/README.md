# 사용자 프로필

상태: 구현됨

covers: `docs/features/memory/user-profile/spec.md`

사용자가 부를 이름(호칭), 말투 선호, 생일과 기념일, 사는 지역과 시간대, 직업과 회사를 정해진 칸으로 두고, Control Plane 이 그 칸을 읽어 비서의 대화 컨텍스트에 넣는 기능이다.
예를 들어 온보딩에서 "어떻게 불러드릴까요?" 에 "지수" 라고 답하면, 비서는 "지수님, 확인해 보셔야 할 게 있어요" 처럼 부른다.
대화에서 "앞으로 지수라고 불러" 라고 해도 비서가 바로 프로필을 고치고 "앞으로 지수님이라고 부를게요" 한 줄을 남긴다.

요구와 결정은 [스펙](spec.md), 저장과 한 곳 원칙을 지키는 구조와 PR 나눔은 [설계](design.md), 프로필이 유일한 원본이라는 장기 결정은 [ADR-20261207 / user-profile-source](../../../adr/ADR-20261207-user-profile-source.md) 가 갖는다.

## 볼 곳

- 서버: `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/` 가 칸 검사와 저장, 온보딩 진행, 처음 나누기와 확인 흐름을 갖는다.
- 화면: 설정의 "내 프로필"(`/settings/profile`, `web/src/components/profile/user-profile-settings.tsx`), 접속 때 뜨는 온보딩 창과 대화 화면 위 "프로필 채우기 이어 하기" 띠(`web/src/components/profile/onboarding-provider.tsx`), 기억 화면의 "프로필로 옮기는 중" 표시(`web/src/components/memory/profile-moving.tsx`).
- 배포 뒤에는 실제 사용자 하나로 다음 날 아침 브리핑의 호칭과 말투, 실제 모델의 처음 나누기가 미리 채운 "내 프로필" 값과 기억 화면 표시를 확인한다. 둘 다 품질 묶음 문항으로 돌릴 수 없다(설계의 "검증 전략").
- 처음 나누기는 하루 정리 실행의 스위치를 따른다. 꺼져 있으면 기억이 있는 사용자는 프로필이 켜지지 않아 "내 프로필" 이 값만 보이고, 온보딩 창과 띠도 없다.

## 다른 기능과의 관계

- 프로필 칸에 해당하는 사실은 기억으로 저장하지 않고 프로필에 쓰며, 맞지 않는 것만 [기억](../memory/README.md) 으로 간다. 같은 내용의 기존 기억은 그 값으로 프로필을 미리 채워 확인받고, 확인하면 기억에서 지운다. 한 사실은 비서가 받는 입력에 한 곳에서만 온다.
- [기억 저장 기준](../memory-capture-rules/README.md) 은 프로필 칸에 해당하는 내용을 기억 대신 프로필에 쓰게 바뀐다.
- [커리어 근거 문서](../../connectors/career-evidence/README.md) 의 커리어 스킬은 지금의 직업과 회사를 프로필에서 읽고, 경력 이력과 지원 현황은 지금처럼 기억에서 읽는다.
- 시간대 칸은 비서가 참고만 한다. 예약 작업과 매일 깨우기의 시각은 [서비스 시간대](../../platform/service-timezone/README.md) 대로 한국 시간으로 해석한다.
