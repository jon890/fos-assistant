# Hermes 의 동작 계약

이 저장소가 사용하는 Hermes 기능과 실제 동작을 정리한다.
기준 버전은 `hermes/tests/hermes_contract.py`의 `HERMES_VERSION`에서 확인한다. 문서는 기준 버전의 지금 동작을 적는다. 이전 버전의 설명은 지금 남아 있는 코드의 까닭일 때만 남기고, 측정값은 잰 버전과 날짜를 함께 적는다.
Hermes 내부 지점에 새로 기대면 같은 커밋에서 `hermes_contract.py` 에 선언한다.
우리 plugin 의 계약은 [`hermes/plugins/fos-ctx/README.md`](../../plugins/fos-ctx/README.md) 와 [`hermes/plugins/dashboard-profile-api/README.md`](../../plugins/dashboard-profile-api/README.md) 가 갖는다.

새 내용은 아래 표에서 관련 주제의 파일을 찾아 절로 추가한다.

| 파일 | 갖는 것 | 이럴 때 본다 |
| --- | --- | --- |
| [extension-points.md](extension-points.md) | plugin 도구의 이미지 결과, profile 격리, API server, plugin hook, gateway 감독 | Hermes 의 확장 방법을 고르거나 profile 의 격리 범위를 확인할 때 |
| [profile-provisioning.md](profile-provisioning.md) | profile 을 대시보드 HTTP 로 만드는 길, `API_SERVER_KEY` 와 공유 listener, 대시보드 plugin 경로 | 사용자나 역할 profile 을 만드는 코드를 고칠 때 |
| [runs-api.md](runs-api.md) | `/v1/runs` 의 요청과 조회, steer, 사진과 모델 선택, 실행 이벤트 모양, session 삭제, 진단 파일 | 실행을 보내고 결과와 이벤트를 읽는 코드나 가짜 Hermes 를 고칠 때 |
| [concurrency.md](concurrency.md) | profile 접두, 공유 listener 의 경계, 동시 실행 한도와 thread pool | 동시 실행 한도나 listener 설정을 바꿀 때 |
| [delegation.md](delegation.md) | 내장 delegation 의 자식 실행, 결과와 토큰 보완, 제한 시간, 취소 | 하위 에이전트와 위임 결과, 사용량 합계를 다룰 때 |
| [tool-hooks.md](tool-hooks.md) | 관찰 도구 연결, 도구 호출 hook, MCP 도구 등록 이름과 결과 모양, MCP 서버 정지, 내장 승인 | fos-ctx 의 hook 이나 도구 승인, 도구 실패 처리를 고칠 때 |
| [mcp-connectors.md](mcp-connectors.md) | 플러그인 MCP 서버에 값을 넘기는 길, 원격 MCP 서버의 헤더, 카탈로그 응답, 토스증권 REST 호출 한도 | 플러그인을 설치하거나 연결 값을 넘기는 길을 고칠 때 |
| [sandbox.md](sandbox.md) | 셸과 파일 도구가 도는 Docker 실행 공간, 컨테이너와 네트워크, 측정 결과 | 실행 공간 정책이나 그 안에서 도는 도구를 바꿀 때 |
| [skills.md](skills.md) | 스킬을 profile 에 붙이는 방법, 스킬 커맨드와 API server | 스킬을 올리거나 스킬 커맨드를 고칠 때 |
| [settings-api.md](settings-api.md) | 도구와 스킬, 승인 설정을 HTTP 로 쓰는 길, 적용 시점, toolset 과 웹 도구 | 에이전트의 도구 설정을 쓰는 코드를 고칠 때 |
| [upgrade.md](upgrade.md) | Hermes 와 provider 를 바꾸는 순서와 확인 목록, 대시보드 plugin 이 기대는 내부 지점 | Hermes 나 provider 를 올리거나 바꿀 때 |
