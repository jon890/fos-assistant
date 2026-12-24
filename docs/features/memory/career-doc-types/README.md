# 커리어 문서의 종류와 종합 추천

상태: 일부 구현

covers: `docs/features/memory/career-doc-types/spec.md`, `docs/features/memory/career-doc-types/flow.md`, `docs/features/memory/career-doc-types/design.md`

공고 추천이 기억의 제목이 아니라 종류로 커리어 문서를 모으고, 없는 문서가 있어도 다른 기억으로 추천한 뒤 가정한 내용을 저장할지 카드로 묻는 기능이다. 공고 추천에서 확인한 뒤 나머지 커리어 스킬도 종류로 문서를 찾게 바꾼다. 저장 결과와 같은 글 검사(설계의 PR1)만 구현했고, 종류 칸과 추천, 평가, 스킬은 아직이다.

요구와 결정은 [스펙](spec.md), 승인받은 흐름은 [흐름 문서](flow.md), 바꿀 모듈과 데이터, PR 순서는 [기술 설계](design.md) 가 갖는다.
지금의 공고 추천과 시작 단계는 [커리어 근거 문서](../../connectors/career-evidence/README.md), 기억을 찾고 남기는 길은 [기억](../memory/README.md) 이 갖는다.
