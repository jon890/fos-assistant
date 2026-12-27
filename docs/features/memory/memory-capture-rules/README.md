# 기억 저장 기준과 자동 정리

상태: 구현됨

covers: `docs/features/memory/memory-capture-rules/spec.md`, `backend/core/src/main/java/com/bifos/assistant/memory/domain/MemoryProvenance.java`, `backend/core/src/main/java/com/bifos/assistant/memory/domain/MemorySecrets.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpCaptureJudge.java`, `backend/core/src/main/java/com/bifos/assistant/memory/domain/MemoryForgetIntent.java`, `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryForgetting.java`, `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryProvenanceLinks.java`, `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryMerges.java`, `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryOrganizing.java`, `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryOrganizeProposals.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/organize/`, `backend/core/src/main/java/com/bifos/assistant/memory/maintenance/`

비서가 대화에서 기억과 개인 지식을 남길 때 정말 다시 쓰일 것만 남기도록 저장 기준을 강화하고, 사람의 승인 없이 주제별로 저장하고 고쳐 쓰며 자동으로 정리하게 하는 기능이다. 요구와 결정은 [스펙](spec.md), 구현 구조는 [설계](design.md) 가 갖는다.

부를 이름, 말투, 생일과 기념일, 사는 지역과 시간대, 직업과 회사는 기억 대신 [사용자 프로필](../user-profile/README.md) 에 쓴다(그 스펙의 REQ8). 그 사용자의 처음 나누기가 끝나 프로필이 켜진 뒤부터다.

## 지금 동작

설계의 PR1 을 운영 코드 줄 상한 때문에 셋으로 나눴고 모두 구현했다. PR2 도 서버 둘과 화면 하나로 나눴고 모두 구현했다. PR3 자동 보관도 구현했다.

| PR | 담는 것 | 상태 |
| --- | --- | --- |
| PR1a | 바로 저장과 출처 표시의 저장, 비밀값 막기, 먼저 살펴보기와 처음 채우기의 쓰기 막기, 저장 기준 지시와 도구 설명, 블로그 문체 스킬의 선택 카드, 품질 묶음 | 구현됨 |
| PR1b | "기억에서 지워" 바로 지우기와 되돌리기, 이력 값 지우기, 지우기 승인 카드 없애기, 답 아래 "지웠어요" 줄 | 구현됨 |
| PR1c | `/memory` 의 출처 표시와 대화 링크 | 구현됨 |
| PR2a | 모든 주제 문서의 key, 요약 구역 넓히기, 한 목록과 이력과 보관 API, 출처별 지우기 API, 비슷한 주제 막기 | 구현됨 |
| PR2b | 합치기의 옛 문서 지우기, 하루 정리 실행기, fos-ctx 의 바깥 도구 질의, 검토할 기억과 받아들이기 API 없애기 | 구현됨 |
| PR2c | `/memory` 한 목록, 이력, 보관과 되살리기, 합치기 되돌리기, 출처별 지우기 화면 | 구현됨 |
| PR3 | 정비 규칙의 바로 보관, 하루 정리 지시의 끝난 일과 지난 마감 보관, 알림 줄의 규칙 보관 수, 정비 후보 화면과 `archivable` 없애기 | 구현됨 |

- `memory_remember`, `knowledge_write`, `knowledge_archive` 는 바깥 글을 읽은 대화, 사람의 질문 없는 실행, 부정이 어긋나 보이는 글, 민감한 주제에서도 바로 저장한다. 제안을 새로 만들지 않는다. 규칙은 [기억](../memory/flow.md) 의 "에이전트가 기억을 남기는 길" 이 갖는다
- 긴 문서를 기억해 달라고 하면 남길 내용을 주제별로 나눠 한 답에서 모두 저장한다. 사용자 프로필을 켰으면 해당하는 내용을 프로필에 반영하고, 저장한 항목은 답에 한 줄씩 알린다
- 어디서 알았는지는 `memory.provenance` 에 남고 `/memory` 의 기억과 문서 줄에 보인다. 요청자가 열 수 있는 대화에만 링크를 단다. 판정과 규칙은 같은 문서의 "출처 표시", 화면은 "기억 화면" 이 갖는다
- 신분번호, 계좌와 카드 번호, 비밀번호와 PIN 은 요청해도 기억에 저장하지 않는다(`MemorySecrets`). 계좌번호는 [저장한 계좌](../account-numbers/README.md) 로 보낸다. 사용자가 직접 적은 계좌번호를 기억에 남기려 하면 거절 글이 `account_save` 를 알린다
- 사용자가 직접 "기억에서 지워", "잊어 줘" 라고 하면 `memory_forget` 이 승인 카드 없이 지운다. 같은 대화의 다음 메시지 전이고 24시간 안이면 답 아래 "지웠어요" 줄에서 되돌리고, 그 뒤 확정하면 이력의 값까지 지운다. 규칙은 [기억](../memory/flow.md) 의 "대화에서 기억 지우기" 가 갖는다
- 먼저 살펴보기와 처음 채우기 트리도 권한 안의 기억과 지식 쓰기 도구를 받는다(2026-12-20 사용자 결정). `memory_forget` 은 받지 않는다
- 모든 기억 항목이 `memory-<번호>` key 를 갖고 지식 문서처럼 `[[key]]` 로 가리켜진다. 요약 구역에는 요약이 없는 기억과 개인 지식 문서도 주제 한 줄로 든다. 규칙은 [기억](../memory/flow.md) 의 "요약 구역", "지식 문서" 가 갖는다
- 새 기억과 새 지식 문서는 만들기 전에 비슷한 쓰는 중 주제 문서를 찾아, 있으면 만들지 않고 번호를 돌려준다. 같은 답에서 다시 부르면 만든다. 규칙은 [기억](../memory/flow.md) 의 "출처 표시" 뒤 공통 판정이 갖는다
- `/memory` 는 기억과 문서를 한 목록으로 보이고 "알고 있는 것" 과 "보관한 것" 으로 나눈다. 줄에서 이력을 보고 보관하고 되살리며, 합친 문서는 "n개를 합쳤어요 [합치기 되돌리기]" 로 되돌린다. 목록 위의 출처별 지우기는 지운 뒤 "n개를 지웠어요 [되돌리기]" 줄을 보인다. 화면은 [기억](../memory/flow.md) 의 "기억 화면" 이 갖는다
- `memory_remember` 와 `knowledge_write` 의 `replaces` 로 합친 옛 문서는 지우기 대기가 되고, 24시간 뒤 지워지며 다른 문서의 `[[옛 key]]` 는 새 key 로 바뀐다. 그 전에는 다음 메시지를 보냈어도 답 아래 "합쳤어요" 줄에서 되돌리거나, 비서가 `memory_undo` 로 되돌린다. `memory_undo` 는 아직 확정하지 않은 대화의 지우기도 되돌린다. 규칙은 [기억](../memory/flow.md) 의 "합치기" 가 갖는다
- 하루 정리 실행기가 사용자마다 하루 한 번 비밀값과 옛 줄을 치우고, 모든 개인 영역을 보는 모델 실행 하나로 합치기, 보관, 남은 제안 처리를 한다. 설정 스위치로 켜며 fos-ctx 1.29.0 배포 뒤 켠다. 규칙은 [기억](../memory/flow.md) 의 "하루 정리" 가 갖는다
- 정비 작업이 하루 한 번(서비스 시간대 00:05) 정비 규칙에 걸린 개인 맥락 주제 문서를 바로 보관하고 `MAINTENANCE_APPLIED` 사건을 남긴다. 하루 정리 모델은 끝난 진행 중인 일과 지난 마감도 보관하고, 반복하는 일과 진행 중인 일은 남긴다. 사람이 되살린 문서는 둘 다 다시 보관하지 않는다. 그날의 알림 줄이 규칙 보관과 모델 보관을 더해 "기억 n개를 보관했어요" 를 남긴다. `/memory` 에 정비 후보 절과 자동 보관 허락 표시는 없다. 규칙은 [기억](../memory/flow.md) 의 "정비 루프" 와 "하루 정리" 가 갖는다
- 이 기능 전에 남은 제안은 화면에 보이지 않고 받아들이기와 거절 API 도 없다. 하루 정리가 옮기거나 지운다(스펙 DECISION42). 같은 글을 다시 남기면 받아들여진다
- 네이버 블로그 문체 스킬은 정리한 문체를 보이고 블로그 담당이 질문 카드(`ask_user`)로 기억할지 직접 묻는다. 기억하기를 고르면 같은 실행에서 이어 가며 카드에 보인 문체를 `memory_remember` 로 저장한다. 이 흐름은 [맡은 에이전트의 질문 카드](../../agent/delegated-ask/README.md) 가 바꿨다(스펙 머리의 고침 줄)
- 처음 채우기 지시(`knowledge-seed` 지시문)는 `KnowledgeSeedCheck` 가 아직 가리키지만, 처음 채우기 실행기를 예약하지 않아 쓰이지 않는다. 이 지시문을 지울지는 `knowledge_seed` 테이블을 지우는 PR 에서 함께 정한다
- 기능 묶음은 `backend/quality/src/main/resources/quality/bundles/memory-capture-rules.json` 이다. 블로그 문체 문항(`blog-style-by-card`)은 블로그 연결 없이 대화에 붙여 넣은 글 두 편의 문체를 위임 대상 에이전트에게 정리하게 하고, 기억할지 묻는 질문 카드에서 실행기가 권장 선택지("기억하기")를 고른 뒤 새 대화의 글 초안에 그 문체가 쓰이는지 본다. 받지 않는 에이전트의 지시문에 커리어 기억이 없다는 REQ6 문항도 평가 전용 사용자의 기본 에이전트로는 만들 수 없어 묶음에 넣지 않고 `ContextAssemblerTest` 가 지킨다
- `blog-style-by-card` 문항은 2026-12-11 평가에서 떨어졌다. 맡은 에이전트가 문체를 "인사로 시작한다" 처럼 뭉뚱그려 남겨 새 대화의 초안에 별명이 빠졌다. 그래서 기억 절과 개인 지식 절, 블로그 문체 스킬에 매번 똑같이 쓰는 인사, 별명, 맺음말은 원문 그대로 남기라는 기준을 더했다. 배포 뒤 묶음 `memory-capture-rules` 를 다시 돌려 확인한다. 실제 블로그 계정 연결과 블로그 플러그인이 글을 읽는 실행은 묶음이 타지 않아 사람 계정으로 한 번 왕복해 본다(스펙 REQ10)
