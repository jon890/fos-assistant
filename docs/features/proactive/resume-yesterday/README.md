# 어제 멈춘 일 짚기

상태: 일부 구현

covers: `docs/features/proactive/resume-yesterday/spec.md`, `docs/features/proactive/resume-yesterday/design.md`

일을 하다 로그인, 연결, 승인, 넘기기, 선택 카드에서 사람을 기다리며 멈춘 일을 다음 날 아침 브리핑 맨 앞에서 짚고, 일마다 [이어 하기] 한 번으로 다시 시작하게 하는 기능이다. 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

지금은 서버 쪽 짚기(설계의 PR1)까지 있다. 아침 브리핑이 7일 안에 멈춘 일을 모아 입력의 "멈춘 일" 구역에 넣고, 답의 첫 결과 블록 맨 앞에 그 일의 줄을 두며, 짚은 일을 브리핑 줄의 `resume_items` 에 적어 다음 날 다시 넣지 않는다. 연결이 없어도 멈춘 일이 있으면 브리핑한다. [이어 하기] 단추와 API 는 아직 없어 멈춘 일은 글로만 짚힌다. 동작 규칙은 [먼저 살펴보기](../proactive/README.md) 의 "아침 브리핑" 절이 갖는다.
