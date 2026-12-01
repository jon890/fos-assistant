# 커리어 근거 문서

커리어 플러그인이 사용자마다 그 사람이 직접 준 경력 근거(이력서, 경력기술서 같은 문서)를 받아 그 사용자의 커리어 작업 폴더에 두고, 지원 준비와 이력서, 공고 추천이 그 근거로 판단하게 하는 기능이다. 합의한 변경과 단계는 [스펙](career-evidence/spec.md), 구조와 PR 나눔은 [설계](career-evidence/design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `connectors/career/plugin/agent-skills/application-package-writer/references/evidence-source-freshness.md`, `connectors/career/scripts/application-package/check_evidence_sources.ts`, `connectors/career/scripts/plugin-local/workspace.ts`

## 요구

아직 구현하지 않았다. 스펙 확인과 기술 설계까지 마쳤다(2026-12-01).
지금 커리어 스킬은 운영이 실행 공간에 읽기 전용으로 붙인 근거 폴더를 환경 변수 `CAREER_EVIDENCE_DIR` 로 읽고, 지원 준비를 시작할 때 그 폴더가 원격 git 저장소보다 뒤처졌는지 검사한다.
커리어 플러그인의 지금 구성은 [플러그인 연결](connector.md) 의 「커리어 플러그인 이전 설계」 가 갖는다.
