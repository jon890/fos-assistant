# 맡은 에이전트의 질문 카드

상태: 설계까지

covers: `docs/features/agent/delegated-ask/spec.md`, `docs/features/agent/delegated-ask/design.md`

비서가 맡긴 일을 하던 에이전트가 확실하지 않은 것을 만나면, 결과 글로 비서에게 돌려주는 대신 왜 묻는지와 선택지, 권장을 갖춘 질문 카드를 그 일의 카드 안에 올리고, 사람이 고른 답을 받아 같은 일을 이어 가는 기능이다.
사람의 답은 작업 선호로 기억해 다음 같은 종류의 질문에서 권장으로 미리 골라 둔다.
[맡긴 일의 계획과 진행](../delegated-work/README.md) 의 첫 갈래인 중간 질문을 상세화한다. 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다. 아직 구현하지 않았다.
