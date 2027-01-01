# 가족용 AI 비서

## 제품 경계

- Hermes core는 고치지 않는다. profile, API server, plugin hook으로 해결할 수 없으면 [ADR-001](docs/adr/ADR-001-hermes를-런타임으로-두고-core를-고치지-않는다.md)을 따른다.
- 판단은 모델이 하고 서버는 실행 경로와 [안전 경계](docs/code-architecture.md#모델-판단을-구조로-정하는-범위)를 정한다. 실패한 실행도 기록한다.
- 실행 profile은 요청자의 바인딩에서만 정한다. Memory 접근은 Control Plane이 통제한다. 제목만 제공한 문서는 실행 중 허가된 MCP 도구로만 읽고 Hermes 내장 memory 도구는 제공하지 않는다.
- 서버 비밀값은 KEK로 감싸 `server_secret`에 보관한다. KEK는 서버 파일에 둔다([저장 기준](docs/adr/ADR-20261120-server-secret.md)).
- 공용 playbook은 사용자 승인 후 [관리 기능](docs/features/memory/task-knowledge/README.md#공용-playbook-추가와-수정)으로만 바꾼다. DB가 원본이고 Git 사본은 이력용이다.
- Control Plane API를 바꿀 때는 [계약](contracts/README.md)을 먼저 고친다. 하위 호환 경로를 남기지 않고 옛 코드는 같은 PR에서 지운다. 적용된 Flyway 파일과 결제 승인, 개인정보 보호 경계는 유지한다.

## 공개 저장소

코드, 문서, 예시, 커밋과 PR에 비공개 저장소 이름이나 구조, 개인 경로, 운영 주소와 계정, 포트, 컨테이너와 네트워크 이름, 마운트 경로, DB 접속 정보, 비밀값과 그 위치나 획득 방법을 적지 않는다. 환경별 값과 실행 절차는 외부 설정으로 분리한다. 조사 자료는 저장소 밖에 두고 공개 문서에는 확인 기준과 측정 결과만 남긴다.

비공개 값 목록을 쓰던 작업 환경은 이 검사 변경을 적용하기 전에 기존 목록을 `PUBLIC_REPO_DENYLIST`나 XDG 사용자 설정으로 연결하고 `PUBLIC_REPO_DENYLIST_REQUIRED=1`을 설정한다. 목록이 없는 공개 기여자는 형태 검사만 한다.

## 확인

### 동작을 바꾸는 개발의 순서

1. 사용자에게 보이는 흐름이나 모델 판단을 바꾸기 전에 [현재와 변경 흐름](docs/flows/INDEX.md)을 그림으로 보여 주고 승인받는다.
2. **병합 전**에 결제와 중복 주문, 인증정보와 개인정보 노출, 타인 자료 접근과 변경, 묻지 않은 삭제와 전송을 검증한다. **그 밖의 상황**은 위험 라벨이 있어도 병합 뒤 main에서 모아 확인한다. 실패하면 바로 고친다.
3. [격리된 로컬 환경](infra/local/README.md)에서 승인한 흐름별로 실제 서버와 모델을 사용한다. 모델 판단은 각 상황에서 3회 모두 통과해야 한다. 동작과 지시문이 같으면 기존 통과 근거를 재사용한다. 실제 브라우저로 주문서까지 확인하고 결제 단계부터 [모의 가게](docs/features/admin/mock-store/README.md)를 쓸 수 있다. 사이트가 차단하면 같은 계정으로 재시도하지 않는다. 운영 점검은 평가 계정으로 하고 사용자 계정에는 본인이 맡긴 일만 보낸다.
4. 승인된 스펙이나 [위험 라벨](docs/code-review.md#위험-라벨마다-더-볼-것)이 있으면 PR을 열자마자 독립 검증을 받는다. 위험 상황 누락과 실측 근거를 함께 확인한다. 나머지는 같은 세션에서 검증한다.

### 로컬 검사와 PR

- 테스트 코드까지 컴파일하고 push 전에 `node scripts/dev/check-local.ts --fast`를 실행한다. CI가 불가능하면 `--no-ci`를 쓴다. 공개 정보 검사는 현재 추적 파일만 보므로 커밋 메시지와 중간 변경도 확인한다.
- 병합 전 실측이 필요하면 Draft에 `검사:전체`를 붙이고 통과 근거를 적은 뒤 Ready로 바꾼다. 나머지는 처음부터 Ready로 연다. 경로 삭제, 화면 흐름이나 모델 지시문, Hermes 도구 변경과 관련 브라우저 검사 누락에도 `검사:전체`를 붙인다.
- 전체 검사는 [CI](docs/adr/ADR-20261202-ci-job-selection.md)에 맡기고 실패한 검사만 로컬에서 재현한다. CI가 실패하면 바로 고치고, 그 외에는 CI와 자동 리뷰가 끝난 뒤 수정 사항을 모아 push한다.
- Ready의 필수 검사, 자동 리뷰와 필요한 독립 검증을 모두 통과한 뒤 병합한다. 미검증 PR은 병합 큐에 넣지 않는다.

## 머지는 PR 로 한다

- main에서만 분기한다. 앞 PR이 필요하면 병합을 기다린다. 서버와 웹 연동은 순서대로 나누되 Hermes는 서버와 함께, 단일 타입이나 라우트는 함께 바꿀 수 있다.
- 단계별 커밋 뒤 `node scripts/pr/pr-size.mjs origin/main HEAD`로 크기를 잰다. D면 다음 단계 전에 나누거나 PR에 예외 사유를 적는다.
- 커밋 제목은 `type(backend|web|hermes|docs|infra): 변경과 효과` 형식으로 쓴다. 이동과 동작 변경은 커밋을 나눈다.
- CLI로 작성할 때도 [PR 양식](.github/pull_request_template.md)과 [이슈 양식](.github/ISSUE_TEMPLATE/)을 따른다. 코드 주석, 문서, 커밋은 한국어로 쓰고 `README.md`를 바꾸면 `README.en.md`도 맞춘다.

## Code Review Rules

코드 리뷰 전에 [코드 리뷰 기준](docs/code-review.md)을 끝까지 읽고 등급과 병합 기준을 따른다.
