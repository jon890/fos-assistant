# rule-63

Hermes core를 고치기 전에 plugin·profile·API 경계를 쓰고, 새 Hermes 내부 의존은 같은 변경에 계약 테스트로 선언한다.

검사: [Hermes 계약](../../hermes/tests/hermes_contract.py), [리뷰](../../docs/code-review.md)

## 까닭

Hermes를 올릴 때 자체 core 패치를 계속 유지하는 부담을 만들지 않고, 기대던 내부 지점의 변경을 자동으로 발견한다.

## 예외와 검토 범위

plugin·profile·API server로 풀 수 없는 경우 ADR-001의 검토 순서를 먼저 따른다.
새 의존은 같은 커밋에 선언한다.
fake Hermes도 실제 응답 칸과 모양을 따른다.
실제 동작 계약은 [Hermes 계약 목록](../../hermes/docs/contract/INDEX.md)에서 주제별로 찾는다.

## 이 저장소의 사례

[ADR-001](../../docs/adr/ADR-001-hermes를-런타임으로-두고-core를-고치지-않는다.md)은 자체 core 패치 전에 검토할 확장 경계를 정한다.
[hermes_contract.py](../../hermes/tests/hermes_contract.py)는 plugin이 기대는 Hermes 내부 계약을 확인한다.

## 리뷰가 보는 것

계약 테스트는 선언된 의존만 확인한다.
리뷰는 core를 고치는 변경이 ADR-001의 검토 순서를 거쳤는지 본다.
새 Hermes 내부 의존이 같은 변경에 선언됐는지, fake Hermes 가 실제 응답의 칸과 모양보다 너그럽게 답하도록 바뀌지 않았는지 [Hermes 계약](../../hermes/docs/contract/INDEX.md)과 대조한다.
