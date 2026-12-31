# 먼저 살펴보기 기능

상태: 구현됨

사용자가 묻지 않아도 에이전트가 기억 위에서 목표와 최근 일을 살피고, 챙길 것이 있으면 제안 카드로 보이는 기능이다.

제안을 저장하는 자리와 판단을 모델에게 맡기는 까닭은 [ADR-20261101 / proactive-suggestion](../../../adr/ADR-20261101-proactive-suggestion.md) 이 갖는다.
가치 평가와 행동 정책, 자동 실행 동의, 매일 루프는 코드와 화면에서 지웠다. 그 테이블은 지웠다.

covers: `backend/core/src/main/java/com/bifos/assistant/proactive/`, `backend/core/src/main/java/com/bifos/assistant/task/`, `web/packages/shared/src/components/agent/agent-proactive-*`, `web/src/app/admin/agents/[code]/`, `web/packages/shared/src/lib/proactive-check.ts`

단추, 매일 깨우기, 사건 감지, 아침 브리핑이 살펴보기를 열고, 모델이 무엇을 살펴볼지 골라 결과 블록으로 답하면 Control Plane 이 검사해 기본 대화에 결과 메시지와 제안 카드를 남긴다.
Control Plane 은 권한, 쓰기 차단, 승인 카드, 실행 상한과 기록만 갖고, 무엇이 중요한지와 언제 알릴지는 모델이 정한다.
진입점과 시작 전 점검, 계기마다의 규칙, 읽기 경계, 결과 계약, 제안 저장, 판단 피드백의 실제 흐름과 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 시작과 계기: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java`
- 실행과 대화에 남는 것: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRunner.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java`
- 종류마다 다른 입력, 지시, 끝처리: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/port/CheckKind.java` 와 그 구현(`backend/core/src/main/java/com/bifos/assistant/proactive/check/briefing/application/BriefingCheck.java` 등)
- 지시와 결과 블록: `backend/core/src/main/resources/db/instructions/changes/proactive-check/1.md`, `backend/core/src/main/resources/db/instructions/changes/check-safety/1.md`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultParser.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultFields.java`
- 사건 감지: `backend/core/src/main/java/com/bifos/assistant/task/application/EventWatchPoller.java`
- 아침 브리핑: `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingTargets.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingSchedules.java`
- 에이전트 상세의 절: `web/packages/shared/src/components/agent/agent-proactive-check-section.tsx`

## 정한 규칙

구조와 안전 경계의 까닭은 [ADR-080](../../../adr/ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md) 과 [ADR-20261203 / unattended-tools](../../../adr/ADR-20261203-unattended-tools.md) 가 갖는다.

### 새 메일 확인 규칙

지금은 사용자가 에이전트 상세에서 켠 Gmail 만 새 메일을 확인하고, 알림을 하루 3번의 한도에 센다. 규칙은 흐름 문서의 [사건 감지](flow.md#사건-감지)가 갖는다.

예정: Gmail 을 연결하면 저절로 확인해 부탁한 메일이나 기다리면 늦는 메일을 알리고, 메일은 하루 알림 한도에 세지 않는다. 아직 만들지 않았다. [중요한 메일의 규칙](../mail-watch/README.md#정한-규칙)

### 매일 깨우기 규칙

- **기본은 꺼짐이다**(사용자 결정, 이슈 #166). 사용자가 에이전트마다 켜고 시각을 고른다. 에이전트마다 일정은 하나다.
- **열지 않은 보고가 있으면 건너뛴다**(이슈 #166). 읽지 않는 보고를 계속 만들며 비용을 쓰지 않기 위해서다. 단추와 매일 깨우기의 보고만 보고, 기본 대화를 읽으면 연 것으로 본다.
- **놓친 깨우기는 건너뛴다**(이슈 #166). 다음 날 다시 돌므로 늦은 살펴보기를 몰아 돌리지 않는다.
- **새로 알릴 것이 없으면 조용히 끝난다**(이슈 #166). 질문이나 읽지 못한 출처가 있으면 "변화 없음" 으로 숨기지 않는다.
- **사용자 대화를 위한 실행 한 자리를 남긴다**(이슈 #166). 비서가 스스로 도는 동안 사용자가 말을 걸지 못하는 일을 막는다.
- **끄기는 Hermes 가 멈춰 있어도 된다**(이슈 #166). 켜기는 준비 상태를 확인하지 못하면 막는다.
- **조용한 시간에도 살펴보고 결과는 다음 아침 브리핑에 넘긴다**(사용자 결정 2026-12-03). 하루에 먼저 알리는 횟수와 대화 중 미루기는 [먼저 말을 거는 때](../personal-knowledge/README.md#먼저-말을-거는-때)가 갖는다. 시간은 사용자가 정한다(2026-12-23, [알림 스펙](../attention/spec.md) DECISION26).

### 아침 브리핑 규칙

- **기본은 켜짐이고 매일 07:00 이다**(사용자 결정 2026-11-30). 비서가 먼저 말을 거는 경험을 설정 없이 받게 한다. 사용자는 시각을 바꾸거나 끌 수 있고, 첫 브리핑 뒤에 그 방법을 알린다.
- **비용과 시간의 상한을 두지 않는다**(사용자 결정 2026-11-30). 연결한 서비스가 많은 사람이 일부만 받지 않게 한다. 하루 발화 상한에도 세지 않는다.
- **밤에 생긴 살펴보기 결과를 받는다**(사용자 결정 2026-12-03). 말할지는 모델이 고르고, 브리핑을 끄거나 건너뛴 날의 것은 알리지 않는다([먼저 말을 거는 때](../personal-knowledge/README.md#먼저-말을-거는-때)).
- **지난 브리핑을 읽지 않았어도 돈다**(사용자 결정 2026-11-30). 매일 깨우기와 달리 그날의 소식이기 때문이다.
- **고를 것이 없으면 아무것도 남기지 않는다**(사용자 결정 2026-11-30). 예외는 플러그인이 꼭 넣으라고 준 줄, 멈춘 일, 읽지 못한 웹 서비스의 안내다.
- **내용이 없는 절은 제목까지 넣지 않는다**(사용자 결정 2026-12-27). 일정이나 새 메일이 없다고 적지 않는다. 사용자가 지침에 없어도 알려 달라고 적었으면 그 말을 따른다.
- **연결하지 않은 서비스는 말하지 않는다**(사용자 결정 2026-12-27). 확인하지 못했다고도, 연결하라고도 쓰지 않는다. 연결해 둔 서비스를 읽다가 실패한 것은 한 줄로 알린다. 매일 빠지는데 사용자가 모르면 안 되기 때문이다.
- **순서와 내용은 모델이 고른다**(사용자 결정 2026-12-22). 사용자가 쓴 지침은 내용, 순서, 길이, 말투를 바꾸지만 쓰기 경계와 끈 서비스는 바꾸지 못한다([맞춤 지침](../briefing-personalization/README.md)).
- **비서가 연결된 서비스를 직접 읽는다**(사용자 결정 2026-12-18). 비서에 붙지 않은 서비스만 그것을 맡은 에이전트에게 맡긴다.

### 문제 후보 규칙

문제 후보는 살펴보기가 찾은 발견에서 뽑은 "이 사용자가 풀 가치가 있는 문제" 다.

- **발견과 같은 답에서 함께 받는다**(이슈 #213). 살펴보기가 이미 읽은 맥락을 다시 실어 모델을 한 번 더 부르지 않기 위해서다.
- **무엇이 문제인지는 모델이 정한다**(사용자 결정 2026-12-18). 목표, 근거, 중복, 이미 챙기는 일인지는 열린 추론이라 서버 규칙으로 정하지 못한다. 서버는 칸 모양만 보고 어긋난 후보를 버린다.
- **대화에 그리지 않는다**(이슈 #213). "문제가 있다" 와 "지금 알린다" 를 나누기 위해서다.
- **우선순위, 점수, 권한을 정하지 않는다**(이슈 #213). 후보에 적힌 확신과 영향은 참고일 뿐이고 도구의 승인 경계를 바꾸지 않는다.
- **후보가 없어도 정상이다**(이슈 #213). 억지로 문제를 만들지 않는다.
- **받아들인 후보의 키만 보고에 남긴다**(2026-11-05). 다음 살펴보기가 이미 낸 문제인지 견주는 데만 쓰기 때문이다. 버린 후보와 까닭은 남기지 않는다.

## 옛 판단 층의 자료

가치 평가, 행동 정책의 네 수준, 자동 실행 동의, 살펴보기 뒤에 평가를 잇던 매일 루프와 그 설정 화면은 지웠다. 시스템 판단용 Hermes profile 틀과 그 준비 상태를 읽던 대시보드 경로도 함께 지웠다.
테이블 `proactive_value_evaluation`, `proactive_autonomy_decision`, `user_autonomy_preference`, `proactive_loop_setting`, `proactive_loop_run`, `attention_control`, `attention_event` 와 반응 기록의 `autonomy_decision_id` 컬럼은 지웠다. 다음은 읽는 코드 없이 남는다.

- `task.loop_enabled`, `task.snoozed_until` 컬럼. 매일 루프 설정이 쓰던 값이고 읽는 곳이 없다
- 저장된 enum 값 `FeedbackSubjectType.AUTONOMY_DECISION`. 옛 `AUTONOMY` 계기의 살펴보기 줄과 그 enum 값은 지웠다

지금 결정은 [ADR-20261101 / proactive-suggestion](../../../adr/ADR-20261101-proactive-suggestion.md) 이 갖는다.
