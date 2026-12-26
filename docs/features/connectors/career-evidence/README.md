# 커리어 근거 문서

상태: 일부 구현

covers: `connectors/career/plugin/agent-skills/career-evidence/SKILL.md`, `connectors/career/plugin/src/github.ts`, `connectors/career/scripts/position-recommender/live-postings/policy/role.ts`, `connectors/career/scripts/evidence/extract.ts`, `connectors/career/scripts/plugin-local/workspace.ts`

비서가 커리어 스킬에 따라 사용자마다 그 사람이 직접 준 경력 근거(이력서, 경력기술서 같은 문서)를 받아 그 사용자의 커리어 작업 폴더에 두고, 지원 준비와 이력서, 공고 추천이 그 근거로 판단하게 하는 기능이다.
연결 뒤 시작 단계, 근거 받기와 사본 만들기, 스킬이 근거를 읽는 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 변경과 단계는 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

설계의 PR1(커리어 근거 방식), PR2(대화 문서 첨부와 붙여 넣은 글의 원문 전달), PR4(시작 단추와 전문 에이전트 셸), PR5(GitHub 프로필 저장소와 공고 직무 필터)를 구현했다. 플러그인 설치본 마운트는 아직이다.

처음 볼 곳은 이렇다.

- 근거 스킬: `connectors/career/plugin/agent-skills/career-evidence/SKILL.md`
- 문서를 읽을 사본으로 바꾸기: `connectors/career/scripts/evidence/extract.ts`, 작업 폴더 경로는 `connectors/career/scripts/plugin-local/workspace.ts`
- GitHub 프로필 도구: `connectors/career/plugin/src/github.ts`
- 공고 직무 필터: `connectors/career/scripts/position-recommender/live-postings/policy/role.ts`

## 배포 뒤 확인

품질 묶음 `career-evidence` 가 근거 없음, 링크 근거 받기, 새 버전, 시작 단추의 글, 시작 단계, 공고 직무 범위, 지우기, 붙여 넣은 글의 원문 저장, 공고 조건 질문과 답장 뒤 조회를 대화로 본다. LinkedIn 반영의 저장 확인 문항은 비서가 모든 변경의 표를 보이고 처음 한 번만 묻고 답을 받으면 비서가 저장을 누른다고 설명하는지 본다. 실제 LinkedIn 반영은 사람이 연결한 계정이 필요해 사람 계정으로 확인한다. 문서 올리기는 묶음 문항이 파일을 올리지 못해 사람 계정으로 확인한다.
