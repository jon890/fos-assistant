# hermes 모듈의 구조

이 저장소가 Hermes 에 설치하는 plugin 과 profile 틀을 어디에 두는지 갖는다. 플러그인은 저장소 루트 `connectors/` 에 있고, 이 문서는 대시보드 plugin 이 그것을 읽는 쪽을 적는다.
설치 묶음과 운영 값은 [`hermes/README.md`](../README.md), Hermes 의 동작은 [`hermes/docs/contract/INDEX.md`](contract/INDEX.md) 가 갖는다.

## 모듈이 갖는 것

Control Plane 이 기대는 Hermes 쪽 코드다. Hermes 에 설치하는 plugin 과 profile 의 설정 틀, 모델 provider 선언을 둔다.
이 저장소가 이것을 갖는 근거는 [ADR-041](../../docs/adr/ADR-041-hermes-에-설치하는-plugin-과-profile-틀은-이-저장소가-소유한다.md) 에 있다.

| plugin | 하는 일 | 두는 곳 | 읽는 프로세스 |
| --- | --- | --- | --- |
| `dashboard-profile-api` | 대시보드의 profile 관리와 도구 목록 경로를 `Authorization: Bearer` 로 연다 | Hermes 기본 루트의 `plugins/` | 대시보드 |
| `fos-ctx` | Control Plane MCP 호출 인자에 서명한 run 맥락 `_fos_ctx` 를 덮어쓰고, `skill_manage` 와 자식의 로컬 이미지 전달을 막고, 자식 session 을 등록하고, 플러그인을 설치한 profile 의 플러그인 도구 호출을 Control Plane 에 묻고, 바인딩 profile 의 플러그인 도구 결과를 `<external-data>` 로 감싼다 | Control Plane MCP 를 등록한 profile 과 플러그인을 설치한 profile 마다 | gateway |

## 디렉터리 배치

### 디렉터리 배치와 배포 순서

```
hermes/
  plugins/
    dashboard-profile-api/   대시보드 plugin
      connector/             플러그인을 다루는 하위 패키지
      tests/                 이 plugin 의 테스트, 도우미, fixture
    fos-ctx/                 profile plugin
      tests/                 이 plugin 의 테스트, 도우미, fixture
  profile-template/          새 profile 의 설정 틀. 안전한 도구 목록, Control Plane MCP 등록, fos-ctx 켜기
  judge-profile/             답 중 글 판정 전용 profile 의 설정 틀
  model-providers/           모델 provider 선언. 우리가 만든 provider 플러그인은 선언 폴더의 plugin/ 에 둔다
  tests/                     plugin 하나에 속하지 않는 것만. 설치 묶음과 profile 틀의 테스트, 두 plugin 이 함께 쓰는 도우미
    contract/                기대는 Hermes 지점의 선언을 Hermes 소스와 대조하는 테스트
    connectors/              저장소 플러그인 여럿에 걸친 계약의 테스트
    live/                    실제 gateway 로 도는 검사
```

기대는 Hermes 지점의 선언(`hermes/tests/hermes_contract.py`)은 배포 묶음과 로컬 스택, E2E 대역도 읽으므로 자리를 옮기면 셋을 함께 고친다.
테스트의 자리는 `test/repo/hermes-test-layout.test.ts` 가 본다.

`connectors/` 의 `Dockerfile`, `Dockerfile.dockerignore`, `core/bundle/package.ts`, `core/bundle/package.test.ts`는 [플러그인 만들기의 배포 묶음 계약](../../connectors/README.md#배포-묶음)을 따른다. 묶음 안 자리는 옮기기 전 그대로 `hermes/connectors/<id>/` 다. <!-- ref-ignore: 묶음 안 자리이고 저장소 경로가 아니다 -->
`backend/shared/src/main`, `backend/user/src/main`, `backend/core/src/main`, `backend/quality/src/main`, `backend/admin/src/main`, `backend/app/src/main`, `web/src`, `web/packages`, `hermes/plugins` 는 어느 서비스도 모른다. `test/repo/connector-neutral.test.ts` 가 본다.

**plugin 과 Control Plane 은 짝을 맞춰 배포한다.** 운영은 plugin 을 먼저 올리고 바로 Control Plane 을 올린다.
경로나 요청 모양을 바꾸면 양쪽을 함께 바꾸고 옛 것은 남기지 않는다. 두 배포 사이의 짧은 끊김은 받아들인다([rule-66](../../docs/code-rules/rule-66.md)).

## 새 파일을 둘 자리

1. 서비스 하나에만 쓰는 코드는 여기가 아니라 저장소 루트 `connectors/` 의 그 플러그인에 둔다. 아래 「범용 플러그인」 을 본다.
2. 대시보드가 읽는 코드는 `plugins/dashboard-profile-api/` 에, profile 의 gateway 가 읽는 코드는 `plugins/fos-ctx/` 에 둔다.
3. `dashboard-profile-api` 에서 플러그인을 다루는 새 모듈은 하위 패키지 `connector/` 에 둔다. 폴더마다의 경계는 아래 「plugin 안의 모듈 경계」 가 갖는다.
4. plugin 하나의 테스트는 그 plugin 의 `tests/` 에, 여럿에 걸친 테스트는 `hermes/tests/` 에 둔다.

### plugin 안의 모듈 경계

각 plugin 의 `__init__.py` 는 Hermes 가 부르는 `register` 와 기존 이름을 다시 내보낸다.
하위 모듈은 다른 기능 모듈을 직접 import 하며 패키지 `__init__.py` 의 이름을 import 하지 않는다.
파일마다 맡는 것은 이 문서에 적지 않는다. 그 파일의 머리말과 코드를 본다.

`dashboard-profile-api` 에서 플러그인을 다루는 모듈은 하위 패키지 `connector/` 에 두고, 아래에 적은 까닭으로 옮기지 않은 모듈은 이름이 `connector_` 로 시작한다.

| 폴더 | 경계 |
| --- | --- |
| `connector/declaration/` | 플러그인 선언의 칸을 읽고 검증한다. profile 의 파일을 쓰지 않는다 |
| `connector/binding/` | 플러그인을 profile 에 붙이는 설정과 파일을 만들고 비교한다 |
| `connector/guard/` | 보호 선언과 준비 결과를 검증한다. 서비스 이름을 모르며 실제 지원 제공자와 승인 경로가 없으면 금융을 숨긴다 |
| `connector/transport/` | 플러그인 MCP 서버에 붙는 연결과 그 진단을 맡는다 |

plugin 폴더 바로 아래에 두는 것은 둘이다.

- 실행기 `connector_launcher.py` 와 그것이 읽는 모듈. 실행기의 경로는 붙은 연결의 profile 설정에 저장된다.
- 바깥의 테스트와 기능 문서가 경로나 모듈 이름으로 읽는 모듈.

Hermes 를 import 하는지는 자리를 정하지 않는다. 계약 테스트(`hermes/tests/contract/`)가 하위 폴더까지 읽어 어디에 두어도 선언에 없는 이름을 잡는다. 전에 그 까닭으로 바로 아래에 둔 모듈은 남아 있지만, 새 모듈은 `connector/` 아래에 둔다.

플러그인 설치와 `policy_hook` 조회도 `fos-ctx` 의 하위 모듈까지 묶음과 비교한다.

### 범용 플러그인

저장소 루트의 `connectors/<플러그인 이름>/` 은 이 저장소가 유지보수하는 플러그인이다([이 저장소에 두는 플러그인 규칙](../../docs/features/connectors/connector/README.md#정한-규칙), 자리는 [ADR-20261201 / connectors-root](../../connectors/docs/adr/ADR-20261201-connectors-root.md)).
대시보드 plugin 이 읽는 plugin 디렉터리 모양 그대로이고, 배포한 묶음 루트에 그 디렉터리가 있으면 저절로 카탈로그에 나온다. 운영자 값이 필요한 플러그인만 환경 변수 목록에 적는다. 규칙은 [대시보드 plugin](../plugins/dashboard-profile-api/README.md) 의 「플러그인」 이 갖는다.
설치 묶음에는 들어가지 않는다.
노트북 실행기를 함께 갖는 커리어(`connectors/career/`)도 같은 자리에 있고 [커리어 플러그인 이전 설계](../../docs/features/connectors/connector/flow.md#커리어-플러그인-이전-설계)를 따른다.

만드는 방법과 공통 검사는 [플러그인 만들기](../../connectors/README.md) 가 갖는다.

## 의존 방향

- plugin 의 하위 모듈은 다른 기능 모듈을 직접 import 하고, 패키지 `__init__.py` 의 이름을 import 하지 않는다.
- Hermes 내부에 새로 기대면 계약 선언에 함께 더한다. 계약 테스트(`hermes/tests/contract/`)가 선언에 없는 이름을 잡는다([rule-63](../../docs/code-rules/rule-63.md)).
- `hermes/plugins` 는 어느 서비스도 모른다([rule-65](../../docs/code-rules/rule-65.md)).

## 이름 규칙

- 대시보드 plugin 폴더 바로 아래에 남은 플러그인 모듈은 이름이 `connector_` 로 시작한다.
- 테스트 파일은 `test_*.py` 다.
- 실행기 `connector_launcher.py` 는 옮기거나 이름을 바꾸지 않는다. 경로가 붙은 연결의 profile 설정에 저장된다.

<!-- 문서 양식: code-architecture -->
