# 작업 세션이 알게 된 개인 지식

상태: 설계까지

covers: `docs/features/memory/session-knowledge/spec.md`, `docs/features/memory/session-knowledge/design.md`

사용자의 컴퓨터에서 도는 작업 세션이 조사하다 알게 된 사용자의 개인 지식을 비서의 기억에 저장하고, 나중에 비서가 대화에서 꺼내 답하는 기능이다.
예를 들어 세션이 "예전에 만든 쇼핑몰" 을 언제 만들었고 서버가 지금 어떤 상태인지 알아내면, 다음에 비서에게 물었을 때 다시 조사하지 않고 답한다.

지금 비서가 대화에서 기억을 남기는 길은 [기억](../memory/README.md) 과 [사용자 개인 지식 그래프](../../proactive/personal-knowledge/README.md) 가 갖는다. 요구와 결정은 [스펙](spec.md) 에, 구조와 fos-skills 가 부를 API 는 [설계](design.md) 에 있다.
