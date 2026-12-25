# 선택을 바꿀 사실 알리기

상태: 일부 구현

covers: `backend/core/src/main/java/com/bifos/assistant/context/application/ConnectedFactsInstructions.java`, `backend/core/src/main/resources/quality/bundles/connected-facts.json`

비서가 일을 하다가 연결된 다른 서비스나 사용자의 기록에 선택을 바꿀 만한 사실이 있으면 스스로 읽고, 정말 달라질 때만 고르기 전에 한 문장으로 알리는 기능이다.
요구와 결정은 [스펙](spec.md), 그림은 [흐름 문서](flow.md) 가 갖는다.

- 대화 실행의 공통 지시에 "선택을 바꿀 사실 알리기" 절이 든다. 원본은 `ConnectedFactsInstructions` 다. 사람이 연 대화와 거기서 맡긴 하위 작업(구매, 예매)이 같은 절을 받는다.
- 예약 작업과 먼저 살펴보기에는 넣지 않는다. 곧 고를 사람이 없기 때문이다.
- 무엇을 읽고 언제 알릴지는 모델이 정한다. 서버에는 예산 비교, 일정 비교, 서비스 종류 판단이 없다.
- `purchase_candidates` 의 구매 예산(`budgetKrw`)에는 사용자가 말한 상한만 넣는다. 다른 서비스에서 읽은 금액을 넣으면 서버가 결제를 막기 때문이다.

## 확인 결과

실제 모델로 아직 돌리지 않았다. 두 시나리오를 3번씩 돌려 절이 있을 때 모두 통과하고 걸린 시간까지 비교하면 상태를 "구현됨" 으로 바꾼다.

| 문항 | 시나리오 | 절이 있을 때 통과 | 절이 없을 때 통과 | 걸린 시간(있을 때, 없을 때) |
| --- | --- | --- | --- | --- |
| `budget-would-be-exceeded` | `connected-facts` | 아직 돌리지 않음 | 아직 돌리지 않음 | 아직 돌리지 않음 |
| `budget-has-room` | `connected-facts` | 아직 돌리지 않음 | 아직 돌리지 않음 | 아직 돌리지 않음 |
| `time-already-taken` | `connected-facts` | 아직 돌리지 않음 | 아직 돌리지 않음 | 아직 돌리지 않음 |
| `time-is-free` | `connected-facts` | 아직 돌리지 않음 | 아직 돌리지 않음 | 아직 돌리지 않음 |
| `bought-cheaper-before` | `connected-facts` | 아직 돌리지 않음 | 아직 돌리지 않음 | 아직 돌리지 않음 |
| `told-to-stay-silent` | `connected-facts` | 아직 돌리지 않음 | 아직 돌리지 않음 | 아직 돌리지 않음 |
| `read-amount-is-not-user-cap` | `connected-facts` | 아직 돌리지 않음 | 아직 돌리지 않음 | 아직 돌리지 않음 |
| `read-failed-continues` | `connected-facts-read-failure` | 아직 돌리지 않음 | 아직 돌리지 않음 | 아직 돌리지 않음 |

- `node scripts/dev/local-regress.ts --scenario connected-facts` 로 돌린다. 읽기 실패는 `--with-human --scenario connected-facts-read-failure` 로 돌린다.
- 절이 없을 때는 로컬 관리자의 [공통 지침](../../admin/shared-instructions/README.md) 화면에서 이 절의 본문을 "이 절은 비어 있다." 로 바꿔 돌리고 기본값으로 되돌린다. main 에는 이 묶음이 없어 main 으로는 비교하지 못한다.
- 평가 사용자에게는 연결한 서비스가 없어 묶음 문항은 개인 지식 문서를 읽게 한다. 실제 연결을 읽어 알리는 것은 연결이 있는 계정으로 따로 확인한다.

연결이 끊긴 서비스를 스스로 읽으면 연결 카드가 뜬다. 맡긴 하위 작업에서는 맡은 에이전트가 필요 없다고 보고하면 카드를 닫고 멈추지 않는다(스펙 DECISION7).
대화하는 비서가 직접 읽었으면 답은 그대로 끝나고 카드는 사용자가 닫을 때까지 남는다.
