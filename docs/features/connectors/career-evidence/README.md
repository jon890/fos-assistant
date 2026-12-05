# 커리어 근거 문서

상태: 일부 구현

상태: 구현 중

커리어 플러그인이 사용자마다 그 사람이 직접 준 경력 근거(이력서, 경력기술서 같은 문서)를 받아 그 사용자의 커리어 작업 폴더에 두고, 지원 준비와 이력서, 공고 추천이 그 근거로 판단하게 하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `connectors/career/plugin/agent-skills/career-evidence/SKILL.md`, `connectors/career/plugin/src/github.ts`, `connectors/career/scripts/position-recommender/live-postings/policy/role.ts`, `connectors/career/scripts/evidence/extract.ts`, `connectors/career/scripts/plugin-local/workspace.ts`

## 요구

설계의 PR1(커리어 근거 방식), PR2(대화 문서 첨부와 붙여 넣은 글의 원문 전달), PR4(시작 단추와 전문 에이전트 셸), PR5(GitHub 프로필 저장소와 공고 직무 필터)를 구현했다. 플러그인 설치본 마운트는 아직이다.

- 근거 폴더는 늘 `<작업 폴더>/evidence` 다. 실행기 `workspace paths` 가 `evidenceDir` 로 낸다. 옛 설정 `CAREER_EVIDENCE_DIR` 은 읽지 않고, git 최신 검사(`package check-sources`)는 없다.
- 에이전트 스킬 `career-evidence` 가 근거 받기(붙여 넣은 글, 공개 웹 문서와 공개 GitHub 저장소 링크, 대화에 올린 문서 파일 경로), 목록, 새 버전, 지우기, 링크 근거 다시 받기를 시킨다. 원본은 `originals/`, 읽을 사본은 `readable/`, 대신한 이전 버전은 `previous/`, 목록은 `index.md` 다.
- 실행기 `evidence extract --input <파일> --out <파일>` 이 PDF, DOCX 를 읽을 Markdown 사본으로 바꾸고 MD, TXT 는 복사한다. 형식은 확장자로 정하고 본문 머리로 확인한다. 글이 없는 PDF 는 `EVIDENCE_NO_TEXT` 로 거절한다.
- 같은 스킬의 「청한 일에 필요한 정보」 표를 지원 준비, 이력서, 공고 추천, 면접 연습 스킬이 시작할 때 읽는다. 지원 준비와 이력서는 근거, 공고 추천은 「커리어: 역할 선호」, 면접 연습은 「커리어: 현재 경력」 과 「커리어: 지원 상태」 가 필요하다. 없으면 시작 단계로 안내하고, 공고 추천은 지원 상태 없이도 돈다.
- 시작 단계는 찾는 직무, 보고 싶은 공고와 회사, 경력 근거를 묻고, 동의한 맥락 문서만 기억에 남기며 회사는 공고 추천의 회사 선호에 넣는다.
- 커리어 스킬이 셸에 요구하는 env 는 `CLAUDE_PLUGIN_ROOT` 하나다. 대시보드는 설치본 마운트를 설정한 docker 셸에서 붙인 플러그인의 설치본을 읽기 전용으로 붙이고 그 경로를 넘긴다. 사용자가 연결만으로 전문 에이전트에서 쓰려면 전문 에이전트 셸도 배포되어야 한다.
- 사용자는 기본 대화에 PDF, DOCX, MD, TXT 문서를 올릴 수 있고, 에이전트는 실행 입력의 문서 참조 구역에 적힌 경로로 읽는다. 규칙은 [사진 첨부](../../chat/attachment/README.md) 의 "대화 문서 첨부" 가 갖는다.
- 기본 비서는 붙여 넣은 글을 `agent_delegate` 의 `with_user_message` 로 넘긴다. Control Plane 이 원문을 "보낸 글.txt" 로 저장해 그 경로를 커리어 에이전트에게 준다. 규칙은 [에이전트 팀](../../agent/agent-team/README.md) 의 "보낸 글의 원문 넘기기" 가 갖는다.
- GitHub 프로필 도구는 연결한 token 의 계정(`GET /user` 의 `login`)으로 `<login>/<login>` 저장소를 정한다. 한 도구 호출에서 한 번 읽는다. 운영 값 `CAREER_GITHUB_PROFILE_REPO` 와 `operator_env` 는 없다. 저장소가 없거나 권한 밖이면 만들지 않고 `CAREER_GITHUB_FORBIDDEN` 과 그 저장소 이름(`repo`)을 돌려주며, 스킬이 사용자에게 GitHub 에서 저장소를 만들거나 권한을 확인하라고 안내한다.
- 공고 수집 필터(`position-recommender/live-postings/policy/role.ts`, `keywords.ts`)는 개발 조직의 기술 직무를 모두 남긴다. PM, PO, 기획, 리드, 연구직, QA, 보안, 제목만으로 직무를 모르는 공고도 남기고, 알려진 비기술 직무와 계약직, 인턴만 뺀다. 그 사용자에게 맞는지는 `position-recommender` 스킬이 기억 "커리어: 역할 선호" 로 고른다(판정 기준의 `RULE-ROLE-FIT`). 예전에 모든 사용자에게 적용하던 "AI 업무가 없는 백엔드 제외" 는 `career-evidence` 스킬이 근거를 옮길 때 역할 선호에 넣을지 묻는다.
- 사용자는 「에이전트 작업 폴더」 화면에서 근거 파일을 보고 지운다. 지운 파일이 목록에 남으면 스킬이 다음에 목록을 읽을 때 뺀다.

- 커리어를 연결하면 연결 완료 안내에 "커리어 시작하기" 단추가 보이고, 전문 에이전트가 바로 쓸 수 있을 때 누르면 시작 단계를 청하는 글이 기본 대화로 간다. 커리어처럼 셸이 필요한 플러그인의 전문 에이전트는 만들 때 셸, 파일, 코드 실행 도구를 켜 보고, 정책이 받지 않으면 셸 없이 만든다. 화면과 응답은 [플러그인 연결](../connector/README.md) 의 "연결 뒤 전문 에이전트에 붙이기", 만드는 순서는 [에이전트 팀](../../agent/agent-team/README.md) 의 "전문 에이전트 만들기" 가 갖는다.

품질 묶음 `career-evidence` 가 근거 없음, 링크 근거 받기, 새 버전, 시작 단추의 글, 시작 단계, 공고 직무 범위, 지우기, 붙여 넣은 글의 원문 넘기기를 대화로 본다. LinkedIn 반영의 저장 확인 문항은 커리어 에이전트가 저장 직전에 선택 카드로 묻고 답을 받으면 비서가 저장을 누른다고 설명하는지 본다. 실제 LinkedIn 반영은 사람이 연결한 계정이 필요해 사람 계정으로 확인한다. 문서 올리기는 묶음 문항이 파일을 올리지 못해 사람 계정으로 확인한다.
