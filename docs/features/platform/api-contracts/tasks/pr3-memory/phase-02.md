# Phase 02. 웹 타입 생성과 기억 호출 연결

**Execution profile**: standard

## 목표

빌드와 개발 서버 실행, 타입 검사와 Node 테스트 전에 계약에서 응답 타입과 오류 code 값, SSE 이벤트 타입을 만든다. 기억 API 호출과 이를 읽는 화면에서 생성된 타입을 사용한다. 웹 이미지 builder 가 계약을 읽는다.

**범위 외**: 다른 영역의 적용과 Java record 생성.

## 컨텍스트

**요구사항**: REQ4

**근거 문서**: `docs/features/platform/api-contracts/spec.md`, `docs/features/platform/api-contracts/design.md`

## 의도 메모

- 배포 중인 기억 API 응답과 웹 화면 흐름을 유지한다.

## 작업 항목

### 1. 웹 타입 생성과 기억 호출 연결

빌드와 개발 서버 실행, 타입 검사와 Node 테스트 전에 계약에서 응답 타입과 오류 code 값, SSE 이벤트 타입을 만든다. 기억 API 호출과 이를 읽는 화면에서 생성된 타입을 사용한다. 웹 이미지 builder 가 계약을 읽는다.

- `scripts/checks/file-length.test.ts` 에서 생성 타입이 파일 길이 검사에서 제외되는지 확인한다. `test/repo/web-dockerfile-docs.test.ts` 는 계약 복사 단계와 실행 이미지의 공개 문서 범위를 확인한다.

## 검증

```bash
pnpm --dir web test:node
pnpm --dir web typecheck
node --test scripts/checks/file-length.test.ts test/repo/web-dockerfile-docs.test.ts
orch slot heavy -- pnpm --dir web test:browser memory.spec.ts memory-document.spec.ts memory-capture.spec.ts memory-maintenance.spec.ts memory-use.spec.ts
orch slot heavy -- docker buildx build --file backend/Dockerfile backend
orch slot heavy -- docker buildx build --build-context repo=. --file web/Dockerfile web
orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `web/**` | 신규/수정 |
| `docs/features/platform/api-contracts/README.md` | 수정 |
| `scripts/checks/check-file-length.mjs` | 수정 (생성 타입 제외) |
| `scripts/checks/file-length.test.ts` | 수정 (생성 타입 제외 확인) |
| `test/repo/web-dockerfile-docs.test.ts` | 수정 (단계별 복사 경계 확인) |
