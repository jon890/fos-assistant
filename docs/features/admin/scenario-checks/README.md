# 시나리오 검증

상태: 일부 구현

사용자가 거치는 대화와 카드, 외부 서비스, 브리핑, 휴대폰 화면을 평가 전용 환경에서 확인하는 기능이다. 검증 범위와 인수 조건은 [스펙](spec.md)이 갖는다.

covers: `backend/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java`, `backend/src/main/java/com/bifos/assistant/quality/application/QualityRunSlot.java`, `backend/src/main/java/com/bifos/assistant/quality/application/ScenarioRunner.java`, `backend/src/main/java/com/bifos/assistant/quality/application/ScenarioService.java`

지금은 관리자가 관리자 API 로 대화와 할 일 카드 시나리오 하나를 골라 돌리고 단계별 결과를 읽을 수 있다. 품질 화면의 시나리오 절, 승인 카드, 외부 서비스, 브리핑, 휴대폰 화면, 하루 한 번 예약과 알림, 모델 호출 집계는 아직 없다.

## 정의 파일

시나리오 하나는 `backend/src/main/resources/quality/scenarios/<id>.json` 파일 하나다. 기동 때 모두 읽고, 틀린 파일이 있으면 기동을 멈춘다.

| 칸 | 뜻 |
| --- | --- |
| `id`, `title`, `version` | 파일 이름과 같은 id, 화면 이름, 정의를 고칠 때 올리는 번호. 결과에 함께 남는다 |
| `stable` | 하루 한 번 자동 실행의 대상인가. 지금은 예약이 없어 관리자가 골라야만 돈다 |
| `environment` | 지금은 `chat` 하나다 |
| `stepTimeoutMinutes` | 단계 하나의 상한. 없으면 5분 |
| `steps[].send` | 평가 대화에 보낼 말 |
| `steps[].press` | 앞 단계에 뜬 카드에서 누를 단추. `card` 는 지금 `follow-up` 하나이고 `value` 는 `accept` 나 `reject` 다 |
| `steps[].expect` | `card`(이 단계에 그 카드가 떠야 함), `cardStatus`(누른 카드의 상태), `meaning`(이 단계 마지막 답의 뜻) |

한 단계에는 `send` 와 `press` 가운데 하나만 둔다. 임의 주소나 명령을 받는 칸은 없다.

## 실행 한 번의 흐름

1. 묶음 평가와 같은 설치 단위 실행 슬롯을 쥔다. 같은 그룹의 도는 시나리오가 있으면 그 실행을 돌려주고, 다른 그룹의 실행이나 묶음 평가가 쥐었으면 `QUALITY_RUN_BUSY` 다. 묶음 평가도 도는 시나리오가 있으면 같은 코드로 거절된다.
2. 평가 전용 사용자의 새 대화 하나에서 단계를 정의 순서대로 돈다. 말은 사람이 보낸 질문과 같은 길로 보내고, 할 일 카드는 웹의 "받아들이기", "거절" 단추가 부르는 서비스로 누른다.
3. 이 단계의 대화 실행이 성공했는지 먼저 본다. 카드와 상태는 관측값으로 비교하고, 뜻은 평가 사용자의 기본 에이전트로 도구 없이 한 번 판정한다. 표현이 달라도 뜻이 같으면 통과다. 판정 실행도 실행 기록에 남고, 그룹이 숨긴 모델로는 보내지 않으며, 결과를 받지 못하면 보낸 실행을 멈춘다. 판정도 단계 상한 안에 끝나야 하고, 넘기면 결과와 상관없이 시간 초과다.
4. 단계가 통과하지 못하면 남은 단계는 보내지 않는다. 마지막 답이 맞아도 앞 단계가 실패했으면 실패다.
5. 끝나면 대화가 만든 할 일과 예약 작업, 기억, 기다리는 카드를 대화 번호로 비우고 슬롯을 놓는다. 통과한 실행은 대화를 지우고, 실패한 실행의 대화는 30일 동안 관리자가 연다. 비우지 못하면 다음 시작과 하루 정리가 다시 비운다.

단계 상태는 이렇게 나눈다.

| 상태 | 뜻 |
| --- | --- |
| `PASSED` | 기대와 같았다 |
| `FAILED` | 제품이 기대와 다르게 동작했다. 까닭은 `CARD_MISMATCH`(카드가 없거나 누른 뒤 상태가 다름), `RUN_FAILED`(이 단계의 대화 실행이 성공하지 못함), `NO_ANSWER`, `MEANING` |
| `TIMED_OUT` | 단계 상한 안에 끝나지 않았다 |
| `ERROR` | 판정 모델이 답하지 못했거나(`JUDGE_FAILED`) 실행기가 멈췄다(`RUN_FAILED`). 제품 실패가 아니다 |
| `INTERRUPTED` | 서버가 다시 떴거나 실행 마감이 지나 시작한 단계가 끊겼다 |
| `NOT_RUN` | 시도하지 않았다 |

실행에는 마감이 있다. 단계마다 상한과 멈춘 대화를 기다리는 시간을 더하고 정리 기한을 한 번 더한다. 마감이 지나도 도는 실행은 실행기가 죽었다고 보고 다음 시작이나 하루 정리가 끊김으로 끝내고 슬롯을 놓는다. 묶음 평가도 같은 방식으로 문항 수에 맞춘 마감을 쓴다.

## 관리자 API

모두 `ADMIN` 만 부르고, 같은 그룹의 실행만 읽는다. 결과에는 질문과 답 본문, 대화 번호를 넣지 않는다.

| 메서드 | 경로 | 응답 |
| --- | --- | --- |
| GET | `/api/v1/admin/quality/scenarios` | 시나리오 id, 제목, 버전, 단계 수, 자동 실행 대상 여부 |
| POST | `/api/v1/admin/quality/scenario-runs` | 본문 `{scenario}`. 새로 시작하면 202, 이미 도는 같은 그룹 시나리오면 200 과 그 실행. 모르는 id 는 400 `QUALITY_SCENARIO_UNKNOWN`, 평가 사용자가 없거나 준비가 덜 됐으면 409 |
| GET | `/api/v1/admin/quality/scenario-runs` | 최근 순 20개, `cursor` 로 다음 쪽 |
| GET | `/api/v1/admin/quality/scenario-runs/{publicId}` | 실행 하나. 단계마다 상태, 까닭, 기대(`expected`)와 관측(`observed`) 요약, 평가 대화의 공개 번호. `interrupted` 는 끊긴 단계가 있는지다. 없거나 다른 그룹이면 404 `QUALITY_SCENARIO_RUN_NOT_FOUND` |

실패 단계의 대화는 [에이전트 품질](../agent-quality/README.md)의 평가 대화 열기로 본다.
