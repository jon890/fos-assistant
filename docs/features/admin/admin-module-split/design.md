# 관리자 모듈 분리 기술 설계

스펙: [`spec.md`](spec.md). 이 설계는 PR1(REQ2), PR2(REQ3), PR3(REQ1)의 구조와 순서를 정한다. REQ4 와 REQ5 는 세 PR 이 모두 지킨다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | `backend` 를 Gradle 멀티 프로젝트로 바꾼다. `core` 는 지금의 `admin` 을 뺀 모든 코드와 리소스와 마이그레이션, `admin` 은 `com.bifos.assistant.admin` 패키지와 그 테스트, `app` 은 `AssistantApplication` 과 실행 파일 조립이다. `admin` 은 `core` 에 의존하고 `core` 는 `admin` 을 모른다. `app` 이 둘에 의존해 `bootJar` 를 만든다 |
| REQ2 | 얼린 14건을 기능별로 없앤다. 엔티티를 응답에 쓰던 곳은 기능의 `application.dto` 에 값 클래스를 두고 기능의 서비스가 그것을 돌려준다. 저장소를 부르던 에이전트 관리 서비스는 기능의 서비스 메서드를 부른다. 없앤 뒤 `ADMIN_USES_ONLY_FEATURE_APPLICATION` 의 얼림을 없애고 기준 파일에서 관리자 줄을 지운다 |
| REQ3 | `web` 을 pnpm workspace 로 바꿔 패키지 셋을 둔다. 공용(`@fos/shared`)은 관리자와 사용자 화면이 함께 쓰는 부품과 lib, 관리자(`@fos/admin`)는 관리자 화면 묶음과 관리자 전용 lib, 앱(`web` 자체)은 Next.js 라우트와 사용자 화면이다. `@fos/admin` 은 `@fos/shared` 에 의존하고 반대는 없다. 앱의 관리자 라우트 파일은 얇은 껍데기로 `@fos/admin` 의 화면을 부른다 |
| REQ4 | 세 PR 모두 라우트 주소, API 경로, 응답 모양, 로그인 흐름을 건드리지 않는다. 서버는 `app` 하나가, 웹은 앱 하나가 이미지로 빌드된다 |
| REQ5 | PR 마다 이동만 하는 커밋을 먼저 두고 동작을 바꾸는 커밋을 나중에 둔다. PR3 은 코드를 옮기고 빌드 설정을 바꾸는 커밋만 담는다 |

## 책임과 경계

### 서버

- **`core`** 가 기능 코드 전체를 갖는다. 엔티티, 저장소, 서비스, 마이그레이션, 리소스(playbook 과 품질 묶음 포함), `shared.auth.CurrentUserProvider` 가 여기 있다. `requireAdmin` 을 호출하는 `SharedInstructionEditor` 와 `MemoryService` 는 그대로 `core` 에 남는다. 이 얼린 기록은 이 작업의 범위 밖이다.
- **`admin`** 이 관리자 컨트롤러, 서비스, 응답 클래스를 갖는다. 하위 기능 15개(`agent`, `attention`, `browser`, `connector`, `instruction`, `mcp`, `memory`, `model`, `people`, `quality`, `secret`, `skill`, `toolset`, `usage`, `workspace`)는 패키지 이름을 그대로 둔다. 패키지를 옮기지 않으므로 import 문과 구조 규칙의 패키지 이름이 바뀌지 않는다.
- **`app`** 이 `AssistantApplication` 과 설정, 실행 파일을 갖는다. 컴포넌트 스캔은 같은 루트 패키지라 `admin` 모듈의 클래스도 잡는다.
- 컴파일이 막는 것은 `core` 가 `admin` 을 import 하는 방향이다. `admin` 이 `core` 의 엔티티를 import 하는 것은 컴파일로 막히지 않으므로 `ADMIN_USES_ONLY_FEATURE_APPLICATION` 이 계속 막는다. PR1 이 얼림을 없애므로 PR3 부터 이 규칙은 위반 0 으로 돈다. 정리하면 dto 로 바꾸는 PR1 은 기능이 노출하는 범위를 줄이고 기존 구조 규칙을 예외 없이 통과시키는 선행 조건이고, Gradle 경계는 `core` 가 `admin` 을 부르는 반대 방향만 컴파일로 막는다. 허용 범위는 현재 규칙대로 기능의 `application`, `application.dto`, `domain.type` 이다.

### 웹

- **`@fos/shared`** 가 `components/ui/*`, 서식과 시각 도우미, Control Plane 호출 도우미, 역할 읽기, 모델 단계와 공급자 이름처럼 두 쪽이 모두 쓰는 코드를 갖는다. 2026-12-05 실측으로 관리자 코드가 앱에서 import 하는 모듈은 47개이고, 이 가운데 `ui` 부품 17개와 lib 20여 개가 공용 패키지로 간다.
- **`@fos/admin`** 이 `components/admin/*` 와 관리자 전용 lib(품질, 공통 지침, 서버 비밀값, 플러그인 OAuth, 요약), 그리고 지금 다른 폴더에 있는 관리자 전용 부품(에이전트 관리 패널, 브라우저 목록, 플러그인 관리 패널, 파일 공간 목록)을 갖는다.
- **앱** 이 Next.js 라우트(`app/admin/**`, `app/api/admin/**`)와 사용자 화면을 갖는다. 라우트 파일은 Next.js 규칙상 앱에 있어야 하므로 얇게 두고 화면은 `@fos/admin` 이 그린다.
- **패키지가 막는 방향** 은 공용이 관리자를 import 하는 것이다. 패키지 의존에 없으므로 해석이 실패한다. 앱 안의 사용자 화면이 `@fos/admin` 을 import 하는 것은 앱이 `@fos/admin` 에 의존하므로 해석이 막지 못한다. 이것은 ESLint 의 import 제한(`app/admin`, `app/api/admin` 밖에서 `@fos/admin` 금지)으로 막는다. 사용자가 고른 패키지 분리에 이 lint 한 줄이 더 필요하다.
- pnpm 은 상위 `node_modules` 에 설치된 패키지를 선언 없이도 읽게 하므로, 공용 패키지가 선언하지 않은 `@fos/admin` 을 가져오는 일이 해석으로는 막히지 않는다. 그래서 같은 lint 제한을 공용 패키지에도 걸고, 하위 경로 import(`@fos/admin/...`)와 상대 경로로 패키지 경계를 넘는 import 도 함께 막는다. 패키지마다 `package.json` 에 의존을 선언하고 pnpm 의 엄격 설정으로 선언 없는 해석을 막을 수 있는지는 PR2 계획이 확인한다.

## 인터페이스와 데이터

### PR1: 얼린 14건 해소

얼린 14건은 저장 클래스(엔티티와 저장소)뿐 아니라 포트 하나(`AgentConnectorBindings`), 정책 값 하나(`AgentToolPolicy`), 집계 값 넷(`CostBy*`)을 포함한다. 하위 기능별로 묶으면 이렇다.

| 관리자 하위 기능 | 쓰던 것 | 해소 방법 |
| --- | --- | --- |
| `agent` | `Agent` 엔티티, `AgentRepository`, `AppUser`, `AppUserRepository`, `AgentConnectorBindings` 포트 | 아래 "에이전트 등록과 수정의 몫" 을 따른다 |
| `mcp` | `AgentToken` | `mcp.application.dto` 에 토큰의 보임 값 dto 를 둔다 |
| `people` | `AllowedPerson` | `people.application.dto` 에 보임 값 dto 를 둔다 |
| `toolset` | `AgentToolPolicy` | `agent.application.dto` 의 정책 값 dto 를 쓴다 |
| `usage` | `CostByDay`, `CostByModel`, `CostByAgent`, `CostByFingerprint` | 집계 값만 담은 record 이면 `usage.application.dto` 로 옮긴다. 도메인 규칙이 섞였으면 dto 를 새로 두고 변환한다 |

**에이전트 등록과 수정의 몫.**

- 관리자 서비스(`AgentAdminService`)와 등록, 수정 명령은 지금 패키지(`admin.agent`)에 그대로 둔다. 구조 검사가 이 둘이 관리자 패키지에 있기를 요구하고, 기능 서비스가 관리자 명령을 받으면 PR3 에서 `core` 가 `admin` 에 의존하기 때문이다.
- 기능 쪽(`agent.application`)이 입력 dto(이름, 주인 번호, 모델 같은 필드만 가진 값)와 반환 dto 를 정한다. 관리자 서비스는 명령을 이 입력 dto 로 바꿔 기능 서비스에 넘기고, 반환 dto 를 응답 클래스로 바꾼다.
- 메일 주소로 주인 번호를 찾는 일은 `user.application` 에 번호 조회 메서드를 더해 맡는다. 번호로 이름을 읽는 기존 이름 서비스와는 방향이 다르다.
- 수정은 에이전트 행을 잠근 뒤 바인딩을 확인하고 저장하는 트랜잭션 전체를 기능 서비스가 소유한다. 관리자 서비스는 트랜잭션을 열지 않는다.
- PR1 계획은 최신 main 의 수정 API 계약(주인 변경 제거 등)과 대조해 입력 dto 의 필드를 정한다.

- 각 응답 JSON 의 필드와 이름은 바꾸지 않는다. 관리자 컨트롤러 테스트의 응답 단언이 앞뒤로 같아야 한다.
- 옮기기만 하는 클래스(집계 record)는 이동 커밋으로, 새 dto 와 변환은 동작 커밋으로 나눈다.
- 얼린 기록은 `backend/config/archunit/store/` 의 해당 규칙 파일을 지우고 `stored.rules` 의 줄을 지워 없앤다. 규칙 정의에서 `.freeze()` 를 지우는 것도 같은 PR 이다.

### PR2: 웹 패키지

- 루트는 지금의 `web/` 이다. `pnpm-workspace.yaml` 에 `packages` 칸을 더해 `packages/*` 를 가리킨다. 기존 `overrides` 와 `allowBuilds` 는 그대로 둔다.
- `@fos/shared` 와 `@fos/admin` 은 빌드 산출물을 만들지 않고 TypeScript 소스를 그대로 낸다. 앱의 `next.config.ts` 가 `transpilePackages` 로 둘을 컴파일한다.
- 앱의 `tsconfig.json` 경로 별칭 `@/*` 는 앱 안에서만 유지한다. 패키지 안에서는 상대 경로나 패키지 이름을 쓴다.
- 관리자 코드가 쓰던 사용자 화면의 큰 부품(사용량 화면, 실행 상세, 에이전트 상세 로더, 마크다운 렌더러)은 `@fos/admin` 이 직접 import 하지 못한다. 앱의 라우트 파일이 그 부품을 직접 그려 관리자 패키지가 그리는 부분과 조합한다. 라우트 파일이 부품을 그릴 수 없는 곳(관리자 화면 한가운데에 들어가는 경우)은 부품을 `@fos/shared` 로 올린다. 어느 쪽인지는 PR2 계획이 파일별로 정한다.
- **같은 화면 안의 관리자 코드는 소유자를 나눈다.**
  - 실행 상세는 표시하는 코드를 `@fos/shared` 로 올리고, 일반 실행과 품질 실행이 데이터를 읽는 코드는 각 경로(앱의 일반 라우트, `@fos/admin` 의 품질 화면)가 갖는다. 품질 API 함수는 `@fos/admin` 에 남고 일반 실행 상세는 그것을 가져오지 않는다.
  - 에이전트 상세는 일반 상태를 가진 공용 화면에서 관리자 수정 폼을 직접 가져오지 않는다. 관리자 분기는 앱의 관리자 라우트가 조합하는 `@fos/admin` 의 화면으로 옮기고, 서버 로더가 읽는 관리자 목록과 도구 요청도 관리자 경계로 옮긴다. 일반 화면은 관리자가 볼 때 보이는 칸을 슬롯으로 받는다.
  - 사용량 화면처럼 관리자 라우트가 화면을 직접 그리는 곳은 라우트에서 조합한다.
- 사용자 화면이 지금 쓰는 관리자 부품은 `VisibilityConfirm` 하나다(에이전트 접근 구역). 이것은 두 쪽이 쓰는 부품이므로 `@fos/shared` 로 올린다.
- 영향을 받는 곳: 앱의 `Dockerfile`(패키지 폴더 복사와 설치), `eslint.config.mjs`(패키지별 검사와 위 import 제한), `test/` 의 import 경로와 Node 테스트의 읽기 파일 목록, 개발 문서 화면의 소스 목록, CI 의 경로 판정 규칙.

### PR3: 서버 모듈

- `settings.gradle.kts` 에 `core`, `admin`, `app` 을 둔다. 의존 버전은 지금의 `gradle/libs.versions.toml` 그대로 공유한다.
- 테스트는 쓰는 범위로 나눈다. 한 모듈의 클래스만 쓰는 단위 테스트는 그 모듈(`core` 또는 `admin`)에 두고, 두 모듈이나 실제 실행 설정(`AssistantApplication`, 통합 테스트 설정)을 쓰는 테스트는 `app` 에 둔다. 2026-12-05 실측으로 관리자 패키지 밖에 있는 테스트 중 19개 파일이 관리자 클래스를 가져오므로, 이것을 `core` 에 두면 컴파일이 실패한다. 이 19개와 관리자 통합 테스트는 `app` 으로 간다.
- 두 모듈이 함께 쓰는 테스트 지원 클래스는 `core` 의 `java-test-fixtures` 로 낸다. 통합 테스트의 Spring Boot 실행 설정은 `app` 이 갖는다.
- 구조 검사(ArchUnit)는 운영 코드와 테스트를 모두 계속 보도록 `app` 의 테스트 classpath 에서 세 모듈을 한꺼번에 읽는다. 기준 파일 폴더와 `archunit.properties` 도 따라간다. MySQL 태그가 붙은 테스트도 지금과 같은 범위(`mysqlMigrationTest`)에서 도는지 PR3 계획이 확인한다.
- 스키마 마이그레이션과 리소스는 `core` 에 남는다. Flyway 와 JPA 엔티티 스캔은 `app` 의 classpath 에서 그대로 돈다.
- 마이그레이션을 `core` 아래로 옮기면 릴리스 묶음 생성기, 적용된 마이그레이션의 불변 검사, 파일 길이 검사, 마이그레이션 위험 라벨 판정이 기존 경로를 읽는다. 둘 중 하나를 고른다. 기존 `backend/src/main/...` 경로를 유지하고 Gradle 소스 경로를 모듈로 나누거나, 이동과 같은 PR 에서 네 곳의 경로를 함께 고친다. PR3 계획이 어느 쪽인지 정하고, 검증에 적용된 파일의 체크섬과 릴리스 묶음의 마이그레이션 파일 목록 대조를 넣는다.
- Checkstyle, Spotless, OpenRewrite 설정은 루트 빌드에서 세 프로젝트에 같이 건다. `qualityCheck` 는 루트 작업 하나로 세 프로젝트를 모두 본다.
- 서버 이미지 빌드는 `:app:bootJar` 를 쓰도록 바꾸고 `Dockerfile` 이 세 프로젝트의 소스를 복사한다. CI 의 테스트 결과 경로와 스모크 묶음 경로도 모듈별로 고친다.

## 실패와 일관성

- 세 PR 모두 데이터와 API 계약을 바꾸지 않으므로 배포 순서 제약이 없다. 되돌릴 때는 PR3 을 먼저 되돌린 뒤 PR1 을 되돌린다. PR3 이 PR1 의 경계와 파일 구조를 전제로 하므로 PR3 을 적용한 채 PR1 만 되돌리면 원래 저장소 접근과 파일 배치를 안전하게 복원하지 못한다. PR2 는 웹만 건드려 독립으로 되돌릴 수 있다.
- PR3 이 가장 위험하다. 모듈 분리가 컴포넌트 스캔, 엔티티 스캔, `@WebMvcTest` 같은 일부 컨텍스트 테스트의 설정을 깨뜨릴 수 있다. 그래서 PR3 은 이동과 빌드 설정만 담고, 서버 전체 테스트와 MySQL 마이그레이션 검사를 CI 에서 통과시킨 뒤 머지한다.
- 각 PR 계획은 실제 예상 diff 를 먼저 잰다. 2026-12-05 실측으로 서버 소스와 리소스의 순수 이동은 크기 검사에서 추가와 삭제가 0줄이어서 PR3 의 크기는 빌드와 경로 변경량이 정한다. 웹은 기존 `components/ui` 와 `components/admin` 별칭의 import 줄만 529개이고 모두 고치면 추가와 삭제가 1,058줄이며 공용 lib 와 경계 수정은 이 수에 들지 않는다. 계획에서 잰 값이 PR 크기 상한을 넘으면 PR 을 늘리지 않고 사용자 결정(PR 셋)을 바꿀지 코디네이터에게 돌려보낸다.
- 웹은 패키지 경계로 import 경로를 바꾸므로 한 PR 안에서 모든 import 가 함께 바뀐다. 중간 상태가 없도록 PR2 는 한 번에 이동한다. 상한을 넘을 때 PR 을 나눌지는 위 사용자 결정 변경 절차를 따른다.

## 검증 전략

| 요구사항 | 검증 |
| --- | --- |
| REQ1 | 서버 전체 테스트와 MySQL 마이그레이션 검사가 통과한다. 공용 모듈 코드에 관리자 import 를 임시로 넣어 컴파일이 실패하는 것을 한 번 확인한다. 서버 이미지가 빌드되고 관리자 API 의 응답 단언이 같다. 적용된 마이그레이션의 체크섬과 릴리스 묶음의 마이그레이션 파일 목록이 이동 앞뒤로 같다 |
| REQ2 | 구조 검사가 얼림 없이 통과하고 기준 파일에 관리자 줄이 없다. 관리자 컨트롤러 테스트의 응답 JSON 단언이 앞뒤로 같다 |
| REQ3 | 웹 타입 검사, lint, Node 테스트가 통과한다. 공용 패키지에서 `@fos/admin`(하위 경로와 상대 경로 포함)을 가져오면 실패하고, 일반 화면에서 가져오면 실패하며, 관리자 라우트에서 가져오면 허용되는 사례를 각각 한 번 확인한다. 관리자 브라우저 테스트(관리자 영역, 요약, 품질, 모델, 비밀값, 공통 지침, 파일 공간)에 관리자 품질 실행과 일반 실행 상세, 관리자 에이전트 상세와 사용자 에이전트 상세를 더해 데스크톱과 모바일로 돌린다 |
| REQ4 | 관리자와 `MEMBER` 역할로 `/admin` 을 여는 브라우저 테스트가 통과하고, 서버와 웹 이미지가 각각 빌드된다 |
| REQ5 | PR 마다 이동 커밋과 동작 커밋이 나뉘어 있고, PR3 에 서비스 로직과 테스트 기대값 변경이 없다 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 기능 코드와 관리자 코드의 모듈 이름 | `core`, `admin`, `app` | 작성자 | 사용자가 정한 세 덩어리의 이름이다. 패키지 이름은 옮기지 않아 import 가 그대로다 |
| DECISION2 | 앱 안에서 사용자 화면이 관리자 패키지를 부르는 것을 막는 방법 | ESLint import 제한을 함께 쓴다 | 작성자 | 앱이 `@fos/admin` 에 의존하므로 패키지 해석만으로는 앱 안의 사용자 화면을 막지 못한다. 공용 패키지가 관리자를 부르는 것은 패키지 의존이 막는다 |
| DECISION3 | 웹 패키지의 빌드 방식 | 소스를 그대로 내고 앱이 `transpilePackages` 로 컴파일한다 | 작성자 | 패키지마다 빌드 단계를 두면 개발 서버와 이미지 빌드가 느려지고 설정이 늘어난다. 앱 하나로 배포하는 결정과도 맞는다 |
| DECISION4 | 사용자 화면의 큰 부품을 관리자 화면 안에서 쓰는 방법 | 앱 라우트 파일이 조합한다. 안쪽에 들어가야 하면 공용으로 올린다 | 작성자 | 관리자 패키지가 앱의 코드를 import 하면 순환이 생긴다. 파일별 선택은 PR2 계획이 한다 |
| DECISION5 | 구조 검사의 위치 | `app` 모듈의 테스트로 옮긴다 | 작성자 | 두 모듈을 모두 보는 규칙이 있어 하나의 classpath 가 필요하다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 서버 Gradle 모듈과 웹 패키지 분리 | architecture | [ADR-20261205 / admin-module-split](../../../adr/ADR-20261205-admin-module-split.md) | 서버 Gradle 설정과 웹 workspace 설정 |
