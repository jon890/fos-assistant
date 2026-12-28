# backend ADR 목록

Control Plane(`backend/`)의 코드가 지키는 결정이다.
무엇을 ADR 로 두는지와 문서의 모양, 둘 곳은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.

<!-- adr-list begin: scripts/docs/adr-index.ts 가 만든다. 고치지 말고 ADR 을 고친 뒤 그 스크립트를 돌린다. -->

## 결정 목록

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-002](ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md) | 에이전트마다 Hermes profile 을 나누고 AI 계정은 가족이 함께 쓴다 | 대화, 성격, 스킬은 profile 로 나눈다. | Accepted |
| [ADR-003](ADR-003-memory-권한은-요청자가-볼-수-있는-항목만-주입해-강제한다.md) | Memory 는 Control Plane 이 갖고, 요청한 사람이 볼 수 있는 것만 실행에 넣는다 | Memory 의 원본은 Control Plane 데이터베이스 하나다. | Accepted |
| [ADR-008](ADR-008-스트리밍은-보여주기용이고-저장은-실행-결과로-한다.md) | 화면에는 답을 실시간으로 흘리고, 저장은 실행이 끝난 뒤 받은 온전한 답으로 한다 | 스트림으로 받은 조각은 화면에만 쓰고, 데이터베이스에는 실행 결과 조회가 준 답을 남긴다. | Accepted |
| [ADR-011](ADR-011-실행은-시작할-때-기록하고-끝날-때-갱신한다.md) | 실행 기록은 실행을 시작할 때 만들고, 끝나면 같은 줄을 고친다 | `agent_execution` 한 줄을 시작할 때 `RUNNING` 으로 만들고, 끝나면 그 줄의 상태를 바꾼다. | Accepted |
| [ADR-013](ADR-013-실행-사건은-우리-모델로-정규화해-저장한다.md) | Hermes 가 보내는 실행 사건은 우리가 정한 사건으로 바꿔 저장한다 | Hermes 의 스트림 사건을 `execution_event` 로 옮겨 적고, 필요한 칸만 고른다. | Accepted |
| [ADR-015](ADR-015-memory-는-항상-넣는-층과-제목만-넣는-층으로-나눠-실행에-주입한다.md) | 기억은 층마다 넣는 양을 달리하고, 나머지 본문은 도구로 읽게 한다 | 기억 전부를 매 실행에 넣지 않는다. | Accepted |
| [ADR-018](ADR-018-사용자-추가는-control-plane-이-끝까지-한다.md) | 사람을 더하는 일은 Control Plane 이 Hermes 를 HTTP 로 불러 끝까지 한다 | 관리자가 화면에서 사람을 더하면 Control Plane 이 허용 목록과 Hermes profile, key 를 함께 만든다. | Accepted |
| [ADR-019](ADR-019-페르소나는-hermes-가-갖고-control-plane-은-화면만-준다.md) | 에이전트의 성격은 Hermes 의 SOUL.md 에만 두고 데이터베이스에 사본을 두지 않는다 | 성격 본문의 원본은 그 profile 의 `SOUL.md` 하나다. | Accepted |
| [ADR-028](ADR-028-결과물은-사용자의-대화-폴더에-mcp-도구로-쓴다.md) | 에이전트는 결과물을 MCP 도구로 맡기고 Control Plane 이 대화 폴더에 대신 쓴다 | 에이전트는 `artifact_write` 도구로 내용이나 사진 주소를 넘기고, Control Plane 이 대화 주인을 확인한 뒤 그 대화의 결과물 폴더에 쓴다. | Accepted |
| [ADR-029](ADR-029-에이전트-도구는-control-plane-이-등급으로-판정하고-hermes-설정-api-로-쓴다.md) | 에이전트 도구는 Control Plane 이 등급으로 판정하고 Hermes 설정 API 로 쓴다 | 누가 어떤 도구를 켤 수 있는지는 Control Plane 이 정하고, 고른 목록은 Hermes profile 설정에만 둔다. | Accepted |
| [ADR-031](ADR-031-mcp-호출의-부모-실행은-profile-플러그인이-서명한-루트-session-으로-찾는다.md) | 어느 실행이 MCP 도구를 불렀는지는 profile plugin 이 서명한 값으로 찾는다 | `fos-ctx` plugin 이 MCP 도구의 인자에 대화 session 을 적고 서명한다. | Accepted |
| [ADR-032](ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md) | MCP 토큰은 어느 profile 인지만 증명하고 사용자는 도구를 부른 실행에서 정한다 | 토큰으로 사용자를 정하지 않는다. | Accepted |
| [ADR-034](ADR-034-올린-스킬은-control-plane-이-버전-디렉터리에-쓰고-hermes-는-읽기만-한다.md) | 올린 스킬은 Control Plane 이 새 디렉터리에 쓰고 Hermes 는 읽기만 한다 | 스킬을 저장할 때마다 그 profile 의 스킬 전체를 새 버전 디렉터리에 쓰고, Hermes 설정이 새 디렉터리를 가리키게 바꾼다. | Accepted |
| [ADR-035](ADR-035-대화창의-스킬-커맨드는-control-plane-이-해석해-hermes-에-넘긴다.md) | 대화창의 스킬 커맨드는 Control Plane 이 해석해 Hermes 에 넘긴다 | 글의 처음이나 중간에 쓴 `/<스킬 이름>` 은 Control Plane 이 알아보고, 그 스킬을 읽고 따르라는 문장으로 바꿔 Hermes 에 보낸다. | Accepted |
| [ADR-037](ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md) | Hermes 하위 에이전트가 누구의 것인지는 만들 때 등록해 정한다 | Hermes 가 하위 에이전트를 만드는 순간 plugin 이 그 session 을 Control Plane 에 등록한다. | Accepted |
| [ADR-040](ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md) | 맡긴 일의 결과는 정한 시간까지 기다려 같은 답에 주고 늦으면 다음 turn 을 열어 전한다 | 비서가 일을 맡기면 Control Plane 이 상한까지만 기다린다. | Accepted |
| [ADR-047](ADR-047-도구-내용은-비밀값과-UUID를-가린-뒤-중계하고-저장한다.md) | 도구가 주고받은 내용은 비밀값과 식별자를 가린 뒤에만 저장하고 보낸다 | Hermes 의 도구 사건을 읽는 자리에서 바로 가린다. | Accepted |
| [ADR-050](ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md) | 승인이 필요한 동작은 승인 줄로 저장하고, 승인한 인자 그대로 한 번만 실행한다 | 승인이 필요한 호출은 그 자리에서 막고 인자를 저장한다. | Accepted |
| [ADR-052](ADR-052-memory-는-collection-종류-꺼내는-방식-민감도-버전-출처를-가진다.md) | 기억, 긴 문서, 출처 원문을 `memory` 테이블 하나에 두고 칸으로 나눈다 | 짧은 사실과 긴 문서, 출처로 남긴 원문을 `memory` 테이블 하나에 둔다. | Accepted |
| [ADR-053](ADR-053-어느-에이전트든-요청한-사람의-memory-를-모든-영역에서-읽는다.md) | 어느 에이전트든 실행을 요청한 사람의 Memory 를 모든 영역에서 읽는다 | 에이전트가 읽는 기억은 실행을 요청한 사람이 볼 수 있는 항목으로만 정하고, 에이전트마다의 경계는 두지 않는다. | Accepted |
| [ADR-061](ADR-061-control-plane-이-다시-뜨면-남은-실행의-상태를-hermes-에-물어-정하고-아직-도는-실행에는-다시-붙는다.md) | 서버가 다시 뜨면 돌던 실행을 실패로 닫지 않고, Hermes 에 물어 결과를 받거나 다시 붙는다 | Control Plane 이 다시 뜨면 `RUNNING` 으로 남은 실행마다 Hermes 에 상태를 묻고, 그 답으로 정한다. | Accepted |
| [ADR-062](ADR-062-native-하위-에이전트의-사용량과-금액은-재조회-작업-행에-적어-합계에-더한다.md) | Hermes 가 스스로 띄운 하위 에이전트의 사용량은 전용 줄에 적고, 합계를 낼 때 더한다 | Hermes 의 `delegate_task` 가 만든 자식마다 `subagent_usage_job` 한 줄에 토큰과 금액을 적는다. | Accepted |
| [ADR-067](ADR-067-native-하위-에이전트의-provider-는-대시보드-plugin-이-session-저장소에서-읽어-준다.md) | 하위 에이전트가 쓴 provider 는 대시보드 plugin 이 Hermes 의 session 저장소를 읽어 알려 준다 | 대시보드 plugin `dashboard-profile-api` 가 자식 session 한 줄의 provider 와 모델만 돌려주는 읽기 경로를 연다. | Accepted |
| [ADR-071](ADR-071-여러-출처의-문맥은-항목마다-출처와-권한과-신선도를-지닌-묶음으로-조립한다.md) | 여러 곳에서 모은 문맥은 항목마다 출처와 권한, 시각을 붙여 묶는다 | Control Plane 은 기억, 맡긴 일의 결과, 외부 서비스의 결과를 곧바로 글로 잇지 않는다. | Accepted |
| [ADR-076](ADR-076-예약-작업은-control-plane-이-갖고-발화한-실행은-대화-turn-경로로-돈다.md) | 예약 작업은 Control Plane 이 갖고, 시각이 오면 사람이 보낸 질문과 같은 대화 turn 으로 돌린다 | 작업과 시각은 Control Plane 의 표에 둔다. | Accepted |
| [ADR-077](ADR-077-발화는-trigger-와-예정-시각의-유일-제약으로-한-번만-만들고-놓친-발화는-작업마다-정한다.md) | 같은 예정 시각의 발화는 DB 유일 제약으로 한 번만 만들고, 놓친 발화는 작업마다 정한다 | 발화 줄을 만드는 일과 다음 시각으로 옮기는 일을 한 트랜잭션에서 끝내고, turn 은 그 밖에서 연다. | Accepted |
| [ADR-081](ADR-081-살펴보기-결과는-답-끝의-구조화-블록으로-받고-control-plane-이-검사해-그린다.md) | 살펴보기 결과는 답 끝의 JSON 블록으로 받고, 대화에 보일 글은 서버가 다시 그린다 | 모델은 답 끝에 `<fos-check-result>` 블록 하나를 둔다. | Accepted |
| [ADR-20261007 / background-tasks](ADR-20261007-background-tasks.md) | 요청 밖에서 도는 작업은 `BackgroundTasks` 하나로 띄운다 | Control Plane 이 HTTP 요청 밖에서 돌리는 작업은 모두 `BackgroundTasks` 빈으로 띄운다. | Accepted |
| [ADR-20261007 / decision-feedback](ADR-20261007-decision-feedback.md) | 제안에 대한 사용자 반응은 고치지 않는 사건으로 덧붙이고, 원문은 복제하지 않는다 | 반응은 `decision_feedback_event` 표에 사건 하나씩 쌓는다. | Accepted |
| [ADR-20261007 / live-properties](ADR-20261007-live-properties.md) | 실행 중에 쓰는 설정은 `LiveProperties` 로 그때그때 읽는다 | 요청을 처리하면서 읽는 설정은 설정 객체를 직접 주입받지 않고 `LiveProperties<T>` 의 `current()` 로 읽는다. | Accepted |
| [ADR-20261007 / test-context-base](ADR-20261007-test-context-base.md) | backend 통합 테스트는 Spring 컨텍스트 하나를 함께 쓴다 | 통합 테스트는 공통 주석 `@BackendIntegrationTest` 로 Spring 컨텍스트 하나를 함께 쓰고, 다른 것은 테스트마다 바꿔 끼운 뒤 되돌린다. | Accepted |
| [ADR-20261008 / conversation-purge](ADR-20261008-conversation-purge.md) | 지운 대화는 화면에서 바로 숨기고, 본문은 정리 작업이 뒤이어 모두 지운다 | 정리 작업이 지운 대화의 메시지, 파일, 실행 본문, Hermes session 을 지우고 `conversation.purged_at` 을 적는다. | Accepted |
| [ADR-20261008 / data-encryption](ADR-20261008-data-encryption.md) | 사용자의 글은 사용자마다 다른 key 로 암호화하고, 그 key 는 서버의 마스터 key 로 감싼다 | 마스터 key(KEK)가 사용자마다 하나인 데이터 key(DEK)를 감싸고, 데이터 key 가 글을 암호화한다. | Accepted |
| [ADR-20261009 / agent-purge](ADR-20261009-agent-purge.md) | 지운 에이전트는 7일 뒤 정리 작업이 데이터베이스에서 지운다 | 에이전트를 지우면 먼저 지운 시각만 적고, 7일이 지나면 정리 작업이 그 행과 설정을 지운다. | Accepted |
| [ADR-20261009 / native-image-input](ADR-20261009-native-image-input.md) | 이번 메시지의 사진은 줄인 사본을 실행 입력에 직접 넣는다 | 사진을 올릴 때 줄인 JPEG 사본을 원본 옆에 만들고, 메시지를 보낼 때 그 사본을 `/v1/runs` 입력에 이미지로 넣는다. | Accepted |
| [ADR-20261010 / attachment-deletion-request](ADR-20261010-attachment-deletion-request.md) | 첨부 삭제 요청을 파일을 지우기 전에 먼저 저장한다 | 삭제 요청을 먼저 커밋해 접근을 막고, 원본과 사본을 지운 뒤 완료 시각을 따로 적는다. | Accepted |
| [ADR-20261013 / financial-digest-key-rotation](ADR-20261013-financial-digest-key-rotation.md) | 금융 해시 key 를 바꾸면 이전 key 의 열린 줄이 끝날 때까지 금융을 닫는다 | 이전 key 로 만든 줄 가운데 끝나지 않은 것이 하나라도 있으면 금융의 준비, 승인, 전송을 모두 거절한다. | Accepted |
| [ADR-20261015 / memory-eval-gate](ADR-20261015-memory-eval-gate.md) | 기억을 고르는 방식은 세 가지로 재고, 나빠지면 CI 를 실패시킨다 | 기억을 고르는 방식을 바꾸기 전에 측정부터 만든다. | Accepted |
| [ADR-20261015 / memory-hybrid-selection](ADR-20261015-memory-hybrid-selection.md) | 질문과 맞는 기억은 키워드와 의미 점수를 합쳐 Control Plane 이 골라 넣는다 | 사용자가 질문할 때마다 Control Plane 이 관련된 기억 몇 건을 찾아 본문까지 질문 앞에 붙인다. | Accepted |
| [ADR-20261015 / package-layout](ADR-20261015-package-layout.md) | 기능 패키지는 하위 기능으로 먼저 나누고 그 안을 역할로 나눈다 | 기능 패키지의 모양은 `<기능>[.<하위 기능>].<역할>` 하나로 맞춘다. | Accepted |
| [ADR-20261016 / jpa-auditing-base](ADR-20261016-jpa-auditing-base.md) | 저장한 시각은 자동으로 채우고, 일이 일어난 시각은 코드가 직접 넣는다 | 행을 저장하거나 고친 시각은 공통 부모 클래스가 JPA auditing 으로 채운다. | Accepted |
| [ADR-20261101 / user-purge](ADR-20261101-user-purge.md) | 꺼진 사용자의 데이터는 관리자가 예약하고 30일 뒤에 지운다 | 사용자를 끄는 것만으로는 아무것도 지우지 않는다. | Accepted |
| [ADR-20261103 / memory-encryption](ADR-20261103-memory-encryption.md) | 기억의 글은 모두 주인의 데이터 key 로 암호화하고, 같은 글인지는 HMAC 으로 견준다 | 기억의 제목과 본문, 요약을 주인의 데이터 key 로 암호화하고, 평문의 해시도 데이터베이스에 두지 않는다. | Accepted |
| [ADR-20261201 / pricing-sync](ADR-20261201-pricing-sync.md) | 모델 가격표는 Control Plane 이 하루 한 번 받아 파일로 바꿔 둔다 | Control Plane 의 예약 작업이 `https://models.dev/api.json` 을 받아 가격표 파일을 바꾼다. | Accepted |
| [ADR-20261202 / package-layer-direction](ADR-20261202-package-layer-direction.md) | 최상위 패키지는 정해진 한 방향으로만 서로를 쓴다 | backend 의 최상위 패키지에 아래에서 위로 순서를 정하고, 아래 패키지는 위 패키지를 쓰지 않는다. | Accepted |
| [ADR-20261203 / deploy-intake](ADR-20261203-deploy-intake.md) | 배포 중 새 실행을 막는 상태는 DB 에 두고, 실행을 시작하는 자리에서 막는다 | 배포가 시작되면 새 Hermes 실행을 잠깐 받지 않고, 그 상태를 DB 의 한 줄로 남긴다. | Accepted |
| [ADR-20261203 / quality-run-slot](ADR-20261203-quality-run-slot.md) | 시나리오 확인과 묶음 평가는 설치 전체에서 한 번에 하나만 돌고, 그 자리를 데이터베이스에 적는다 | 실행 자리 하나를 평가 DB 의 `eval_run` 의 유일 제약으로 지킨다. | Accepted |
| [ADR-20261204 / finished-work](ADR-20261204-finished-work.md) | 완료한 일은 따로 저장하지 않고, 이미 있는 네 기록을 읽을 때마다 모은다 | 닫은 할 일, 맡긴 일 카드, 끝난 승인, 비서의 쓰기 기록을 요청마다 읽어 한 목록으로 만든다. | Accepted |
| [ADR-20261204 / media-observation-body-encryption](ADR-20261204-media-observation-body-encryption.md) | 사진 관찰 본문은 암호화에 성공했을 때만 저장한다 | 사진 관찰 본문은 사용자별 데이터 key 로 암호화하고, 암호화하지 못하면 저장 전체를 되돌린다. | Accepted |
| [ADR-20261204 / media-observation-revision](ADR-20261204-media-observation-revision.md) | 사진 관찰은 고칠 때마다 새 버전 한 줄로 쌓는다 | 관찰을 저장할 때마다 이전 줄을 덮지 않고 새 버전을 한 줄 더한다. | Accepted |
| [ADR-20261204 / subtask-scheduling](ADR-20261204-subtask-scheduling.md) | 비서가 정한 하위 작업의 순서를 서버가 저장하고 차례대로 시작한다 | 비서는 일을 하위 작업 목록과 앞뒤 순서로 한 번에 넘긴다. | Accepted |
| [ADR-20261205 / delegated-ask](ADR-20261205-delegated-ask.md) | 맡은 에이전트는 도구로 묻고 실행을 끝내며, 답을 받으면 같은 session 으로 이어 간다 | 맡은 에이전트는 `ask_user` 도구로 질문을 올리고 그 실행을 끝낸다. | Accepted |
| [ADR-20261207 / work-tree](ADR-20261207-work-tree.md) | 작업 보드는 따로 저장하지 않고, 읽을 때마다 지금 기록을 모아 만든다 | 대기와 진행 중인 작업은 새 테이블에 두지 않고, 이미 상태를 가진 기록에서 요청마다 모은다. | Accepted |
| [ADR-20261208 / task-suggestions](ADR-20261208-task-suggestions.md) | 비서 제안은 살펴보기 줄에 암호화해 두고, 숨긴 기록에는 근거 글을 남기지 않는다 | 하루 한 번 도는 살펴보기가 제안 카드를 만들고, 서버는 카드를 그 살펴보기 줄에 사용자 데이터 key 로 암호화해 둔다. | Accepted |
| [ADR-20261216 / migration-baseline](ADR-20261216-migration-baseline.md) | 옛 마이그레이션은 기준 스냅샷 두 파일로 합치고 그 앞 버전은 쓰지 않는다 | 처음부터 쌓인 마이그레이션을 스키마 한 파일과 공용 playbook 한 파일로 합쳤다. | Accepted |
| [ADR-20261224 / cost-settlement](ADR-20261224-cost-settlement.md) | 실행의 금액은 모델 호출마다 계산하고, 늦게 온 호출 기록이 있으면 다시 정산한다 | 금액은 모델 호출마다 단가를 골라 환산해 더하고, 결과를 실행 줄에 저장한다. | Accepted |
| [ADR-20261225 / mcp-tool-registry](ADR-20261225-mcp-tool-registry.md) | 비서 도구는 클래스 하나로 등록하고 입력과 결과를 타입으로 만든다 | 비서가 부르는 도구는 `McpTool` 을 구현한 클래스로 만들고, 등록부가 생성자로 모두 받는다. | Accepted |
| [ADR-20261225 / shared-crypto-modules](ADR-20261225-shared-crypto-modules.md) | 공통 코드를 Gradle 모듈로 먼저 떼고, 다음 기능은 의존이 풀린 뒤에 뗀다 | 최상위 패키지 `shared` 와 `crypto` 를 `core` 에서 떼어 `shared` 모듈 하나에 둔다. | Accepted |
| [ADR-20261228 / memory-runtime](ADR-20261228-memory-runtime.md) | 기억의 글을 담고 찾는 일만 바꿔 끼우고, 누구의 기억인지는 Control Plane 이 계속 갖는다 | 기억의 글을 담고, 읽고, 찾고, 지우는 일은 바꿔 끼울 수 있는 런타임 하나가 맡는다. | Accepted |

<!-- adr-list end -->
