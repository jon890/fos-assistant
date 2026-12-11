# 평가 문항이 화면 단추를 누르기

상태: 구현됨

covers: `docs/features/admin/eval-screen-actions/spec.md`

기능 PR 의 배포 뒤 확인에서 사람이 화면 단추를 눌러 보던 확인을, 평가 전용 사용자가 같은 단추의 서버 동작을 불러 품질 묶음 문항으로 확인하게 하는 기능이다. 요구와 결정은 [스펙](spec.md) 이, 평가 실행기에 더할 차례 동작과 다시 시도의 서버 이동, PR 나눔은 [설계](design.md) 가 갖는다.
묶음 파일과 평가 실행기는 [에이전트 품질](../agent-quality/README.md) 기능이 갖는다.

PR1(차례 동작 틀과 기다림, `ACTION_FAILED`, `made` 기록, 할 일 확인 카드 누르기, 질문 카드 답하기, 실행하지 못한 승인 준비와 닫기, 블로그 문체 문항)이 구현됐다. 배포 뒤 묶음 `follow-up-confirm-card`, `delegated-ask`, `work-tree`, `memory-capture-rules` 를 돌려 확인한다.
PR2(내 파일로 가져오기, 정리 후보의 보관과 합치기와 그 요령 준비, 브라우저 가져오기와 돌려주기, 부탁 카드의 "다 했어요", 그 동작이 만든 것의 비우기)도 구현됐다. 배포 뒤 묶음 `workspace`, `task-knowledge`, `browser-lock` 을 돌려 확인한다.
PR3(다시 시도 서버 API 와 `approval-retry` 동작, `work-tree` 의 다시 시도 문항)도 구현됐다. 배포 뒤 묶음 `work-tree` 를 다시 돌려 확인한다.
PR4(대화 카드와 보드 진입의 "다시 시도" 가 그 API 를 부르고, 웹의 다시 시도 글 만들기를 지움)도 구현됐다. 사용자에게 보이는 글과 대화는 그대로이고, 화면 동작은 `web/test/browser/approval-retry.spec.ts` 가 본다.
