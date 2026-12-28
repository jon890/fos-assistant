## ADR-20261015 / package-layout: 기능 패키지는 하위 기능으로 먼저 나누고 그 안을 역할로 나눈다

**기능 패키지의 모양은 `<기능>[.<하위 기능>].<역할>` 하나로 맞춘다. 관리자 전용 화면과 API 는 `admin.<하위 기능>` 에 모은다.**

## 왜

한 기능의 클래스가 한 패키지에 쌓이면 어느 클래스가 어느 일을 맡는지 이름으로만 찾아야 한다.
예를 들어 `chat.application` 바로 아래에 클래스가 119개 있었다(2026-10-15).

한 패키지 안의 일끼리 서로 부르는 것은 검사할 수도 없다.
관리자 API 도 사용자 기능 안에 섞여 있어, 어느 엔드포인트가 관리자 전용인지 한곳에서 볼 수 없었다.

## 정한 것

### 역할과 층

- **역할**: `presentation`, `application`, `config`, `domain`, `infra` 다. 무엇을 두는지는 [역할 표](../code-architecture.md#패키지-배치-규칙)가 갖는다.
- **`application` 안**: 밖에서 부르는 `service`, 안에서만 쓰는 `support`, 값을 두는 `dto`, 인터페이스를 두는 `port` 넷만 둔다.
- **인터페이스의 자리**: 구현을 바깥에 두는 인터페이스는 모두 `application.port` 에 둔다. `infra` 가 구현하든 위 기능이 구현하든 같다.
- **층의 방향**: `infra` 는 `port` 와 `dto` 를 쓸 수 있다. 이것을 막으면 `infra` 가 구현할 인터페이스를 `domain` 에 둘 수밖에 없다.
- **빈을 쓰는 층**: `application` 의 빈은 `presentation` 만 쓴다. 층마다의 방향은 [의존 방향 표](../code-architecture.md#의존-방향)가 갖는다.
- **플러그인 선언**: 다른 기능의 `domain` 정책이 읽으므로 `hermes.domain` 에 둔다.

### 하위 기능을 나누는 법

- **나누는 때**: 하위 기능 하나의 서비스와 도우미가 15개를 넘으면 나눈다. 작은 기능은 역할만 나눈다.
- **15개를 넘은 것**: 실패시키지 않고 [`package-size.ts`](../../../scripts/checks/package-size.ts)가 알린다. 넘지 못하는 상한은 [rule-70](../../../docs/code-rules/rule-70.md)이 갖는다.
- **너무 작은 것**: 클래스가 셋보다 적게 담길 하위 기능은 만들지 않고, 가장 많이 부르는 이웃에 둔다.
- **경계**: 클래스 이름이 아니라 실제 의존과 함께 바뀐 이력으로 정한다.
- **방향**: 위 하위 기능만 아래를 쓴다. 거꾸로 써야 하면 아래의 `application.port` 에 인터페이스를 두고 위에서 구현한다.
- **루트**: 나눈 기능은 루트에 역할 패키지를 두지 않는다.
- **깊이**: 하위 기능이 다시 커지면 그 안을 한 번 더 나눈다. 두 층보다 깊게 나누지 않는다.

### 직하에 남은 파일과 폴더를 만드는 때

- **`application` 직하**: 비워 간다. 새 빈은 `service` 나 `support` 에 두고, 남은 타입은 이름 목록에서 줄인다.
- **빈 하나에만 딸린 도우미**: 그 빈 옆에 package-private 으로 둔다. `support` 로 빼면 public 이 되어 쓰는 곳이 넓어진다.
- **같은 패키지의 빈 여럿이 쓰는 도우미**: 같은 까닭으로 그 빈들 옆에 package-private 으로 둘 수 있다.
- **정한 이름의 폴더**: 파일이 하나여도 만든다. `application` 의 네 폴더와 `infra` 의 `repository`, `projection`, `client` 다.
- **그 밖의 폴더**: 만들지 않는다. 검사가 폴더 이름으로 쓸 수 있는 곳을 판정하기 때문이다.

### admin

- **관리자 전용만 옮긴다**: 사용자 기능 안에서 권한에 따라 보이는 범위만 다른 것은 그 기능에 남긴다.
- **방향**: `admin` 은 기능의 `application` 과 `application.dto`, `domain.type` 만 쓴다. 기능은 `admin` 을 모른다.
- **갖지 않는 것**: 엔티티, 저장소, 설정을 두지 않는다. 관리자 화면만 쓰는 읽기 질의도 기능의 `application` 이 갖는다.
- **권한 확인**: 관리자 엔드포인트는 모두 `CurrentUserProvider.requireAdmin` 을 부르고, 이 메서드는 `admin` 에서만 부른다.
- **섞인 컨트롤러**: 사용자 API 와 관리자 API 가 함께 있으면 관리자 쪽을 `admin` 의 컨트롤러로 나눈다.
- **응답 모양**: 관리자 전용 응답은 `admin` 이 갖는다. 기능의 `*Dtos` 를 가져다 쓰지 않는다.
- **하위 기능의 이름**: 관리자 화면의 한 묶음과 맞춘다. 지금 목록은 [`admin` 모듈](../../admin/src/main/java/com/bifos/assistant/admin)의 폴더가 갖는다.

### 검사

- **규칙으로 두는 것**: ArchUnit 이 판정할 수 있는 것만 둔다. 실패 메시지는 어디에 둘지 알려 준다.
- **기존 위반**: 기준 파일에 두고 줄여 간다. 단순 클래스 이름으로 견주어, 클래스를 옮겨도 기준이 흔들리지 않게 한다.
- **단순 이름**: 그 대조가 이름에 기대므로 운영 클래스의 단순 이름은 겹치지 않게 한다.
- **판정하지 못하는 것**: 하위 기능의 경계와 관리자 전용인지는 [리뷰](../../../docs/code-rules/rule-79.md)가 본다.

## 고르지 않은 방법

- **층을 최상위에 두기**(`application/chat`, `domain/chat`): 기능 하나를 고칠 때 파일이 여러 층으로 흩어지고, 기능 사이의 순서를 지키기 어렵다.
- **클래스 이름의 앞말로만 구분하기**: `ChatTurn*` 같은 약속은 검사할 수 없고 패키지의 크기도 줄지 않는다.
- **하위 기능을 바로 Gradle 모듈로 나누기**: 거꾸로 가는 의존과 테스트 구성이 정리되기 전에는 빌드만 무거워진다.
- **기능마다 `presentation.admin` 두기**: 기능이 관리자 코드를 알게 되고, 떼어 낼 때 흩어진 것을 다시 모아야 한다.
- **`port` 에 `infra` 가 구현하는 것만 두기**: 위 기능이 구현하는 인터페이스와 구분하는 일을 규칙으로 판정할 수 없다.
- **인터페이스를 `domain` 에 두기**: 층의 방향 때문에 생긴 우회다. `domain` 은 엔티티와 정책만 갖게 한다.
- **값의 폴더 이름을 `model` 로 두기**: 사용자가 `dto` 하나로 맞추기로 했다.
- **하위 기능끼리 서로 부르게 두기**: 하위 기능을 나눈 뜻이 없어진다.
- **모든 기능에 하위 기능 두기**: 클래스가 열 개 안팎인 기능까지 쪼개면 패키지만 늘고 찾기는 쉬워지지 않는다.
- **`application` 직하를 ArchUnit 기준 파일로 얼리기**: 옛 타입을 지우거나 옮기는 PR 마다 기준 파일이 어긋난다.
- **15개를 넘으면 실패시키기**: 이미 넘은 패키지가 많아 급한 고침이 이동까지 떠안는다.

## 감수하는 점

- **이동 PR 은 다른 작업과 충돌한다**: 많은 파일의 `import` 가 함께 바뀐다. 짧게 하나씩 연다.
- **두 모양이 함께 보인다**: 많은 기능의 빈이 아직 `application` 직하에 있고, 순서를 어긴 줄도 기준 파일에 남아 있다.
- **`domain` 에 남은 인터페이스가 있다**: `BrowserHost`, `PriceCatalog` 는 `infra` 가 구현하지만 옮기지 않았다.
- **컴파일이 잡지 못하는 이름이 있다**: JPQL 과 로거 설정에 글자로 적은 전체 이름은 옮기는 PR 이 직접 고친다.
- **public 이 늘어난다**: 하위 기능이 갈리면 package-private 이던 클래스 일부를 열어야 한다.

## 하위 기능

기능마다 아래에서 위로 적었다. 순서의 원본은 [`SubFeatureOrder`](../../app/src/test/java/com/bifos/assistant/architecture/SubFeatureOrder.java) 다.
표에 없는 기능은 나누지 않았다. 새 하위 기능은 이 표와 그 순서에 함께 더한다.

| 하위 기능 | 맡는 일 |
| --- | --- |
| `chat.conversation` | 대화와 메시지의 저장, 접근 확인, 목록 읽기 |
| `chat.delivery` | 위임과 예약이 낸 결과를 대화에 전하는 기록과 재시도 상태 |
| `chat.modelchoice` | 모델과 effort 선택, 모델 단계, 숨김 |
| `chat.attachment` | 첨부의 저장과 검사, 원본 조회, 첨부 관찰 |
| `chat.artifact` | 에이전트가 만든 결과물 파일 |
| `chat.search` | 지난 대화를 낱말이나 기간으로 찾고 앞뒤를 읽기. 읽기만 한다 |
| `chat.contentdraft` | 원고 초안과 snapshot |
| `chat.reply` | 답장으로 집은 메시지와 그림의 검사, 실행 입력의 그 구역 |
| `chat.photo` | 답의 결과 항목 사진을 받아 메모리에 잠시 두고 전하기 |
| `chat.starter` | 추천 질문 |
| `chat.room` | 기본 비서와 이어지는 대화방 찾기와 만들기, 날이 바뀐 첫 메시지의 요약 |
| `chat.turn` | 대화 turn 하나의 실행과 중지, 사건 스트림, 대화 API 의 조립 |
| `chat.nextturn` | 응답 중에 보낸 메시지와 위임 결과로 다음 turn 열기 |
| `chat.recovery` | 재기동 뒤 남은 실행의 정리 |
| `chat.purge` | 지운 대화의 지연 정리 |
| `connector.connection` | 카탈로그, 사용자별 연결, 바인딩, 설치와 확인, 도구 정책 값 |
| `connector.filesend` | 「내 파일」 의 파일을 확인받은 뒤 연결한 계정 자신에게 보내기 |
| `connector.site` | 주소를 맡은 플러그인 찾기, 이 서비스의 화면을 비서의 브라우저에서 막기, 사이트 연결이 연 탭 |
| `connector.briefing` | 아침 브리핑이 볼 연결과 바인딩, 연결별 켜짐 설정, 도구 호출 |
| `connector.oauth` | OAuth 앱 설정, 단추 연결의 시작과 끊김, 토큰 통로 |
| `connector.action` | 도구 호출 한 줄과 허락 기록, 판정 결과 값, 넘기기 열기 |
| `connector.financial` | 금융 준비, 주문 상한, 실행 보증 |
| `connector.contentdraft` | 원고 작업의 시작과 저장 승인 |
| `connector.secret` | 연결 값의 일회용 표식과 값 받기 경로, 실행 밖 호출에 넣을 값 찾기 |
| `connector.approval` | 도구 호출의 판정, 승인 흐름의 조율, 승인 API |
| `connector.offer` | 상품 고르기 카드의 저장, 수명, 고르기와 취소. 승인 줄보다 먼저 생긴다 |
| `connector.handoff` | 사람에게 화면을 넘긴 호출의 기록, 알림과 카드, 다음 turn 에서 닫기 |
| `connector.ready` | 플러그인 연결을 마친 뒤 쓸 준비가 끝나기를 기다렸다가 멈춘 일을 이어 가기 |
| `connector.workloop` | 로그인 카드 만료, 새 로그인 시도로 대기 옮기기, 사이트 변경 선택 |
| `connector.plan` | 대화의 계획 카드 시작 API 와 로그인 확인 turn |
| `connector.browserlock` | 사람이 브라우저를 쥐게 하는 카드 읽기, 차례 줄 열쇠의 상태, 카드를 마친 뒤 이어 가기 |
| `connector.accountcard` | 저장한 계좌 카드의 저장, 사람의 답과 만료 |
| `connector.payment` | 결제 묶음의 상태와 전이, 주문 대조, 시간 제한. 아래 하위 기능은 `approval` 의 port 로 부른다 |
| `orchestration.trace` | plugin 이 보낸 도구와 모델 기록 받기, Hermes session 을 실행으로 풀기, 내장 하위 에이전트의 session |
| `orchestration.delegation` | 다른 에이전트의 실행 하나를 돌리고 기록하기, `agent_*` 도구, 서버 전체 실행 자리 |
| `orchestration.subtask` | 하위 작업 줄의 저장과 상태 전이, 차례 정하기와 실행, 맡은 에이전트의 질문과 보고 |
| `orchestration.work` | 하위 작업을 묶은 일의 만들기와 고치기, 시작 전 계획 카드, 마무리와 결과 답 |
| `proactive.check` | 먼저 살펴보기 turn, 결과 계약의 검사, 보고. 종류마다 다른 일은 [그 아래 패키지](../code-architecture.md#proactive)가 갖는다 |
| `proactive.seed` | 사용자마다 한 번 도는 개인 지식 처음 채우기 |
| `proactive.organize` | 하루 한 번 도는 개인 기억 정리의 실행기 |
| `usage.pricing` | 가격표와 비용 환산 |
| `usage.execution` | 실행 기록, 실행 사건, 사용자 실행 한도 |
| `usage.responsetime` | 대화 실행의 응답 시간 기록과 집계 |
| `usage.subagent` | native 하위 에이전트 사용량의 재조회와 원장 |
| `usage.tree` | 실행 트리와 루트 실행 목록, 앞 실행에서 물려받는 값 |
| `usage.summary` | 월 합계와 축별 집계 |
| `usage.quota` | 공용 계정의 오늘 금액과 사용자마다의 하루 한도 |
| `skill.usage` | 스킬 호출 이력과 집계 |
| `skill.library` | 올린 스킬의 읽기와 쓰기, 버전 디렉터리, Hermes 에 게시 |
| `skill.upload` | 스킬 zip 묶음의 받기와 검사, 미리보기 |

---

- **status**: `accepted`
- **날짜**: 2026-10-15. `service` 와 `support`, 15개 기준은 2026-12-26
- **정한 사람**: `dto` 이름은 사용자. 나머지는 원래 기록에 없다
- **코드**: [`PackageLayoutRules`](../../app/src/test/java/com/bifos/assistant/architecture/PackageLayoutRules.java)
- **규칙**: [rule-5](../../../docs/code-rules/rule-5.md), [rule-24](../../../docs/code-rules/rule-24.md), [rule-70](../../../docs/code-rules/rule-70.md), [rule-76](../../../docs/code-rules/rule-76.md), [rule-79](../../../docs/code-rules/rule-79.md)
- **최상위 패키지의 순서**: [ADR-20261202 / package-layer-direction](ADR-20261202-package-layer-direction.md)
