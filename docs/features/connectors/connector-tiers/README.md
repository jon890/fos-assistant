# 안정 플러그인과 실험 플러그인

상태: 일부 구현

"외부 서비스 연결"에서 플러그인의 설명을 읽고 안정 또는 실험 구역에서 연결할 서비스를 찾는 기능이다. 합의한 요구와 결정은 [스펙](spec.md), 구현 구조와 PR 나눔은 [설계](design.md)에 있다.

지금은 대표 설명만 바뀌었다. 저장소 플러그인의 `assistant.json` `description` 은 할 수 있는 일과 승인 범위를 쓰고 로그인 문구를 쓰지 않는다. 쓰는 기준은 [`connectors/README.md`](../../../../connectors/README.md) 의 "assistant.json" 표가 갖고, `hermes/tests/test_connectors_contract.py` 가 로그인 문구를 막는다. 안정과 실험 구역, 사용 사례 추천의 등급 적용은 아직 없다.

covers: `docs/features/connectors/connector-tiers/spec.md`
