# Phase 01. 브리핑 멈춘 일 판정에 탭 입구를 두고 이어 하기 표시를 포트로 뺀다

**Execution profile**: standard

## 목표

`BriefingStops` 에 짚은 기록을 보지 않는 입구 `collectOpen` 을 두고, `BriefingResume` 의 다시 시키기 흐름에서 누른 표시를 포트 `ResumeMarks` 로 뺀다. 브리핑 동작은 바뀌지 않는다. 바뀌는 것은 사용자 줄을 먼저 잠그는 순서와, 탭에서 다시 시킨 멈춤을 이어 가는 중으로 보는 것이다.

## 컨텍스트

**근거 문서**: 설계 "이어서 하기 원본(PR3)", "이어 하기(PR3)", "실패와 일관성". 브리핑 쪽은 `docs/features/proactive/resume-yesterday/design.md` 의 "이어 하기 API(PR2)".

## 작업 항목

1. `BriefingStops.collectOpen(owner, now, window, OpenFilter)`: 같은 `Scan` 을 쓰고 짚은 기록 대신 바깥에서 준 빼는 열쇠와 다시 넣을 열쇠(놓은 시각)를 쓴다. 다시 넣을 열쇠는 놓은 뒤 같은 일에 새 판정 줄이 있으면 넣지 않는다. 빼는 열쇠는 일의 열쇠에서 빼고, 남는 열쇠가 없으면 그 일을 뺀다(`HIDDEN`).
2. `Revisit` 에 일 열쇠를 더한다. 탭 대기 글의 기록 구역이 그 일의 카드를 찾는다.
3. `ResumeMarks` 포트(`task.application.port`)와 브리핑 구현. 잠금은 사용자 줄, 그다음 브리핑 줄이다. 이미 눌렀는지는 `resumedAt` 과 포트 `TabResumes` 가 준 탭의 다시 시킴이다.
4. `BriefingResume` 의 흐름을 포트 위로 옮기고 탭이 부를 입구 `resume(user, marks)` 를 연다. `BriefingResumeJudge` 에 항목으로 판정하는 입구와, 모음에 없는 열쇠의 풀린 까닭을 고르는 입구를 둔다.
5. `ResumeRef` 에 탭 종류(`catalog: {lead, stops}`)를 더하고, 취소 사건과 기록 구역이 종류로 나눈다.

## 검증

`BriefingStopsTest`, `BriefingResumeTest`, `BriefingResumeJudgeTest`, `BriefingResumeControllerTest`, `BriefingStopRecordTest`, `BriefingResumeRunTest`, `PendingMessageServiceTest`, `SentPartsTest`, `PendingMessagesTest`, `PendingMessageStoreTest` 가 그대로 통과한다.
