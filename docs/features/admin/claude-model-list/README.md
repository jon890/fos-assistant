# 새 Claude 모델을 코드 PR 없이 고르기

상태: 설계까지

covers: `docs/features/admin/claude-model-list/spec.md`, `docs/features/admin/claude-model-list/design.md`

관리자 "모델" 화면의 Claude 모델 목록을 저장소의 선언 파일이 아니라 Hermes 에 설치된 Claude Code 에서 읽고, 목록에 없는 모델은 관리자가 이름으로 추가하는 기능이다.
아직 구현하지 않았다. 지금은 새 모델이 나올 때마다 선언 파일과 서버 코드를 고치는 PR 이 필요하다.

요구와 결정, 지금 흐름과 바꿀 흐름의 그림은 [스펙](spec.md) 이, 바꿀 모듈과 API, PR 순서는 [기술 설계](design.md) 가 갖는다.
지금 동작하는 단계표와 토큰, 실행은 [Claude 구독으로 에이전트 돌리기](../claude-subscription/README.md) 가 갖는다.
