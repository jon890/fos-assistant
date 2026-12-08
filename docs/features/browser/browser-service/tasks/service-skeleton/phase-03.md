# Phase 03. 이미지 검사와 문서

**Execution profile**: standard

## 목표

이미지 검사(`probe.ts`)가 서비스의 서명, 열쇠 파일 지우기, 서비스만 다시 띄우기, 동작 기록, 프로세스 수와 메모리를 확인하고 관련 문서를 지금 동작에 맞춘다.

**범위 외**: Control Plane 과 그 문서(2번 PR).

## 컨텍스트

**요구사항**: REQ9, REQ10, REQ11, REQ13, REQ15

**근거 문서**: `docs/features/browser/browser-service/design.md` 의 "검증 전략", "함께 고치는 문서"

- 이 맥에서는 Docker 를 쓰지 않는다. 이미지 검사는 `.github/workflows/browser-image.yml` 의 실행 결과로 본다.

## 작업 항목

### 1. `browser-image/scripts/probe.ts`

열쇠 파일을 둔 채 띄우고 파일이 지워졌는지, 서명한 `ready` 와 `startup.trim` 이 통하는지, 서명 없는 요청과 허용 주소 밖 연결이 거절되는지, 서비스를 끝낸 뒤 탭과 쿠키가 그대로이고 서비스가 다시 뜨는지, 기록 줄의 칸, 다시 띄운 뒤 앞 줄이 남는지, 확인 창이 중계 쪽에 그대로 보이는지, 서로 다른 사이트 탭을 렌더러 상한만큼 연 뒤 프로세스 수와 서비스 메모리.

### 2. `browser-image/tests/probe.test.ts`

검사 스크립트의 순수 함수(서명한 요청 만들기, 기록 줄의 칸 확인, 프로세스 수 판정)를 단위 테스트로 확인한다.

### 3. `.github/workflows/browser-image.yml`

새 검사 인자.

### 4. 문서

`docs/features/browser/browser-service/README.md` 와 `flow.md`, `docs/features/browser/user-browser/flow.md` 의 "브라우저 이미지", `docs/adr/ADR-20261207-browser-image-headful.md` 의 "빌드 검사".

### 5. critic 보완과 실행 순서

- 컨테이너를 두 번 띄운다. 첫 번째는 열쇠 파일 없이(REQ13: 지금 검사 그대로, 서비스는 `no_key`), 두 번째는 root 컨테이너로 `.fos-service/key`(0600, 이미지 사용자 소유)를 쓴 뒤 띄운다(REQ9, REQ10, REQ11, REQ15). 두 번째 뒤 같은 프로필로 세 번째를 다시 띄울 때 열쇠 파일을 다시 쓰고 앞 기록 줄이 남는지 본다.
- 이미지 환경, 빌드 인자 기록, 컨테이너 설정에 열쇠 글이 없는지 `docker image inspect`, `docker inspect`, `docker history` 로 본다.
- 서비스 프로세스를 SIGSTOP 으로 멈춘 동안 중계로 새 탭이 열리는지 본 뒤 SIGCONT 한다(살아 있음 확인이 약 6초 뒤 끝내기 전에).
- 렌더러 상한 상수가 8 그대로인지 본다. 합성 망에 호스트 이름이 다른 작은 웹 서버를 띄워 서로 다른 사이트 탭을 연다.
- 측정한 서비스 힙과 RSS 로 Dockerfile 의 `--max-old-space-size` 를 정하고 측정값을 PR 본문에 적는다.
- 머지 전에 이 계획 폴더를 지운다.

## 검증

```bash
node --test browser-image/tests/service.test.ts browser-image/tests/entrypoint.test.ts browser-image/tests/relay.test.ts browser-image/tests/probe.test.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `browser-image/scripts/probe.ts` | 수정 |
| `browser-image/tests/probe.test.ts` | 신규 |
| `.github/workflows/browser-image.yml` | 수정 |
| `docs/features/browser/browser-service/README.md` | 수정 |
| `docs/features/browser/browser-service/flow.md` | 신규 |
| `docs/features/browser/user-browser/flow.md` | 수정 |
| `docs/adr/ADR-20261207-browser-image-headful.md` | 수정 |
