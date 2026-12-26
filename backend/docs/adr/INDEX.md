# backend ADR 목록

Control Plane(`backend/`) 한 층의 코드가 지키는 결정이다.
여러 모듈에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-002](ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md) | 사용자마다 profile 을 나누되 AI 계정은 가족이 함께 쓴다 | Accepted. 에이전트와 profile 의 관계는 [ADR-20261204 / agent-profile-binding](ADR-20261204-agent-profile-binding.md) 이 정한다. 금액을 계산할 수 없다는 부분은 ADR-004 가 대체한다. AI 계정 함께 쓰기에는 [ADR-20261201 / personal-subscription](../../../docs/adr/ADR-20261201-personal-subscription.md) 이 개인 구독 예외를 둔다(아직 구현하지 않았다) |
| [ADR-003](ADR-003-memory-권한은-요청자가-볼-수-있는-항목만-주입해-강제한다.md) | Memory 권한은 요청자가 볼 수 있는 항목만 주입해 강제한다 | Accepted. 토큰의 사용자를 먼저 정한다는 부분은 ADR-032 가 대체한다 |
| [ADR-004](ADR-004-구독제에서도-실행-비용을-api-가격으로-환산해-보인다.md) | 구독제에서도 실행 비용을 API 가격으로 환산해 보인다 | Accepted. 가격표를 배포할 때 복사해 읽기 전용으로 붙인다는 부분은 [ADR-20261201 / pricing-sync](ADR-20261201-pricing-sync.md) 가 대체한다. 종료 때 한 번만 계산한다는 것과 실행 전체 입력으로 구간을 고르는 것은 [ADR-20261224 / cost-settlement](ADR-20261224-cost-settlement.md) 가 대체한다 |
| [ADR-008](ADR-008-스트리밍은-보여주기용이고-저장은-실행-결과로-한다.md) | 스트리밍은 보여주기용이고 저장은 실행 결과로 한다 | Accepted |
| [ADR-010](ADR-010-작업-영역을-제거하고-에이전트가-그-자리를-갖는다.md) | 작업 영역을 제거하고 에이전트가 그 자리를 갖는다 | Accepted |
| [ADR-011](ADR-011-실행은-시작할-때-기록하고-끝날-때-갱신한다.md) | 실행은 시작할 때 기록하고 끝날 때 갱신한다 | Accepted. 기동할 때 남은 줄을 `FAILED` 로 정리한다는 부분은 ADR-061 이 대체한다 |
| [ADR-012](ADR-012-memory-는-사람이-승인한-것만-남는다.md) | Memory 는 사람이 승인한 것만 남는다 | Accepted. 에이전트별 구분을 기각한 부분은 ADR-053 가 대체한다. 사람이 받아들여야 저장된다는 부분은 [ADR-20261204 / memory-direct-save](../../../docs/adr/archive/ADR-20261204-memory-direct-save.md) 이 개정한다. `knowledge` 문서에 직접 말한 사실의 예외를 넓히는 부분은 [ADR-20261203 / personal-knowledge](../../../docs/adr/ADR-20261203-personal-knowledge.md) 가 개정한다. 개인 작업 지식의 예외는 [ADR-20261204 / task-knowledge](../../../docs/adr/ADR-20261204-task-knowledge.md) 가 둔다. 사람 승인 원칙을 없애는 개정은 [ADR-20261204 / memory-auto-save](../../../docs/adr/ADR-20261204-memory-auto-save.md) 가 한다(아직 구현하지 않았다). |
| [ADR-013](ADR-013-실행-사건은-우리-모델로-정규화해-저장한다.md) | 실행 사건은 우리 모델로 정규화해 저장한다 | Accepted. 사건을 스트림에서 옮겨 적는 경로에 한 번에 받는 경로를 더하는 부분은 ADR-090 가 정한다 |
| [ADR-014](ADR-014-실제-청구액과-환산액을-나눠-적는다.md) | 실제 청구액과 환산액을 나눠 적는다 | Accepted |
| [ADR-015](ADR-015-memory-는-항상-넣는-층과-제목만-넣는-층으로-나눠-실행에-주입한다.md) | Memory 는 항상 넣는 층과 제목만 넣는 층으로 나눠 실행에 주입한다 | Accepted. ADR-003 의 조회 방식을 보완. `always_inject` 칸은 ADR-052 이 `retrieval` 로 넓힌다. 짧은 개인 `SEARCH` 항목의 본문을 싣는 예외는 [ADR-20261008 / memory-facts](../../../docs/adr/ADR-20261008-memory-facts.md) 이 둔다. 색인 층을 질문 관련도로 고르는 것은 [ADR-20261015 / memory-hybrid-selection](ADR-20261015-memory-hybrid-selection.md) 이 정한다 |
| [ADR-018](ADR-018-사용자-추가는-control-plane-이-끝까지-한다.md) | 사용자 추가는 Control Plane 이 끝까지 한다 | Accepted. 여는 경로를 둘로 한정한다는 서술은 당시의 맥락이다. 첫 로그인은 모델을 읽기 전에 기본 비서를 등록한다 |
| [ADR-019](ADR-019-페르소나는-hermes-가-갖고-control-plane-은-화면만-준다.md) | 페르소나는 Hermes 가 갖고 Control Plane 은 화면만 준다 | Accepted. plugin 소유는 ADR-041 이 대체한다 |
| [ADR-020](ADR-020-사진은-공유-디렉터리에-두고-에이전트가-파일로-읽는다.md) | 사진은 공유 디렉터리에 두고 에이전트가 파일로 읽는다 | Accepted. 대화 본문에 사진을 싣지 못한다는 맥락은 [ADR-20261009 / native-image-input](ADR-20261009-native-image-input.md) 이 바꾼다. 저장 경로는 ADR-091 이 사용자별 디렉터리로 바꾼다 |
| [ADR-021](ADR-021-중지한-답은-멈춘-자리까지-남긴다.md) | 중지한 답은 멈춘 자리까지 남긴다 | Accepted. ADR-008 에 예외를 둔다 |
| [ADR-028](ADR-028-결과물은-사용자의-대화-폴더에-mcp-도구로-쓴다.md) | 결과물은 사용자의 대화 폴더에 MCP 도구로 쓴다 | Accepted. MCP 토큰이 정한 사용자는 ADR-032 가 대체한다 |
| [ADR-029](ADR-029-에이전트-도구는-control-plane-이-등급으로-판정하고-hermes-설정-api-로-쓴다.md) | 에이전트 도구는 Control Plane 이 등급으로 판정하고 Hermes 설정 API 로 쓴다 | Accepted. Control Plane 이 도구를 켤 권한을 판정한다. 연결용 에이전트의 도구 목록은 ADR-044 와 ADR-045 가 대체했고, 그 예외 부분은 [ADR-20261204 / connector-binding](../../../docs/adr/ADR-20261204-connector-binding.md) 가 대체한다 |
| [ADR-031](ADR-031-mcp-호출의-부모-실행은-profile-플러그인이-서명한-루트-session-으로-찾는다.md) | MCP 호출의 부모 실행은 profile 플러그인이 서명한 루트 session 으로 찾는다 | Accepted. ADR-017 의 부모 잇기를 정한다. 일부는 ADR-032 가 대체한다. 하위 에이전트 session 의 주인은 ADR-037 이 정한다 |
| [ADR-032](ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md) | MCP 토큰은 profile 을 증명하고 실제 사용자는 부모 실행에서 정한다 | Accepted. ADR-003, ADR-017, ADR-028 의 요청자 판정과 ADR-031 의 일부를 대체한다. 하위 에이전트 session 의 요청자는 ADR-037 이 대체한다 |
| [ADR-033](ADR-033-사용자가-에이전트를-만들고-공개해도-만든-사람이-관리한다.md) | 사용자가 에이전트를 만들고, 공개해도 만든 사람이 관리한다 | Accepted. 연결용 에이전트의 일반 편집 권한은 ADR-039 가 대체한다. 지운 에이전트의 행을 남긴다는 부분은 [ADR-20261009 / agent-purge](ADR-20261009-agent-purge.md) 가 7일 뒤에 한해 대체한다 |
| [ADR-034](ADR-034-올린-스킬은-control-plane-이-버전-디렉터리에-쓰고-hermes-는-읽기만-한다.md) | 올린 스킬은 Control Plane 이 버전 디렉터리에 쓰고 Hermes 는 읽기만 한다 | Accepted. 스크립트를 받지 않는다는 부분은 [ADR-20261009 / skill-package](../../../docs/adr/ADR-20261009-skill-package.md) 가 대체한다 |
| [ADR-035](ADR-035-대화창의-스킬-커맨드는-control-plane-이-해석해-hermes-에-넘긴다.md) | 대화창의 스킬 커맨드는 Control Plane 이 해석해 Hermes 에 넘긴다 | Accepted |
| [ADR-036](ADR-036-추천-질문은-사용자의-대화-이력으로-모델이-만들고-메모리에만-둔다.md) | 추천 질문은 사용자의 대화 이력으로 모델이 만들고 메모리에만 둔다 | Accepted. 에이전트의 한 줄 소개를 없앤 부분은 [ADR-20261110 / agent-introduction](../../../docs/adr/ADR-20261110-agent-introduction.md) 이 대체한다 |
| [ADR-037](ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md) | Hermes 하위 에이전트 session 의 주인은 만들 때 등록한 줄로 정한다 | Accepted. ADR-031, ADR-032 의 하위 에이전트 session 판정을 대체한다 |
| [ADR-040](ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md) | 위임 결과는 Control Plane 이 부모 대화의 다음 turn 을 열어 전한다 | Accepted. ADR-017 의 "결과는 모델이 다시 묻는다" 를 대체한다. "부모는 맡긴 뒤 기다리지 않는다" 는 대화 turn 의 맡김에서 [ADR-20261121 / delegate-wait](ADR-20261121-delegate-wait.md) 가 대체한다. "연속 상한" 행은 [ADR-20261201 / browser-approval-wake](ADR-20261201-browser-approval-wake.md) 가 일부 대체한다. 하위 작업 결과는 [ADR-20261204 / work-result-answer](ADR-20261204-work-result-answer.md) 가 일 단위로 부분 대체한다 |
| [ADR-046](ADR-046-운영-비밀은-operator-env-와-다른-칸으로-선언하고-자식-mcp-프로세스에만-넣는다.md) | 운영 비밀은 operator_env 와 다른 칸으로 선언하고 자식 MCP 프로세스에만 넣는다 | Accepted. 플러그인 선언에 칸을 더한다. 지금은 그 칸을 거절한다 |
| [ADR-047](ADR-047-도구-내용은-비밀값과-UUID를-가린-뒤-중계하고-저장한다.md) | 도구 내용은 비밀값과 UUID를 가린 뒤 중계하고 저장한다 | Accepted. ADR-038의 관리자 원문 보기를 가린 값으로 바꾼다 |
| [ADR-049](ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md) | 커넥터 도구 호출은 profile plugin 의 hook 이 Control Plane 에 물어 판정한다 | Accepted. 플러그인 선언에 도구 정책을 더한다. 연결용 profile 의 코드 실행 경로 부분은 [ADR-20261204 / connector-binding](../../../docs/adr/ADR-20261204-connector-binding.md) 가 대체한다 |
| [ADR-050](ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md) | 커넥터 쓰기는 Control Plane 이 승인 줄을 저장하고 승인한 인자로 한 번만 실행한다 | Accepted. ADR-040 의 깨우기를 승인 결과로 넓힌다. 승인한 실행이 실패했을 때 저장하고 전하는 결과는 ADR-092 가 정한다 |
| [ADR-052](ADR-052-memory-는-collection-종류-꺼내는-방식-민감도-버전-출처를-가진다.md) | Memory 는 collection, 종류, 꺼내는 방식, 민감도, 버전, 출처를 가진다 | Accepted. ADR-015 의 `always_inject` 를 `retrieval` 로 넓힌다. 민감 본문은 평문이라는 부분은 ADR-055 가 대체했고, 민감도 자체는 [ADR-20261103 / memory-sensitivity-removal](../../../docs/adr/ADR-20261103-memory-sensitivity-removal.md) 이 없앤다 |
| [ADR-053](ADR-053-에이전트는-허용된-collection-의-memory-만-받는다.md) | 에이전트는 허용된 collection 의 Memory 만 받는다 | Accepted. ADR-012 가 기각한 에이전트별 구분을 뒤집는다. 민감 항목의 허용 조건은 [ADR-20261103 / memory-sensitivity-removal](../../../docs/adr/ADR-20261103-memory-sensitivity-removal.md) 이 없앤다. `knowledge` collection 을 모든 에이전트가 받는 부분은 [ADR-20261203 / personal-knowledge](../../../docs/adr/ADR-20261203-personal-knowledge.md) 가 개정한다. `task-knowledge` collection 의 예외는 [ADR-20261204 / task-knowledge](../../../docs/adr/ADR-20261204-task-knowledge.md) 가 둔다. 하루 기억 정리 실행이 주인의 모든 개인 기억 영역을 collection 마다 보는 예외는 [ADR-20261204 / memory-job-runs](../../../docs/adr/ADR-20261204-memory-job-runs.md) 가 둔다(아직 구현하지 않았다). |
| [ADR-061](ADR-061-control-plane-이-다시-뜨면-남은-실행의-상태를-hermes-에-물어-정하고-아직-도는-실행에는-다시-붙는다.md) | Control Plane 이 다시 뜨면 남은 실행의 상태를 Hermes 에 물어 정하고, 아직 도는 실행에는 다시 붙는다 | Accepted. ADR-011 의 기동 정리 부분을 대체한다 |
| [ADR-062](ADR-062-native-하위-에이전트의-사용량과-금액은-재조회-작업-행에-적어-합계에-더한다.md) | native 하위 에이전트의 사용량과 금액은 재조회 작업 행에 적어 합계에 더한다 | Accepted. ADR-016 이 "자식 토큰을 잃는다" 고 한 부분을 native 자식에 한해 메운다. 자식 provider 를 읽는 길은 ADR-067 이 대체한다 |
| [ADR-067](ADR-067-native-하위-에이전트의-provider-는-대시보드-plugin-이-session-저장소에서-읽어-준다.md) | native 하위 에이전트의 provider 는 대시보드 plugin 이 session 저장소에서 읽어 준다 | Accepted. ADR-062 의 「session 응답이 provider 를 주지 않는 동안 native 자식은 모두 가격 미확인」 을 메운다 |
| [ADR-071](ADR-071-여러-출처의-문맥은-항목마다-출처와-권한과-신선도를-지닌-묶음으로-조립한다.md) | 여러 출처의 문맥은 항목마다 출처와 권한과 신선도를 지닌 묶음으로 조립한다 | Accepted |
| [ADR-076](ADR-076-예약-작업은-control-plane-이-갖고-발화한-실행은-대화-turn-경로로-돈다.md) | 예약 작업은 Control Plane 이 갖고 발화한 실행은 대화 turn 경로로 돈다 | Accepted. 매일 깨우기에 맞춘 개정은 ADR-085 가 한다 |
| [ADR-077](ADR-077-발화는-trigger-와-예정-시각의-유일-제약으로-한-번만-만들고-놓친-발화는-작업마다-정한다.md) | 발화는 trigger 와 예정 시각의 유일 제약으로 한 번만 만들고 놓친 발화는 작업마다 정한다 | Accepted. 일정 저장과 유일 제약 키, 행 잠금은 [ADR-20261016 / task-schedule-columns](ADR-20261016-task-schedule-columns.md)가 대체한다 |
| [ADR-079](ADR-079-예약-작업은-사용자당-10개-최소-간격-15분-하루-48번으로-제한한다.md) | 예약 작업은 사용자당 10개, 최소 간격 15분, 하루 48번으로 제한한다 | Accepted. 매일 깨우기에 맞춘 개정은 ADR-085 가 한다 |
| [ADR-081](ADR-081-살펴보기-결과는-답-끝의-구조화-블록으로-받고-control-plane-이-검사해-그린다.md) | 살펴보기 결과는 답 끝의 구조화 블록으로 받고 Control Plane 이 검사해 그린다 | Accepted. ADR-009 의 신뢰하지 않는 글 원칙을 살펴보기 결과에 적용한다. 매일 깨우기에 맞춘 개정은 ADR-085 가 한다. 발견을 저장하지 않고 이미 알린 발견을 보고에서 읽는 개정과 「관심 없음」 예외의 삭제는 [ADR-20261101 / proactive-suggestion](../../../docs/adr/ADR-20261101-proactive-suggestion.md) 이 한다. 2026-12-18 판단 원칙 개정으로 발견을 참고로 내리는 서버 판정을 모델 판단으로 옮겼다(2026-12-24 구현) |
| [ADR-090](ADR-090-스트리밍하지-않는-메시지-경로도-hermes-사건-스트림을-열어-도구-사건을-남긴다.md) | 스트리밍하지 않는 메시지 경로도 Hermes 사건 스트림을 열어 도구 사건을 남긴다 | Accepted. ADR-013 이 사건을 옮겨 적는 경로에 한 번에 받는 경로를 더한다 |
| [ADR-093](ADR-093-문제-찾기는-살펴보기-결과의-문제-후보로-받고-control-plane-이-근거와-중복을-결정적으로-검사한다.md) | 문제 찾기는 살펴보기 결과의 문제 후보로 받고 Control Plane 이 근거와 중복을 결정적으로 검사한다 | Accepted. ADR-081 의 결과 블록을 버전 3으로 넓힌다. 후보를 저장하지 않고 받아들인 문제 키만 보고에 남기는 개정은 [ADR-20261101 / proactive-suggestion](../../../docs/adr/ADR-20261101-proactive-suggestion.md) 이 한다. 2026-12-18 판단 원칙 개정으로 근거와 중복 검사를 모델 판단으로 옮겼다(2026-12-24 구현) |
| [ADR-20261007 / background-tasks](ADR-20261007-background-tasks.md) | Control Plane 의 백그라운드 작업은 `BackgroundTasks` 빈 하나로 띄우고, 테스트는 끝날 때 모두 join 한다 | Accepted |
| [ADR-20261007 / decision-feedback](ADR-20261007-decision-feedback.md) | 판단 피드백은 제안 key 에 덧붙이는 사건으로 남기고 반응은 읽을 때 정한다 | Accepted. 살펴보기 발견의 "관심 없음" 이 되풀이 판정을 바꾸던 예외([ADR-20261008 / check-finding-reaction](../../../docs/adr/archive/ADR-20261008-check-finding-reaction.md))는 없앴다. 매일 루프 판정이 화면에 보이고 그 반응이 지금 화면 항목을 빼는 부분은 [ADR-20261008 / daily-loop](../../../docs/adr/archive/ADR-20261008-daily-loop.md) 이 바꿨고 그 ADR 은 대체됐다. "참고한 기억" 단추의 사건 종류는 [ADR-20261015 / memory-maintenance](../../../docs/adr/ADR-20261015-memory-maintenance.md) 가 더한다 숨김, 미루기, 복원 사건을 반드시 저장하는 부분은 [ADR-20261101 / proactive-suggestion](../../../docs/adr/ADR-20261101-proactive-suggestion.md) 이 바꿨다. |
| [ADR-20261007 / live-properties](ADR-20261007-live-properties.md) | 운영 코드는 실행 중에 쓰는 설정을 LiveProperties 로 읽는다 | Accepted |
| [ADR-20261007 / test-context-base](ADR-20261007-test-context-base.md) | backend 통합 테스트는 Spring 컨텍스트 하나를 함께 쓰고, 설정과 test double 은 테스트마다 바꿔 끼운다 | Accepted |
| [ADR-20261008 / conversation-purge](ADR-20261008-conversation-purge.md) | 지운 대화는 정리 작업이 본문과 Hermes session 까지 지우고, 대화 줄과 실행 줄은 본문 없이 남긴다 | Accepted. `backend/docs/data-schema.md` 의 「대화를 지워도 메시지와 Hermes session 은 남긴다」 를 바꾼다 |
| [ADR-20261008 / data-encryption](ADR-20261008-data-encryption.md) | 사용자 본문은 서버 KEK 로 감싼 사용자별 데이터 key 로 저장할 때 암호화하고, 대화 메시지부터 적용한다 | Accepted. ADR-055 의 암호문 모양과 알고리즘을 그대로 쓴다. KEK 교체 때 다시 감싸는 대상에 `server_secret` 을 [ADR-20261120 / server-secret](../../../docs/adr/ADR-20261120-server-secret.md) 이 더한다 |
| [ADR-20261009 / agent-purge](ADR-20261009-agent-purge.md) | 지운 에이전트는 7일 뒤 정리 작업이 행을 지우고, 설정과 권한은 함께 지우되 대화와 실행과 승인 이력은 남긴다 | Accepted. ADR-033 이 기각한 「지우면 에이전트 행도 지운다」 를 7일 뒤에 한해 뒤집는다 |
| [ADR-20261009 / native-image-input](ADR-20261009-native-image-input.md) | 사진마다 줄인 사본 파일을 원본 옆에 두고, 이번 메시지의 사진은 그 사본을 실행 입력에 직접 넣는다 | Accepted. ADR-020 의 "대화 본문에 사진을 실을 수 없다" 를 바꾼다 |
| [ADR-20261010 / attachment-deletion-request](ADR-20261010-attachment-deletion-request.md) | 첨부 삭제 요청을 파일 작업 전에 커밋한다 | Accepted |
| [ADR-20261013 / financial-digest-key-rotation](ADR-20261013-financial-digest-key-rotation.md) | 금융 해시 key 를 바꾸면 이전 key 로 만든 열린 줄이 끝날 때까지 금융 실행을 막는다 | Accepted 하루 합계의 key 교체 처리는 [ADR-20261201 / financial-no-limits](../../../docs/adr/ADR-20261201-financial-no-limits.md) 가 대체했다. |
| [ADR-20261015 / memory-eval-gate](ADR-20261015-memory-eval-gate.md) | 기억 선별을 바꾸기 전에 측정을 세 층으로 두고 조립 측정을 악화 금지 게이트로 건다 | Accepted. ADR-071 의 실행마다 남기는 참조에 선택 근거 컬럼을 더한다 |
| [ADR-20261015 / memory-hybrid-selection](ADR-20261015-memory-hybrid-selection.md) | 색인 층은 매 turn 질문으로 키워드와 의미 점수를 섞어 고르고, 임베딩은 별도 서비스가 만든다 | Accepted. ADR-015 의 색인 층을 번호 순에서 관련도 순으로 바꾼다. 민감 항목을 빼는 부분은 [ADR-20261103 / memory-sensitivity-removal](../../../docs/adr/ADR-20261103-memory-sensitivity-removal.md) 이 대체한다. |
| [ADR-20261015 / package-layout](ADR-20261015-package-layout.md) | 기능은 하위 기능과 역할 두 축으로 나누고 관리자 전용 화면은 admin 으로 모은다 | Accepted. ADR-068 의 최상위 층 순서를 보완한다 |
| [ADR-20261016 / jpa-auditing-base](ADR-20261016-jpa-auditing-base.md) | 저장 시각은 공통 base에서 기록하고 업무 시각은 명시적으로 전달한다 | Accepted |
| [ADR-20261016 / task-schedule-columns](ADR-20261016-task-schedule-columns.md) | 예약 작업의 일정은 작업 본체의 현재값으로 둔다 | Accepted. ADR-077의 일정 저장과 유일 제약 키, 행 잠금을 대체한다 |
| [ADR-20261101 / user-purge](ADR-20261101-user-purge.md) | 관리자가 끈 사용자를 "정리 예약" 하면 30일 뒤 정리 작업이 그 사용자의 데이터를 지우고, 그룹 공유 데이터는 관리자에게 넘긴다 | Accepted. 세 단계 모두 구현했다. purge 분류의 "USER 는 물리 삭제 경로가 없다" 를 바꿨다 |
| [ADR-20261103 / memory-encryption](ADR-20261103-memory-encryption.md) | 모든 기억의 제목과 본문을 주인의 데이터 key 로 암호화하고, 그룹 key 를 `user_data_key` 의 줄로 둔다 | Accepted. ADR-055 의 민감 본문 암호화와 AAD 를 대체하고, [ADR-20261008 / data-encryption](ADR-20261008-data-encryption.md) 에 그룹 데이터 key 를 더한다. 남긴 평문 해시는 [ADR-20261103 / memory-sensitivity-removal](../../../docs/adr/ADR-20261103-memory-sensitivity-removal.md) 이 HMAC 으로 바꾼다. 서비스 공용 범위의 평문은 [ADR-20261204 / task-knowledge](../../../docs/adr/ADR-20261204-task-knowledge.md) 가 둔다 |
| [ADR-20261120 / agent-service-writes](ADR-20261120-agent-service-writes.md) | 에이전트는 되돌릴 수 있는 서비스 쓰기를 바로 하고 지우기는 승인 카드로 미루며, 사람이 없는 실행에도 같게 연다 | Accepted. ADR-082 의 살펴보기 쓰기 스위치를 서비스 쓰기 도구에도 쓴다 |
| [ADR-20261121 / delegate-wait](ADR-20261121-delegate-wait.md) | 대화 turn 이 맡긴 일은 Control Plane 이 정한 시간까지 기다려 같은 답에 돌려준다 | Accepted. ADR-017 의 "`agent_delegate` 는 기다리지 않는다" 와 ADR-040 의 "부모는 맡긴 뒤 기다리지 않는다" 를 대화 turn 의 루트가 바로 맡긴 위임에서 대체한다. 맡긴 답의 기다림은 큰 작업 카드 설계가 일 단위로 부분 대체한다 |
| [ADR-20261201 / browser-approval-wake](ADR-20261201-browser-approval-wake.md) | 사람이 연 흐름에서 승인한 브라우저 승인 카드의 결과는 자동 turn 으로 전하고, 그 승인이 연속 상한을 새로 센다 | Accepted. ADR-040 의 「연속 상한」 행에 승인 때 새로 세는 계기를 더한다 |
| [ADR-20261201 / browser-write-approval](ADR-20261201-browser-write-approval.md) | "내 브라우저" 범용 도구는 쓰기 단계만 승인 카드로 받고, 쓰기인지는 요소의 성질로 정한다 | Accepted. [ADR-20261128 / agent-browser](../../../docs/adr/ADR-20261128-agent-browser.md) 의 "탭이나 화면을 바꾸는 동작은 늘 승인 카드" 와 ADR-080 의 브라우저 예외를 일부 대체한다. 아직 구현하지 않았다 |
| [ADR-20261201 / pricing-sync](ADR-20261201-pricing-sync.md) | models.dev 가격표는 Control Plane 이 하루 한 번 받아 쓸 수 있는 디렉터리의 파일로 바꾼다 | Accepted. ADR-004 의 「배포할 때 복사해 읽기 전용으로 붙인다」 를 대체한다 |
| [ADR-20261202 / package-layer-direction](ADR-20261202-package-layer-direction.md) | 최상위 패키지는 아래에서 위로 한 방향 순서를 따르고 거꾸로 가는 의존은 이동이나 port 로 끊는다 | Accepted. [ADR-068](archive/ADR-068-최상위-패키지는-한-방향-층-순서를-따르고-거꾸로-가는-의존은-port-나-이동으로-끊는다.md) 의 오래 남길 결정을 옮겼다 |
| [ADR-20261202 / table-drop-steps](ADR-20261202-table-drop-steps.md) | 테이블과 컬럼은 코드 PR, 배포 확인, DROP PR 순서로 나눠 지운다 | Accepted. [ADR-20261102 / table-reduce-r2](archive/ADR-20261102-table-reduce-r2.md) 의 오래 남길 결정을 옮겼다. 묶음 번호(D1~D6)는 원본과 같다. 지우는 순서는 2026-12-24 사용자 결정이 대체해 한 PR 에서 지운다 |
| [ADR-20261203 / deploy-intake](ADR-20261203-deploy-intake.md) | 배포 중 받지 않기는 DB 의 한 줄과 실행을 여는 세 갈래의 검사로 지킨다 | Accepted. 아직 구현하지 않았다 |
| [ADR-20261203 / quality-run-slot](ADR-20261203-quality-run-slot.md) | 시나리오와 묶음 평가는 Control Plane의 실행 슬롯 하나를 공유한다 | Accepted. 아직 구현하지 않았다 |
| [ADR-20261203 / unattended-check-pacing](ADR-20261203-unattended-check-pacing.md) | 무인 살펴보기는 하루 3번 알리면 그날 멈추고, 조용한 시간에는 다음 브리핑 입력으로 넘기며, 사람의 turn 이 도는 동안 시작하지 않는다 | Accepted. 아직 구현하지 않았다. [ADR-20261105 / event-watch](../../../docs/adr/ADR-20261105-event-watch.md) 의 밤사이 묶음 알림과 ADR-085 의 조용한 시간 규칙을 개정하고 [ADR-20261130 / morning-briefing](../../../docs/adr/ADR-20261130-morning-briefing.md) 의 입력을 넓힌다 |
| [ADR-20261204 / agent-profile-binding](ADR-20261204-agent-profile-binding.md) | 대화는 에이전트가 가리키는 Hermes profile에서 실행한다 | Accepted |
| [ADR-20261204 / connector-generic-connection](ADR-20261204-connector-generic-connection.md) | Control Plane 은 플러그인 연결을 공통 흐름으로 처리한다 | Accepted |
| [ADR-20261204 / connector-setup-probes](ADR-20261204-connector-setup-probes.md) | 연결 확인과 입력 선택지에는 승인 없는 읽기 도구만 쓴다 | Accepted |
| [ADR-20261204 / finished-work](ADR-20261204-finished-work.md) | 완료한 일은 저장하지 않고 네 기록을 읽어 새 최상위 패키지 finishedwork 가 모은다 | Accepted |
| [ADR-20261204 / group-model-visibility](ADR-20261204-group-model-visibility.md) | 그룹의 모델 숨김을 목록과 실행에 함께 적용한다 | Accepted |
| [ADR-20261204 / media-observation-body-encryption](ADR-20261204-media-observation-body-encryption.md) | 사진 관찰 본문은 암호화에 성공한 뒤 커밋한다 | Accepted |
| [ADR-20261204 / media-observation-retention](ADR-20261204-media-observation-retention.md) | 사진 관찰은 원본 첨부의 수명을 따른다 | Accepted |
| [ADR-20261204 / media-observation-revision](ADR-20261204-media-observation-revision.md) | 사진 관찰은 저장 요청마다 불변 revision으로 남긴다 | Accepted |
| [ADR-20261204 / subtask-scheduling](ADR-20261204-subtask-scheduling.md) | Control Plane 이 비서가 정한 하위 작업 목록과 앞뒤를 저장해 차례대로 시작한다 | Accepted. ADR-017 의 "Control Plane 은 workflow engine 이 되지 않는다" 를 부분 대체한다. 일을 만드는 도구는 아직 켜지 않았다 |
| [ADR-20261204 / work-result-answer](ADR-20261204-work-result-answer.md) | 맡긴 일의 결과는 일 하나가 모두 끝났을 때 알림 줄 없는 결과 답 하나로 전한다 | Accepted. ADR-040 의 깨우기를 하위 작업에서, ADR-075 의 "묶음은 알림 줄과 함께 생긴다" 를 일 묶음에서 부분 대체한다 |
| [ADR-20261205 / browser-turn](ADR-20261205-browser-turn.md) | 브라우저를 쓰는 실행은 사용자마다 한 줄에 서서 한 건씩 쓴다 | Accepted. [ADR-20261204 / subtask-scheduling](ADR-20261204-subtask-scheduling.md) 의 4자리에 브라우저 대기를 세지 않는 상태를 더한다. 로그인 5분과 "사람은 줄 밖" 은 [ADR-20261208 / browser-owner](../../../docs/adr/ADR-20261208-browser-owner.md) 가 개정한다 |
| [ADR-20261205 / delegated-ask](ADR-20261205-delegated-ask.md) | 맡은 실행은 MCP 도구로 질문을 올리고 실행을 끝내며, 답은 같은 session 의 다시 실행으로 받는다 | Accepted. ADR-026 을 맡은 실행에서 부분 대체한다. 질문 저장과 이어 가기는 구현했고 질문을 올리는 도구는 아직 켜지 않았다 |
| [ADR-20261207 / work-tree](ADR-20261207-work-tree.md) | 작업 트리는 저장하지 않고 새 최상위 패키지 worktree 가 읽을 때마다 지금 기록에서 조립한다 | Accepted |
| [ADR-20261208 / task-suggestions](ADR-20261208-task-suggestions.md) | 맡길 일 탭의 비서 제안은 살펴보기 계기 하나의 읽기 실행이 만들어 그 줄의 봉인 칸에 두고, 숨김과 시작은 근거 해시의 판단 피드백 사건으로 둔다 | Accepted. 설정을 켜는 화면은 아직 구현하지 않았다 |
| [ADR-20261209 / delegated-file-read](ADR-20261209-delegated-file-read.md) | 맡은 에이전트와 사람이 없는 실행도 내 파일을 읽게 하고 그 글이 밖으로 나가는 흐름은 막는 장치 없이 감수한다 | Accepted. 읽기 도구는 아직 구현하지 않았다 |
| [ADR-20261216 / migration-baseline](ADR-20261216-migration-baseline.md) | 옛 마이그레이션을 기준 스냅샷 두 파일로 합치고 운영 Flyway 이력을 새로 시작한다 | Accepted. 옛 파일을 지우고 이력을 새로 시작하는 단계(PR-B)는 아직 하지 않았다 |
| [ADR-20261224 / cost-settlement](ADR-20261224-cost-settlement.md) | 실행의 금액은 모델 호출마다 환산하고, 끝난 뒤에 온 호출 기록으로 다시 정산한다 | Accepted. ADR-004 의 "종료 때 한 번만 계산한다" 와 실행 전체 입력으로 구간을 고르는 것을 대체한다 |
| [ADR-20261225 / mcp-tool-registry](ADR-20261225-mcp-tool-registry.md) | 비서 도구는 `McpTool` 을 구현한 클래스 하나로 등록하고 이름은 enum, 입력과 결과는 타입으로 만든다 | Accepted |
| [ADR-20261225 / shared-crypto-modules](ADR-20261225-shared-crypto-modules.md) | 공통 코드 `shared` 와 `crypto` 를 Gradle 모듈로 떼고, 다음 기능은 부르는 패키지가 모두 아래 모듈에 있을 때 나눈다 | Accepted. `crypto` 를 따로 두는 부분은 바뀌어 `shared` 모듈에 합쳤다 |

## 보관

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-006](archive/ADR-006-작업-영역은-읽기-전용-의존이고-공개-범위는-기본값이-없다.md) | 작업 영역은 읽기 전용 의존이고 공개 범위는 기본값이 없다 | Superseded ([ADR-010](ADR-010-작업-영역을-제거하고-에이전트가-그-자리를-갖는다.md)) |
| [ADR-007](archive/ADR-007-에이전트가-모델과-도구를-함께-정한다.md) | 에이전트가 모델과 도구를 함께 정한다 | Superseded |
| [ADR-016](archive/ADR-016-다중-에이전트-조율은-control-plane이-맡는다.md) | 다중 에이전트 조율은 Control Plane이 맡는다 | Superseded ([ADR-017](../../../docs/adr/archive/ADR-017-무엇을-할지는-hermes-가-정하고-control-plane-은-경계만-갖는다.md)) |
| [ADR-030](archive/ADR-030-모델과-effort-는-대화가-고르고-기본값은-hermes-profile-이-갖는다.md) | 모델과 effort 는 대화가 고르고 기본값은 Hermes profile 이 갖는다 | Superseded |
| [ADR-039](archive/ADR-039-외부-서비스-연결은-사용자별-전용-에이전트로-실행한다.md) | 외부 서비스 연결은 사용자별 전용 에이전트로 실행한다 | Superseded ([ADR-083](../../../docs/adr/archive/ADR-083-커넥터는-사용자가-한-번-연결하고-자기-에이전트에-여럿-붙여-그-에이전트가-도구를-직접-부른다.md)) |
| [ADR-043](archive/ADR-043-커넥터는-plugin-의-connector-json-으로-선언하고-control-plane-은-범용-흐름만-갖는다.md) | 커넥터는 plugin 의 connector.json 으로 선언하고 Control Plane 은 범용 흐름만 갖는다 | Superseded |
| [ADR-044](archive/ADR-044-커넥터-manifest-는-읽기-전용-이미지-도구만-열-수-있다.md) | 커넥터 manifest 는 읽기 전용 이미지 도구만 열 수 있다 | Superseded ([ADR-083](../../../docs/adr/archive/ADR-083-커넥터는-사용자가-한-번-연결하고-자기-에이전트에-여럿-붙여-그-에이전트가-도구를-직접-부른다.md)) |
| [ADR-045](archive/ADR-045-커넥터-에이전트는-자기-mcp-서버만-받고-memory-와-control-plane-도구를-받지-않는다.md) | 커넥터 에이전트는 자기 MCP 서버만 받고 Memory 와 Control Plane 도구를 받지 않는다 | Superseded ([ADR-083](../../../docs/adr/archive/ADR-083-커넥터는-사용자가-한-번-연결하고-자기-에이전트에-여럿-붙여-그-에이전트가-도구를-직접-부른다.md)) |
| [ADR-054](archive/ADR-054-에이전트-기본-모델과-모델-숨김은-control-plane-db-가-갖는다.md) | 에이전트 기본 모델과 모델 숨김은 Control Plane DB 가 갖는다 | Superseded |
| [ADR-055](archive/ADR-055-민감-memory-본문은-저장할-때-암호화하고-key-는-환경-변수로-받는다.md) | 민감 Memory 본문은 저장할 때 암호화하고 key 는 환경 변수로 받는다 | Superseded ([ADR-20261103 / memory-encryption](ADR-20261103-memory-encryption.md), [ADR-20261103 / memory-sensitivity-removal](../../../docs/adr/ADR-20261103-memory-sensitivity-removal.md)) |
| [ADR-056](archive/ADR-056-다른-서비스는-사용자에-묶인-서비스-토큰으로-문서를-읽기만-한다.md) | 다른 서비스는 사용자에 묶인 서비스 토큰으로 문서를 읽기만 한다 | Retired. 2026-10-15 사용자 결정으로 발급 2건을 모두 취소했고, 2026-10-05 뒤 사용이 없어 기능 전체를 제거한다 |
| [ADR-068](archive/ADR-068-최상위-패키지는-한-방향-층-순서를-따르고-거꾸로-가는-의존은-port-나-이동으로-끊는다.md) | 최상위 패키지는 한 방향 층 순서를 따르고 거꾸로 가는 의존은 port 나 이동으로 끊는다 | Superseded ([ADR-20261202 / package-layer-direction](ADR-20261202-package-layer-direction.md)) |
| [ADR-20261007 / autonomy-policy](archive/ADR-20261007-autonomy-policy.md) | 행동 수준은 Control Plane 의 결정적 규칙이 정하고 첫 자동 실행은 읽기 전용 살펴보기 한 번이다 | Superseded ([ADR-20261101 / proactive-suggestion](../../../docs/adr/ADR-20261101-proactive-suggestion.md)) |
| [ADR-20261007 / proactive-eval](archive/ADR-20261007-proactive-eval.md) | 먼저 살펴보기 루프는 결정적 provider 로 실제 서비스를 replay 해 측정하고 안전 경계만 CI 를 막는다 | Superseded ([ADR-20261101 / proactive-suggestion](../../../docs/adr/ADR-20261101-proactive-suggestion.md)) |
| [ADR-20261008 / browser-gateway-token](archive/ADR-20261008-browser-gateway-token.md) | 브라우저 중계의 접근 토큰은 바인딩 번호에서 HMAC 으로 만들고 테이블에 저장하지 않는다 | Superseded ([ADR-20261209 / browser-service](../../../docs/adr/ADR-20261209-browser-service.md)) |
| [ADR-20261010 / media-observation-storage](archive/ADR-20261010-media-observation-storage.md) | 관찰은 암호화한 불변 revision과 영속 요청 alias로 저장하고 첨부와 함께 지운다 | Superseded |
| [ADR-20261011 / media-observation-cache](archive/ADR-20261011-media-observation-cache.md) | 사진 관찰은 첨부의 최신 MODEL 완료 결과를 분석 조건이 같을 때 재사용하고 새 요청 alias 만 저장한다 | Superseded ([ADR-20261204 / media-observation-revision](ADR-20261204-media-observation-revision.md)) |
| [ADR-20261102 / media-observation-request-merge](archive/ADR-20261102-media-observation-request-merge.md) | 관찰 저장 요청은 관찰 줄에 두고 완료 결과 재사용을 없앤다 | Superseded |
| [ADR-20261102 / table-reduce-r2](archive/ADR-20261102-table-reduce-r2.md) | 테이블 줄이기 2차는 묶음마다 코드 PR, 배포, DROP PR 순서로 한다 | Superseded ([ADR-20261202 / table-drop-steps](ADR-20261202-table-drop-steps.md)) |
| [ADR-20261206 / proactive-shell-notice](archive/ADR-20261206-proactive-shell-notice.md) | 야간 셸 사용 알림은 아침에 보내고 실행 기록을 연결한다 | Retired. 2026-12-11 사용자 결정으로 셸 사용 알림을 없앴다([알림 스펙](../../../docs/features/proactive/attention/spec.md) DECISION25) |
