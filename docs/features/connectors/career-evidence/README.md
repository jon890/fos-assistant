# 커리어 근거 문서

상태: 일부 구현

상태: 구현 중

커리어 플러그인이 사용자마다 그 사람이 직접 준 경력 근거(이력서, 경력기술서 같은 문서)를 받아 그 사용자의 커리어 작업 폴더에 두고, 지원 준비와 이력서, 공고 추천이 그 근거로 판단하게 하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `connectors/career/plugin/agent-skills/career-evidence/SKILL.md`, `connectors/career/scripts/evidence/extract.ts`, `connectors/career/scripts/plugin-local/workspace.ts`

## 요구

설계의 PR1(커리어 근거 방식)과 PR2(대화 문서 첨부와 붙여 넣은 글의 원문 전달)를 구현했다. 플러그인 설치본 마운트, 시작 단추, GitHub 프로필 저장소 자동 결정, 공고 직무 필터는 아직이다.

- 근거 폴더는 늘 `<작업 폴더>/evidence` 다. 실행기 `workspace paths` 가 `evidenceDir` 로 낸다. 옛 설정 `CAREER_EVIDENCE_DIR` 은 읽지 않고, git 최신 검사(`package check-sources`)는 없다.
- 에이전트 스킬 `career-evidence` 가 근거 받기(붙여 넣은 글, 공개 웹 문서와 공개 GitHub 저장소 링크, 대화에 올린 문서 파일 경로), 목록, 새 버전, 지우기, 링크 근거 다시 받기를 시킨다. 원본은 `originals/`, 읽을 사본은 `readable/`, 대신한 이전 버전은 `previous/`, 목록은 `index.md` 다.
- 실행기 `evidence extract --input <파일> --out <파일>` 이 PDF, DOCX 를 읽을 Markdown 사본으로 바꾸고 MD, TXT 는 복사한다. 형식은 확장자로 정하고 본문 머리로 확인한다. 글이 없는 PDF 는 `EVIDENCE_NO_TEXT` 로 거절한다.
- 같은 스킬의 「청한 일에 필요한 정보」 표를 지원 준비, 이력서, 공고 추천, 면접 연습 스킬이 시작할 때 읽는다. 지원 준비와 이력서는 근거, 공고 추천은 「커리어: 역할 선호」, 면접 연습은 「커리어: 현재 경력」 과 「커리어: 지원 상태」 가 필요하다. 없으면 시작 단계로 안내하고, 공고 추천은 지원 상태 없이도 돈다.
- 시작 단계는 찾는 직무, 보고 싶은 공고와 회사, 경력 근거를 묻고, 동의한 맥락 문서만 기억에 남기며 회사는 공고 추천의 회사 선호에 넣는다.
- 커리어 스킬이 셸에 요구하는 env 는 `CLAUDE_PLUGIN_ROOT` 하나다. 대시보드 plugin 의 정책 env 허용 목록은 그대로다.
- 사용자는 기본 대화에 PDF, DOCX, MD, TXT 문서를 올릴 수 있고, 에이전트는 실행 입력의 문서 참조 구역에 적힌 경로로 읽는다. 규칙은 [사진 첨부](../../chat/attachment/README.md) 의 "대화 문서 첨부" 가 갖는다.
- 기본 비서는 붙여 넣은 글을 `agent_delegate` 의 `with_user_message` 로 넘긴다. Control Plane 이 원문을 "보낸 글.txt" 로 저장해 그 경로를 커리어 에이전트에게 준다. 규칙은 [에이전트 팀](../../agent/agent-team/README.md) 의 "보낸 글의 원문 넘기기" 가 갖는다.
- 사용자는 「에이전트 작업 폴더」 화면에서 근거 파일을 보고 지운다. 지운 파일이 목록에 남으면 스킬이 다음에 목록을 읽을 때 뺀다.

품질 묶음 `career-evidence` 가 근거 없음, 링크 근거 받기, 새 버전, 시작 단계, 지우기, 붙여 넣은 글의 원문 넘기기를 대화로 본다. 문서 올리기는 묶음 문항이 파일을 올리지 못해 사람 계정으로 확인한다.
