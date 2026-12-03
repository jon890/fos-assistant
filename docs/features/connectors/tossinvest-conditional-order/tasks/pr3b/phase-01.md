# Phase 01. 일반 주문 거절 안내와 고액 동의

**Execution profile**: standard

## 목표

토스의 일반 주문 거절을 대화에 전달하고 고액 동의는 승인 카드에 보인 값만 보낸다.

**범위 외**: 조건주문 운영 개방과 실계좌 주문.

## 컨텍스트

**요구사항**: REQ7, REQ8

**근거 문서**: `docs/features/connectors/tossinvest-conditional-order/spec.md`, `docs/features/connectors/tossinvest-conditional-order/design.md`

## 의도 메모

일회 송신과 기존 승인과 claim을 유지한다. 일반 주문의 처리 중 응답은 결과 모름으로 유지한다.

## 작업 항목

### 1. Tossinvest 실행에서 공식 거절과 결과 모름 상세를 전달하고 준비에서 고액 동의 경고를 만든다.
### 2. 대시보드와 Control Plane에서 선언, 오류 상세, 표시 블록을 확인하고 기존 결과 저장과 결과 turn을 사용한다.
### 3. 일반 주문의 기존 카드와 새 카드를 검증하고 기능 README와 ADR, 플러그인 버전을 갱신한다.

## 검증

```bash
cd connectors/tossinvest && bun run typecheck && bun run test
cd hermes/tests && python3 -m unittest test_connector_guard_display test_connector_execute test_connector_manifest
cd backend && ./gradlew test --tests '*Financial*Test' --tests '*ConnectorErrorDetailTest' --tests '*ConnectorActionServiceTest'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `connectors/tossinvest/**` | 신규/수정 일반 주문 준비 및 응답 |
| `hermes/plugins/dashboard-profile-api/**` | 신규/수정 선언과 응답 |
| `hermes/tests/**` | 신규/수정 선언 및 응답 테스트 |
| `backend/src/main/java/**` | 신규/수정 스냅샷과 결과 |
| `backend/src/test/java/**` | 신규/수정 스냅샷과 결과 테스트 |
| `test/e2e/financial/trading_http.ts` | 수정 (토스 고액 거절 응답) |
| `docs/**` | 신규/수정 반영된 동작과 결정 |

## 인수 검증 계획

독립 검증자는 push 뒤 모의 응답으로 실행한다. 승인과 claim 뒤 공식 거절은 FAILED, 409 처리 중은 UNKNOWN으로 저장되고 두 경우 모두 토스 글은 external-data 안에서만 전달된다. 미선언 상세는 버린다. 같은 의도의 일반 카드가 대기 중에는 새 동의 카드가 막히고, 거절 뒤에는 동의 경고를 보여주는 카드의 승인 원문에서만 참이 전송된다. 기존 저장 일반 카드도 열린다. 운영 확인은 PR4 배포 뒤 코디네이터가 진행한다.

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ7 | 모의 공식 오류 응답 | 승인 결과를 읽는다 | FAILED 또는 UNKNOWN 및 감싼 거절 글 | 로컬 | worker | push | PR 전 |
| REQ8 | 일반 주문 연결 fixture | 일반 카드 거절 뒤 동의 카드 승인 | 경고 있는 카드의 참만 전송 | 로컬 | worker | push | PR 전 |
