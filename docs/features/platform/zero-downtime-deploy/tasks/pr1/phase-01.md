# Phase 01. 받지 않기 상태와 운영 요청

**Execution profile**: standard

## 목표

`deploy` 패키지가 받지 않기 한 번을 `deploy_pause` 줄로 두고, 운영 요청 세 개로 켜고 조회하고 풀며, 3분 접음과 15분 저절로 풀림을 판정한다.

**범위 외**: 각 기능이 끊길 일을 세는 구현과 실행 시작 자리의 검사(phase 2), 정상 종료(phase 3), 화면(phase 4).

## 컨텍스트

**요구사항**: REQ3, REQ5, REQ7

**근거 문서**: `docs/features/platform/zero-downtime-deploy/spec.md`, `docs/features/platform/zero-downtime-deploy/design.md`, `backend/docs/adr/ADR-20261203-deploy-intake.md`

- 운영 인증은 `connector/connection/application/ConnectorRestartOps.authenticate` 와 같은 방식이다. 설정은 `ConnectorOpsProperties` 처럼 record 와 가린 `toString` 이다.
- 열린 경로는 `shared/config/SecurityConfig` 와 `shared/auth/ControlPlaneJwtFilter.shouldNotFilter` 두 곳에 더한다.
- 층 순서 `TopLevelPackageOrder.ORDER` 에 `deploy` 를 `notification` 바로 위에 더한다.
- 관리자 알림은 `quality/application/DeployCheckRuns.notifyAdmins` 처럼 접근이 철회되지 않은 `ADMIN` 마다 `NotificationService.notify` 를 부른다. 새 알림 종류 `DEPLOY_NOT_RELEASED` 를 더한다(`VARCHAR(32)` 안).
- 마이그레이션은 예약 경로 `backend/src/main/resources/db/migration/V20261201234840__deploy_pause.sql` 이다.

## 의도 메모

- 입장권은 `DeployIntake` 의 메모리 수다. 판정과 입장은 한 `ReentrantLock` 아래에서 한다. 서버 한 대 전제(ADR-20261203).
- 조회만 `DRAINED` 로 바꾼다. 일정은 접음과 저절로 풀림만 한다.
- 강제 표시로 켜면 곧바로 `DRAINED` 다. 이미 열린 줄이 있으면 같은 줄을 돌려준다.
- 닫을 때 `DeployIntakeReopened` 를 낸다. 닫기는 열린 줄의 조건부 갱신이다.

## 작업 항목

### 1. 마이그레이션과 도메인

`deploy_pause(id, started_at, forced, drained_at, closed_at, close_reason, open_marker)`. 열린 줄 하나는 `open_marker` 고유 색인(열린 줄만 1, 닫으면 NULL)으로 지킨다. `DeployPause` 엔티티와 `DeployPauseRepository`(열린 줄 조회, 조건부 닫기, 조건부 `drained_at` 적기).

### 2. `DeployIntake` 와 port

`pause(forced)`, `status(id)`, `release(id)`, `tick()`, `acceptsRequests()`, `acceptsAutoRuns()`, `admitRequest()`, `admitAuto()`, `admitFollowUp()`, `checkSubmit(자리)`. port `InterruptibleWork` 는 종류 이름과 수를 돌려준다.

### 3. 운영 요청과 일정

`DeployIntakeOpsController` 세 경로, `DeployIntakeOpsProperties(token, abortAfter, autoReleaseAfter)`, `DeployIntakeClock` 의 `@Scheduled`.

### 4. 테스트

`DeployIntakeTest`(고정 `Clock`, 3분 접음, `DRAINED` 는 접지 않음, 15분 저절로 풀림과 알림, 강제 표시, 입장권이 있으면 `DRAINED` 가 아님, 메모리를 비우고 다시 읽어도 유지), `DeployIntakeOpsApiTest`(토큰 없음 401, 세 요청의 응답 모양).

## 검증

```bash
cd backend && ./gradlew test --tests '*DeployIntake*' --tests '*ArchitectureRules*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234840__deploy_pause.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/domain/DeployPause.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/domain/type/PauseCloseReason.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/infra/DeployPauseRepository.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/application/DeployIntake.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/application/DeployIntakeClock.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/application/port/InterruptibleWork.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/application/dto/DeployIntakeReopened.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/application/dto/IntakeStatus.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/config/DeployIntakeProperties.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/presentation/DeployIntakeOpsController.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/notification/domain/type/NotificationKind.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/user/infra/AppUserRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/config/SecurityConfig.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/auth/ControlPlaneJwtFilter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/error/ErrorCode.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/deploy/DeployIntakeTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/deploy/DeployIntakeOpsApiTest.java` | 신규 |
