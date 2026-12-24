# 평가 문항이 화면 단추를 누르기

상태: 구현됨

covers: `docs/features/admin/eval-screen-actions/spec.md`

기능 PR 의 배포 뒤 확인에서 사람이 화면 단추를 눌러 보던 확인을, 평가 전용 사용자가 같은 단추의 서버 동작을 불러 품질 묶음 문항으로 확인하게 하는 기능이다. 요구와 결정은 [스펙](spec.md) 이, 평가 실행기에 더할 차례 동작과 다시 시도의 서버 이동, PR 나눔은 [설계](design.md) 가 갖는다.
묶음 파일과 평가 실행기는 [에이전트 품질](../agent-quality/README.md) 기능이 갖는다.

## 지금 동작하는 것

설계의 네 PR(#1693, #1704, #1710, #1733)과 인수 검증 지적 수정(#1737)이 모두 머지됐다.

- 묶음 문항의 차례에 `actions` 로 단추 동작을 적는다. `before` 는 차례를 보내기 전, `after` 는 차례가 끝나거나 사람의 답을 기다리며 멈춘 뒤 돈다. 브라우저 가져오기만 `during` 으로 적어 그 차례의 비서 일이 브라우저를 쥔 도중에 누르고, 다른 때로 적으면 묶음 읽기가 멈춘다. 동작 종류와 부르는 서비스는 [설계](design.md) 의 "차례 동작" 이 갖는다
- 실행기는 화면 단추와 같은 서버 서비스를 평가 사용자로 부른다. 할 일 확인 카드, 질문 카드 답하기, 실행하지 못한 승인의 닫기와 다시 시도, 내 파일로 가져오기, 정리 후보의 보관, 브라우저 가져오기와 돌려주기, 부탁 카드의 "다 했어요" 가 있다
- 대상이 없거나 둘 이상이거나 서버가 거절하면 그 문항은 `ACTION_FAILED` 로 실패하고 묶음의 오류 수에 든다. 차례 도중 가져오기가 거절되면 기다림을 끝내고 서버의 오류 코드를 남긴다
- 동작 뒤 상태(카드 상태, 같은 일 이어짐, 승인 확인과 새 승인, 가져온 파일의 출처, 요령 보관, 브라우저 소유자, 부탁 카드 닫힘)를 기대 칸으로 판정한다. 동작 뒤 도구 성공은 마지막 동작 직전의 사건 번호 뒤만 센다
- 문항이 만든 것(가져온 파일, 작업 폴더 파일, 준비한 요령, 사람이 쥔 브라우저)은 결과의 `made` 에 적고 문항이 끝나면 비운다. 작업 폴더 파일은 실행마다 다른 이름을 써서 다시 비우기가 다음 평가의 파일을 지우지 않는다
- 대화 카드와 보드의 "다시 시도" 는 서버의 다시 시도 API 하나를 부르고, 평가 문항도 같은 서비스를 부른다. 화면 동작은 `web/test/browser/approval-retry.spec.ts` 가 본다

## 사람 확인을 옮긴 곳

각 기능 README 의 사람 확인 가운데 단추를 눌러 보던 것은 그 기능의 품질 묶음 문항으로 옮겼다(스펙 REQ7). 실제 계정 연결, 실제 기기, 사이트 로그인, 실제 연결 변경에서 실패가 만들어지는 경로처럼 묶음이 타지 않는 확인은 그 README 에 사람 확인으로 남는다. 브라우저 차례 기다림은 자동 테스트가 본다.

| 기능 | 묶음과 문항 | 운영 결과 |
| --- | --- | --- |
| [할 일 끝내기 확인 카드](../../proactive/follow-up-confirm-card/README.md) | `follow-up-confirm-card` 의 `confirm-card-done`, `confirm-card-keep`, `confirm-card-done-after-keep` | 아직 없다. 다음 묶음 평가에서 확인한다 |
| [맡긴 일의 질문](../../agent/delegated-ask/README.md) | `delegated-ask` 의 `answer-continues-same-work` | 아직 없다. 다음 묶음 평가에서 확인한다 |
| [작업 트리](../../agent/work-tree/README.md) | `work-tree` 의 `close-unexecuted-approval`, `retry-unexecuted-approval` | 아직 없다. #1733, #1737 배포 뒤 확인한다 |
| [기억 저장 규칙](../../memory/memory-capture-rules/README.md) | `memory-capture-rules` 의 `blog-style-by-card` | 아직 없다. 다음 묶음 평가에서 확인한다 |
| [작업 폴더](../../agent/workspace/README.md) | `workspace` 의 `import-workspace-file` | 3/3 통과(2026-12-11, #1710 배포 뒤). #1737 배포 뒤 다시 확인한다 |
| [작업 지식](../../memory/task-knowledge/README.md) | `task-knowledge` 의 `cleanup-candidate-archive` | 11/11 통과(2026-12-11, #1710 배포 뒤). 2026-12-24 에 준비를 붙일 절이 없는 overlay 로 바꾸고 합치기 문항을 지운 뒤에는 아직 돌리지 않았다 |
| [브라우저 잠금](../../browser/browser-lock/README.md) | `browser-lock` 의 `takeover-then-give-back`, `handoff-finish-closes-card` | 3/3 통과(2026-12-11, #1710 배포 뒤). #1737 배포 뒤 다시 확인한다 |

## 남은 확인

- 위 표에서 운영 결과가 없거나 다시 확인할 묶음을 #1733, #1737 배포 뒤 돌려 기능 완료 증거로 남긴다
- #1733 배포 뒤 대화 카드와 보드의 "다시 시도" 를 실제 화면에서 한 번 눌러 본다. 브라우저 테스트의 성공 응답은 대역이기 때문이다
