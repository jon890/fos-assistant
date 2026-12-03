## ADR-20261202 / connector-secrets: 사용자 연결 값은 주인의 데이터 key 로 데이터베이스에 두고, 주인의 실행 중 도구 호출에만 내준다

- **status**: `accepted`
- **개정(2026-12-03)**: 연결 값을 내주기 전에 작업 기록 한 줄을 남기고, 남기지 못하면 내주지 않는다([ADR-20261203 / work-log](ADR-20261203-work-log.md), 아직 구현하지 않았다).
- Date: 2026-12-02
- **decision-type**: `architecture`
- **areas**: `security, data`
- **현재 규칙의 원본**: [`docs/code-architecture.md`](../code-architecture.md) 의 "비밀값을 두는 곳", "플러그인 비밀값을 두는 곳", "경계 없음", 설계 [`user-secret-store/design.md`](../features/platform/user-secret-store/design.md) 의 "값 보관", "값 표식", "실행기", "PR2 단추 연결", "PR3 원격 중계", "PR3c 구현 개정". 결정 전체를 구현했다(2026-12-04). 대시보드에는 보관 파일과 OAuth 파일을 읽거나 푸는 코드가 없다
- 스펙 [`user-secret-store/spec.md`](../features/platform/user-secret-store/spec.md) 의 DECISION1, DECISION2, DECISION8, DECISION12, DECISION13, DECISION17, DECISION23 과 설계 DECISION1, DECISION2, DECISION4, DECISION9, DECISION10, DECISION11 을 옮긴다.

### 결정

**플러그인 연결 값(칸 값, 단추 연결의 refresh token, 원격 플러그인 값)의 원본은 `connector_connection` 의 암호문 칸 하나다. 주인의 데이터 key 로 감싸고, Hermes 쪽 파일에는 원문도 암호문도 두지 않는다.**
**플러그인은 값 없이 뜨고 값 없이 도구 목록을 낸다. 값은 도구 판정이 허용한 그 연결 주인의 도구 호출 하나에만, 일회용 표식을 거쳐 Control Plane 이 내준다. Control Plane 이 실행 밖에서 직접 부르는 호출에는 Control Plane 이 요청에 값을 넣는다.**

| 무엇 | 정한 것 |
| --- | --- |
| 자리 | 연결 줄의 암호문 칸과 key 번호 칸. AAD 는 줄, 칸, 주인이다. 새 테이블은 없다 |
| key 를 쓸 수 없을 때 | 연결 저장을 거절한다. 원문으로 두는 길은 없다 |
| 도구 호출 | 판정 허용 답에 5분짜리 일회용 표식을 주고 fos-ctx 가 인자로 넣는다. 실행기가 그 표식으로 값을 받는다. 받을 때 판정과 같은 요청자 판정을 다시 하고, 하위 에이전트 session 은 끝나기 전에만 받는다 |
| 플러그인 프로세스 | 실행기가 stdio MCP 중계로 남아 값 없이 자식을 띄우고, 값을 받으면 그 값으로 다시 띄운다. 플러그인 코드는 바꾸지 않는다 |
| 실행 밖 호출 | 확인, 선택지, 사건 감지, 브리핑 줄, 스냅샷, 승인한 호출, 금융 준비는 Control Plane 이 요청 본문에 값을 넣는다 |
| 단추 연결 | 제공자 호출은 대시보드 plugin 에 두고, refresh token 은 Control Plane 이 갖고 요청마다 넘긴다. 토큰 통로의 연결 고정 주소는 값 받기 직후 잠깐만 열고, 실행 밖 호출은 요청마다 짧게 사는 주소를 쓴다 |
| 원격 플러그인 | Control Plane 중계로 붙고 도구 호출에만 값을 넣는다. 값 없는 목록 요청을 원격 서버가 거절하면 마지막 확인에서 받은 목록으로 답한다. profile `.env` 에 사본을 두지 않는다 |
| Hermes 쪽에 남는 비밀값 | Hermes core 가 직접 읽는 profile API key, Control Plane MCP 토큰, AI 로그인의 사본뿐이다 |
| 옛 파일 | 배포 때 옮겨 풀어 대조한 뒤 바로 지운다. 이전 이미지로 되돌리면 연결을 다시 등록한다 |

### 맥락

2026-12-02 실측에서 Hermes 실행 계정 하나가 모든 사용자의 profile 환경 파일, 연결 보관 파일, 그 보관 파일을 푸는 key 를 함께 읽었다. 플러그인 하나의 코드나 의존 패키지가 뚫리면 모든 사용자의 플러그인 토큰이 읽힌다([`code-architecture.md`](../code-architecture.md) 의 "경계 없음" 1번).
[ADR-20261103 / connector-vault-key](../../hermes/docs/adr/archive/ADR-20261103-connector-vault-key.md) 는 디스크와 백업의 평문을 막았지만 key 와 파일을 같은 계정이 읽는다는 것은 그 ADR 의 결과가 이미 적었다.
대화 본문과 저장한 로그인은 이미 KEK 로 감싼 사용자 데이터 key 를 쓴다([ADR-20261008 / data-encryption](../../backend/docs/adr/ADR-20261008-data-encryption.md), [ADR-20261201 / saved-login](ADR-20261201-saved-login.md)).
Hermes core 를 고치지 않아야 하고([ADR-001](ADR-001-hermes를-런타임으로-두고-core를-고치지-않는다.md)), 플러그인과 gateway 는 한 OS 계정에서 돈다.
도구 판정 hook 은 이미 모든 플러그인 도구 호출을 Control Plane 에 묻고, 허용 답으로 인자를 넣는 길(결제 맥락)도 운영에서 돈다.

### 대안 기각

- **보관 파일을 그대로 두고 key 만 Hermes 밖으로 뺀다**: 값을 푸는 쪽이 결국 Hermes 프로세스라 key 나 푼 값이 같은 계정에 남는다.
- **값을 판정 답에 담아 인자로 바로 넣는다**: 값이 hook 과 Hermes 의 인자 처리를 지나 기록에 남을 수 있다. 표식은 한 번 쓰면 끝나 남아도 값이 아니다.
- **연결마다 고정 표식을 주고 주인의 실행이 있을 때 값을 내준다**: 표식이 서버 정의나 프로세스에 남아, 같은 계정의 다른 프로세스가 주인의 실행이 도는 동안 아무 때나 값을 받는다. 판정을 거치는 표식도 profile 토큰과 도는 session 을 읽은 같은 계정의 프로세스가 판정을 위조해 받을 수 있어 차이는 크지 않다. 그래도 값을 받는 조건을 Control Plane MCP 도구를 부르는 조건과 같게 맞추고, 값 요청마다 판정 줄이 남는다.
- **플러그인마다 도구 호출 때 값을 받게 고친다**: 저장소 밖 플러그인까지 바꿔야 하고, 실행기 한 곳에서 같은 일을 할 수 있다.
- **사용자마다 격리된 곳에서 플러그인을 띄운다**: 떠 있는 프로세스가 쥔 값까지 막지만 Hermes core 를 고치지 않고 되는지 실측이 먼저다(스펙 "범위 밖").
- **refresh token 갱신을 Control Plane 으로 옮긴다**: 제공자 주소와 응답 모양을 Control Plane 이 알게 된다([ADR-20261120 / connector-oauth](ADR-20261120-connector-oauth.md) 가 지킨 경계).

### 결과

- 얻는 것:
  - Hermes 쪽 파일 어디에도 연결 값이 없다. 다른 사용자의 파일을 읽어도 값이 나오지 않는다.
  - 값을 받는 조건이 Control Plane MCP 도구를 부르는 조건과 같거나 더 좁다. 주인의 실행(끝나지 않은 하위 에이전트 포함)이 없으면 도구 호출 경로로 값이 나가지 않는다.
  - 값을 바꾸면 재시작 대기 없이 다음 도구 호출이 새 값을 쓴다.
  - 사용자 정리가 데이터 key 를 지우면 연결 값도 풀리지 않는다.
- 감당할 것:
  - 떠 있는 플러그인 프로세스가 쥔 값과 토큰 통로 주소는 같은 계정에서 읽힌다. 다음 기능 후보(사용자별 격리 실행)로 남긴다.
  - 같은 계정의 프로세스가 profile 토큰과 도는 session 을 읽으면 주인의 실행 중에 판정을 위조해 표식을 받을 수 있다. Control Plane MCP 도구와 같은 수준의 구멍이다.
  - 플러그인 도구 호출마다 Control Plane 왕복이 하나 늘고, 실행기가 첫 호출에서 플러그인 서버를 한 번 다시 띄운다.
  - 값 표식이 Control Plane 메모리에 있어 서버 한 대를 전제한다.
  - Hermes 의 `modify` 인자 합치기와 닫힌 스키마 검사에 기댄다. Hermes 를 올릴 때 계약 검사로 다시 본다.
  - 옮긴 뒤 이전 이미지로 되돌리면 연결을 다시 등록해야 한다.

### 확인 방법

설계의 "검증 전략" 이 정한 합성 사용자 둘의 값 받기 테스트, 실행기 대역 서버 테스트, Hermes 계약 검사가 지킨다.
