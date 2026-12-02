# 플러그인 버전과 바뀐 점

상태: 구현됨

플러그인마다 버전과 바뀐 점을 두고 "외부 서비스 연결" 화면에 보이는 기능이다. 합의한 요구와 결정은 [스펙](spec.md)이, 구조는 [설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `docs/features/connectors/plugin-version/spec.md`

## 요구

### 화면

모든 사용자가 같은 버전과 바뀐 점을 본다. 역할로 나뉘지 않는다.

| 자리 | 보이는 것 |
| --- | --- |
| "외부 서비스 연결" 목록의 카드 | "자세히" 를 펼치면 맨 위에 "버전 0.2.0". 도구도 링크도 없는 카드는 버전이 있으면 "자세히" 가 생긴다 |
| 플러그인 하나의 연결 화면 머리 | 펼치지 않아도 이름과 설명 아래에 "버전 0.2.0" |
| 플러그인 하나의 연결 화면 "바뀐 점" 절 | 최근 3개 버전을 새것부터. 항목마다 `0.2.0 · 2026. 12. 2.` 꼴의 머리와 바뀐 점 목록. 글자는 서식 없이 그대로 보인다. 기록 주소가 있으면 절 아래 "전체 기록" 링크가 새 탭으로 열린다 |

그리지 않는 경우는 이렇다.

- 버전이 없거나 꼴이 틀리면 버전 줄과 "바뀐 점" 절이 모두 없다
- 버전은 있는데 `CHANGELOG.md` 가 없거나 꼴에 맞지 않으면 "바뀐 점" 절만 없다
- 기록 주소가 없거나 https 링크가 아니면 "전체 기록" 링크만 없다
- 운영 목록에서 빠져 쓸 수 없는 연결은 버전과 바뀐 점이 없다

어느 경우든 연결, 붙이기, 도구 호출은 그대로 된다.

### 값이 오는 길

| 자리 | 하는 일 |
| --- | --- |
| 플러그인 폴더 | 정의 파일의 `version`, `CHANGELOG.md`, `assistant.json` 의 `changelog_url`. 꼴은 [플러그인 만들기](../../../../hermes/connectors/README.md) 의 "버전과 바뀐 점" 이 갖는다 |
| 대시보드 plugin | `connector_release.py` 가 운영에 설치된 파일을 읽어 카탈로그의 `version`, `changes`, `changelog_url` 로 낸다. 값이 있을 때만 넣는다 |
| Control Plane | `ConnectorReleases` 가 같은 규칙으로 다시 검사해 `/api/v1/connectors` 의 `version`, `changes`, `changelogUrl` 로 낸다. 저장하지 않는다 |
| 웹 | `connection-release.ts` 가 타입과 개수만 확인해 옮기고, `connector-changes.tsx` 와 카드, 머리가 그린다 |

### 버전 올림 검사

저장소 플러그인은 PR 이 설치되는 파일을 바꾸면 버전을 올려야 한다. `scripts/checks/check-plugin-versions.ts` 가 PR CI 와 `check-local.ts --fast` 에서 base 와 비교하고, `hermes/tests/test_plugin_versions.py` 가 버전 꼴과 변경 기록, 기록 주소를 본다. 대상 파일과 예외는 [플러그인 만들기](../../../../hermes/connectors/README.md) 의 "버전과 바뀐 점" 이 갖는다.
