# hermes 모듈의 구조

이 저장소가 Hermes 에 설치하는 plugin 과 profile 틀을 어디에 두는지 갖는다. 플러그인은 저장소 루트 `connectors/` 에 있고, 이 문서는 대시보드 plugin 이 그것을 읽는 쪽을 적는다.
설치 묶음과 운영 값은 [`hermes/README.md`](../README.md), Hermes 의 동작은 [`hermes/docs/contract/INDEX.md`](contract/INDEX.md) 가 갖는다.

## 모듈이 갖는 것

Control Plane 이 기대는 Hermes 쪽 코드다. Hermes 에 설치하는 plugin 두 개와 새 profile 의 설정 틀을 둔다.
이 저장소가 이것을 갖는 근거는 [ADR-041](../../docs/adr/ADR-041-hermes-에-설치하는-plugin-과-profile-틀은-이-저장소가-소유한다.md) 에 있다.

| plugin | 하는 일 | 두는 곳 | 읽는 프로세스 |
| --- | --- | --- | --- |
| `dashboard-profile-api` | 대시보드의 profile 관리와 도구 목록 경로를 `Authorization: Bearer` 로 연다 | Hermes 기본 루트의 `plugins/` | 대시보드 |
| `fos-ctx` | Control Plane MCP 호출 인자에 서명한 run 맥락 `_fos_ctx` 를 덮어쓰고, `skill_manage` 와 자식의 로컬 이미지 전달을 막고, 자식 session 을 등록하고, 플러그인을 설치한 profile 의 플러그인 도구 호출을 Control Plane 에 묻고, 바인딩 profile 의 플러그인 도구 결과를 `<external-data>` 로 감싼다 | Control Plane MCP 를 등록한 profile 과 플러그인을 설치한 profile 마다 | gateway |

## plugin 파일 안내

각 plugin 의 `__init__.py` 는 Hermes 가 부르는 `register` 와 기존 이름을 다시 내보낸다.
하위 모듈은 다른 기능 모듈을 직접 import 하며 패키지 `__init__.py` 를 import 하지 않는다.

| plugin | 모듈 | 맡는 것 |
| --- | --- | --- |
| `dashboard-profile-api` | `common.py` | 응답, 본문 읽기, profile 이름, 원자적 쓰기, 공용 표식 |
| `dashboard-profile-api` | `profiles.py`, `judge_profile.py`, `session.py` | profile 생성과 삭제, 스킬 검사, 모델 기본값과 판단 준비 검사, 판정 profile 틀, 자식 session provider |
| `dashboard-profile-api` | `sandbox.py`, `sandbox_paths.py`, `sandbox_connector_mount.py`, `sandbox_approvals.py`, `image_service.py`, `toolconfig.py`, `env.py` | 실행 공간과 첨부 디렉터리, 실행 공간 정책의 경로 검사, 실행 공간과 함께 쓰는 승인 설정, **그림 만들기**와 함께 넣는 이미지 서비스 설정, 도구와 스킬 경로 설정, env 검사 |
| `dashboard-profile-api` | `connector_schema.py`, `connector_policy.py`, `connector_skills.py`, `connector_appearance.py`, `connector_description.py` | manifest 형식 규칙, 입력 칸과 도구 정책·오류 계약, 스킬 읽기, 아이콘과 링크·도구 설명 검사 |
| `dashboard-profile-api` | `connector_manifest.py`, `connector_vault.py` | manifest 읽기와 카탈로그, 옛 보관 파일 디렉터리에 남은 파일 세기와 이름으로 지우기, 칸 값 검사 |
| `dashboard-profile-api` | `connector_launch.py`, `connector_launcher.py`, `connector_binding_migration.py` | 로컬 플러그인의 중계 정의, 실행기 스크립트, 붙은 바인딩의 중계 정의를 맞추는 기동 이관 |
| `dashboard-profile-api` | `connector_state.py`, `connector_status.py` | 소유 기록과 도구 이름 대응, 스킬과 정책 hook 상태 확인 |
| `dashboard-profile-api` | `connector_isolated.py`, `connector_binding.py`, `connector_install.py` | 옛 설치, 바인딩 설치, 요청 처리와 probe |
| `dashboard-profile-api` | `connector_mcp.py`, `connector_run.py` | MCP 호출과 결과 해석, call·execute 요청과 공유 동시 호출 한도 |
| `dashboard-profile-api` | `connector_output.py`, `connector_owner_env.py` | 바인딩마다 만드는 플러그인 출력 디렉터리, 주인 env 검증 |
| `dashboard-profile-api` | `connector_guard.py`, `connector_guard_validation.py`, `connector_prepare.py` | 보호 선언과 바인딩 지원 응답 검증, 원문, SDK 인자와 준비 결과 대조, 준비 도구만 호출하고 실행 자식의 일회성 환경 구성 |
| `dashboard-profile-api` | `routes.py` | 인증 provider, 경로 표, 토큰 미들웨어 |
| `fos-ctx` | `context.py` | 서명, 토큰 읽기, 루트 session 조회, 호출 문맥 |
| `fos-ctx` | `connector_policy.py` | 이름 대응 파일, 정책 질의, 서버 선택 |
| `fos-ctx` | `subagent.py`, `hooks.py` | 자식 session 등록, hook 진입점, 이미지 검사와 외부 데이터 감싸기 |

보호 선언과 준비를 다루는 세 모듈은 서비스 이름을 모르며 실제 지원 제공자와 승인 경로가 없으면 금융을 숨긴다.

설치 묶음은 대시보드 plugin 과 profile plugin 의 모든 Python 모듈을 함께 담는다.
플러그인 설치와 `policy_hook` 조회도 `fos-ctx` 의 하위 모듈까지 묶음과 비교한다.

## 범용 플러그인

저장소 루트의 `connectors/<플러그인 이름>/` 은 이 저장소가 유지보수하는 플러그인이다([ADR-20261203 / general-purpose-plugins](adr/ADR-20261203-general-purpose-plugins.md), 자리는 [ADR-20261201 / connectors-root](../../docs/adr/ADR-20261201-connectors-root.md)).
대시보드 plugin 이 읽는 plugin 디렉터리 모양 그대로이고, 운영자가 아래 「플러그인」 의 운영 목록에 그 디렉터리를 올려야 카탈로그에 나온다.
설치 묶음에는 들어가지 않는다.

만드는 방법과 공통 검사는 [플러그인 만들기](../../connectors/README.md) 가 갖는다.

## 디렉터리 배치와 배포 순서

Control Plane 이 기대는 Hermes 쪽 코드는 이 저장소가 갖는다.
근거는 [ADR-041](../../docs/adr/ADR-041-hermes-에-설치하는-plugin-과-profile-틀은-이-저장소가-소유한다.md) 에 있다.

```
hermes/
  plugins/
    dashboard-profile-api/   대시보드 plugin. profile 만들기와 지우기, env, 도구와 스킬 설정, 플러그인
    fos-ctx/                 profile plugin. Control Plane MCP 호출에 _fos_ctx 서명을 붙이고, 바인딩 profile 과 옛 설치 profile 의 플러그인 도구 호출을 Control Plane 에 물어 막는다
  skill-packages/            화면의 스킬 묶음 올리기로 넣는 스킬 원본. Hermes 에 설치하지 않는다
  profile-template/
    config.yaml.template     새 profile 의 설정 틀. 안전한 도구 목록, Control Plane MCP 등록, fos-ctx 켜기
  bundle.sh                  설치 묶음을 만든다
  tests/                     Python unittest. Hermes 모듈은 가짜로 끼운다
```

플러그인은 이 모듈 밖, 저장소 루트의 `connectors/` 에 둔다. 범용 플러그인(`connectors/<플러그인 이름>/`)과 커리어처럼 별도 실행기와 운영 설정을 쓰는 서비스 전용 모듈(`connectors/career/`)이 함께 있다. 커리어는 [커리어 플러그인 이전 설계](../../docs/features/connectors/connector/flow.md#커리어-플러그인-이전-설계)를 따른다.
`connectors/` 루트의 `Dockerfile`, `Dockerfile.dockerignore`, `package.ts`, `package.test.ts`는 [플러그인 만들기의 배포 묶음 계약](../../connectors/README.md#배포-묶음)을 따른다. 묶음 안 자리는 옮기기 전 그대로 `hermes/connectors/<id>/` 다. <!-- ref-ignore: 묶음 안 자리이고 저장소 경로가 아니다 -->
`backend/core/src/main`, `backend/admin/src/main`, `backend/app/src/main`, `web/src`, `hermes/plugins` 는 어느 서비스도 모른다. `test/repo/connector-neutral.test.ts` 가 본다.

**운영 값은 코드에 두지 않는다.** 설치 묶음을 만들 때와 프로세스의 환경 변수로 받는다.
묶음을 Hermes 에 넣고 대시보드를 다시 띄우는 것은 운영 저장소가 한다.
설치 묶음의 모양, 운영 값의 목록, 검사 방법은 [`hermes/README.md`](../README.md) 가 갖는다.

**plugin 은 한 배포 동안 옛 Control Plane 의 호출도 받는다.** 운영은 plugin 을 먼저 올리고 Control Plane 을 올린다.
경로나 요청 모양을 바꿀 때는 새 것을 더하고, 옛 것은 그다음 배포에서 뺀다.
예외로, 플러그인 선언(`assistant.json`)에 옛 Control Plane 이 모르는 보호 선언 칸을 더하는 배포는 대시보드 plugin, Control Plane, 플러그인 묶음 차례로 올린다. 옛 Control Plane 은 모르는 칸의 선언을 거절해 그 플러그인의 구매와 금융 준비가 닫히기 때문이다(구매 흐름 PR1 의 `execution_guard.navigation`, [구매 흐름 설계](../../docs/features/connectors/purchase-flow/design.md) "실패와 일관성").
옛 경로를 지우기만 하는 배포에서 옛 Control Plane 이 그 경로를 부르면 Control Plane 을 먼저 올린다. 새 Control Plane 은 지금 plugin 이 받는 요청만 보내므로 호출이 끊기지 않는다(사용자 비밀값 보관 PR3c 의 보관 파일 경로, [사용자 비밀값 보관 설계](../../docs/features/platform/user-secret-store/design.md) "PR3c 구현 개정").
