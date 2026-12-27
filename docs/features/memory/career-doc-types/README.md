# 커리어 문서의 종류와 종합 추천

상태: 일부 구현

covers: `docs/features/memory/career-doc-types/spec.md`, `docs/features/memory/career-doc-types/flow.md`, `docs/features/memory/career-doc-types/design.md`

공고 추천이 기억의 제목이 아니라 종류로 커리어 문서를 모으고, 없는 문서가 있어도 다른 기억으로 추천한 뒤 가정한 내용을 저장할지 카드로 묻는 기능이다. 공고 추천에서 확인한 뒤 나머지 커리어 스킬도 종류로 문서를 찾게 바꾼다. 구현한 것은 넷이다. 저장 결과와 같은 글 검사(설계의 PR1), 종류를 붙이고 종류로 찾는 것(설계의 PR2), 실행기가 이번에 따를 기준을 받고 분석 정책 없이도 도는 것(설계의 PR3), 그리고 품질 문항 앞에 커리어 기억을 만들고 끝나면 지우며 문서의 종류를 판정하는 것(설계의 PR4)이다. 공고 추천 스킬이 종류로 문서를 모으는 것, 저장 카드, 그 품질 문항, 나머지 스킬은 아직 구현하지 않았다.

요구와 결정은 [스펙](spec.md), 승인받은 흐름은 [흐름 문서](flow.md), 바꿀 모듈과 데이터, PR 순서는 [기술 설계](design.md) 가 갖는다.
지금의 공고 추천과 시작 단계는 [커리어 근거 문서](../../connectors/career-evidence/README.md), 기억을 찾고 남기는 길은 [기억](../memory/README.md) 이 갖는다.
