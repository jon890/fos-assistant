# ADR-041: Hermes 에 설치하는 plugin 과 profile 틀은 이 저장소에 둔다

- **status**: `accepted`

**Control Plane 이 기대는 Hermes 쪽 코드를 이 저장소의 `hermes/` 에 두고, 운영마다 다른 값은 설치할 때 받는다.**

## 왜

처음에는 에이전트 만들기, 스킬 게시, MCP 호출 서명을 맡는 plugin 이 비공개 저장소에 있었다. 이 공개 저장소만 받은 사람은 Hermes 와 연동할 수 없었다.

Control Plane 과 plugin 이 주고받는 모양을 하나 바꿀 때도 두 저장소의 PR 을 맞춰야 했다.

## 정한 것

- **이 저장소가 갖는 것**: 대시보드 plugin, MCP 호출에 서명하는 plugin(`fos-ctx`), 새 profile 의 설정 틀과 그 단위 검사다.
- **운영 저장소가 갖는 것**: 설치, 재시작, 실제 Hermes 를 상대로 하는 확인이다.
- **운영 값**: 주소, 경로, 토큰을 코드에 적지 않고 설치할 때 받는다.
- **설치 묶음**: `hermes/bundle.sh` 가 만든다. 운영은 배포할 Control Plane 과 같은 커밋의 묶음을 쓴다.
- **배포 순서**: plugin 을 먼저 올리고 Control Plane 을 올린다. 옛 경로는 새 경로를 만든 PR 에서 함께 지운다([rule-66](../code-rules/rule-66.md)).
- **커넥터 목록**: 묶음 루트의 경로 하나만 받고, 그 바로 아래 디렉터리를 대시보드 plugin 이 스스로 찾는다. 새 커넥터를 머지할 때마다 운영 값을 고치지 않기 위해서다(2026-12-24).
- **따로 적는 커넥터**: 다른 저장소의 커넥터와 운영자 값이 필요한 커넥터만 환경 변수에 적는다. 이름이 같으면 환경 변수가 이긴다.

## 고르지 않은 방법

- **비공개 저장소에 그대로 둔다**: 공개한 Control Plane 이 혼자 동작하지 못한다.
- **별도 공개 저장소를 둔다**: 이 plugin 을 쓰는 곳은 이 Control Plane 하나인데 두 저장소를 계속 맞춰야 한다.
- **설치 스크립트 전체를 옮긴다**: 운영마다 이름과 경로, 재시작 방법이 다르다.
- **배포마다 plugin 을 설치한다**: 설치는 대시보드를 다시 띄운다. `hermes/` 가 바뀐 배포에서만 설치한다.

## 감수하는 점

- plugin 과 Control Plane 을 짝으로 배포해야 한다. 한쪽만 올리면 서로의 경로가 맞지 않을 수 있다.
- 이 저장소의 CI 는 실제 Hermes 와 맞는지까지 보지 못한다. 그 확인은 운영 저장소가 한다.

---

- 날짜: 2026-10-01, 커넥터 목록은 2026-12-24 에 바꿨다
- 관련 문서: [`hermes/README.md`](../../hermes/README.md), [대시보드 plugin](../../hermes/plugins/dashboard-profile-api/README.md), [fos-ctx](../../hermes/plugins/fos-ctx/README.md)
