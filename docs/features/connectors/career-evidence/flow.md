# 커리어 근거 문서의 흐름

사용자가 커리어 플러그인을 연결한 때부터 시작 단계에서 경력 근거를 받아 작업 폴더에 두고, 지원 준비와 이력서, 공고 추천, 면접 연습 스킬이 그 근거를 읽을 때까지의 흐름이다.

대조: 2026-12-21 (사용자 결정에 따라 비서의 직접 처리로 갱신)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  connect[사용자가 커리어를 연결한다]:::web
  start[연결 완료 안내의 커리어 시작하기 단추가 시작 글을 기본 대화로 보낸다]:::web
  steps[시작 단계가 찾는 직무, 공고와 회사, 경력 근거를 묻는다]:::hermes
  give{근거를 어떻게 주는가}:::web
  paste[비서가 붙여 넣은 글을 원문 그대로 쓴다]:::hermes
  file[대화에 올린 PDF, DOCX, MD, TXT 의 경로를 읽는다]:::cp
  link[공개 링크나 연결한 GitHub에서 근거를 받는다]:::plugin
  extract[evidence extract 가 읽을 Markdown 사본을 만든다]:::plugin
  store[originals, readable, index.md 에 둔다]:::plugin
  skills[지원 준비, 이력서, 공고 추천, 면접 연습 스킬이 필요한 정보를 읽는다]:::hermes
  missing[없으면 시작 단계로 안내한다]:::hermes

  connect --> start --> steps --> give
  give -- 붙여 넣기 --> paste --> store
  give -- 파일 --> file --> extract
  give -- 링크 --> link --> store
  extract --> store --> skills
  skills -.-> missing --> steps

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델과 스킬, 분홍은 커리어 플러그인과 실행기다.

| 단계 | 맡는 층 | 자세한 곳 |
| --- | --- | --- |
| 시작 단추와 시작 단계 | 화면, Hermes | [요구](#요구), [플러그인 연결](../connector/flow.md) 의 "연결 뒤 붙이기" |
| 근거 받기와 사본 | Control Plane, 플러그인 | [요구](#요구) |
| 스킬이 근거를 읽기 | Hermes | [요구](#요구) |

## 멈춤과 실패

- 글이 없는 PDF 는 `EVIDENCE_NO_TEXT` 로 거절한다.
- GitHub 프로필 저장소가 없거나 권한 밖이면 만들지 않고 `CAREER_GITHUB_FORBIDDEN` 과 저장소 이름을 돌려준다.
- 사용자가 화면에서 근거 파일을 지우면, 목록에 남은 항목은 스킬이 다음에 목록을 읽을 때 뺀다.

## 요구

설계의 PR1(커리어 근거 방식), PR2(대화 문서 첨부와 붙여 넣은 글의 원문 전달), PR4(시작 단추와 전문 에이전트 셸), PR5(GitHub 프로필 저장소와 공고 직무 범위)를 구현했다. 플러그인 설치본 마운트는 아직이다.

- 근거 폴더는 늘 `<작업 폴더>/evidence` 다. 실행기 `workspace paths` 가 `evidenceDir` 로 낸다. 옛 설정 `CAREER_EVIDENCE_DIR` 은 읽지 않고, git 최신 검사(`package check-sources`)는 없다.
- 에이전트 스킬 `career-evidence` 가 근거 받기(붙여 넣은 글, 공개 링크, 연결한 GitHub의 저장소 자료, 대화에 올린 문서 파일 경로), 목록, 새 버전, 지우기, 링크 근거 다시 받기를 시킨다. 원본은 `originals/`, 읽을 사본은 `readable/`, 대신한 이전 버전은 `previous/`, 목록은 `index.md` 다.
- 실행기 `evidence extract --input <파일> --out <파일>` 이 PDF, DOCX 를 읽을 Markdown 사본으로 바꾸고 MD, TXT 는 복사한다. 형식은 확장자로 정하고 본문 머리로 확인한다. 글이 없는 PDF 는 `EVIDENCE_NO_TEXT` 로 거절한다.
- 같은 스킬의 「청한 일에 필요한 정보」 표를 지원 준비, 이력서, 공고 추천, 면접 연습 스킬이 시작할 때 읽는다. 지원 준비와 이력서는 근거, 공고 추천은 이번 요청이나 역할 선호 기억에서 찾는 직무를 확인하고, 부족한 값만 질문 카드로 물어 같은 일을 이어 간다. 면접 연습은 「커리어: 현재 경력」 과 「커리어: 지원 상태」 가 필요하다. 공고 추천은 지원 상태 없이도 돈다. 명시 조건으로 몇 개의 공개 공고를 찾는 일회성 조회는 웹 검색으로 진행하고 개인 맞춤 분석 정책과 실행기를 쓰지 않는다.
- 시작 단계는 찾는 직무, 보고 싶은 공고와 회사, 경력 근거를 묻고, 동의한 맥락 문서만 기억에 남기며 회사는 공고 추천의 회사 선호에 넣는다.
- 공고 추천에서 사용자가 역할 선호 저장을 고르면 `position-recommender` 스킬이 작업용 파일을 쓰기 전에 "커리어: 역할 선호" 기억에 남긴다. 작업용 파일은 기억이 아니다. 기억 도구가 저장했다고 답할 때만 저장했다고 알리고, 남기지 못하면 추천은 이어 가면서 저장하지 못한 까닭을 최종 답변에 적는다. 맡은 일에서는 질문 카드의 저장 선택지(`save`)로 묻고, 사용자가 고르면 서버가 카드에 보인 본문을 저장한다. 예약 작업과 아침 브리핑이 맡긴 일도 같다. 규칙은 [맡은 에이전트의 질문 카드](../../agent/delegated-ask/design.md#카드에서-고른-저장) 가 갖는다.
- 커리어 스킬이 셸에 요구하는 env 는 `CLAUDE_PLUGIN_ROOT` 하나다. 대시보드는 설치본 마운트를 설정한 docker 셸에서 붙인 플러그인의 설치본을 읽기 전용으로 붙이고 그 경로를 넘긴다. 사용자가 연결만으로 전문 에이전트에서 쓰려면 전문 에이전트 셸도 배포되어야 한다.
- 사용자는 기본 대화에 PDF, DOCX, MD, TXT 문서를 올릴 수 있고, 에이전트는 실행 입력의 문서 참조 구역에 적힌 경로로 읽는다. 규칙은 [사진 첨부](../../chat/attachment/flow.md) 의 "대화 문서 첨부" 가 갖는다.
- 기본 비서는 커리어 스킬을 읽고 `write_file` 로 붙여 넣은 글을 근거 폴더에 원문 그대로 쓴다. 목록 파일을 갱신한 뒤 사용자에게 저장 결과를 알려 준다. 직접 대화의 공고 조건은 답 끝 `<ask>` 카드로 묻고 다음 사용자 답으로 이어 간다.
- GitHub 프로필 도구는 연결한 token 의 계정(`GET /user` 의 `login`)으로 `<login>/<login>` 저장소를 정한다. 한 도구 호출에서 한 번 읽는다. 운영 값 `CAREER_GITHUB_PROFILE_REPO` 와 `operator_env` 는 없다. 저장소가 없거나 권한 밖이면 만들지 않고 `CAREER_GITHUB_FORBIDDEN` 과 그 저장소 이름(`repo`)을 돌려주며, 스킬이 사용자에게 GitHub 에서 저장소를 만들거나 권한을 확인하라고 안내한다.
- 공고 수집(`position-recommender/live-postings/`)은 직무와 고용 형태의 낱말로 공고를 빼지 않는다. 마감, 중복, 대상 회사와 근무지, 주소 형식처럼 사실로 정해지는 것만 코드가 거른다. 남은 공고는 번호, 회사, 제목, 고용 형태의 목록으로 모델에게 주고, 한 파일의 줄 수를 넘으면 파일을 나눈다. 그 사용자에게 맞는지는 `position-recommender` 스킬이 현재 요청과 역할 선호 기억으로 고른다(판정 기준의 `RULE-ROLE-PICK`, `RULE-ROLE-FIT`). 예전에 모든 사용자에게 적용하던 "AI 업무가 없는 백엔드 제외" 는 `career-evidence` 스킬이 근거를 옮길 때 역할 선호에 넣을지 묻는다.
- 사용자는 「에이전트 작업 폴더」 화면에서 근거 파일을 보고 지운다. 지운 파일이 목록에 남으면 스킬이 다음에 목록을 읽을 때 뺀다.

- 커리어를 연결하면 연결 완료 안내에 "커리어 시작하기" 단추가 보이고, 전문 에이전트가 바로 쓸 수 있을 때 누르면 시작 단계를 청하는 글이 기본 대화로 간다. 커리어처럼 셸이 필요한 플러그인의 전문 에이전트는 만들 때 셸, 파일, 코드 실행 도구를 켜 보고, 정책이 받지 않으면 셸 없이 만든다. 화면과 응답은 [플러그인 연결](../connector/flow.md) 의 "연결 뒤 붙이기", 만드는 순서는 [에이전트 팀](../../agent/agent-team/flow.md) 의 "전문 에이전트 만들기" 가 갖는다.
