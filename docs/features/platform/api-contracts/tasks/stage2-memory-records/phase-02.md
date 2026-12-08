# Phase 02. 백엔드 이미지가 계약을 읽도록 repo build context 를 준다

**Execution profile**: standard

## 목표

백엔드 이미지의 builder 단계가 `contracts/` 를 받아 `compileJava` 의 생성 작업이 이미지 빌드에서도 돈다. phase 01 뒤로는 계약 없이 컴파일할 수 없기 때문이다.

**범위 외**: 운영 저장소의 배포 절차.

## 컨텍스트

- `web/Dockerfile` 이 같은 방식(`COPY --from=repo contracts /contracts`)을 쓰고 `publish-images.yml` 의 web 단계가 `build-contexts: repo=.` 을 준다.
- builder 단계의 작업 폴더는 `/app` 이고 Gradle 은 `../contracts` 를 읽으므로 계약은 `/contracts` 에 둔다.
- PR CI 에는 백엔드 이미지를 빌드하는 job 이 없다. Docker 빌드는 인수 검증 계획의 코디네이터 행이 본다.

**요구사항**: REQ6

**근거 문서**: `docs/features/platform/api-contracts/design.md`

## 의도 메모

- build context 를 저장소 root 로 바꾸지 않는다. 기존 COPY 경로와 레이어 캐시를 그대로 둔다.

## 작업 항목

### 1. `backend/Dockerfile`

bootJar 를 만드는 RUN 앞에 `COPY --from=repo contracts /contracts` 를 둔다.

### 2. `.github/workflows/publish-images.yml`

backend 이미지 단계에 `build-contexts: repo=.` 을 더한다.

## 검증

**테스트 예외**: 이미지 빌드 설정만 바꾼다. Dockerfile 을 읽는 기존 저장소 테스트를 돌리고, 같은 폴더 배치의 bootJar 빌드는 인계에 결과를 적는다.

```bash
node --test test/repo/tool-versions.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/Dockerfile` | 수정 |
| `.github/workflows/publish-images.yml` | 수정 |
