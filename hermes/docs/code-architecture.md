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

## plugin 파일 안내

각 plugin 의 `__init__.py` 는 Hermes 가 부르는 `register` 와 기존 이름을 다시 내보낸다.
하위 모듈은 다른 기능 모듈을 직접 import 하며 패키지 `__init__.py` 의 이름을 import 하지 않는다.
아래 표는 어느 파일을 찾을지만 적는다. 모듈이 맡는 것은 그 파일의 머리말과 코드를 본다.

| plugin | 찾을 것 | 모듈 |
| --- | --- | --- |
| `dashboard-profile-api` | 인증 provider, 경로 표, 토큰 미들웨어 | `routes.py` |
| `dashboard-profile-api` | 응답과 본문 읽기, 원자적 쓰기 같은 공용 함수 | `common.py` |
| `dashboard-profile-api` | profile 생성과 삭제, 판정 profile, 자식 session provider | `profiles.py`, `judge_profile.py`, `session.py` |
| `dashboard-profile-api` | 실행 공간과 승인 설정, 이미지 서비스, 도구와 스킬 설정, env | `sandbox*.py`, `image_service.py`, `toolconfig.py`, `product_page_toolset.py`, `skill_list.py`, `env.py` |
| `dashboard-profile-api` | 모델 provider 선언과 구독 토큰, provider 등록 확인, gateway 기동 시각 | `model_provider*.py`, `provider_*.py`, `gateway_status.py` |
| `dashboard-profile-api` | 플러그인 선언 읽기와 검사, 카탈로그 | `connector_manifest*.py`, `connector_schema.py`, `connector_standard.py`, `connector_*_validation.py` 와 선언 칸 이름의 모듈 |
| `dashboard-profile-api` | 플러그인 설치와 떼기, 실행기, 소유 기록과 상태 | `connector_install.py`, `connector_binding*.py`, `connector_launch*.py`, `connector_state.py`, `connector_status.py` |
| `dashboard-profile-api` | 플러그인 도구 호출과 결과, 사건 감지 조회, 원격 MCP, OAuth, 연결 값 옮기기 | `connector_mcp.py`, `connector_run.py`, `connector_events.py`, `connector_remote*.py`, `connector_oauth*.py`, `connector_secrets.py` |
| `dashboard-profile-api` | 보호 선언과 준비, 본문 snapshot | `connector_guard*.py`, `connector_prepare.py`, `connector_snapshot*.py` |
| `fos-ctx` | 서명, 토큰 읽기, 루트 session 조회 | `context.py` |
| `fos-ctx` | hook 진입점, 도구 호출 막기와 정책 질의 | `hooks.py`, `tool_guard.py`, `approval_guard.py`, `connector_policy.py` |
| `fos-ctx` | 자식 session 등록과 끝 소식 | `subagent.py` |
| `fos-ctx` | 도구 실행 기록, 모델 호출 기록, 표준 출력 로그, provider 등록 확인 | `run_trace.py`, `model_calls.py`, `stdout_log.py`, `provider_check.py` |
| `fos-ctx` | 첨부와 그림, 찾은 링크와 상품 페이지, 화면 넘기기 | `attachment_inspect.py`, `image_*.py`, `generated_image.py`, `found_links.py`, `product_page*.py`, `handoff.py` |

보호 선언과 준비를 다루는 모듈은 서비스 이름을 모르며 실제 지원 제공자와 승인 경로가 없으면 금융을 숨긴다.

설치 묶음은 대시보드 plugin 과 profile plugin 의 모든 Python 모듈을 함께 담는다.
플러그인 설치와 `policy_hook` 조회도 `fos-ctx` 의 하위 모듈까지 묶음과 비교한다.

## 범용 플러그인

저장소 루트의 `connectors/<플러그인 이름>/` 은 이 저장소가 유지보수하는 플러그인이다([ADR-20261203 / general-purpose-plugins](adr/ADR-20261203-general-purpose-plugins.md), 자리는 [ADR-20261201 / connectors-root](../../docs/adr/ADR-20261201-connectors-root.md)).
대시보드 plugin 이 읽는 plugin 디렉터리 모양 그대로이고, 운영자가 [플러그인 운영 목록](../plugins/dashboard-profile-api/README.md#플러그인) 에 그 디렉터리를 올려야 카탈로그에 나온다.
설치 묶음에는 들어가지 않는다.

만드는 방법과 공통 검사는 [플러그인 만들기](../../connectors/README.md) 가 갖는다.

## 디렉터리 배치와 배포 순서

```
hermes/
  plugins/
    dashboard-profile-api/   대시보드 plugin. profile 만들기와 지우기, env, 도구와 스킬 설정, 플러그인
    fos-ctx/                 profile plugin. Control Plane MCP 호출에 _fos_ctx 서명을 붙이고, 바인딩 profile 과 옛 설치 profile 의 플러그인 도구 호출을 Control Plane 에 물어 막는다
  profile-template/
    config.yaml.template     새 profile 의 설정 틀. 안전한 도구 목록, Control Plane MCP 등록, fos-ctx 켜기
  judge-profile/             답 중 글 판정 전용 profile 의 설정 틀
  model-providers/           모델 provider 선언. 묶음에 그대로 들어간다
  bundle.sh                  설치 묶음을 만든다
  tests/                     Python unittest. Hermes 모듈은 가짜로 끼운다
```

플러그인은 이 모듈 밖, 저장소 루트의 `connectors/` 에 둔다. 범용 플러그인(`connectors/<플러그인 이름>/`)과 커리어처럼 별도 실행기와 운영 설정을 쓰는 서비스 전용 모듈(`connectors/career/`)이 함께 있다. 커리어는 [커리어 플러그인 이전 설계](../../docs/features/connectors/connector/flow.md#커리어-플러그인-이전-설계)를 따른다.
`connectors/` 루트의 `Dockerfile`, `Dockerfile.dockerignore`, `package.ts`, `package.test.ts`는 [플러그인 만들기의 배포 묶음 계약](../../connectors/README.md#배포-묶음)을 따른다. 묶음 안 자리는 옮기기 전 그대로 `hermes/connectors/<id>/` 다. <!-- ref-ignore: 묶음 안 자리이고 저장소 경로가 아니다 -->
`backend/core/src/main`, `backend/admin/src/main`, `backend/app/src/main`, `web/src`, `web/packages`, `hermes/plugins` 는 어느 서비스도 모른다. `test/repo/connector-neutral.test.ts` 가 본다.

**운영 값은 코드에 두지 않는다.** 설치 묶음을 만들 때와 프로세스의 환경 변수로 받는다.
묶음을 Hermes 에 넣고 대시보드를 다시 띄우는 것은 운영 저장소가 한다.
설치 묶음의 모양, 운영 값의 목록, 검사 방법은 [`hermes/README.md`](../README.md) 가 갖는다.

**plugin 은 한 배포 동안 옛 Control Plane 의 호출도 받는다.** 운영은 plugin 을 먼저 올리고 Control Plane 을 올린다.
경로나 요청 모양을 바꿀 때는 새 것을 더하고, 옛 것은 그다음 배포에서 뺀다.
예외로, 플러그인 선언(`assistant.json`)에 옛 Control Plane 이 모르는 보호 선언 칸을 더하는 배포는 대시보드 plugin, Control Plane, 플러그인 묶음 차례로 올린다. 옛 Control Plane 은 모르는 칸의 선언을 거절해 그 플러그인의 구매와 금융 준비가 닫히기 때문이다(구매 흐름 PR1 의 `execution_guard.navigation`, [구매 흐름 설계](../../docs/features/connectors/purchase-flow/design.md) "실패와 일관성").
옛 경로를 지우기만 하는 배포에서 옛 Control Plane 이 그 경로를 부르면 Control Plane 을 먼저 올린다. 새 Control Plane 은 지금 plugin 이 받는 요청만 보내므로 호출이 끊기지 않는다(사용자 비밀값 보관 PR3c 의 보관 파일 경로, [사용자 비밀값 보관 설계](../../docs/features/platform/user-secret-store/design.md) "PR3c 구현 개정").
