# 선택을 바꿀 사실 알리기

상태: 일부 구현

covers: `backend/core/src/main/java/com/bifos/assistant/context/application/ConnectedFactsInstructions.java`, `backend/core/src/main/resources/quality/bundles/connected-facts.json`

비서가 일을 하다가 연결된 다른 서비스나 사용자의 기록에 선택을 바꿀 만한 사실이 있으면 스스로 읽고, 정말 달라질 때만 고르기 전에 한 문장으로 알리는 기능이다.
요구와 결정은 [스펙](spec.md), 그림은 [흐름 문서](flow.md) 가 갖는다.

- 대화 실행의 공통 지시에 "선택을 바꿀 사실 알리기" 절이 든다. 원본은 `ConnectedFactsInstructions` 다. 사람이 연 대화와 거기서 맡긴 하위 작업(구매, 예매)이 같은 절을 받는다.
- 예약 작업과 먼저 살펴보기에는 넣지 않는다. 곧 고를 사람이 없기 때문이다.
- 무엇을 읽고 언제 알릴지는 모델이 정한다. 서버에는 예산 비교, 일정 비교, 서비스 종류 판단이 없다.
- `purchase_candidates` 의 구매 예산(`budgetKrw`)에는 사용자가 말한 상한만 넣는다. 다른 서비스에서 읽은 금액을 넣으면 서버가 결제를 막기 때문이다.

## 남은 일

실제 모델로 품질 묶음 `connected-facts` 를 돌려 확인하지 않았다. 문항을 3번씩 모두 통과하고, 이 절이 있을 때와 없을 때 답이 나오기까지 걸린 시간을 비교하면 상태를 "구현됨" 으로 바꾼다.
로컬에서는 `node scripts/dev/local-regress.ts --scenario connected-facts` 로 돌린다.
평가 사용자에게는 연결한 서비스가 없어 문항은 기억에 남긴 사실을 읽게 한다. 실제 연결을 읽는 것은 연결이 있는 계정으로 따로 확인한다.
