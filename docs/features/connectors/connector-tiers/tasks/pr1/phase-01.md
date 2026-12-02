# Phase 01. 플러그인 대표 설명 고쳐 쓰기와 로그인 문구 검사

**Execution profile**: standard

## 목표

"외부 서비스 연결" 목록과 상세 머리에 함께 보이는 대표 설명(`assistant.json` 의 `description`)을 지금 구현된 동작과 승인 범위 중심으로 고쳐 쓰고, 로그인 문구가 다시 들어오지 않게 계약 테스트로 막는다.

**범위 외**: `tier` 선언과 화면 구역, 사용 사례 묶음(PR2). 도구별 `title`, `summary`, `description`. 플러그인 README 와 저장소 README 의 소개 문장. 화면 코드(목록 카드와 상세 머리는 이미 같은 칸을 그린다).

## 컨텍스트

**요구사항**: REQ1

**근거 문서**: `docs/features/connectors/connector-tiers/spec.md`, `docs/features/connectors/connector-tiers/design.md` 의 "PR1 대표 설명" 과 "보호 선언의 해시"

- 대상: `connectors/{gmail,naver-blog,naver-shopping,tossinvest}/assistant.json`, `connectors/career/plugin/assistant.json`.
- `assistant.json` 은 설치되는 파일이라 `scripts/checks/check-plugin-versions.ts` 가 버전 올림과 `CHANGELOG.md` 항목을 요구한다. 버전은 `.claude-plugin/plugin.json`(커리어는 `plugin/package.json` 도)에 있다.
- `test/resources/connector-argument-catalog.json` 이 Gmail, 네이버 블로그의 설명 원문을 담는다. `hermes/tests/fixtures/export_argument_catalog.py` 로 다시 만든다.
- 계약 검사 `hermes/tests/test_connectors_contract.py` 의 `connector_dirs()` 는 커리어(`plugin/assistant.json`)를 빼므로 로그인 문구 검사는 커리어까지 따로 돈다.

## 의도 메모

- 로그인 문구 검사는 `로그인`, `내 브라우저` 두 낱말만 막는다(설계 DECISION6). 문장 전체 형식은 사람이 diff 로 본다.
- 검사는 최상위 `description` 만 본다. 도구별 `title`, `summary`(예: 네이버 쇼핑의 로그인 상태 확인 도구)는 보지 않는다.
- 플러그인 README 와 저장소 README 의 소개 문장은 설계 범위 밖이라 남긴다.
- 토스증권과 네이버 쇼핑은 보호 선언 해시가 바뀐다. 배포 영향은 PR 본문에 적고 운영 절차는 운영 저장소가 갖는다.

## 작업 항목

### 1. 다섯 `assistant.json` 의 `description`

읽기와 쓰기를 나누고, 승인이 필요한 쓰기와 하지 않는 일을 밝힌다. 낫표와 가운뎃점, `로그인`, `내 브라우저` 를 쓰지 않는다. 각 줄의 근거는 그 플러그인 `assistant.json` 의 도구 `title`, `summary`, `risk` 다.

| 플러그인 | 읽기 | 승인받는 쓰기 | 하지 않는 일 |
| --- | --- | --- | --- |
| Gmail | 메일, 라벨, 필터 | 초안, 메일과 답장 보내기, 라벨과 필터 만들기와 바꾸기 | 메일을 지우지 않는다 |
| 네이버 블로그 | 임시저장 글, 카테고리, 공개 글 | 새 임시저장 글, 기존 임시저장 글 고치기 | 발행하지 않는다 |
| 네이버 쇼핑 | 상품, 지난 구매 내역, 가격과 옵션, 배송비, 결제 뒤 주문 확인 | 상품 하나를 주문서까지 채우기 | 결제는 사용자가 한다. 장바구니에 담지 않는다 |
| 토스증권 | 보유 종목, 주문 가능 현금, 주문 내역, 조건주문, 시세와 호가, 업종과 순위, 시장 지표 | 일반 주문 한 건씩 넣기와 취소 | 주문 정정과 새 조건주문을 하지 않는다 |
| 커리어 | GitHub 프로필 README, 원티드 이력서, LinkedIn 프로필 | 세 프로필 갱신. 경력 근거와 면접 연습, 공고와 공부 추천, 지원 준비 결과는 작업 폴더에 쌓는다 | 지원서를 대신 제출하지 않는다 |

### 2. 버전과 `CHANGELOG.md`

다섯 플러그인의 패치 버전을 올리고 "플러그인 소개 문구를 다듬었어요" 항목을 더한다.

### 3. `connectors/README.md` 의 "assistant.json" 표 `title`, `description` 줄

설계의 쓰는 기준 네 가지를 더한다.

### 4. `hermes/tests/test_connectors_contract.py`

`description_problems(declared)` 를 더해 `check_connector` 에서 부르고, 커리어를 포함한 저장소 플러그인 전체의 설명을 보는 테스트와 망가뜨린 사본이 위반을 내는 테스트를 더한다.

### 5. 자동 생성 자료

`python3 hermes/tests/fixtures/export_argument_catalog.py` 로 다시 만든다. 설명과 버전이 든 `test/resources/connector-argument-catalog.json` 만 달라지고, `connector-argument-masked-catalog.json` 은 데모 fixture 에서 나와 그대로다. `--check` 로 둘 다 확인한다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 저장소 플러그인 다섯 | `test_connectors_contract.py` 의 설명 검사를 돌리고 다섯 설명의 diff 를 스펙 REQ1 기준(할 수 있는 일, 승인 범위, 네이버 쇼핑의 결제 범위)과 대조 | 로그인 문구가 없고, 다섯 설명이 구현된 도구와 맞으며 네이버 쇼핑은 결제를 사용자가 한다고 밝힌다 | 로컬 Python 테스트와 diff | worker | 없음 | PR 전 |
| REQ1 | 기존 웹 테스트 | 목록 카드와 상세 머리가 같은 `description` 칸을 그리는 것은 `web/test/browser/connector-card.spec.ts` 가 보고, 로그인 카드는 이 PR 이 바꾸지 않아 `web/test/unit/handoff-login.test.ts` 가 계속 본다. PR CI 결과를 확인 | 두 테스트가 통과한다 | PR CI | worker | push | PR 뒤 |
| REQ1 | 배포된 대시보드 plugin | "외부 서비스 연결" 목록과 상세에서 다섯 설명 확인, 토스증권과 네이버 쇼핑의 연결이 준비 상태로 돌아오는지 확인 | 목록과 상세에 새 설명이 같게 보이고 두 연결이 준비된다 | 운영 배포 뒤 화면 | 코디네이터 | 배포 | PR 뒤 |

## 검증

계약 테스트는 플러그인 빌드 산출물(`dist/`)을 읽는다. 없으면 CI 의 hermes-python job 처럼 플러그인마다 `bun install --frozen-lockfile` 과 `bun run build` 를 먼저 한다.

```bash
(cd hermes/tests && python3 -m unittest test_connectors_contract test_connector_argument_labels test_plugin_versions)
python3 hermes/tests/fixtures/export_argument_catalog.py --check
node scripts/checks/check-plugin-versions.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/gmail/assistant.json` | 수정 |
| `connectors/naver-blog/assistant.json` | 수정 |
| `connectors/naver-shopping/assistant.json` | 수정 |
| `connectors/tossinvest/assistant.json` | 수정 |
| `connectors/career/plugin/assistant.json` | 수정 |
| `connectors/gmail/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/naver-blog/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/naver-shopping/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/tossinvest/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/career/plugin/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/career/plugin/package.json` | 수정 (버전) |
| `connectors/gmail/CHANGELOG.md` | 수정 |
| `connectors/naver-blog/CHANGELOG.md` | 수정 |
| `connectors/naver-shopping/CHANGELOG.md` | 수정 |
| `connectors/tossinvest/CHANGELOG.md` | 수정 |
| `connectors/career/plugin/CHANGELOG.md` | 수정 |
| `connectors/README.md` | 수정 |
| `hermes/tests/test_connectors_contract.py` | 수정 |
| `test/resources/connector-argument-catalog.json` | 수정 (재생성) |
