# Phase 03. 템플릿을 목표형 글로 고치고 첫 묶음 템플릿을 더한다

**Execution profile**: standard

## 목표

배포하는 템플릿이 스펙 "첫 묶음 템플릿" 표와 같다. 글은 목표만 담고 예시 조건이 없으며, 모두 단계를 갖는다.

**범위 외**: 실험 플러그인(토스증권, 커리어)의 사례는 바꾸지 않는다.

## 컨텍스트

**요구사항**: REQ4, REQ5

**근거 문서**: `docs/features/agent/task-catalog/spec.md` 의 "첫 묶음 템플릿"

- 플러그인이 필요 없는 템플릿은 `backend/core/src/main/resources/use-cases/general.json`. "필요한 연결" 이 없는 템플릿이 모두 여기 온다(여러 쇼핑몰 최저가 비교 포함).
- Gmail, 네이버 블로그, 네이버 쇼핑은 각 `connectors/<id>/assistant.json` 의 `use_cases`. 설치 파일이 바뀌므로 `.claude-plugin/plugin.json` 의 `version` 을 올리고 `CHANGELOG.md` 에 항목을 쓴다(`connectors/README.md` 의 "버전과 바뀐 점").
- 아이콘은 지금 웹 `USE_CASE_ICONS` 에 있는 이름만 쓴다.
- `single-chat-ui.json` 의 사용 사례 문항은 플러그인이 필요 없는 사례마다 하나이고 첫 차례 글이 사례 글과 같다(`GeneralUseCasesBundleTest`). 글이 목표형이 되어 비서가 조건을 물을 수 있으므로 문항마다 둘째 차례로 조건을 준다.

## 작업 항목

### 1. `general.json` 과 세 플러그인 선언, 버전과 바뀐 점

### 2. `single-chat-ui.json` 문항 맞추기와 `GeneralUseCasesBundleTest`(첫 차례만 사례 글과 대조)

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*GeneralUseCasesBundleTest' --tests '*UseCases*' --tests '*EvalBundlesTest'
python3 -m unittest discover -s hermes/tests -p 'test_connector_argument_labels.py'
python3 -m unittest discover -s hermes/tests -p 'test_connectors_contract.py'
node --test test/repo/use-case-looks.test.ts
node scripts/checks/check-plugin-versions.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/use-cases/general.json` | 수정 |
| `connectors/gmail/assistant.json` | 수정 |
| `connectors/naver-blog/assistant.json` | 수정 |
| `connectors/naver-shopping/assistant.json` | 수정 |
| `connectors/gmail/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/gmail/CHANGELOG.md` | 수정 |
| `connectors/naver-blog/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/naver-blog/CHANGELOG.md` | 수정 |
| `connectors/naver-shopping/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/naver-shopping/CHANGELOG.md` | 수정 |
| `backend/core/src/main/resources/quality/bundles/single-chat-ui.json` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/usecase/application/GeneralUseCasesBundleTest.java` | 수정 |
| `test/resources/connector-argument-catalog.json` | 수정 (`python3 hermes/tests/fixtures/export_argument_catalog.py` 로 다시 만든다. 플러그인 빌드가 먼저다) |
