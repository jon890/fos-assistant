# 새 Claude 모델을 코드 PR 없이 고르기

상태: 구현됨

covers: `docs/features/admin/claude-model-list/spec.md`, `docs/features/admin/claude-model-list/design.md`, `hermes/plugins/dashboard-profile-api/claude_code_models.py`, `web/packages/admin/src/components/admin/added-models.tsx`, `web/packages/admin/src/components/admin/personal-tier-fields.tsx`, `web/packages/admin/src/lib/added-models.ts`, `infra/local/claude-code/package.json`

관리자 "모델" 화면의 Claude 모델 목록을 저장소의 선언 파일이 아니라 Hermes 에 설치된 Claude Code 에서 읽고, 목록에 없는 모델은 관리자가 이름으로 추가하는 기능이다.
서버와 Hermes plugin, 화면까지 구현했다. 모델 목록은 설치된 Claude Code 에서 읽고, 없는 모델로 실행하면 대화와 관리자에게 알린다. 관리자는 "모델" 화면에서 이름을 추가하고 지우며, 누르는 즉시 저장된다. 로컬 이미지의 Claude Code 버전은 `infra/local/claude-code/package.json` 이 갖고, Dependabot 이 매주 올림 PR 을 연다. 운영 이미지의 버전은 비공개 운영 저장소가 갖는다.

요구와 결정, 지금 흐름과 바꿀 흐름의 그림은 [스펙](spec.md) 이, 바꿀 모듈과 API, PR 순서는 [기술 설계](design.md) 가 갖는다.
지금 동작하는 단계표와 토큰, 실행은 [Claude 구독으로 에이전트 돌리기](../claude-subscription/README.md) 가 갖는다.
