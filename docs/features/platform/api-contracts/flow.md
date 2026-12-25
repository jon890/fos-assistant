# Control Plane API 계약의 흐름

API 를 바꾸는 사람이 `contracts/` 의 OpenAPI 스펙과 변경 조각을 고친 때부터, 백엔드 테스트가 코드와 응답을 대조하고 웹이 생성 타입을 쓰며, main 에서 계약 버전이 올라갈 때까지의 흐름이다.

대조: 2026-12-11 (main 4954ee7ee)

기능의 핵심과 처음 볼 곳은 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  edit[API 를 바꾸는 PR 이 계약과 contracts/changes 조각을 고친다]:::cp
  lint[CI 가 Redocly lint 를 경고까지 실패로 돌리고 변경 조각을 검사한다]:::cp
  paths[백엔드 테스트가 경로, 메서드, 오류 code 를 코드와 대조한다]:::cp
  mock[영역별 MockMvc 응답을 계약 스키마와 대조한다]:::cp
  types[웹이 개발 서버, 빌드, 테스트 전에 계약 타입을 만든다]:::web
  use[웹 라우트와 JSON, SSE 를 읽는 코드가 생성 타입을 쓴다]:::web
  main[PR 이 main 에 머지된다]:::cp
  version[version-contract workflow 가 버전 PR 을 열거나 고친다]:::cp
  automerge[version-automerge workflow 가 CI 를 통과한 버전 PR 을 확인하고 머지한다]:::cp

  edit --> lint
  edit --> paths
  edit --> mock
  edit --> types --> use
  lint --> main
  paths --> main
  mock --> main
  main --> version --> automerge

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
```

색은 층이다. 파랑은 웹, 초록은 Control Plane 과 그 계약을 지키는 CI 검사다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 계약과 변경 조각 고치기, lint | Control Plane, CI | [지금 동작](#지금-동작) |
| 백엔드 대조 테스트 | Control Plane | [지금 동작](#지금-동작) |
| 웹 생성 타입 | 웹 | [지금 동작](#지금-동작) |
| 계약 버전 올리기 | CI | [지금 동작](#지금-동작) |

## 멈춤과 실패

- 필수 필드가 빠지거나 타입과 null 허용이 계약과 다르면 대조 테스트가 실패한다. 계약에 없는 필드는 경고로 남긴다.
- App 토큰이 없으면 버전 workflow 가 실패하고 변경 조각은 main 에 남는다.
- 버전 PR 에 사람의 커밋이나 조각을 반영한 결과 밖의 변경이 있으면 자동으로 머지하지 않고 까닭을 PR 댓글로 남긴다.

## 지금 동작

- 계약이 `contracts/control-plane/<영역>/<도메인>.yaml` 에 있고, 파일 자리와 다른 도메인을 가리키는 `$ref` 는 저장소 테스트(`test/repo/contract-files.test.ts`)가 막는다.
- 백엔드 테스트(`ContractPathsTest`, `ErrorCodeContractTest`)가 경로와 메서드, 오류 code 목록을 코드와 대조한다.
- CI 의 `quality` 잡이 Redocly lint 를 경고까지 실패로 돌리고, `unit` 잡이 변경 조각을 검사한다(`scripts/contracts/changes.ts check`).
- main 에 `contracts/changes/` 조각이 들어오면 `version-contract` workflow 가 버전 PR 을 열거나 고친다. App 토큰이 없으면 workflow 가 실패하고 조각은 main 에 남는다.
- 버전 PR 이 CI 를 통과하면 `version-automerge` workflow 가 변경이 조각을 반영한 결과와 같은지 확인하고 머지한다.
- 서버는 API 문서와 Swagger UI 를 내지 않는다.
- 기억, 브라우저, 플랫폼, 에이전트, 먼저 살펴보기 API 는 MockMvc 로 받은 응답을 계약과 대조한다. 필수 필드가 빠지거나 타입과 null 허용이 다르면 실패하고, 계약에 없는 필드는 경고로 남긴다. 브라우저 화면의 SSE 는 이벤트 이름으로, 알림 SSE 는 본문의 `type` 으로 스키마를 고른다.
- 웹은 개발 서버, 빌드, 타입 검사, Node 테스트 전에 계약 타입을 공용 웹 패키지에 만든다. 앱으로 가져오는 기존 경로에서도 같은 타입을 쓴다.
- 기억, 브라우저, 플랫폼, 에이전트, 먼저 살펴보기 API 를 중계하는 웹 라우트와 JSON 및 SSE 를 읽는 코드가 생성 타입을 쓴다.
- 관리자 경로와 관리자 계약에 속한 AI 구독 및 사용량 경로는 컨트롤러와 HTTP 통합 테스트에서 응답을 대조한다. 웹은 생성 타입을 쓰며, 작업 지식 파일과 제안 중계는 충돌 응답의 상세 정보가 담긴 본문을 그대로 전달한다.
- 현재 모델 단계 값은 공용 스키마에서 가져온다. 사용량과 실행 기록에 저장된 단계 이름은 과거 이름도 표시할 수 있도록 문자열로 둔다.
- 대화 영역은 대화와 메시지 경로, 작업 경로(맡긴 일, 일, 연결 넘기기와 로그인 카드, 글 초안, 보관함, 끝난 일, 사용 사례, 맡길 일 목록) 모두 MockMvc 와 HTTP 통합 테스트에서 응답을 대조한다. 대화 SSE 는 본문의 `type` 으로 스키마를 고른다. 웹 라우트는 생성 타입으로 응답을 받고, 모양을 좁혀 읽는 화면 타입은 계약의 칸이 모두 있는지 타입 검사가 본다.
- 플러그인 연결 영역(연결, 단추 연결, 전문 에이전트, 승인 요청, 상시 허락, 플러그인 목록, 상품 카드)도 MockMvc 와 HTTP 통합 테스트에서 응답을 대조하고, 상태 값 칸의 enum 은 Java enum 과 값 집합을 대조한다. 웹 라우트는 계약 경로로 부르고 화면 타입은 계약의 칸이 모두 있는지 타입 검사가 본다.
- 개인 작업 지식(목록, 이력, 수정, 삭제, 정리, 공용 제안)도 HTTP 통합 테스트에서 응답을 대조하고, 정리 까닭과 정리 동작의 enum 은 Java enum 과 값 집합을 대조한다. 웹 라우트와 작업 지식 화면은 계약 경로와 생성 타입을 쓴다.
- Control Plane 밖(Hermes 플러그인, 커넥터 실행기, 운영 배포)이 부르는 `/internal` 경로 가운데 정형 응답을 내는 경로도 HTTP 통합 테스트와 MockMvc 에서 응답을 대조한다. 인증 필터가 본문 없이 낸 401 도 계약에 적혀 있다. 본문을 그대로 넘기는 브라우저 중계와 플러그인 중계는 본문을 `{}` 로 두고 대조하지 않는다. 배포 받지 않기 상태와 값 받기 거절 까닭의 enum 은 Java 값과 값 집합을 대조한다.
- 모든 영역의 응답 검사가 붙었고, 2단계로 옮긴 응답은 계약에서 만든 Java record 를 쓴다. 3단계(컨트롤러 인터페이스)는 선택이고 아직 정하지 않았다.
