# 공고 분석을 날마다 이어 쓰고 표로 내보내기

상태: 일부 구현

covers: `connectors/career/runner/position-recommender/`, `connectors/career/runner/lib/career-store/positions/`

공고 추천이 전날의 분석을 이어 쓰고, 어느 모델이 분석했는지 남기고, 결과를 구글 시트의 표로도 내보내는 기능이다.
전날의 분석을 이어 쓰기와 모델 기록은 구현했고, 구글 시트로 내보내기는 아직 없다.
지금의 공고 추천은 [커리어 근거 문서](../career-evidence/README.md) 와 [커리어 문서의 종류와 종합 추천](../../memory/career-doc-types/README.md) 이 갖는다. 합의한 변경은 [스펙](spec.md), 모듈과 데이터, PR 순서는 [기술 설계](design.md) 가 갖는다.
