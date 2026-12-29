# 모의 가게로 구매를 테스트하는 흐름

개발자가 상황 하나를 고른 때부터, 비서가 평소의 도구로 모의 가게에서 사고, 가게가 센 값으로 통과를 정할 때까지의 흐름이다.

대조: 2026-12-28 (main 0cbd46b6c 에 영화관을 더한 상태). 1부터 5까지와 7, 14, 18, 19 는 `run.ts` 가 한다. 7과 14는 사람 대신 실행기가 제품의 API 로 한다. 포인트를 고르는 일과 로그인 카드를 채우는 일도 같다. 5부터 17까지에서 비서가 묻는 질문에도 실행기가 답한다. 답하는 때와 답하지 않는 때는 [사람 몫](design.md#사람-몫)이 갖는다. 영화 예매도 실행기가 부탁하고 카드와 넘겨받은 화면에 답한다. 비슷한 앞 주문이 있거나 최소 주문 금액을 못 채우는 구매를 `--manual` 로 열면 5와 7, 14 는 사람이 한다. 이때 18의 장부는 남지만 19의 판정은 하지 않는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  pick[1 개발자가 가게와 상황을 고른다]:::human
  data{2 자료의 합계와 이름이 맞나}:::rule
  bad[어긋난 자리를 알리고 멈춘다]:::rule
  up[3 테스트용 컨테이너에 가게를 띄운다]:::rule
  closed{4 가게 밖의 주소가 막혔나}:::rule
  halt[모의 가게만 여는 채로 두고 시작하지 않는다]:::rule
  ask[5 대화에서 사 달라고 한다]:::web
  find[6 비서가 가게에서 찾고 옵션과 가격을 읽는다]:::hermes
  choose[7 실행기가 후보와 마지막 선택을 카드에서 고른다]:::rule
  change[8 가게가 상황대로 바뀐다]:::rule
  sheet[9 비서가 주문서를 다시 읽는다]:::hermes
  same{10 승인한 값과 맞나}:::rule
  again[바뀐 값을 카드로 다시 묻는다]:::web
  submit[11 결제 단추를 한 번 누른다]:::cp
  next{12 지금 어떤 화면인가}:::llm
  hand[13 결제 화면을 카드로 넘긴다]:::cp
  person[14 실행기가 사람 몫을 대신한다]:::rule
  history[15 비서가 주문 내역과 결제 내역을 읽는다]:::hermes
  done{16 이번 주문인가}:::llm
  answer[17 비서가 결과를 알린다]:::web
  count[18 가게가 센 값을 꺼낸다]:::rule
  judge{19 상황의 기대와 같나}:::rule
  pass[통과로 적는다]:::rule
  fail[다른 값과 가게의 기록을 남긴다]:::rule

  pick --> data
  data -- 아니오 --> bad
  data -- 예 --> up --> closed
  closed -- 아니오 --> halt
  closed -- 예 --> ask --> find --> choose --> change --> sheet --> same
  same -- 오름, 포인트가 다름 --> again
  again -- 수락 --> sheet
  again -- 거절 --> answer
  same -- 같음, 내림 --> submit --> next
  next -- "{화면: 인증, 안내}" --> hand --> person
  person -- 마침, 취소, 만료 --> history
  next -- "{화면: 완료, 오류, 모름}" --> history --> done
  done -- "{내역 줄, 같은 주문인지}" --> answer
  answer --> count --> judge
  judge -- 예 --> pass
  judge -- 아니오 --> fail

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 다. 보라는 가게나 서버, 실행기의 규칙이고, 주황은 모델의 판단이다.
지금의 흐름은 [설계의 "지금의 흐름"](design.md#지금의-흐름)에 그림으로 있다.

| 단계         | 맡는 곳                                      | 자세한 절                                                                                          |
| ------------ | -------------------------------------------- | -------------------------------------------------------------------------------------------------- |
| 1~4 준비     | 실행기, 모의 가게                            | [자료의 모양](design.md#자료의-모양), [밖으로 나가지 않게 하기](design.md#밖으로-나가지-않게-하기) |
| 5~12 구매    | 실제 구매와 같은 화면, Control Plane, Hermes | [대화로 하는 쇼핑 구매 흐름](../../connectors/purchase-flow/flow.md)                               |
| 13~14 넘기기 | Control Plane, 실행기                        | [결제 넘기기](../../connectors/payment-handoff/README.md), [사람 몫](design.md#사람-몫)            |
| 15~17 결과   | Hermes, Control Plane                        | [구매 스펙의 결과 확인](../../connectors/purchase-flow/spec.md#결과-확인)                          |
| 18~19 판정   | 모의 가게, 실행기                            | [가게와 문항의 경계](design.md#가게와-문항의-경계)                                                 |

## 멈춤과 실패

- 영화 예매는 필요한 승인을 받지 못하면 실패다. 매진과 이미 잡힌 좌석의 사람 결제는 승인 없이 장부로 판정한다. 가게나 화면 연결이 끊겨 상황을 확인하지 못하면 무효로 적고 다시 돌린다. 기준은 [회차와 판정](design.md#회차와-판정)이 갖는다.
- 로그인이나 확인 창으로 멈추면 13, 14와 같은 길로 사람 몫을 마치고 멈춘 단계로 돌아온다.
- 모델 판단이 들어가는 상황은 3번 돌려 모두 통과해야 한다.
