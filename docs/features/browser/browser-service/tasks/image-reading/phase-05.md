# Phase 05. 이미지 검증과 자원 측정

**Execution profile**: standard

## 목표

이미지 검증과 자원 측정을 구현하고 독립적으로 검증한다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ4, REQ14

**근거 문서**: `docs/features/browser/browser-service/spec.md`, `docs/features/browser/browser-service/design.md`의 2단계 읽는 동작과 이미지 빌드 절.

## 의도 메모

**범위 외**: 운영 배포와 Control Plane 호출 전환은 후속 PR이 맡는다.

## 작업 항목

### 1. `browser-image/tests/probe.test.ts`의 시나리오를 먼저 작성한다

"연결 전후 실측 조건을 빠뜨리거나 프로세스 한도를 넘으면 이미지 검사가 실패한다". 측정과 판정 로직은 합성 표본을 넣어 검사하고 실제 값은 이미지 검사에서 얻는다.

### 2. 이미지 검증과 자원 측정

가짜 연결 단위 테스트와 실제 Chromium 검사를 분리한다. 합성 이미지에서는 verification-plan.md의 비교, 보호, 장애 회복과 자원 사례를 모두 실행한다. 서비스 연결 전후에 새 대기 포트가 없는지 비교한다. 확인 창 세 종류는 중계가 답할 때까지 열린 채여야 한다. 고정 sleep 대신 사건과 완료 조건을 기다리고 단위 테스트의 마감은 시계를 주입한다.

### 3. 통합과 회귀 검사

뜬 직후, 렌더러 상한만큼 탭을 연 뒤, Playwright 연결 뒤에 서비스 RSS와 사용 힙, 컨테이너 프로세스, 스레드 수를 각각 잰다. pids 한도와 대조하고 가장 큰 사용 힙의 두 배로 entrypoint.ts의 SERVICE_HEAP_MB를 정해 다시 실행한다. design.md와 PR에 수치를 기록한다. CI의 build-and-probe와 로컬에서 같은 합성 인자와 같은 실패 조건을 사용한다.

## 검증

```bash
node --test browser-image/tests/probe.test.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `browser-image/scripts/probe.ts` | 수정 |
| `browser-image/entrypoint.ts` | 수정 |
| `.github/workflows/browser-image.yml` | 수정 |
| `docs/features/browser/browser-service/design.md` | 수정 |
| `browser-image/tests/probe.test.ts` | 수정 |
