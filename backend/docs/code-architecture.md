# backend 패키지

Control Plane 의 패키지마다 맡는 책임과 패키지 사이의 방향 규칙을 갖는다.
방향 규칙은 `ArchitectureRules.java` 가 강제하고, 까닭과 예외는 [코드 규칙 목록](../../docs/code-rules/INDEX.md)에서 찾는다.
이 파일은 패키지 배치와 책임, 패키지 사이를 부르는 순서, 검사 실행 및 기준 갱신 절차를 갖는다.
기능 하나의 동작과 API 는 그 기능 폴더의 `flow.md` 가 갖는다([`docs/features/`](../../docs/features/README.md)).

## 디렉터리 배치

Gradle 모듈은 아래 표의 순서로 쌓이고, 아래 모듈은 위 모듈을 모른다.

| 모듈 | 두는 것 | 의존하는 모듈 |
| --- | --- | --- |
| `shared` | 최상위 패키지 `shared` 와 `crypto`, 계약에서 만든 응답 record(`shared.contract`), 계약 검사 도구 | 없음 |
| `user` | 최상위 패키지 `user` 와, 개인 구독 토큰을 저장하고 읽는 `subscription` 클래스 | `shared` |
| `core` | 나머지 기능 패키지, 설정 파일과 Flyway 파일 | `shared`, `user` |
| `quality` | 최상위 패키지 `quality` 와 평가 묶음, 시나리오 파일 | `shared`, `user`, `core` |
| `admin` | 관리자 코드 | `shared`, `user`, `core`, `quality` |
| `app` | 실행 파일의 조립, 여러 기능을 함께 띄우는 테스트, 구조 검사 | 모두 |

패키지 이름은 모듈과 상관없이 `com.bifos.assistant.<최상위 패키지>` 다.
`shared` 와 `crypto` 는 한 모듈에 있어도 `shared` 패키지와 `user` 모듈은 `crypto` 를 쓰지 않는다. 컴파일은 막지 못하고 구조 규칙 `SHARED_DOES_NOT_DEPEND_ON_DOMAINS`, `USER_USES_ONLY_SHARED`, `USER_MODULE_USES_ONLY_USER_AND_SHARED` 가 막는다. 마지막 규칙은 패키지 이름이 `user` 가 아니어도 클래스 파일이 `user` 모듈에 있으면 같은 경계를 본다.
공통 모듈을 나누는 순서와 다음 모듈로 갈 조건은 [ADR-20261225 / shared-crypto-modules](adr/ADR-20261225-shared-crypto-modules.md), 관리자 모듈은 [ADR-20261205 / admin-module-split](../../docs/adr/ADR-20261205-admin-module-split.md) 이 갖는다.
기억을 바꿔 끼울 수 있게 해 최상위 `tools/memory` 모듈로 떼는 계획은 [기억 런타임 설계](../../docs/features/memory/memory-runtime/design.md) 에 있다. 아직 구현하지 않았다.
모듈을 더하면 모듈 이름을 적은 검사 목록도 함께 고친다. 빠진 곳은 `test/repo/backend-modules.test.ts` 가 찾는다.
단위 테스트는 그 코드의 모듈에 둔다. 다른 기능이나 `core` 의 리소스를 함께 쓰면 `core` 에, `quality` 의 묶음 파일이나 모든 기능의 설정을 읽으면 `quality` 에, Spring 컨텍스트를 띄우면 `app` 에 둔다.

### 패키지 배치 규칙

결정과 근거는 [ADR-20261015 / package-layout](adr/ADR-20261015-package-layout.md) 이 갖는다.

기능 패키지는 `<기능>[.<하위 기능>].<역할>` 로 나눈다. 하위 기능 하나의 서비스와 도우미가 15개를 넘으면 하위 기능으로 나눈다. 넘지 못하는 상한은 [rule-70](../../docs/code-rules/rule-70.md)이 갖는다.
옮기는 중이라 많은 기능의 빈이 아직 `application` 직하에 있다. 새 파일은 아래 표의 자리에 둔다. 폴더를 만드는 때는 ADR 의 「직하에 남은 파일과 폴더를 만드는 때」 가 갖는다.
하위 기능의 순서와 책임은 `SubFeatureOrder.ORDER` 와 ADR 의 「하위 기능」 표가 갖는다. 나눈 기능은 루트에 역할 패키지를 두지 않는다.

| 역할 | 패키지 | 두는 것 |
| --- | --- | --- |
| presentation | `presentation` | 컨트롤러와 `*Dtos`, 웹 계층의 어댑터 |
| service | `application.service` | 하위 기능 밖에서 시작하는 빈. 컨트롤러나 다른 패키지가 부르는 서비스, 다른 기능의 port 구현, 스케줄러와 사건 리스너 |
| support | `application.support` | 같은 하위 기능의 `application` 만 쓰는 빈과 도우미 클래스 |
| dto | `application.dto` | 서비스가 주고받는 record, enum, 값 클래스 |
| port | `application.port` | 구현을 바깥에 두는 인터페이스와 그 예외 |
| config | `config` | `@ConfigurationProperties` 와 그 값 record |
| domain | `domain` | 엔티티, 영속 ID, 도메인 정책, 저장 enum(`domain.type`) |
| infra | `infra` | 저장소와 외부 시스템의 어댑터. 저장소는 `infra.repository`, 쿼리 결과는 `infra.projection`, 외부 호출은 `infra.client` 로 나누고 나머지 어댑터는 `infra` 직하에 둔다([rule-26](../../docs/code-rules/rule-26.md)) |

관리자 전용 화면과 API 는 루트 `admin.<하위 기능>` 으로 모은다. `admin` 은 `application`, `application.dto`, `presentation` 만 갖고, 기능의 `application` 과 `application.dto`(와 `domain.type`)만 부른다. 기능은 `admin` 을 모른다.
`admin` 의 엔드포인트마다 `CurrentUserProvider.requireAdmin` 을 부르고 HTTP 권한 거절 회귀도 함께 검사한다. `requireAdmin` 은 `admin` 안에서만 부른다. 사용자 기능 안에서 권한에 따라 범위만 다른 것은 기능에 남긴다.

| 규칙 | 판정 | 기준 파일 |
| --- | --- | --- |
| `LAYER_DIRECTION` | 아래 「의존 방향」 의 표대로만 층이 서로를 쓴다 | 얼림 |
| `APPLICATION_ROOT_HOLDS_ONLY_BEANS` | `application` 직하와 `service` 의 인터페이스, record, enum, 빈이 아닌 public 클래스. `support` 의 인터페이스, record, enum | 얼림 |
| `APPLICATION_ROOT_TAKES_NO_NEW_TYPES` | `application` 직하에 이름 목록에 없는 타입이 있다 | `application-root.txt` |
| `SUPPORT_STAYS_IN_ITS_SUB_FEATURE` | 다른 하위 기능이나 `application` 밖에서 `support` 를 쓴다 | 없음 |
| `APPLICATION_SUBPACKAGES_ARE_KNOWN` | `application` 아래 `service`, `support`, `dto`, `port` 가 아닌 하위 패키지 | 없음 |
| `PORT_PACKAGE_HOLDS_ONLY_INTERFACES`, `DTO_PACKAGE_HOLDS_ONLY_VALUES` | `port` 는 인터페이스와 그 예외, `dto` 는 값 | 없음 |
| `CONFIGURATION_PROPERTIES_IN_CONFIG` | `@ConfigurationProperties` 가 `config` 밖에 있다 | 없음 |
| `CONFIG_HOLDS_ONLY_CONFIGURATION` | `config` 에 설정과 `@Configuration` 이 아닌 타입이 있다 | 없음 |
| `CONFIGURATION_PREFIXES_ARE_UNIQUE` | 설정 prefix 하나를 두 타입이 선언한다 | 없음 |
| `APPLICATION_PACKAGE_SIZE` | `application` 직하와 `service`, `support` 를 더한 수가 [rule-70](../../docs/code-rules/rule-70.md)의 상한을 넘는다 | 얼림 |
| `REPOSITORIES_IN_INFRA_REPOSITORY` | 저장소와 그 구현이 `infra.repository` 밖에 있다 | 얼림 |
| `PROJECTIONS_IN_INFRA_PROJECTION` | 쿼리 결과를 받는 infra 의 타입이 `infra.projection` 밖에 있다 | 얼림 |
| `INFRA_PACKAGE_SIZE` | `infra` 의 한 패키지가 [rule-26](../../docs/code-rules/rule-26.md)의 상한을 넘는다 | 얼림 |
| `SUB_FEATURES_FOLLOW_ORDER` | 하위 기능이 위 하위 기능을 쓰거나 순서에 없다 | 얼림 |
| `SPLIT_FEATURES_HAVE_NO_ROOT_ROLES` | 나눈 기능의 루트에 역할 패키지가 있다 | 얼림 |
| `SIMPLE_CLASS_NAMES_ARE_UNIQUE` | 운영 클래스의 단순 이름이 겹친다 | 없음 |
| `ADMIN_PACKAGE_SHAPE` | `admin` 의 패키지 모양 | 없음 |
| `ADMIN_USES_ONLY_FEATURE_APPLICATION` | `admin` 이 기능의 `application`, `application.dto`, `domain.type` 밖을 쓴다 | 없음 |
| `ADMIN_ENDPOINTS_REQUIRE_ADMIN` | `admin` 의 엔드포인트가 `requireAdmin` 을 부르지 않는다 | 없음 |
| `ADMIN_PATHS_ONLY_IN_ADMIN` | 관리자 경로를 `admin` 의 `presentation` 밖에서 선언한다 | 없음 |
| `REQUIRE_ADMIN_ONLY_IN_ADMIN` | `admin` 밖에서 `requireAdmin` 을 부른다 | 얼림 |

판정 조건과 실패 메시지는 `PackageLayoutRules` 가 갖는다. 메시지는 어디에 두라고 알린다. 까닭과 예외는 [rule-5](../../docs/code-rules/rule-5.md), [rule-24](../../docs/code-rules/rule-24.md), [rule-26](../../docs/code-rules/rule-26.md), [rule-45](../../docs/code-rules/rule-45.md), [rule-70](../../docs/code-rules/rule-70.md), [rule-76](../../docs/code-rules/rule-76.md), [rule-79](../../docs/code-rules/rule-79.md) 에 있다.
하위 기능의 경계, 한 서비스의 일이 관리자 전용인지, `dto` 의 타입이 서비스의 입출력인지는 규칙이 판정하지 못하고 리뷰가 본다([rule-79](../../docs/code-rules/rule-79.md)).

### 패키지와 책임

도메인별로 나누고 각 도메인 안의 층 방향은 위 「패키지 배치 규칙」 과 아래 「의존 방향」 이 정한다. `presentation` 은 `infra` 를 바로 쓰지 않는다.
아래 표는 최상위 패키지의 책임이다. 하위 기능과 `admin` 하위 기능의 책임은 ADR 의 표가 갖는다.
검사: `ArchitectureRules.LAYER_DIRECTION`

| 패키지 | 책임 |
| --- | --- |
| `shared/auth` | 토큰 검사와 현재 사용자, profile 토큰 필터의 타입, 토큰의 주소를 현재 사용자로 바꾸는 port |
| `shared/error` | 오류 코드와 응답 형태. 돌려준 `ApiException` 은 `ApiExceptionLog` 가 5xx 를 ERROR 와 원인 요약(`FailureCause`: 예외 사슬의 클래스, HTTP 상태, 첫 앱 프레임. 메시지는 넣지 않는다)으로, 4xx 를 INFO 로 남긴다 |
| `shared/config` | 시계, 서비스 시간대 설정(`ServiceTimeProperties`), 스케줄링, 보안 필터 설정, 실행 중에 쓰는 설정을 읽는 `LiveProperties`([ADR-20261007 / live-properties](adr/ADR-20261007-live-properties.md)). 그 빈을 만드는 `LivePropertiesConfig` 는 기능 패키지의 설정을 가져오므로 루트 패키지에 둔다. `quality` 의 설정은 `quality.config.QualityLivePropertiesConfig` 가 맡는다 |
| `shared/util` | 외부 서비스의 글을 감싸는 함수와 문자열 지문, 에이전트가 만든 파일에 붙이는 `Content-Security-Policy` 값(`SandboxedContentPolicy`), 도구 실패 글의 끝 줄(`ToolFailureText`), 모델 답 글에서 JSON 객체를 떼어 읽는 함수(`ModelAnswerJson`) |
| `shared/cache` | DB 의 설정과 글을 메모리에 두고 다시 읽게 하는 공통 캐시. 아래 「DB 의 값을 메모리에 두기」 를 본다 |
| `shared/concurrent` | 요청 밖 작업을 띄우는 `BackgroundTasks`. 띄운 작업은 맡긴 스레드의 로그 맥락(MDC)을 잇고, 밖으로 던진 예외는 스레드 이름과 함께 ERROR 로 남는다. 직접 가상 스레드를 띄우지 않는 까닭은 [ADR-20261007 / background-tasks](adr/ADR-20261007-background-tasks.md) |
| `shared/domain/type` | 모든 패키지가 권한 판정에 읽는 역할 값과, 도구를 부르는 쪽과 실행 기록을 읽는 쪽이 함께 쓰는 비서 도구의 이름(`McpToolName`) |
| `shared/net` | 공개 주소만 받는 HTTP 받기. 이름을 푼 IP 를 고정해 연결하는 전송(`PinnedSocketTransport`)과 공개 IP 판정(`PublicAddresses`) |
| `shared/purge` | 사용자 정리에서 `user` 가 부르고 `crypto` 가 구현하는 port(`UserPurgeKeys`) |
| `crypto` | 데이터 key 와 KEK, 본문 암호화. 아래 순서 설명을 본다 |
| `runtime` | 런타임에 묶이지 않는 실행 타입과 실행 port. 아래 순서 설명을 본다 |
| `acp` | Agent Client Protocol 로 말하는 런타임의 실행 port 구현. 아래 순서 설명을 본다 |
| `user` | 사용자와 첫 로그인 처리, 로그인 허용 목록과 사람을 더하고 끄는 흐름, 사용자 정리, 설치 전체 설정(`installation_setting`) 줄을 읽고 쓰는 공통 저장소 |
| `browser` | 사용자마다 하나씩 두는 브라우저의 상태와 전이, 브라우저 proxy 로 컨테이너 켜기와 끄기, 자동 중지와 상태 맞추기, 브라우저 중계의 접근 표식과 HTTP 창구, WebSocket([`docs/features/browser/user-browser/README.md`](../../docs/features/browser/user-browser/README.md)) |
| `model` | 모델 선택을 담는 값과 모델 단계 값. 서비스는 아직 `chat` 에 있다 |
| `agent` | 에이전트 등록과 사용자의 만들기·지우기, 첫 로그인에 그 사람의 에이전트 만들기, Hermes profile 만들기와 거두기, 연결, 페르소나, 도구 |
| `hermes` | Runs API 호출과 profile key 조회, 대시보드 호출 |
| `chat` | 대화, 메시지, 한 번의 실행 흐름, 대화의 모델 선택, 추천 질문 생성, 첨부 관찰 revision |
| `usage` | 실행 기록, 실행 사건, 비용 환산, 사용량 조회, 사용자 실행 한도, 모델에게 한 번 묻는 실행의 제출과 시간 제한, 답 읽기, 실패 구분, 실행 줄 끝내기, 결과를 받지 못한 원격 실행의 정리(`ModelAskRuns`)([`docs/features/agent/execution/README.md`](../../docs/features/agent/execution/README.md)) |
| `feedback` | 제안에 대한 사용자 반응과 실행 결과의 사건 저장, 대화 삭제와 보관 기간의 정리([`docs/features/proactive/proactive/README.md`](../../docs/features/proactive/proactive/README.md)). 위 패키지가 부르기만 하고 이 패키지는 그 패키지를 모른다 |
| `memory` | 개인 Memory와 서비스 공용 글, 제안과 승인, 판 기록, collection 목록, 에이전트의 실행에 보이는 항목 판정, 문서 쓰기와 고치기, 기존 개인 지식의 들이기, 관리자의 에이전트 collection 설정과 빠진 항목 수 |
| `instruction` | DB 가 원본인 비서 지시문의 선언, 한 벌 읽기와 판 번호, 빈 DB 의 첫 채우기와 변경 파일, 기동할 때와 배포 전의 확인, 저장과 이력([`backend/core/src/main/resources/db/instructions/README.md`](../../backend/core/src/main/resources/db/instructions/README.md)). 실행의 종류와 절의 순서는 모른다 |
| `context` | 실행에 넣을 `instructions` 조립과 문맥 묶음의 항목 모델, 그룹이 고친 공통 지침 절의 저장과 이력 |
| `mcp` | Memory 본문 조회, 결과물 쓰기와 할 일 제안 도구의 인자 검사, 장기 토큰 인증과 profile 묶기, 요청자 판정 |
| `orchestration` | 자식 실행, MCP `agent_*` 위임의 시작과 조회와 중지, 하위 작업과 그것을 묶은 일, 시작 전 계획, 하위 에이전트 session 등록과 실행 기록 받기 |
| `skill` | 올린 스킬의 읽기와 쓰기, 스킬 zip 묶음의 받기와 검사, 미리보기와 올리기, 버전 디렉터리, Hermes 에 게시, 스킬 목록과 호출 이력 조회 |
| `connector` | 플러그인 카탈로그, 사용자별 연결, 에이전트에 연결을 붙이는 바인딩, 플러그인 도구 호출의 판정과 기록 |
| `usecase` | 사용 사례 탭의 묶음. 플러그인이 필요 없는 사례 파일과 카탈로그의 사례를 요청자의 연결과 바인딩으로 위·아래로 나눈다. 읽기만 한다([`docs/features/chat/single-chat-ui/design.md`](../../docs/features/chat/single-chat-ui/design.md) 의 「사용 사례(PR1, PR2)」) |
| `task` | 예약 작업과 시각, 발화 기록, 발화기와 예약 turn 시작([`docs/features/proactive/schedule/README.md`](../../docs/features/proactive/schedule/README.md)) |
| `notification` | 사용자에게 대화 밖에서 알리는 줄의 저장과 읽음 표시, 사용자 단위 SSE, 오래된 줄 정리([`docs/features/proactive/attention/README.md`](../../docs/features/proactive/attention/README.md)) |
| `followup` | 할 일의 저장과 상태 전이, 사람이 쓰는 API, 에이전트의 제안 저장([`docs/features/proactive/attention/README.md`](../../docs/features/proactive/attention/README.md)) |
| `proactive` | 먼저 살펴보기의 시작 전 점검, 점검 대화의 살펴보기 turn, 상한, 결과 계약의 검사와 그리기, 문제 후보의 검사와 저장, 살펴보기 트리 판정([`docs/features/proactive/proactive/README.md`](../../docs/features/proactive/proactive/README.md)) |
| `finishedwork` | "할 일" 화면의 최근 7일 완료한 일. 다른 패키지의 기록을 모아 읽기만 한다([`docs/features/chat/todo-screen/README.md`](../../docs/features/chat/todo-screen/README.md), [ADR-20261204 / finished-work](adr/ADR-20261204-finished-work.md)) |
| `worktree` | 작업 보드의 대기와 진행 중 작업 조립과 열 판정, `GET /api/v1/work-tree`. 다른 패키지의 기록을 모아 읽기만 한다([`docs/features/agent/work-tree/README.md`](../../docs/features/agent/work-tree/README.md), [ADR-20261207 / work-tree](adr/ADR-20261207-work-tree.md)) |
| `taskcatalog` | 할 일 화면의 개인화 API. 보드 대기 카드의 이어 하기 열쇠와 [이어 하기], "추천" 탭의 비서의 제안과 그 시작, 숨기기, 되돌리기. 읽고 고르기만 하고 원본의 쓰기는 각 패키지의 입구로 한다([`docs/features/agent/task-catalog/README.md`](../../docs/features/agent/task-catalog/README.md)) |
| `workspace` | 사용자 실행 공간의 파일 목록과 본문, 권한 도우미로 지우기, 관리자의 공간별 용량([`docs/features/agent/workspace/flow.md`](../../docs/features/agent/workspace/flow.md) 의 "실행 공간 파일") |
| `quality` | 배포 뒤 확인과 품질 평가의 평가 전용 사용자, 평가 DB 접속(`quality.store`)과 접속 뒤 처리(`quality.startup`), 도는 실행기 세기(`quality.liverun`), 평가 문항의 저장과 저장소 파일의 반영(`quality.question`), 확인 한 번의 기록(`eval_run`), 기능별 규칙 판정, 기능 묶음 평가([`docs/features/admin/agent-quality/README.md`](../../docs/features/admin/agent-quality/README.md)) |

검사: `ArchitectureRules.SHARED_DOES_NOT_DEPEND_ON_DOMAINS`

## 새 파일을 둘 자리

1. 먼저 기능 패키지를 고른다. 책임은 위 「패키지와 책임」 표가 갖는다. 새 최상위 패키지를 만들면 아래 「최상위 패키지의 층 순서」 의 자리도 정한다.
2. 그 기능 안에서는 위 「패키지 배치 규칙」 의 역할 표로 자리를 고른다.
3. 관리자 전용이면 Gradle 모듈 `admin` 의 `admin.<하위 기능>` 에 둔다.
4. 설정은 그 기능의 `config` 에 둔다([rule-24](../../docs/code-rules/rule-24.md)). 기본값은 `application.yml` 에만 적고, 테스트는 `ApplicationSettings` 로 그 값을 받는다.
5. Spring 컨텍스트가 필요한 테스트는 아래 「통합 검사」 의 기반을 쓴다.

### 엔티티와 영속 ID 의 자리

`crypto.domain.entity`는 `UserDataKey`와 이후 추가하는 crypto 엔티티, 그 엔티티의 영속 ID를 둔다.
암호화 정책과 port는 `crypto.domain`에 남긴다. `UserDataKey`의 단순 이름 또는
`user_data_key` 표 계약으로 전체 운영 패키지에서 하나를 찾고 정확한 목적 패키지를 검사한다.
표 계약은 중첩 타입도 포함하므로 다른 기능의 중첩 엔티티가 같은 표를 선언해도 중복이다.
검사: `ArchitectureRules.ENTITIES_IN_OWNED_ENTITY_PACKAGE`와 `EMBEDDED_IDS_WITH_ENTITIES`.
두 규칙은 기준 파일 없이 `ArchitectureRules`의 `OWNED_PERSISTENT_TYPES`에 적은 기능을 검사하며,
다른 기능의 아직 이동하지 않은 엔티티는 제한하지 않는다. 엔티티를 옮긴 기능은 이 목록에 더한다.
`@EmbeddedId` 필드·getter와 영속 상속 선언에 적용되는 `@IdClass`의 실제 타입은
소유 엔티티와 같은 패키지에 둔다. 참조되지 않은 `@Embeddable`은 영속 ID로 허용하지 않는다.
entity 하위 패키지는 만들지 않고 정책과 projection, event, DTO, model, enum, config는
entity 패키지의 공개 중첩 타입으로도 두지 않는다. 예외는 private 비영속 구현 값뿐이다.

`memory.domain.entity`는 `Memory`, `MemoryCapture`, `MemoryRevision`과 복합 ID 한 타입을 소유한다.
기존 타입은 운영 루트 전체에서 top-level 이름 또는 표 계약으로 선택하며 각 기대 수는 1이다.
다른 기능 이동, 표를 유지한 이름 변경, 누락과 중복도 같은 두 규칙으로 거절한다.
새 memory 엔티티와 실제 영속 ID에도 위 배치 규칙을 적용한다.
`MemoryPlacement`와 event는 `memory.domain`에,
저장 enum은 `memory.domain.type`에 남는다. 표와 JPQL 엔티티 이름, 암호화 결합 값과 시각 계약은 유지한다.

## 의존 방향

기능 안의 층이 서로 쓸 수 있는 방향이다. `application` 은 빈만 가리키고, 빈을 쓸 수 있는 층은 `presentation` 뿐이다.

| 층 | 쓸 수 있는 층 |
| --- | --- |
| presentation | application, port, dto, domain, config |
| application | port, dto, infra, domain, config |
| port | dto, domain |
| dto | port, domain |
| infra | port, dto, domain, config |
| domain | domain |
| config | domain, dto, port, infra |

**`mcp` 는 `orchestration` 을 부르고, `orchestration` 은 `mcp` 를 import 하지 않는다.**
위임 서비스는 `McpCaller` 를 받지 않고 요청자와 origin 실행을 따로 받는다.
두 패키지가 서로를 import 하면 한쪽을 바꿀 때 다른 쪽의 타입을 함께 바꿔야 하기 때문이다.
검사: `ArchitectureRules.TOP_LEVEL_PACKAGES_FOLLOW_LAYER_ORDER`

### 최상위 패키지의 층 순서

최상위 패키지의 순서는 `TopLevelPackageOrder.ORDER` 가 아래에서 위로 적어 갖는다.

위 패키지는 아래 패키지를 쓰고 아래 패키지는 위 패키지를 import 하지 않는다.
거꾸로 써야 하면 아래 패키지에 port 를 두고 위 패키지가 구현한다.
새 최상위 패키지를 만들면 이 순서의 자리를 정하고 `TopLevelPackageOrder.ORDER` 에 넣는다.
`shared` 는 순서 밖이고 어느 패키지도 쓰지 않는다.
`runtime` 은 `crypto` 바로 위다. 런타임에 묶이지 않는 실행 타입과 실행 port 를 갖고, `hermes` 와 `acp` 가 그 port 를 구현한다([ADR-20261121 / acp-runtime](../../docs/adr/ADR-20261121-acp-runtime.md)).
`instruction` 은 `memory` 바로 위다. 지시문을 `memory` 의 표에 두므로 `memory` 를 쓰고, 지시문을 실행에 넣는 `context` 와 그 위의 패키지가 `instruction` 을 쓴다.
`acp` 는 `runtime` 바로 위다. Agent Client Protocol 로 말하는 런타임의 실행 port 구현이고 `runtime` 과 `shared` 만 쓴다.
`user` 는 맨 아래다. 거의 모든 기능이 사용자와 허용 목록을 읽으므로 `shared` 밖의 어느 기능도 쓰지 않는다. 위 기능의 일은 `user.application.port` 에 port 를 두고 그 기능이 구현한다. 첫 로그인(`FirstSignInListener`)은 `agent` 와 `task`, 사람을 더할 때의 profile(`PersonProfiles`)은 `agent`, 마지막 대화 시각(`LastUserMessages`)은 `chat` 이 구현한다. 검사: `ArchitectureRules.USER_USES_ONLY_SHARED`
`crypto` 는 `user` 바로 위지만 `user` 를 쓰지 않고 `shared` 만 쓴다. 사용자 정리의 데이터 key 지우기는 `shared.purge.UserPurgeKeys` 를 구현한다. 사용자별·그룹별 데이터 key 와 KEK 를 갖고, 본문을 저장하는 패키지가 `crypto.domain` 의 `TextCipher` 로 암호화한다. 기억은 주인(사용자나 그룹)을 받는 `OwnedTextCipher` 로 암호화한다([ADR-20261103 / memory-encryption](adr/ADR-20261103-memory-encryption.md)). 메시지 저장은 `infra` 에서 일어나 port 를 `application` 이 아니라 `domain` 에 둔다([ADR-20261008 / data-encryption](adr/ADR-20261008-data-encryption.md)). 서버 비밀값도 같은 까닭으로 `crypto.domain.ServerSecrets` 뒤에 두고, 값의 주인 기능이 부른다([ADR-20261120 / server-secret](../../docs/adr/ADR-20261120-server-secret.md)).

`usecase` 는 `connector` 바로 위다. 연결과 바인딩, 카탈로그의 사례를 읽으려고 `connector` 를, 기본 비서와 쓸 수 있는 에이전트를 구분하려고 `agent` 를 쓰고 어느 패키지도 `usecase` 를 부르지 않는다.
`task` 는 `finishedwork` 바로 아래다. 예약 turn 을 열려고 `chat` 을, 에이전트와 주인을 다시 확인하려고 `agent` 와 `user` 를, 결과를 알리려고 `notification` 을 쓴다. 대화 목록이 작업 이름을 보이려고 `chat` 에 port(`ConversationTaskLabels`)를 두고 `task` 가 구현한다.
`subscription` 은 `mcp` 와 `connector` 사이다. 토큰 값과 JSON codec, `app_user.provider_credentials` 쿼리, 그 칸을 읽고 쓰는 저장은 `user` Gradle 모듈에 둔다. 그 클래스가 `crypto` 를 부르지 않는지는 `USER_MODULE_USES_ONLY_USER_AND_SHARED` 가 본다. 그 모듈은 `core` 를 모르므로 거절과 만료 알림은 `CredentialNotice` 로 같은 트랜잭션 안에서 보내고, 알림 종류와 본문은 `core` 가 고른다. Hermes 반영과 만료 확인, 화면 서비스는 `core` 에 남고 모델 설정(`chat`), provider 선언(`model`), 데이터 key(`crypto`)를 쓴다. 범주 판정이 토큰 상태를 읽는 port(`PersonalCredentials`)는 `chat` 에, 사용자 정리 port 는 `user` 에 두고 `subscription` 이 구현한다.
`followup` 은 `chat` 바로 위다. 대화 주인을 확인하고 공개 식별자를 얻으려고 `chat` 을 쓰고, 제안 도구(`mcp`)와 작업 트리(`worktree`)가 `followup` 을 쓴다.
`browser`는 `worklog` 바로 위다. 관리자 목록의 사용자 이름을 읽으려고 `user`를 쓰고 사용자를 끈 사건(`shared.auth.UserAccessRevoked`)을 받는다. 넘기기와 구매 허락이 지키는 창을 확인하려고 `browser`에 `BrowserKeptTabs`를 두고 `connector`가 구현한다.
`notification` 은 `browser` 바로 위다. 알림을 만드는 쪽(`connector`, 그 위의 패키지)이 모두 이 패키지를 부르고, 이 패키지는 알림을 받는 사용자 말고 다른 도메인을 모른다.
`agent` 는 profile 에 묶는 MCP 토큰의 발급과 폐기를 port(`ProfileTokens`)로 부르고 `mcp` 가 구현한다.
`agent` 는 지운 에이전트의 행을 정리할 때 위 패키지 표의 딸린 줄을 직접 지우지 않는다. `agent.application.port`에 port(`AgentPurgeParticipant`)를 두고 `chat`, `proactive`, `connector` 가 구현해, 기다릴지 답하고 자기 표의 줄을 지우거나 비운다([ADR-20261009 / agent-purge](adr/ADR-20261009-agent-purge.md)).
`user` 는 사용자 정리 때 다른 기능의 표를 직접 지우지 않는다. 개인 데이터를 가진 기능은 port(`UserPurgeParticipant`)를 구현하고 `@Order` 로 차례를 정한다. 에이전트, 대화, 보관본, 데이터 key 는 단계와 결과가 달라 `UserPurgeAgents`, `UserPurgeConversations`, `UserPurgeVault`, `UserPurgeKeys` 로 나눈다. `UserPurgeKeys` 는 구현하는 `crypto` 가 `user` 를 쓰지 않아 `shared.purge` 에 둔다([ADR-20261101 / user-purge](adr/ADR-20261101-user-purge.md)).
`finishedwork` 는 `worktree` 바로 아래다. 끝난 일을 읽으려고 `followup`, `worklog`, `connector`, `usage`, `chat` 의 `application` 을 부르고, `worktree` 만 그 응답 모양(`ChatPlace`)을 쓴다.
`worktree` 는 `taskcatalog` 바로 아래다. 대기와 진행 중 작업을 읽으려고 `connector`, `followup`, `usage`, `chat` 의 `application` 과 `finishedwork` 의 응답 모양을 부르고, 어느 패키지도 `worktree` 를 import 하지 않는다.
`taskcatalog` 는 `worktree` 와 `workspace` 사이다. 하다 만 일과 이어 하기를 쓰려고 `task` 를, 제안 숨기기와 다시 시킨 기록을 남기려고 `feedback` 을, 기본 대화와 메시지, 대기 글 취소 사건을 쓰려고 `chat` 을, 브리핑 줄의 짚은 일 기록을 읽으려고 `proactive` 를, 승인과 넘기기 줄의 상태를 읽으려고 `connector` 를, 제목 없이 맡긴 일의 이름을 찾으려고 `orchestration` 을, 질문 열쇠의 실행을 찾으려고 `usage` 를, 사용자 줄을 잠그려고 `user` 를 부른다. 어느 패키지도 `taskcatalog` 를 import 하지 않는다. 브리핑 이어 하기가 탭에서 다시 시킨 멈춤을 묻는 port(`TabResumes`)는 `task` 에 두고 `taskcatalog` 가 구현한다.
`workspace` 는 `quality` 아래다. 함께 쓰는 에이전트와 관리자 용량의 에이전트 이름을 읽으려고 `agent` 를, 도는 실행 수를 읽으려고 `usage` 를, 관리자 용량의 사용자 이름을 읽으려고 `user` 를 부른다. `admin` 을 뺀 어느 패키지도 `workspace` 를 import 하지 않는다.
`quality` 는 `workspace` 위다. 사람과 같은 길을 부르므로 그 아래 기능을 쓴다. `admin` 을 뺀 어느 패키지도 `quality` 를 import 하지 않는다.
`admin` 은 `quality` 위, 맨 위다. 관리자 전용 화면과 API 가 기능의 `application` 을 부르고, 어느 패키지도 `admin` 을 import 하지 않는다.
검사: `ArchitectureRules.TOP_LEVEL_PACKAGES_FOLLOW_LAYER_ORDER`, 근거: [ADR-20261202 / package-layer-direction](adr/ADR-20261202-package-layer-direction.md)

### proactive

하위 기능은 `check`, `seed`, `organize` 다. `check` 는 살펴보기의 종류마다 다른 입력, 지시, 답 받기와 끝처리를 port `CheckKind` 로 나눈다.

| 패키지 | 두는 것 |
| --- | --- |
| `proactive.check` | 자리 확인, 줄 저장, 실행 시작과 닫기, 상한. 단추와 매일 깨우기(`WakeCheck`), 사건 실행(`EventCheck`) |
| `proactive.check.briefing` | 아침 브리핑 |
| `proactive.check.suggest` | 비서 제안 |
| `proactive.check.watch` | 조건 지켜보기 |
| `proactive.check.memoryjob` | 개인 지식 처음 채우기, 하루 정리, 프로필 나누기 |

`ProactiveCheckService` 는 자리를 확인하고 줄을 저장해 시작하고, `ProactiveCheckRunner` 는 turn 을 돌리고 끝을 정리한다. `ProactiveCheckService` 는 종류 패키지의 만드는 빈(`BriefingChecks` 등)에서 `CheckKind` 를 받는다. 새 종류는 구현과 만드는 빈을 더한다.

가치 평가와 행동 정책, 자동 실행 동의, 매일 루프는 지웠다([옛 판단 층의 자료](../../docs/features/proactive/proactive/README.md)).

`proactive` 는 `followup` 바로 위다. 살펴보기 turn 은 `ChatService.runProactiveCheck` 가 돌리고, 살펴보기만의 일은 `chat` 이 가진 port `CheckTurn` 을 `proactive` 가 구현해 넘긴다.
`chat` 은 `proactive` 를 import 하지 않는다. 기동 정리가 끝낸 살펴보기 turn 의 답을 대화에 남기지 않도록, `chat` 의 port `RecoveredAnswerGuard` 도 `proactive` 가 구현한다. 사용자가 점검 대화를 읽으면 그 대화의 보고를 연 것으로 적도록 `chat` 의 port `CheckReportReads` 도 `proactive` 가 구현한다.
`orchestration`, `mcp`, `connector` 는 `proactive` 보다 위라 `ProactiveCheckGuard` 로 살펴보기 트리인지 묻는다.
살펴보기가 끝나 도는 위임 자식을 멈추는 일은 `proactive` 가 낸 `ProactiveCheckEnded` 사건을 `orchestration` 이 받아 한다.

### connector

`connector`는 플러그인 카탈로그와 사용자별 연결의 등록, 확인, 해제와 비밀값을 제외한 상태를 소유한다.
연결을 에이전트에 붙이고 떼는 바인딩(`agent_connector_binding`)과 관리자 반영 완료도 이 패키지가 갖는다. `ConnectorConnectionService` 가 연결을, `ConnectorBindingService` 가 바인딩을 맡는다([ADR-20261204 / connector-binding](../../connectors/docs/adr/ADR-20261204-connector-binding.md)).
Control Plane 은 서비스별 코드를 갖지 않는다. 연결에 필요한 선언과 원격 서버 주소는 대시보드 카탈로그에서 온다([ADR-20261204 / connector-generic-connection](../../connectors/docs/adr/ADR-20261204-connector-generic-connection.md)).
OAuth 앱 설정은 `connector.oauth` 가 맡고 아래 하위 기능인 `connector.connection` 의 카탈로그 검사를 재사용한다. Control Plane 은 제공자 이름과 서버 비밀값 줄의 이름 규칙을 안다. 서비스의 로그인·교환·취소 주소는 대시보드가 결정한다([ADR-20261120 / connector-oauth](../../connectors/docs/adr/ADR-20261120-connector-oauth.md)).
카탈로그, 도구 호출, 설치, env, MCP probe 는 `hermes`의 `HermesConnectorClient` 가 HTTP로 호출한다.
연결 값의 원본은 `connector_connection` 의 암호문 칸이고 `connector.connection.infra.ConnectorSecretStore` 가 감싸고 푼다. 도구 판정의 일회용 값 표식과 실행기의 값 받기(`POST /internal/connector-values`), 실행 밖 호출에 넣을 값 찾기(`hermes.application.port.ConnectorRequestValuesSource` 의 구현)는 `connector.secret` 이 맡는다([사용자 비밀값 보관 설계](../../docs/features/platform/user-secret-store/design.md)).

`agent` 가 바인딩을 알아야 하는 자리는 `agent.application.port` 에 둔 port 로 부른다. `connector` 가 `agent` 보다 위라서다.

port 마다의 약속은 그 인터페이스의 Javadoc 이 갖는다. 부르는 자리는 이렇다.

- 붙은 연결을 읽는 port 는 도구 저장과 스킬 게시(붙은 서버 이름을 함께 보낸다), 실행 기록의 도구 내용 가림, 먼저 살펴보기의 시작 전 점검과 지시가 부른다.
- 연결을 모두 떼는 port 는 에이전트 지우기가 부른다.
- 플러그인 이름을 읽는 port 는 에이전트 목록과 `agent_list` 의 할 수 있는 일이 부른다.
- 정리에 참여하는 port 는 지운 에이전트 정리가 부른다. `connector` 의 구현은 바인딩을 지우고 연결과 승인 줄의 `agent_id` 를 비운다.

`connector` 는 플러그인 도구 호출의 판정과 그 기록도 소유한다([ADR-049](../../connectors/docs/adr/ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md)).

승인 줄에 넘기기(사람에게 화면을 넘기는 카드)를 열고 `HANDOFF_REQUESTED` 알림을 내는 일은 `connector.action.application.HandoffOpenings` 로 한다.
줄 저장, 알림을 낼지와 그 본문, 알림이 데려갈 대화, 카드를 다시 읽게 하는 변경 사건(`ConnectorActionChanged`)을 이 클래스가 맡는다.
"보고 있는 대화면 알리지 않는다" 와 "미룬 알림은 같은 넘기기에 다시 내지 않는다" 도 이 클래스에서만 판단한다.
부르는 쪽은 넘기기 종류와 탭, 알림 본문(`HandoffNotice`)만 정한다. 넘기기를 여는 하위 기능(`action`, `approval`, `handoff`, `browserlock`) 가운데 `action` 이 가장 아래라 여기에 둔다.
알림 없이 넘기기만 적는 곳은 지금처럼 승인 줄에 직접 적는다. 준비 중 예상 밖 화면의 멈춤 카드, 직접 결제와 결제 뒤 탭 확인, 연결 카드를 로그인 카드로 바꾸기가 그렇다.

넘기기 종류마다 다른 글과 규칙(제목, 마침 글, 그만둔 글, 이어 가는 길, 비서가 스스로 넘길 수 있는지, 플러그인 알림의 탭)은 `connector.action.domain.type.HandoffNeed` 한 표가 갖는다. 다른 클래스는 종류의 묶음을 따로 만들지 않고 이 표의 메서드를 부른다.
결제 묶음이 어느 넘기기를 닫는지는 결제의 안전 규칙이라 표에 넣지 않고 `connector.approval.domain.PaymentBundleHandoffs` 가 갖는다. 마침 단추(`HandoffButtons`)와 묶음의 상태 전이(`PaymentFlows`)가 함께 읽는다.

대화 카드를 그릴 자리는 `chat.conversation.application` 의 `CardPlaceMessages` 가 정한다. 승인, 넘기기, 상품 고르기, 사이트 변경, 할 일 카드 목록은 카드를 띄운 실행만 넘기고, 아래에 그릴 답을 실행 한 번 읽기로 받는다. 카드 종류를 더할 때 실행 트리를 직접 읽어 자리를 셈하지 않는다.
대화의 주인 확인은 `ConversationAccess` 가 맡는다. 받은 답 아래나 대화 맨 아래에 카드를 놓는 규칙은 웹의 `web/src/lib/card-list.ts` 가 갖는다.

**`attention` 밖의 패키지는 `connector` 를 import 하지 않는다.** `attention` 은 지웠고 지금은 `connector` 보다 아래 층의 패키지 모두에 걸리는 규칙이다. 다른 문서가 이 이름으로 가리켜 이름만 남긴다. `connector` 가 `agent`, `hermes`, `mcp`, `orchestration`, `usage`, `user` 를 부른다. 붙일 때 스킬 이름이 겹치는지 보려고 `skill` 도 부른다. 승인 줄의 대화 권한을 확인하고 알림이 가리킬 대화의 공개 식별자를 찾으려고 `chat` 도 부른다. 승인 요청과 만료의 알림을 같은 트랜잭션에서 만들려고 `notification` 도 부른다. 넘기기 카드가 남긴 창을 확인하려고 `browser`의 `BrowserLeftTabs`도 부른다. `connector` 가 `mcp` 를 쓰므로 `mcp` 가 `connector` 를 부르면 순환이 된다. `chat` 이 승인 결과를 읽어야 할 때는 `chat` 에 port 를 두고 `connector` 가 구현한다. `mcp` 의 도구가 커넥터의 값을 읽거나 바꿔야 할 때도 `mcp.application.port` 에 port 를 두고 `connector` 가 구현한다(예: `ConnectorListing`). `quality.taskoutcome` 은 `connector` 보다 위라 구매 일의 판정 근거(고른 카드, 위험도 `PURCHASE` 승인 줄, 플러그인 도구 판정 줄)를 읽으려고 `connector.offer.application.PurchaseTaskFacts` 를 부른다. 읽기만 하고 판정은 `quality` 가 한다. 예약 작업은 `mcp.tool.task.application.port.TaskRequests` 를 `task` 가 구현해 직접 지운다. 이 동작은 사람이 없는 실행 트리에서는 거절한다.
검사: `ArchitectureRules.TOP_LEVEL_PACKAGES_FOLLOW_LAYER_ORDER`

### 합계 질의는 다른 도메인의 엔티티를 조인해도 된다

`usage` 의 축별 합계가 에이전트 이름을 얻으려고 `agent` 의 엔티티를 JPQL 로 조인한다.
줄마다 에이전트를 다시 찾으면 축 하나에 질의가 실행 수만큼 늘어나기 때문이다.

층 흐름 규칙은 한 도메인 **안**의 방향만 정한다. 도메인끼리의 조인을 금지하지 않는다.
읽기만 하는 합계 질의에 한해 이 결합을 허용한다.
쓰는 쪽은 그렇지 않다. 다른 도메인의 상태를 바꿀 때는 그 도메인의 서비스를 부른다.

## 이름 규칙

- 운영 클래스의 단순 이름은 저장소 전체에서 겹치지 않는다(`SIMPLE_CLASS_NAMES_ARE_UNIQUE`, [rule-45](../../docs/code-rules/rule-45.md)).
- 컨트롤러가 주고받는 요청과 응답 record 는 `*Dtos` 에 모은다.
- 패키지, 타입, 메서드, 변수의 표기는 Checkstyle 이 정한다([rule-35](../../docs/code-rules/rule-35.md)).
- 테이블과 칸은 `lower_snake_case` 다([rule-50](../../docs/code-rules/rule-50.md)).

## 형식이 틀린 요청의 응답

**경로 변수와 요청 인자의 형식이 틀리면 어느 경로든 400 `VALIDATION_FAILED` 다.**
처리는 `shared/error` 의 `GlobalExceptionHandler` 가 갖는다.
요청 본문의 형식 오류는 이 규칙에 걸리지 않고 Control Plane 에서 500 이다. 본문의 대화 식별자는 web 서버 라우트가 먼저 검사해 400 으로 막는다.

## DB 의 값을 메모리에 두기

관리자가 화면에서 고치고 실행마다 읽는 설정과 글은 `shared.cache` 의 캐시에 둔다. 기능마다 캐시를 따로 만들지 않고 `@Cacheable` 도 쓰지 않는다.

서비스의 생성자에서 `RefreshableCaches.create(이름, 읽는 함수)` 로 만든다. 부르는 쪽은 셋만 안다.

- `get(열쇠)`: 담은 값을 준다. 없으면 DB 를 읽어 담는다. 없는 값도 담도록 읽는 함수가 빈 `Optional` 이나 빈 목록을 준다. JPA 엔티티는 담지 않는다.
- `changing(열쇠)`: 그 값을 고치는 트랜잭션 안에서 부른다. 커밋된 뒤에만 비우고, 되돌리면 그대로 둔다. 부른 뒤 그 트랜잭션의 읽기는 늘 DB 를 읽는다. 트랜잭션이 없으면 저장한 뒤에 부른다.
- 이름: 관리자 API 의 목록과 다시 읽기가 쓴다. 겹치면 서버가 뜨지 않는다.

**커밋 전의 DB 를 본 읽기는 담지 못한다.** MySQL 의 트랜잭션은 처음 읽은 때의 DB 를 끝까지 보므로, 캐시를 읽은 때가 아니라 트랜잭션이 시작한 때의 변경 번호로 견준다. 시작한 때는 `RefreshableCaches` 가 트랜잭션 관리자의 listener 로 적는다. 시작한 때를 모르는 읽기(`NOT_SUPPORTED`)는 값을 주되 담지 않는다.

| 이름 | 담는 것 | 고치는 곳 |
| --- | --- | --- |
| `installation-settings` | 설정 종류마다 `installation_setting` 의 값. 줄이 없는 종류도 담는다 | `InstallationSettingStore` |
| `playbooks` | 해석한 공용 playbook 의 목록. 마지막으로 쓴 날은 없다 | `ServicePlaybookEdits` |
| `server-secrets` | 푼 서버 비밀값. 시간이 지나도 비우지 않는다(`createWithoutExpiry`) | `DatabaseServerSecrets` |
| `instructions` | 지시문 한 벌. 값은 `InstructionSets` 가 갖고 실행마다 판 번호를 확인한다. 다시 읽기만 등록한다 | `InstructionStore` |

**다시 읽기**는 관리자 API(`GET /api/v1/admin/caches`, `POST /api/v1/admin/caches/refresh`)로 한다. 이름, 담은 수, 마지막으로 다시 읽게 한 때만 보이고 담은 값과 열쇠는 보이지 않는다. SQL 로 줄을 직접 고쳤을 때 부른다.

**서버는 한 대로 본다.** 배포도 두 대를 겹쳐 띄우지 않는다([무중단 배포 스펙](../../docs/features/platform/zero-downtime-deploy/spec.md) 의 DECISION1). 배포 전 확인처럼 두 프로세스가 잠깐 함께 돌아도 옛 값이 계속 남지 않도록, 담은 지 5분(`RefreshableCaches.MAX_AGE`)이 지난 값은 다시 읽는다. 서버 비밀값은 만료를 두지 않기로 한 결정([서버 비밀값 설계](../../docs/features/platform/secret-store/design.md) 의 DECISION5)을 따라 이 시간을 두지 않는다.

**아래는 담지 않는다.** 옛 값을 잠깐이라도 쓰면 안 되는 것이라 늘 DB 를 읽는다.

- 사용자의 권한과 로그인 허용. 끈 사람이 계속 들어오거나 관리자 권한이 남는다.
- 결제와 승인의 상태. 이미 쓴 승인이나 취소한 승인으로 다시 진행할 수 있다.
- 하루 한도의 남은 양. 겹친 요청이 한도를 넘긴다.

## JPA 생성 시각

순수 저장 시각은 `shared.domain.CreatedAtEntity`와 `AuditedEntity`의 JPA auditing으로 기록한다.
엔티티마다의 판정은 `JpaAuditingRules` 의 목록이, 판정 기준은
[ADR-20261016 / jpa-auditing-base](adr/ADR-20261016-jpa-auditing-base.md)가 갖는다.
base는 id·권한·행위자를 갖지 않는다. 생성 전용 엔티티에 변경 시각을 추가하지 않는다.

기존 `shared.config.JpaAuditingConfig`의 `auditingDateTimeProvider`만 쓴다.
주입된 `Clock`에서 읽은 `Instant`를 `ChronoUnit.MICROS`로 자르며, 새 시계 빈이나 AuditorAware를 두지 않는다.
새 객체의 감사 시각은 저장 전 NULL이다. persist/flush callback은 commit 완료 시각과 다르며 rollback하면 DB에 남지 않는다.
일반 dirty update에서 C는 보존하고 U만 바뀐다. 조회·no-op·기존 detached 객체의 merge는 C를 보존한다.
복합 ID와 지정 ID의 신규 merge에서는 반환된 managed 객체를 사용한다.
DB에 있는 ID에 C가 NULL인 새 factory 객체를 merge하는 경로는 허용하지 않는다.

대화 활동·플러그인 권한 snapshot·revision·사건·큐 수명 시각은 기존 인자로 전달한다.
생성 C만 자동화한 Conversation·ConnectorConnection·ConnectorBinding·Memory·ResultDelivery·UserBrowser의 U는 업무 필드로 남는다.
생성 시각을 기준으로 목록을 읽는 커서와 기간 정리는 저장 시각을 계속 사용한다. 별도의 사건 발생 시각을 이 값으로 바꾸지 않는다.

JPQL/native bulk는 listener를 거치지 않는다. AppUser 모델 기본값과 Task 대화 연결 bulk는 U를 직접 기록한다.
AllowedPerson 로그인 bulk는 lastLoginAt만 갱신하며 관리자 설정의 U를 움직이지 않는다.
나머지 생성 전용 엔티티의 사용·폐기·삭제·claim bulk는 각 업무 시각만 바꾸고 C를 보존한다.

검사는 기준 파일 없는 `ArchitectureRules.AUDITING_LISTENERS_AND_CLOCK`과 `JpaAuditingPlacementTest`가 맡는다.
두 base, 엔티티별 상속, created_at 판정, 설정, provider 각 1개와 업무 필드, getter의 annotation 금지를 확인한다.
`Auditable`와 actor auditing도 거절한다. 실제 callback·생성 보존·변경·no-op·bulk·rollback과 ORM/JDBC 정밀도는
`JpaAuditingTest`가 H2 에서 확인한다. 칸의 정밀도는 `MysqlMigrationTest`가 실제 스키마로 대조한다.
`JpaAuditingMigrationTest`는 빈 DB 전체 적용에서 감사 칸이 NULL 을 허용하는지 확인한다.

## 한 번의 대화가 지나는 길

1. `ChatController` 가 현재 사용자를 확인한다.
2. `ChatService` 가 요청한 에이전트를 사용자가 쓸 수 있는지 확인하고 `conversation` 에 기록한다.
   이어지는 대화는 요청의 `agentCode` 를 무시하고 처음 기록한 에이전트를 쓴다.
3. `ContextAssembler` 가 이 실행에 넣을 `instructions` 를 조립한다. 순서는 [대화 흐름](../../docs/features/chat/chat/flow.md) 의 "실행 지시문의 조립 순서" 가 갖는다.
4. `ExecutionRecorder` 가 `RUNNING` 상태로 실행 한 줄을 먼저 만든다.
5. `HermesProfileKeyStore` 가 그 profile 이름의 key 파일을 읽는다. 없으면 거기서 끝난다.
6. `AgentRuntimes` 로 고른 런타임 구현(Hermes 는 `HermesAgentRuntime` 안의 `HttpHermesRunsClient`)이 실행을 제출하고 받은 `run_id` 를 그 자리에서 실행 줄에 적는다. 보내는 모델과 effort 는 [모델 단계와 실행 기록](../../docs/features/admin/model-usage/flow.md) 의 "모델 선택" 이 정한다.
7. 스트림으로 오는 사건을 화면으로 중계하면서 `execution_event` 로도 옮겨 적는다.
8. `CostEstimator` 가 토큰을 models.dev 가격표로 환산한다. 받은 모델 왕복이 완전하면 호출마다, 아니면 잠시 기다렸다가 받은 왕복에 실행 전체에서 모자란 토큰만 더해 환산하고 쓴 가격표를 함께 적는다. 어느 쪽인지는 `ExecutionCostSettlement` 가 고르고, 끝난 뒤에 왕복이 오면 다시 정산한다([ADR-20261224 / cost-settlement](adr/ADR-20261224-cost-settlement.md)).
9. `ExecutionRecorder` 가 완료 기록 서비스에 위임해 4번에서 만든 줄을 끝난 상태로 갱신한다. 실패해도 그 줄은 남는다. 합계 규칙은 [모델 단계와 실행 기록](../../docs/features/admin/model-usage/flow.md) 의 "합계와 완전성" 이 갖는다.

## 운영 지표와 관리 포트

actuator 는 앱 포트가 아닌 관리 포트(`management.server.port`, 환경 값 `MANAGEMENT_SERVER_PORT`)에서만 답한다.
값을 주지 않으면 0 이라 빈 포트를 고른다. 운영 값은 운영 저장소가 갖는다.
관리 포트가 앱 포트와 같으면 `SecurityConfig` 가 기동을 멈춘다. 같으면 인증 없는 지표가 앱 포트로 나가기 때문이다.

- 관리 포트의 `/actuator/prometheus` 가 JVM 메모리(힙, 비힙, 영역별), GC, 스레드, 클래스 로더, 프로세스, HTTP 요청 지표를 Prometheus 형식으로 낸다. 인증이 없으므로 운영은 이 포트를 Prometheus 가 있는 망에만 연다.
- HTTP 요청 지표의 `uri` 라벨은 경로 템플릿(`/api/v1/memories/{id}/revisions`)이다. 경로 변수 값과 사용자 식별 정보는 라벨에 넣지 않는다. 지표에 라벨을 더할 때도 이 기준을 지킨다.
- 컨테이너 헬스 체크가 부르는 앱 포트의 `/actuator/health` 는 남긴다. health 그룹 `app-port` 를 앱 포트의 `/health` 에 두고 `AppPortHealthConfig` 가 `/actuator/health` 를 그 경로로 넘긴다.
- 앱 포트에서 지표가 나오지 않는 것과 위 라벨 기준은 `ActuatorExposureTest` 가 지킨다.

## 통합 검사

왜 컨텍스트를 함께 쓰는지는 [ADR-20261007 / test-context-base](adr/ADR-20261007-test-context-base.md) 가 갖는다.

### 기반 주석

Spring 컨텍스트가 필요한 검사는 `@SpringBootTest` 대신 `@BackendIntegrationTest` 를 단다.
주석과 대역은 `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/` 에 있다. `shared` 의 테스트도 쓰는 로그 수집 도구는 `backend/shared/src/testFixtures/` 의 같은 패키지에 있다.

```java
@BackendIntegrationTest
class ConversationPagingTest {
    @Autowired
    ChatService chat;
}
```

기반이 주는 대역과 mock, spy 는 `BackendIntegrationTest` 의 주석 선언과 `IntegrationTestDoubles` 가 갖는다.
MySQL 에서 돌릴 이유가 있는 검사는 `@MysqlIntegrationTest` 를 더한다. 그 검사는 테스트 JVM 하나가 쓰는 MySQL 데이터베이스와 컨텍스트 하나를 함께 쓴다.
스키마를 처음부터 적용해 보는 마이그레이션 검사처럼 DB 를 직접 만들어야 하는 검사만 `@Tag("mysql")` 에 `MysqlTestDatabase.create()` 를 쓴다.
H2 검사 클래스를 상속한 MySQL 검사는 `@MysqlCase` 를 단 메서드만 돈다. 이유는 `MysqlCase.Reason` 이 갖고, 근거는 [ADR-20261007 / test-context-base](adr/ADR-20261007-test-context-base.md) 의 「MySQL 검사」 가 갖는다.

**검사 클래스에 컨텍스트 키를 바꾸는 선언을 두지 않는다.** `@MockitoBean`, `@MockitoSpyBean`, `@Import`, `@TestPropertySource`, `@DynamicPropertySource`, 중첩 `@TestConfiguration`, 슬라이스 주석 등이다. 전체 목록은 구조 규칙 `ArchitectureRules.TESTS_DO_NOT_SPLIT_CONTEXT` 가 갖는다. `@MysqlIntegrationTest` 검사도 이 규칙을 지킨다. 직접 `@Tag("mysql")` 을 단 검사만 예외다.
하나라도 두면 Spring 이 컨텍스트를 새로 띄운다. 구조 규칙이 막는다.

**테스트 JVM 이 둘이라 파일 경로와 포트를 JVM 마다 나눈다.** `./gradlew test` 와 `mysqlMigrationTest` 는 JVM 두 개로 나눠 돈다.
컨텍스트와 H2 메모리 DB 는 JVM 마다 따로 있지만 `build/` 아래 파일은 두 JVM 이 함께 본다.
`application-test.yml` 의 `build/test-*` 디렉터리는 이름에 `${org.gradle.test.worker:0}` 를 넣었다. 검사가 그 디렉터리를 열 때는 경로를 적지 않고 `SkillProperties.root()` 처럼 설정 값을 읽는다.
새로 파일을 쓰는 검사는 `@TempDir` 이나 위 설정 값을 쓰고, 서버 소켓은 0번 포트로 연다. 고정된 경로나 포트는 두 JVM 이 같은 곳을 쓰게 만든다. 근거는 [ADR-20261007 / test-context-base](adr/ADR-20261007-test-context-base.md) 의 「테스트 JVM 을 나눈다」 가 갖는다.

- 기반에 있는 타입은 `@Autowired` 로 받는다.
- 설정 값을 바꿔야 하면 아래 「설정 바꾸기」 를 쓴다.
- mock 이 필요하던 빈은 기반의 spy 로 올리고 `doReturn(...).when(spy)` 로 바꾼다. 정하지 않은 메서드는 실제로 돈다.
- 검사만 쓰는 대역 빈이 필요하면 꺼 두면 아무것도 하지 않는 대역으로 기반에 올리고 그 검사가 켠다. 공통 확장이 검사 뒤에 끈다.

### 설정 바꾸기

운영 코드는 실행 중에 쓰는 설정을 `LiveProperties<T>` 에서 읽는다([ADR-20261007 / live-properties](adr/ADR-20261007-live-properties.md)).
검사는 `@OverrideProperties` 로 그 값을 바꾼다. 값의 모양은 `application.yml` 의 키와 같다.

```java
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=2", "assistant.user-execution.background-reserve=1"})
class UserExecutionLimitBackgroundTest { ... }
```

- 공통 확장이 검사마다 시작 전에 적용하고, 끝난 뒤 기동 값으로 되돌린다. 컨텍스트는 새로 뜨지 않는다.
- 바꾼 값도 운영 record 의 생성자를 거쳐 같은 검증을 받는다.
- `LiveProperties` 로 읽지 않는 설정을 적으면 검사가 실패한다. 그 값을 바꾸려면 먼저 운영 사용처를 `LiveProperties` 로 옮긴다.
  prefix 아래에 있어도 설정 record 의 칸이 아닌 키(`assistant.browser.sweep-interval` 처럼 `@Scheduled` 가 기동 때 읽는 값)도 실패한다.
- 여럿이 쓰는 묶음은 이름 있는 주석으로 둔다. `@OverrideProperties` 를 메타 주석으로 갖는다.

이름 있는 주석은 `testsupport/` 에 있고, 무엇을 바꾸는지는 각 주석의 선언이 갖는다.

### 검사 사이에 남기지 않는 것

컨텍스트와 H2 DB 를 앞뒤 검사와 함께 쓴다.

- **DB 에 남긴 줄은 `DatabaseCleanupListener` 가 지운다.** `@BeforeEach` 와 `@AfterEach` 에서 `DELETE FROM` 을 부르지 않는다.
  [정리용 삭제 검사](../../test/repo/test-database-cleanup.test.ts) 가 같은 파일 안의 삭제를 막고, 리스너가 돌지 않는 테스트만 까닭과 함께 예외로 둔다.
  다른 클래스의 도우미를 거친 삭제와 저장소의 `deleteAll()` 은 검사가 잡지 못해 리뷰가 본다.
  `@BackendIntegrationTest` 가 이 리스너를 건다. H2 와 `@MysqlIntegrationTest` 검사에서 모두 돈다.
  컨텍스트가 뜬 직후의 줄을 기준으로, 검사가 더한 줄은 지우고 고치거나 지운 줄은 되돌린다. 새 표를 더해도 고칠 곳이 없다.
  평가 DB 처럼 비서 DB 가 아닌 것은 `ExtraTestDatabase` 빈으로 두면 함께 되돌린다.
  백그라운드 작업의 join 과 `@Transactional` 검사의 되돌리기가 끝난 뒤에 돈다.
  검사가 붙잡은 대역(`holdSubmits()` 등), 메모리 상태, 파일은 지금처럼 `@AfterEach` 가 정리한다.
- **검사가 띄운 백그라운드 작업은 그 검사 안에서 끝난다.**
  운영 코드는 요청 밖 작업을 `BackgroundTasks` 로 띄운다([ADR-20261007 / background-tasks](adr/ADR-20261007-background-tasks.md)).
  기반은 그 자리에 띄운 스레드를 쥐는 `TrackingBackgroundTasks` 를 넣고, 공통 확장 `IntegrationTestIsolation` 이 검사가 끝날 때 모두 join 한다.
  30초 상한은 멈춘 작업을 잡는 데만 쓴다. 넘으면 남은 스레드 이름과 함께 그 검사가 실패한다.
  turn 을 붙잡는 대역(`holdSubmits()` 등)을 쓴 검사는 끝나기 전에 푼다.
  검사 안에서 작업 결과를 단언할 때는 그 검사가 기다릴 조건을 직접 기다린다. 공통 확장의 join 은 검사가 끝난 뒤에 돈다.
- **Hermes 조회 대역의 응답 교체는 동시 조회에서도 등록된 run 을 유지한다.**
  `StubHermesRunsClient` 는 마지막 응답을 큐 안에 남기고 새 큐를 한 번에 등록한다.
  마지막 응답을 먼저 지우면 재시작 정리의 동시 조회가 `NOT_FOUND` 를 받아 실행을 `REMOTE_RUN_LOST` 로 끝낼 수 있다.
  `StubHermesRunsClientTest` 가 응답 순서, 마지막 응답 반복과 동시 교체를 확인한다.
- **앞 검사가 남긴 줄에 기대지 않는다.** 사용자와 에이전트는 검사마다 새로 만든다.
  고정 code 를 쓰는 검사가 검사 트랜잭션 안에서 지우고 다시 넣으면, Hibernate 가 넣기를 먼저 내보내 유일 제약에 걸린다. 지운 뒤 `flush()` 한다.
- **기반의 spy 는 `verify(...)` 의 matcher 사이에서 부르지 않는다.** Mockito 가 그 호출을 matcher 를 쓰는 호출로 읽는다. 값을 먼저 지역 변수로 받는다.
- **검사가 바꾼 static 상태는 `@BeforeEach` 에서 되돌린다.**
- **`shared.cache` 의 캐시는 `IntegrationTestIsolation` 이 검사마다 비운다.** `instructions` 는 판 번호를 스스로 확인하고 다시 읽기가 비싸 뺀다.
  검사 안에서 서비스가 한 번 읽은 뒤 SQL 이나 저장소로 줄을 바로 고치면 `CacheTestSupport.clear` 를 부른다.
- **그 밖에 운영 빈이 JVM 메모리에 두는 캐시는 다음 검사에 남는다.** 보관 시간을 test profile 에서 짧게 두거나, 그 캐시가 시험 시계를 쓰게 해 검사가 시간을 옮긴다. 검사가 private 필드를 바꿔 비우지 않는다.
  - 플러그인 카탈로그 캐시는 카탈로그 하나를 열쇠 없이 들고 있어 실제 시각으로 판정한다. 시험 시계를 쓰면 시계를 과거로 멈추는 검사에서 앞 검사의 카탈로그가 보관 시간 안으로 들어온다. test profile 의 보관 시간과 실패 기억 시간을 1ms 로 두고, 지나가게 하려는 검사는 2ms 를 기다린다.
  - 스킬 커맨드 캐시는 `Clock` 빈을 받아 검사에서 `TestClock` 을 쓴다. 열쇠가 에이전트 번호이고 검사마다 에이전트를 새로 만들어, 시계를 과거로 멈춰도 앞 검사의 목록을 받지 않는다.

## 코드 품질 검사

기준 파일을 갱신하거나 규칙을 뺄 때 읽는 절차를 갖는다.

### Eclipse JDT와 Spotless의 Java 포맷

Java 포맷의 규칙 정본은 `config/spotless/eclipse-formatter.xml`이다.
Spotless의 공식 `eclipse(version).configFile(...)` 통합을 쓰고 Spotless와 JDT 버전은 version catalog(`gradle/libs.versions.toml`)가 고정한다.
그 JDT 버전의 공식 lockfile이 JDT core와 ecj를 고정한다.
포맷 설정의 compliance(`eclipse-formatter.xml` 의 `org.eclipse.jdt.core.compiler.compliance`)는 컴파일 대상 Java 버전보다 낮다. compliance 보다 새 Java 에만 있는 문법을 쓰려면 JDT 버전과 compliance 를 함께 올린다.
제품 실행 의존에는 추가하지 않는다. Gradle이 포맷에 필요한 Maven 의존만 받으므로 IDE 설치와 별도 배치·설치 검증 코드가 필요하지 않다.

사용자가 IntelliJ에서 정리한 표본의 규칙 목표를 JDT 설정으로 옮겼다.
IntelliJ scheme XML을 JDT가 직접 읽는 것은 아니다. 아래 이름은 `org.eclipse.jdt.core.formatter.` 뒤의 설정 키다.

| 목표 | JDT 설정과 차이 |
| --- | --- |
| 4칸 들여쓰기 | `tabulation.char=space`, `tabulation.size=4`, `indentation.size=4` |
| continuation 4칸 | `continuation_indentation=1`. 값은 칸 수가 아니라 들여쓰기 단위다. 열에 맞추는 인자는 이 값보다 더 들어갈 수 있다. |
| 메서드 사이 빈 줄 2개 | `blank_lines_before_method=2`, `blank_lines_before_abstract_method=2`. 첫 선언 앞은 `blank_lines_before_first_class_body_declaration=0`이다. |
| 빈 줄 보존과 초기화 구역 | `number_of_empty_lines_to_preserve=1`, `blank_lines_before_new_chunk=2`. 새 멤버 묶음과 초기화 구역의 판단은 IntelliJ와 다르다. |
| 여러 줄 인자와 체인 정렬 | 인자·매개변수·selector의 `alignment_for_*=20`은 필요할 때 compact wrap과 열 정렬을 적용한다. `join_wrapped_lines=false`로 기존 줄바꿈을 보존한다. 체인을 정렬하는 기준 열은 IntelliJ와 다를 수 있다. |
| RIGHT_MARGIN 500 | `lineSplit=500`. 자동 줄바꿈 기준을 120열로 바꾸지 않는다. 긴 문자열이나 나눌 수 없는 토큰은 이 값보다 길 수 있다. |
| SOFT_MARGINS 200 | IDE의 안내선이므로 JDT에는 대응하는 포맷 설정이 없다. 개발자가 IntelliJ의 시각 안내선으로 선택할 수 있다. |
| Javadoc과 일반 주석 | `comment.line_length=500`, `join_lines_in_comments=false`, `comment.new_lines_at_javadoc_boundaries=true`. Javadoc은 정리하되 기존 문단 줄바꿈을 유지하고 일반·행 주석의 본문 재배치는 끈다. `<p>`와 태그 설명 배치는 IntelliJ와 다를 수 있다. |
| 문자열과 text block | 문자열 내용을 바꾸는 단계를 쓰지 않는다. `text_block_indentation=3`은 기존 text block 들여쓰기를 보존한다. |
| 명시 import | import 삭제·wildcard 확장·순서 정렬과 멤버 재정렬을 켜지 않는다. wildcard는 기존 Checkstyle이 금지한다. |

[Spotless JDT 통합 문서](https://github.com/diffplug/spotless/blob/gradle/8.10.3/plugin-gradle/README.md#eclipse-jdt)와
[JDT 4.35 설정 정의](https://github.com/eclipse-jdt/eclipse.jdt.core/blob/R4_35/org.eclipse.jdt.core/formatter/org/eclipse/jdt/core/formatter/DefaultCodeFormatterConstants.java)가 설정의 근거다.
IntelliJ의 Reformat Code와 완전히 같은 결과는 보장하지 않는다. IDE에서도 저장소와 같은 결과가 필요하면
Gradle 도구 창에서 `spotlessApply`를 실행하거나 터미널에서 같은 태스크를 실행한다. 전역 Code Style이나 plugin 설치를 변경할 필요는 없다.

`spotlessCheck`는 원본을 바꾸지 않고 위반이 있으면 실패한다. 설정 파일과 고정 엔진은 Spotless의 태스크 입력에 포함된다.
실제 Gradle 회귀 `test/spotless-jdt.test.ts`가 들여쓰기·빈 줄·주석·Java 컴파일·check 원본 불변·설정 변경 감지·2회 멱등성·위반 실패를 검사한다. Linux CI도 이 회귀를 실행한다.
기본 범위는 `origin/main`과의 공통 조상 뒤 바뀐 파일이다. `-PformatAll=true`로 main/test Java 전체를 확인하거나 적용한다.
전체 통일 전에 품질 기준도 충족해야 한다.
실행 명령과 커밋 분리는 `backend/AGENTS.md`의 「포맷」 절이 갖는다.

### 구조 규칙의 기준 파일

`backend/app/config/archunit/store/` 의 기준 파일이 지금 있는 위반을 얼려 둔다. 기준의 뜻은 [ADR-042](../../docs/adr/ADR-042-코드-품질-규칙은-도구-설정이-갖고-기존-위반은-기준-파일에-둔다.md) 가 갖는다.
`stored.rules` 가 규칙의 `as(...)` 설명과 기준 파일 이름을 잇는다.
설명을 바꾸면 기준이 새 규칙으로 옮겨지지 않으므로, 설명을 바꿀 때는 그 규칙을 다시 얼린다.

위반을 고치면 그 기준 파일도 같은 커밋에서 줄인다.
위 「패키지 배치 규칙」 이 얼린 위반이 지금의 기준이다. 이동 PR 이 클래스를 옮길 때마다 줄이며, 줄 수가 이동의 진행 표시다.

`backend/app/config/archunit/application-root.txt` 는 `application` 직하에 남아도 되는 타입의 단순 이름을 한 줄에 하나씩 적은 목록이고, `APPLICATION_ROOT_TAKES_NO_NEW_TYPES` 가 읽는다. ArchUnit 이 쓰는 파일이 아니라 손으로 고친다.
클래스를 직하 밖으로 옮기면 그 이름을 같은 커밋에서 지운다. 지우지 않으면 실패한다. 클래스를 없앴을 때는 줄이 남아도 실패하지 않는다. 새 이름은 더하지 않는다.

기준 대조는 위반 줄의 전체 이름에서 패키지를 지우고 단순 클래스 이름으로 한다(`archunit.properties` 의 `freeze.lineMatcher`, 구현은 `ClassNameViolationLineMatcher`). 클래스를 다른 패키지로 옮겨도 기준이 흔들리지 않는다.
패키지 이름만 있는 줄은 그대로 견준다. 이 대조는 운영 클래스의 단순 이름이 유일하다는 것에 기대고, `SIMPLE_CLASS_NAMES_ARE_UNIQUE` 가 그것을 지킨다.

평소의 테스트는 기준 파일을 쓰지 않고, 기준과 실제가 어긋나면 실패한다.
쓰기는 Gradle 속성으로만 켠다. 명령은 모두 `backend/` 에서 돈다.

| 언제 | 어떻게 |
| --- | --- |
| 기준에 든 위반을 고쳤다 | 평소 테스트가 `StoreUpdateFailedException: Updating frozen violations is disabled` 로 실패한다. `./gradlew archTest --rerun -Parchunit.freeze.store.default.allowStoreUpdate=true` 로 기준에서 빼고 그 변경을 같은 커밋에 넣는다. `node scripts/checks/repo/quality.ts fix` 도 같은 명령으로 기준을 줄인다 |
| 기준에 든 클래스의 이름만 바꿨다 | 같은 예외로 실패한다. 아래 「새 위반을 받아들이거나 다시 얼린다」 를 따른다 |
| 규칙을 새로 더했다 | `./gradlew archTest --rerun -Parchunit.freeze.store.default.allowStoreUpdate=true` 로 그 규칙의 기준 파일을 만든다. `allowStoreCreation` 은 `stored.rules` 가 없을 때만 쓴다 |
| 새 위반을 받아들이거나 다시 얼린다 | `./gradlew archTest --rerun --tests '*ArchitectureRulesTest.<메서드>' -Parchunit.freeze.refreeze=true -Parchunit.freeze.store.default.allowStoreUpdate=true`. 까닭을 커밋 메시지와 PR 본문에 적는다 |

**다시 얼릴 때는 `--tests` 로 규칙 하나만 대상으로 삼는다.**
`refreeze` 는 그 실행이 검사하는 모든 규칙을 다시 얼린다.
`--tests` 를 빼면 다른 규칙의 새 위반까지 조용히 기준에 들어간다.

### 뺀 규칙

| 규칙 | 까닭 |
| --- | --- |
| `LineLength`, `Indentation`, `WhitespaceAround`, `CustomImportOrder` | 포매터가 정한다. 둘이 같은 것을 다르게 판정하면 고칠 수 없는 위반이 생긴다 |
| `JavadocMethod`, `JavadocType`, `MissingJavadocMethod` 같은 Javadoc 규칙 | 주석은 한국어로 필요한 곳에만 쓴다([rule-52](../../docs/code-rules/rule-52.md)). 모든 메서드에 요구하면 뜻 없는 주석이 늘어난다 |
| `MagicNumber` | 테스트와 설정 기본값에서 대부분 오탐이다 |
| `FinalParameters`, `HiddenField` | 생성자 주입과 record 가 이름을 같게 쓰는 것이 이 저장소의 모양이다 |
| `DesignForExtension` | Spring 빈과 싸운다 |

### 코드 규칙의 예외

Checkstyle 의 기존 위반 목록은 두지 않는다([rule-45](../../docs/code-rules/rule-45.md)). 위반은 그 자리에서 고치고, 규칙을 새로 더할 때도 있던 위반을 같은 PR 에서 고친다.
앞으로도 허용할 설계상 예외만 까닭 주석과 함께 `config/checkstyle/suppressions.xml` 에 둔다.

- 경로 구분자는 `[\\/]` 로 쓴다
- 내장 규칙은 `checks` 로 걸고 끝을 `(Check)?$` 로 고정한다. 고정하지 않으면 `ParameterName` 이 `LambdaParameterName` 까지 억제한다
- 정규식 규칙과 `id` 를 붙인 규칙(`RightCurly` 둘)은 `id` 로 건다. `checks` 로 걸면 같은 종류의 규칙이 모두 억제된다. `RightCurly` 를 `checks` 로 걸면 `rightCurlyAlone` 과 `rightCurlySame` 이 함께 꺼진다

### 타입 없는 코드의 기준 파일

`config/untyped-code/baseline.json` 이 타입 없는 Map 과 글자 비교의 지금 수를 파일마다 갖는다([rule-45](../../docs/code-rules/rule-45.md)).
기준에 없는 파일의 상한은 0 이다. 파일의 수가 늘어도 종류마다 전체 합이 늘지 않으면 늘어난 것으로 보지 않는다. 타입 없는 Map 이 늘면 실패하고, 글자 비교가 늘면 알리기만 한다. 무엇을 어떻게 세는지는 `scripts/checks/check-untyped-code.ts` 가 갖는다.

| 언제 | 어떻게 |
| --- | --- |
| 수를 줄였다 | 기준을 고치지 않는다. 검사는 알리기만 하고 통과한다 |
| 타입 정리가 모두 끝났다 | 저장소 root 에서 `node scripts/checks/check-untyped-code.ts fix` 로 기준을 한 번에 낮춘다 |
| 파일을 이름 그대로 다른 패키지나 Gradle 모듈로 옮겼다 | 기준을 고치지 않는다. 앞 경로의 수와 예외를 이어받는다 |
| 파일을 나누거나 합치거나 이름까지 바꿔 옮겼다 | 기준을 고치지 않는다. 종류마다 전체 합이 늘지 않으면 늘어난 파일이 줄어든 수를 이어받는다. 예외 파일이면 `exceptions` 의 경로를 직접 고친다 |
| 이 검사를 처음 넣거나 여러 PR 을 한 묶음으로 합친다 | `node scripts/checks/check-untyped-code.ts rebuild` 로 기준 전체를 지금 수로 새로 쓴다. 출력된 늘어난 파일과 앞뒤 수를 확인한다. 다른 때에는 쓰지 않는다 |
| 타입 없는 Map 이 늘었다 | 실패 메시지대로 record 로 바꾼다. `fix` 도 실패하고 기준을 쓰지 않는다 |
| 글자 비교가 늘었다 | 검사는 통과한다. 알림대로 enum 으로 바꿀 수 있는지 본다. `fix` 는 줄어든 파일만 낮추고 늘어난 파일의 기준을 올리지 않는다 |
| 외부 JSON 을 우리 타입으로 바꾸는 경계 파일이다 | `exceptions` 에 경로와 까닭을 직접 적는다. `counts` 의 줄은 뒤에 `fix` 가 뺀다 |

### 타입 없는 JSON 선언의 목록

`config/untyped-code/signatures.json` 이 메서드의 인자와 반환, 필드에 남은 `JsonNode`, `ObjectNode`, `ArrayNode` 와 테스트의 `Map<String, Object>` 를 파일마다 센 수를 갖는다([rule-92](../../docs/code-rules/rule-92.md)). `check-untyped-code.ts check` 가 위 기준 파일과 함께 본다.

| 언제 | 어떻게 |
| --- | --- |
| 수를 줄였다 | 저장소 root 에서 `node scripts/checks/check-untyped-code.ts fix-signatures` 를 돌려 같은 커밋에 넣는다. 다 없앤 파일의 줄이 남으면 실패하고, 줄기만 했으면 알린다 |
| 파일을 이름 그대로 옮겼다 | 고치지 않아도 통과한다. `fix-signatures` 가 경로를 바꾼다 |
| 파일을 나누거나 이름을 바꿔 새 파일에 선언이 생겼다 | 실패한다. 새 파일의 선언을 record 로 바꾼다 |
| 바깥에서 온 JSON 을 처음 읽는 파일이다 | `exceptions` 에 경로와 까닭을 직접 적고 `files` 의 줄을 지운다 |

### 파일 길이

파일 줄 수 상한은 두지 않는다.
상한에 맞추려고 파일을 떼면 같은 상태를 여러 파일이 나눠 쓰는 얕은 모듈이 생긴다.
파일은 줄 수가 아니라 책임과 모듈 경계로 나눈다.
Checkstyle 의 `FileLength` 와 lint 의 `max-lines` 도 쓰지 않는다.
메서드와 함수 길이 경고는 [rule-42](../../docs/code-rules/rule-42.md)가 그대로 유지한다.

<!-- 문서 양식: code-architecture -->
