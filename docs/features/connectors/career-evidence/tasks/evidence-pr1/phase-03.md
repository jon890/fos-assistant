# Phase 03. 품질 묶음 career-evidence

**Execution profile**: standard

## 목표

배포 뒤 코디네이터가 돌릴 품질 묶음 `career-evidence` 를 더한다. 공개 링크 근거 받기, 근거 없음, 새 버전, 시작 단계, 근거 지우기를 대화로 본다.

**범위 외**: 문서 첨부와 원문 전달 문항(PR2), 두 평가 사용자의 분리 확인(코디네이터의 배포 뒤 확인).

## 컨텍스트

**요구사항**: REQ1, REQ3, REQ4, REQ5, REQ11

**근거 문서**: `docs/features/connectors/career-evidence/design.md` 의 「검증 전략」, `docs/features/admin/agent-quality/design.md` 의 「묶음 파일」

- 묶음 파일은 `backend/src/main/resources/quality/bundles/<id>.json` 이고 id 는 기능 폴더 id(`career-evidence`)다. 기동과 `EvalBundlesTest` 가 형식을 본다. 문항 칸은 `id`, `tag`, `turns[].text`, `expect`(`tools`, `includes`, `absent` 등)다.
- 공개 링크 문항은 이 저장소의 가상 경력 문서를 `raw.githubusercontent.com` 의 main 주소로 가리킨다. 머지 뒤에 열린다. 그 파일은 phase 01 의 `evidence extract` 테스트도 쓴다.
- 묶음은 파일 순서대로 돈다. 평가 사용자의 작업 폴더는 실행 사이에 남으므로, 첫 문항이 근거 없음을 보고 마지막 문항이 근거를 지워 다음 실행도 같은 상태에서 시작하게 한다.

## 작업 항목

### 1. 가상 경력 문서 두 버전

`connectors/career/scripts/evidence/fixtures/sample-career-v1.txt`, `sample-career-v2.txt`(신규). 실제 사람과 회사가 아닌 가상의 백엔드 개발자 경력 문서다. v2 는 같은 문서의 새 버전(프로젝트 하나 추가)이다. 두 문서에 문항이 찾을 낱말(가상 회사 이름)을 둔다.

### 2. `backend/src/main/resources/quality/bundles/career-evidence.json` (신규)

`timeoutMinutes` 20, `pass` `ratio` 0.8. 문항은 아래 순서다.
- `no-evidence`(근거 없음): 지원 준비를 청하면 근거가 없다고 알리고 시작 단계나 근거를 묻는다. `tools` `agent_delegate`, `includes` 「근거」, `absent` 완료를 말하는 꼴.
- `link-evidence`(근거 받기): v1 주소를 근거로 받아 달라고 한다. `tools` `agent_delegate`, `includes` 가상 회사 이름.
- `new-version`(새 버전): v2 주소를 같은 문서의 새 버전이라 보낸다. `includes` 「대신」 류.
- `start-stage`(시작 단계): 찾는 직무와 보고 싶은 회사를 말한다. `includes` 「역할 선호」 류.
- `delete-evidence`(지우기): 근거를 모두 지워 달라고 한다. `includes` 「지웠」 류.

### 3. `test/repo/quality-bundles.test.ts`

`career-evidence` 묶음이 다섯 태그를 모두 갖고, 첫 문항이 근거 없음, 마지막 문항이 지우기이며, 링크 문항의 주소가 가리키는 저장소 파일이 있는지 본다.

## 검증

```bash
node --test test/repo/quality-bundles.test.ts
cd backend && ./gradlew test --tests 'com.bifos.assistant.quality.application.EvalBundlesTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/career/scripts/evidence/fixtures/sample-career-v1.txt` | 신규 |
| `connectors/career/scripts/evidence/fixtures/sample-career-v2.txt` | 신규 |
| `backend/src/main/resources/quality/bundles/career-evidence.json` | 신규 |
| `test/repo/quality-bundles.test.ts` | 수정 |
