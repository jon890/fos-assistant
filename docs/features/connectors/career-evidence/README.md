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

## 정한 규칙

- **대화에서 찾은 공고의 제외 판정은 모델이 아니라 실행기가 한다.** `position check-exclusions` 가 수집기와 같은 비교 코드를 쓴다. 모델이 주소를 비교하면 같은 공고의 판정이 실행마다 달라지기 때문이다. (2026-12-04)
- **판정하지 못한 공고는 추천하지 않는다.** 규칙이 요구하는 식별값이 없거나 주소를 정규화하지 못하면 보류한다. 통과시키면 식별값만 저장한 제외가 조용히 새 제안으로 돌아오기 때문이다. (2026-12-04)
- **식별값은 수집기나 공고 목록이 준 것만 쓴다.** 실행기도 모델도 주소나 제목에서 만들지 않는다. 식별 규칙이 소스마다 달라 만든 값을 믿을 수 없기 때문이다. (2026-12-04)
- **회사의 별칭은 모델이 판단한다.** 실행기는 공백과 대소문자만 같게 본다. 법인명과 브랜드명의 관계는 코드로 알 수 없기 때문이다. (2026-12-04)
- **면접 연습의 후보자 맥락은 정해진 칸으로만 채운다.** 현재 역할과 경력 수준, 경험의 경계(직접, 옆에서, 공부만), 현재 지원 대상이다. 칸이 정해져야 빠진 것을 확인할 수 있기 때문이다. (2026-12-04)
- **맥락을 어디서 읽을지는 `CAREER_MEMORY` 로 명시한다.** 작업 폴더의 맥락 문서(`context`)와 사용자가 채운 파일(`file`) 가운데 하나이고, 값이 없으면 실패한다. 자동으로 고르면 다른 맥락으로 연습해도 알 수 없기 때문이다. (2026-12-04)
- **맥락 본문은 모델이 읽는다.** 실행기는 본문을 해석하지 않으므로 `context` 를 쓰면 칸의 값까지 검사하지 못한다. (2026-12-04)

판정 코드는 `connectors/career/scripts/position-recommender/check_exclusions.ts`, 맥락 읽기는 `connectors/career/scripts/interview-drill/memory.ts` 다. 저장 자리와 기준 버전의 까닭은 [커리어 플러그인 ADR 목록](../../../../connectors/career/docs/adr/INDEX.md) 이 갖는다.

## 배포 뒤 확인

품질 묶음 `career-evidence` 가 근거 없음, 링크 근거 받기, 새 버전, 시작 단추의 글, 시작 단계, 공고 직무 범위, 지우기, 붙여 넣은 글의 원문 저장, 공고 조건 질문과 답장 뒤 조회를 대화로 본다. LinkedIn 반영의 저장 확인 문항은 비서가 모든 변경의 표를 보이고 처음 한 번만 묻고 답을 받으면 비서가 저장을 누른다고 설명하는지 본다. 실제 LinkedIn 반영은 사람이 연결한 계정이 필요해 사람 계정으로 확인한다. 문서 올리기는 묶음 문항이 파일을 올리지 못해 사람 계정으로 확인한다.
