# Phase 05. 브리핑 발화가 멈춘 일을 넣고, 연결이 없어도 멈춘 일이 있으면 브리핑한다

**Execution profile**: standard

## 목표

`BriefingTargets.start` 가 설정이 켜져 있으면 바쁨 판정 뒤 `BriefingStops.collect` 로 멈춘 일을 모아 `BriefingContext` 에 넣고, 맡길 곳과 연결이 없어도 멈춘 일이 있으면 브리핑을 연다. 설정과 문서를 맞춘다.

**범위 외**: [이어 하기] 단추와 API(PR2).

## 컨텍스트

**요구사항**: REQ1, REQ3, REQ4, REQ5

**근거 문서**: `docs/features/proactive/resume-yesterday/spec.md`, `docs/features/proactive/resume-yesterday/design.md` 의 "연결이 없는 사람의 브리핑", "실패와 일관성", 설계 DECISION14(스펙)

- 지금 발화 순서는 `BriefingTargets.start` 머리 주석과 `docs/features/proactive/proactive/README.md` 의 "아침 브리핑" 이 갖는다
- 실행 중에 바꾸는 설정은 `LiveProperties` 로 읽는다(`LivePropertiesConfig`, ADR-20261007 / live-properties). 검사는 `@OverrideProperties` 로 컨텍스트를 새로 띄우지 않고 값을 바꾼다
- 통합 테스트 틀은 `backend/src/test/java/com/bifos/assistant/proactive/BriefingRunTest.java` 의 `fire`, `answerWith`, `EventWatchTestSupport` 를 따른다

## 의도 메모

- 모으기를 바쁨 판정 뒤에 둬 30초마다 다시 보는 `QUEUED` 발화가 매번 읽지 않게 한다. 그 대신 연결 없는 사람이 7시에 바쁘면 `QUEUED` 로 남았다가 풀린 뒤 건너뛴다(설계 "연결이 없는 사람의 브리핑")
- 모으기가 실패하면 로그만 남기고 멈춘 일 없이 연다(설계 "실패와 일관성")

## 작업 항목

### 1. `backend/src/main/java/com/bifos/assistant/task/config/BriefingResumeProperties.java` 신규와 설정 연결

`@Validated @ConfigurationProperties(prefix = "assistant.task.briefing-resume")` record `(@DefaultValue("true") boolean enabled, @DefaultValue("7d") Duration window)`. `TaskProperties` 꼴을 따르고, 기간이 0 이하면 기동을 멈춘다. `backend/src/main/java/com/bifos/assistant/LivePropertiesConfig.java` 에 `LiveProperties` 빈을 더하고 `backend/src/main/resources/application.yml` 의 `assistant.task` 아래에 주석과 함께 두 값을 적는다.

### 2. `backend/src/main/java/com/bifos/assistant/task/application/BriefingTargets.java` 수정

설계 "연결이 없는 사람의 브리핑" 1~6 순서. 맡길 곳도 켜진 연결도 없을 때 설정이 켜져 있으면 바로 건너뛰지 않는다. 바쁨 판정을 지나면 설정이 켜진 경우에만 `BriefingStops.collect(owner, clock.instant(), window)` 를 부르고(`BriefingTargets` 에 `Clock` 을 주입한다. 지금은 없다)(예외는 로그만), 맡길 곳과 플러그인 줄과 멈춘 일이 모두 없으면 `NO_CONNECTIONS` 다. 맡길 곳도 켜진 연결도 없으면 플러그인 줄과 안내 구역 없이 멈춘 일만 넣는다. 머리 주석의 건너뛰기 까닭을 고친다.

### 3. 문서

- `docs/features/proactive/proactive/README.md` 의 "아침 브리핑": 건너뛰기(`NO_CONNECTIONS`)의 예외, 입력의 "멈춘 일" 구역, 답을 그대로 남기는 규칙의 예외(멈춘 일 줄을 맨 앞에 두고 채움), `resume_items` 기록, 설정 두 값
- `docs/features/proactive/resume-yesterday/README.md`: 상태 줄과 지금 동작(PR1 만으로 멈춘 일이 단추 없이 글로 짚힌다). 상태 줄을 바꾼 뒤 `node scripts/docs/move-features.ts` 로 영역 목록 `docs/features/proactive/README.md` 를 다시 만든다

### 4. 이 phase 를 검증하는 통합 테스트

- `backend/src/test/java/com/bifos/assistant/proactive/BriefingResumeTestSupport.java` 신규: 브리핑 줄과 기본 비서, 멈춘 일(로그인 넘기기, 선택 카드가 든 답과 그 판정 줄)을 넣는 도우미와 `fire`
- `backend/src/test/java/com/bifos/assistant/proactive/BriefingResumeRunTest.java` 신규:
  - REQ1: 어제 15시 로그인 넘기기가 있는 사용자의 7시 입력에 "멈춘 일" 구역과 이름 후보, 멈춘 자리, 멈춘 때가 있다. 가짜 Hermes 가 항목을 뒤에 쓰거나 빠뜨리거나 `[SILENT]` 로 답해도 저장된 답의 첫 결과 블록 첫 항목이 그 일이다
  - REQ3: 짚은 일은 다음 날 입력에 없고 브리핑 줄 `resume_items` 에 그 열쇠가 있다. Hermes 실패 날의 일은 다음 날 있다. 8일 된 일은 없다
  - REQ4: 연결과 맡길 에이전트가 없고 선택 카드에서 멈춘 일만 있는 사용자의 7시 브리핑이 답 하나와 `MORNING_BRIEFING` 알림 하나를 남긴다. 멈춘 일이 없으면 `NO_CONNECTIONS` 이고 Hermes 를 부르지 않는다
  - REQ5: 브리핑 작업을 끄면 7시에 아무것도 돌지 않고, 다시 켠 다음 날 그사이 멈춘 일이 입력에 있다
- `backend/src/test/java/com/bifos/assistant/proactive/BriefingResumeOffTest.java` 신규: `@OverrideProperties("assistant.task.briefing-resume.enabled=false")` 로 연결이 있는 사람의 입력에 멈춘 일이 없고, 연결이 없는 사람은 `NO_CONNECTIONS` 다

## 검증

```bash
(cd backend && ./gradlew test --tests 'com.bifos.assistant.proactive.BriefingResumeRunTest' --tests 'com.bifos.assistant.proactive.BriefingResumeOffTest' --tests 'com.bifos.assistant.proactive.BriefingRunTest' --tests 'com.bifos.assistant.task.BriefingStopsTest')
node scripts/docs/move-features.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/task/config/BriefingResumeProperties.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/LivePropertiesConfig.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingTargets.java` | 수정 |
| `docs/features/proactive/proactive/README.md` | 수정 |
| `docs/features/proactive/resume-yesterday/README.md` | 수정 |
| `docs/features/proactive/README.md` | 수정 (스크립트가 만든다) |
| `backend/src/test/java/com/bifos/assistant/proactive/BriefingResumeTestSupport.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/proactive/BriefingResumeRunTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/proactive/BriefingResumeOffTest.java` | 신규 |
