# 먼저 살펴보기 기능

상태: 구현됨

사용자가 묻지 않아도 에이전트가 기억 위에서 목표와 최근 일을 살피고, 챙길 것이 있으면 제안 카드로 보이는 기능이다.

설계와 옮기는 순서는 [ADR-20261101 / proactive-suggestion](../../../adr/ADR-20261101-proactive-suggestion.md) 이 갖는다.
가치 평가와 행동 정책, 자동 실행 동의, 매일 루프는 코드와 화면에서 지웠다. 그 테이블은 지웠다.

covers: `backend/core/src/main/java/com/bifos/assistant/proactive/`, `backend/core/src/main/java/com/bifos/assistant/task/`, `web/packages/shared/src/components/agent/agent-proactive-*`, `web/src/app/admin/agents/[code]/`, `web/packages/shared/src/lib/proactive-check.ts`

단추, 매일 깨우기, 사건 감지, 아침 브리핑이 살펴보기를 열고, 모델이 무엇을 살펴볼지 골라 결과 블록으로 답하면 Control Plane 이 검사해 기본 대화에 결과 메시지와 제안 카드를 남긴다.
Control Plane 은 권한, 쓰기 차단, 승인 카드, 실행 상한과 기록만 갖고, 무엇이 중요한지와 언제 알릴지는 모델이 정한다.
진입점과 시작 전 점검, 계기마다의 규칙, 읽기 경계, 결과 계약, 제안 저장, 판단 피드백의 실제 흐름과 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 시작과 계기: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java`
- 실행과 대화에 남는 것: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRunner.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java`
- 종류마다 다른 입력, 지시, 끝처리: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/port/CheckKind.java` 와 그 구현(`backend/core/src/main/java/com/bifos/assistant/proactive/check/briefing/application/BriefingCheck.java` 등)
- 지시와 결과 블록: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultParser.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultFields.java`
- 사건 감지: `backend/core/src/main/java/com/bifos/assistant/task/application/EventWatchPoller.java`
- 아침 브리핑: `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingTargets.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingSchedules.java`
- 에이전트 상세의 절: `web/packages/shared/src/components/agent/agent-proactive-check-section.tsx`

## 옛 판단 층의 자료

가치 평가, 행동 정책의 네 수준, 자동 실행 동의, 살펴보기 뒤에 평가를 잇던 매일 루프와 그 설정 화면은 지웠다. 시스템 판단용 Hermes profile 틀과 그 준비 상태를 읽던 대시보드 경로도 함께 지웠다.
테이블 `proactive_value_evaluation`, `proactive_autonomy_decision`, `user_autonomy_preference`, `proactive_loop_setting`, `proactive_loop_run`, `attention_control`, `attention_event` 와 반응 기록의 `autonomy_decision_id` 컬럼은 지웠다. 다음은 읽는 코드 없이 남는다.

- `task.loop_enabled`, `task.snoozed_until` 컬럼. 매일 루프 설정이 쓰던 값이고 읽는 곳이 없다
- 저장된 enum 값 `FeedbackSubjectType.AUTONOMY_DECISION`. 옛 `AUTONOMY` 계기의 살펴보기 줄과 그 enum 값은 지웠다

옛 결정은 [ADR-20261008 / daily-loop](../../../adr/archive/ADR-20261008-daily-loop.md)에 이력으로 남아 있고, 대체한 결정은 [ADR-20261101 / proactive-suggestion](../../../adr/ADR-20261101-proactive-suggestion.md)이다.
