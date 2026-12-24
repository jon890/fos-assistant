## ADR-20261201 / connectors-root: 플러그인은 모두 저장소 루트 `connectors/` 에 두고, 배포 묶음 안의 자리는 바꾸지 않는다

- **status**: `accepted`
- Date: 2026-12-01
- **decision-type**: `architecture`
- **areas**: `connector`, `docs`
- **현재 규칙의 원본**: [`connectors/README.md`](../../connectors/README.md) 의 「디렉터리」 와 「배포 묶음」, [`docs/code-architecture.md`](../code-architecture.md) 의 「Control Plane 과 플러그인이 맡는 것」
- [ADR-064](../../hermes/docs/adr/archive/ADR-064-범용-커넥터는-이-저장소의-hermes-connectors-에-두고-저장소가-유지보수한다.md) 가 정한 범용 플러그인의 자리 `hermes/connectors/` 를 옮겼다. 범용 플러그인의 유지보수 기준은 [ADR-20261203 / general-purpose-plugins](../../hermes/docs/adr/ADR-20261203-general-purpose-plugins.md) 에 있다.
- [ADR-20261009 / docs-per-module](ADR-20261009-docs-per-module.md) 의 모듈에 `connectors/` 를 더한다. 이 모듈은 `docs/` 를 두지 않는다.
- 개정 2026-12-03: 플러그인 하나에만 속한 ADR 은 그 플러그인의 `docs/adr/` 에 둔다(사용자 결정 2026-12-03). 플러그인 root 의 `docs/` 는 설치 묶음과 버전 올림 검사에서 뺀다. "대안 기각" 의 `docs/` 를 두지 않는다는 줄은 ADR 밖의 개발 문서에만 그대로 남는다. 둘 곳은 [`docs/adr/INDEX.md`](INDEX.md) 의 "둘 곳" 이 갖는다.
- 개정 2026-12-24: 쓰지 않던 스킬 묶음 원본(`hermes/skill-packages/`)을 지웠다. 아래 표의 "`hermes/` 에 남는 것" 에 적힌 스킬 묶음 원본은 옛 기록이다.

### 결정

**범용 플러그인과 서비스 전용 모듈을 모두 저장소 루트 `connectors/` 에 둔다**(사용자 결정 2026-12-01).

| 항목 | 정한 것 |
| --- | --- |
| 원칙 | Control Plane 은 에이전트를 쓰고 관리하는 공통 장치만 갖고, 서비스마다의 구체적인 기능은 플러그인에 드러난다. 플러그인은 한 자리에 모은다 |
| 범용 플러그인 | `connectors/<id>/`. 디렉터리 이름이 `assistant.json` 의 `id` 다 |
| 서비스 전용 모듈 | `connectors/career/` 처럼 설치 단위 `plugin/` 과 노트북 실행기 소스를 함께 둔다. 바로 아래 플러그인을 도는 검사는 이 모듈을 뺀다 |
| 묶음 빌더 | `connectors/package.ts`, `connectors/Dockerfile`, `connectors/Dockerfile.dockerignore` |
| 묶음 안 자리 | 옮기기 전 그대로 `hermes/connectors/<id>/` 다. `package.ts` 의 `BUNDLE_DIR` 이 갖는다 |
| `hermes/` 에 남는 것 | Hermes 에 설치하는 plugin(`fos-ctx`, `dashboard-profile-api`), profile 틀, runtime addon, 스킬 묶음 원본, 설치 묶음 스크립트, 문서, 테스트 |
| 모듈 지침 | `connectors/AGENTS.md` 가 플러그인을 고칠 때의 입구다. 형식과 계약은 `connectors/README.md` 가 갖는다 |

### 맥락

플러그인 선언 `assistant.json` 은 Hermes 의 대시보드 plugin 만이 아니라 Control Plane 과 웹도 읽는다. Control Plane 은 카탈로그를 다시 검사하고, 웹은 아이콘과 링크를 그린다.
그런데 범용 플러그인 넷은 `hermes/connectors/` 에, 커리어만 루트 `connectors/career/` 에 있었다. 커리어는 노트북 실행기도 가진 서비스 전용 모듈이라 Hermes 모듈 안에 두지 않았다.
같은 종류의 코드가 두 자리에 나뉘어, 묶음 빌더는 바깥 플러그인 목록을 따로 두었고 문서와 검사도 두 자리를 따로 적었다.

사용자는 Control Plane 이 에이전트를 쓰고 관리하는 공통 장치만 갖고, 서비스마다의 기능은 플러그인에 드러나야 한다고 정했다. 로그인도 대화 안에서 Control Plane 이 맡고, 플러그인은 그 사이트를 더 잘 쓰는 방법만 갖는다.
그러면 플러그인은 Hermes 의 부속이 아니라 Control Plane, 웹, Hermes 와 나란한 모듈이다.

### 대안 기각

- **`hermes/connectors/` 에 두고 커리어도 그 안으로 옮긴다**: 커리어의 노트북 실행기와 사용량 수집기는 Hermes 와 상관없다. 플러그인을 Hermes 의 부속으로 읽게 하는 배치가 남는다.
- **묶음 안 자리도 `connectors/<id>/` 로 바꾼다**: 운영 배포가 묶음 안 자리를 읽어 Hermes 에 설치한다. 운영 저장소와 함께 바꾸어야 하고, 얻는 것은 이름이 맞는 것뿐이다. 자리를 바꿀 까닭이 생기면 manifest 의 `format` 을 올리고 운영과 함께 옮긴다.
- **`connectors/` 에 모듈 `docs/` 를 둔다**: 플러그인 하나의 개발 내용은 이미 `docs/features/<id>-connector.md` 가 갖고, 형식과 계약은 코드 옆 `README.md` 가 갖는다. 같은 내용이 두 곳에 생긴다.

### 결과

- 얻는 것: 플러그인을 고치는 사람이 한 자리만 본다. 묶음 빌더가 바깥 플러그인을 따로 다루지 않고 모듈 안 플러그인만 적는다.
- 감당할 것:
  - 운영 배포가 묶음 Dockerfile 과 묶음 빌더를 저장소 경로로 부르면 그 경로를 새 자리로 바꾸어야 한다.
  - 플러그인 README 주소 `readme_url` 을 새 경로로 바꾸었다. 보호 선언이 있는 플러그인(증권, 쇼핑)은 선언 전체의 해시가 바뀐다. 배포 뒤 그 바인딩은 새 해시로 보호 확인을 다시 거치고, 열려 있던 금융과 결제 승인은 무효가 되어 다시 받는다([플러그인 도구 정책](../features/connectors/connector-policy/flow.md) 의 "표시 메타데이터와 보호 해시").
  - ADR 본문의 옛 경로 `hermes/connectors/` 는 그 시점의 사실이라 그대로 둔다. 링크만 새 자리로 고쳤다.
  - 옮기는 동안 다른 브랜치가 옛 자리에 파일을 더해 충돌이 되풀이됐다. 옛 자리에 추적 파일이 다시 생기면 [`test/repo/connector-location.test.ts`](../../test/repo/connector-location.test.ts) 가 실패한다(2026-12-02 추가).
