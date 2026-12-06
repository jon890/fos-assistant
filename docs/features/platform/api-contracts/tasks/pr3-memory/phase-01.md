# Phase 01. 기억 응답과 OpenAPI 계약 대조

**Execution profile**: standard

## 목표

기억 API 의 현재 응답을 계약에 명시하고 MockMvc 응답을 대조한다. JSON 의 필수 칸, null, 추가 칸과 두 종류 SSE 이벤트 판정을 도구 테스트로 확인한다.

**범위 외**: 다른 영역의 적용과 Java record 생성.

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/platform/api-contracts/spec.md`, `docs/features/platform/api-contracts/design.md`

## 의도 메모

- 배포 중인 기억 API 응답과 웹 화면 흐름을 유지한다.

## 작업 항목

### 1. 기억 응답과 OpenAPI 계약 대조

기억 API 의 현재 응답을 계약에 명시하고 MockMvc 응답을 대조한다. JSON 의 필수 칸, null, 추가 칸과 두 종류 SSE 이벤트 판정을 도구 테스트로 확인한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests "*OpenApiResponseContractTest" :app:test --tests "*MemoryResponseContractTest" --tests "*MemoryUseControllerTest" --tests "*MemoryCaptureForgetApiTest" --tests "*ContractPathsTest"
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `contracts/control-plane/memory.yaml` | 수정 |
| `contracts/README.md` | 수정 |
| `contracts/changes/api-contracts-pr3.major.md` | 신규 |
| `backend/build.gradle.kts` | 수정 |
| `backend/gradle/libs.versions.toml` | 수정 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/shared/contract/**` | 신규/수정 |
| `backend/core/src/test/java/com/bifos/assistant/shared/contract/**` | 신규/수정 |
| `backend/app/src/test/java/com/bifos/assistant/**` | 신규/수정 |
