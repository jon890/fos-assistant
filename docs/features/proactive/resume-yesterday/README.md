# 어제 멈춘 일 짚기

상태: 구현됨

covers: `docs/features/proactive/resume-yesterday/spec.md`, `docs/features/proactive/resume-yesterday/design.md`

일을 하다 로그인, 연결, 승인, 넘기기, 선택 카드에서 사람을 기다리며 멈춘 일을 다음 날 아침 브리핑에서 짚고, 일마다 [이어 하기] 한 번으로 다시 시작하게 하는 기능이다. 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

아침 브리핑이 7일 안에 멈춘 일을 모아 모델이 사용자 지침과 당일 맥락에 맞춰 다른 소식과 함께 배치한다. 빠진 멈춘 일은 서버가 마지막 줄 목록의 끝에 채운다. 목록이 없거나 가득 차면 새 목록을 쓴다. 사용자가 [이어 하기] 를 누르면 서버가 그 일의 멈춤을 지금 상태로 다시 보고 카드로 보내거나 다시 시키거나 이미 풀렸다고 답한다.
브리핑에 넣는 규칙과 [이어 하기] 의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 멈춘 일 모으기: `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingStops.java`
- 브리핑 답의 줄 채우기: `backend/core/src/main/java/com/bifos/assistant/proactive/check/briefing/application/BriefingAnswerLines.java`
- [이어 하기] 판정: `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingResume.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingResumeJudge.java`
- 단추: `web/src/components/chat/briefing-resume.tsx`
