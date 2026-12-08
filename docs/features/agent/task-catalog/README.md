# 맡길 일 목록

상태: 일부 구현

covers: `docs/features/agent/task-catalog/spec.md`, `docs/features/agent/task-catalog/design.md`

"사용 사례" 탭을 넓힌 "맡길 일" 탭에서, 비서가 하다 만 일과 기억, 연결한 서비스로 만든 나에게 맞춘 카드와 분류별 템플릿 카드를 둘러보고, 상세 창의 "이렇게 할게요" 단계를 본 뒤 한 번 눌러 비서에게 맡기는 기능이다. 요구와 결정은 [스펙](spec.md), 구조와 데이터, PR 나눔은 [설계](design.md) 가 갖는다. 지금은 템플릿 화면(곳 이름 "맡길 일", 상세 창, 목표 글과 번호 단계를 보내는 "시작하기")과 "이어서 하기" 의 서버 API(`/api/v1/task-catalog/resume`)가 있고, 두 절과 비서의 제안은 아직 없다.

템플릿 화면의 지금 동작은 [기본 대화 하나와 아래 탭 바](../../chat/single-chat-ui/README.md) 의 "맡길 일 탭" 이, 하다 만 일의 원본은 [작업 트리](../work-tree/README.md) 와 [어제 멈춘 일 짚기](../../proactive/resume-yesterday/README.md) 가, 시작 뒤의 계획 카드는 [계획 미리보기](../plan-preview/README.md) 가 갖는다.
