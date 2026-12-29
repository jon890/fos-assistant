# rule-65

plugin은 서비스 이름을 모르고 connector만 서비스별 동작을 갖는다.

검사: [서비스 중립](../../test/repo/connector-neutral.test.ts)

## 까닭

범용 plugin이 특정 서비스의 이름과 동작에 묶이지 않게 한다.

## 예외와 검토 범위

서비스별 이름은 connectors와 그 검사·문서에만 둔다.
웹 푸시의 허용 호스트 목록(`application.yml` 의 `allowed-endpoint-hosts` 한 줄)은 예외다. 플러그인이 아니라 브라우저가 정한 푸시 서비스이고, 목록이 있어야 서버가 사용자가 준 주소로 내부망 요청을 보내지 않는다([ADR-20261120 / web-push](../adr/ADR-20261120-web-push.md)).
단추 연결의 OAuth 제공자 표(`connector_oauth_providers.py`)도 예외다. 플러그인 선언이 로그인과 토큰 주소를 정하면 client secret 을 아무 주소로나 보낼 수 있어, 아는 제공자(GitHub, Google)의 주소만 대시보드 plugin 이 갖는다([ADR-20261120 / connector-oauth](../../connectors/docs/adr/ADR-20261120-connector-oauth.md)).
로그인 사이트의 이름표(`LoginSites`)도 예외다. 플러그인 이름이 아니라 로그인 화면의 사이트를 부르는 이름이고, 모델이 쓴 글로 정하지 않게 Control Plane 한곳에 둔다([대화 안 로그인 설계](../features/browser/in-chat-login/design.md) 의 설계 DECISION14).
로그인 카드의 서비스 색과 아이콘 글자 표(`web/src/lib/service-marks.ts`)도 예외다. 이름표와 같은 화면 장식이고 로그인 판단과 넣기에 쓰지 않는다([대화 안 로그인 설계](../features/browser/in-chat-login/design.md) 의 설계 DECISION50).
드라이브 기능 문서의 경로(`docs/features/connectors/google-drive/`)도 예외다. 원격 플러그인의 공통 설계가 그 문서에 있어 범용 코드의 주석이 가리킨다. 경로만 빼고 나머지 글은 그대로 검사한다.

서비스 이름이 들어가는 기능 평가 묶음은 검증 데이터다. 주문 상한 제거와 작업 지식 묶음은 검사에서 제외한다.

[작업 지식](../features/memory/task-knowledge/README.md) 공용 playbook도 데이터 예외다. 새 설치는 기준 스냅샷의 공용 playbook 파일(`V20261215081548__baseline_playbooks.sql`)을 초기값으로 쓰고 실행 도구는 DB를 읽는다. Java 코드에는 사이트 이름을 두지 않는다.

서비스 개념의 변경 이력 중 `backend/core/src/main/resources/db/instructions/changes/service-concepts/`의 `3.md`와 `5.md`는 이동 전 검사 범위 밖에서 이미 적용된 글이다. [적용된 변경 파일의 원문을 보존](../../backend/core/src/main/resources/db/instructions/README.md#코드와-글을-함께-바꿀-때)하기 위해 이 두 파일만 제외하고 사본과 새 변경 파일은 검사한다.

제거한 플러그인의 번호는 이전 카탈로그와 승인, 카드의 재실행을 막는 [리소스](../../backend/core/src/main/resources/connector/removed.txt)에 둔다. 코드는 번호를 읽어 실행을 차단하고, 남은 바인딩을 관리자의 반영 확인 목록과 알림에서 뺀다.

## 이 저장소의 사례

[connector-neutral.test.ts](../../test/repo/connector-neutral.test.ts)에서 확인한다.
connector-neutral 테스트는 범용 plugin에 서비스 이름이 들어가지 않는지 확인한다.
