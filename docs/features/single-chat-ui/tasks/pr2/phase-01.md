# Phase 01. 플러그인 선언의 `use_cases` 검사와 카탈로그 노출

**Execution profile**: standard

## 목표

대시보드 plugin 이 `assistant.json` 의 `use_cases` 를 검사해 카탈로그에 내고, 저장소의 플러그인 네 개가 사례를 선언한다.

**범위 외**: Control Plane 의 해석(phase 2), 표준 플러그인의 사례(선언 파일이 없어 받지 않는다).

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「사용 사례」 와 DECISION21, `hermes/connectors/README.md` 의 「assistant.json」

- 선언 읽기는 `hermes/plugins/dashboard-profile-api/connector_manifest.py` 의 `_load_connector` 이고, 카탈로그 응답은 같은 파일의 `_connector_catalog_response` 다. 이 파일은 376줄이라 새 검사는 새 모듈 `connector_use_cases.py` 에 둔다(`connector_description.py` 처럼 함수 하나를 내보낸다).
- 틀린 사례는 그 사례만 빼고 `logger.warning` 한 줄을 남긴다. 선언 전체를 거절하지 않는다(`oauth` 의 틀린 선언 처리와 같은 방식).
- 카탈로그에는 사례가 하나 이상일 때만 `use_cases` 칸을 넣는다. 지금 카탈로그 칸 집합을 정확히 보는 테스트(`test_connector_manifest.py` 의 `test_catalog_lists_the_validated_connector_without_operator_values`)가 그대로 통하고, 옛 Control Plane 은 모르는 칸을 읽지 않는다(rule-66).

## 의도 메모

- 사례 칸을 늘 넣는 안은 버렸다. 빈 목록을 늘 내도 받는 쪽은 같고, 칸 집합을 보는 기존 테스트만 늘어난다.

## 작업 항목

### 1. `hermes/plugins/dashboard-profile-api/connector_use_cases.py`(신규)

`_use_cases(connector_id: str, declared) -> list[dict]`. `declared` 가 `None` 이면 빈 목록, 배열이 아니면 경고 뒤 빈 목록이다. 항목마다 아래를 보고 어긋나면 그 항목만 뺀다.

| 칸 | 검사 |
| --- | --- |
| `id` | 필수, `^[a-z0-9][a-z0-9-]{0,63}$`, 플러그인 안에서 유일(뒤에 온 중복은 뺀다) |
| `title` | 필수 문자열, 앞뒤 빈칸을 뺀 1~40자 |
| `prompt` | 필수 문자열, 앞뒤 빈칸을 뺀 1~300자 |
| `description` | 선택 문자열, 80자까지. 없으면 내지 않는다 |
| 그 밖의 칸 | 있으면 그 항목을 뺀다 |

통과한 항목이 8개를 넘으면 앞 8개만 남기고 경고한다. 돌려주는 항목은 `{"id", "title", "prompt"[, "description"]}` 이다.

### 2. `connector_manifest.py`

`_load_connector` 의 반환에 `"use_cases": [] if standard else _use_cases(connector_id, declared.get("use_cases"))` 를 더하고, `_connector_catalog_response` 의 항목에 `**({"use_cases": manifest["use_cases"]} if manifest["use_cases"] else {})` 를 더한다.

### 3. 플러그인 네 개의 `assistant.json`

`hermes/connectors/gmail`, `naver-shopping`, `naver-blog`, `tossinvest` 의 `assistant.json` 에 그 플러그인의 도구로 바로 할 수 있는 사례를 2~4개씩 둔다. 글은 사람이 보내는 말투(「이번 주 받은 메일 중 답장이 필요한 것만 골라 줘」)이고, 쓰기 사례는 승인 카드를 거친다는 것을 전제로 쓴다. 금융 주문 같은 되돌리기 어려운 쓰기는 사례로 두지 않는다.

### 4. `hermes/connectors/README.md`

「assistant.json」 칸 표에 `use_cases` 행을 더하고 그 아래 「사용 사례 선언」 소절에 위 칸 표와 상한, 틀린 사례 처리, 표준 플러그인은 선언하지 못한다는 것을 적는다.

### 5. `hermes/tests/test_connector_use_cases.py`(신규)

`test_connector_manifest.ConnectorGateCase` 를 이어받는다(`test_connector_argument_labels.py` 와 같은 방식). 사례:

- 맞는 사례 둘이 카탈로그의 `use_cases` 에 선언 순서대로 나오고 `description` 이 없는 항목에는 그 칸이 없다
- 칸이 빠졌거나 길이를 넘거나 모르는 칸이 있거나 `id` 가 겹친 항목만 빠지고 나머지와 플러그인은 카탈로그에 남는다
- 배열이 아닌 `use_cases` 는 칸 없이 플러그인이 남는다
- 9개를 선언하면 앞 8개만 나온다
- 선언하지 않은 플러그인의 카탈로그에는 `use_cases` 칸이 없다

저장소의 실제 플러그인 네 개의 선언이 모두 통과하는지는 `hermes/tests/test_connectors_contract.py` 가 플러그인마다 `_load_connector` 결과를 이미 만든다면 거기에 「선언한 사례 수와 읽은 사례 수가 같다」 한 줄을 더하고, 만들지 않으면 새 테스트 파일에서 네 플러그인의 `assistant.json` 을 `_use_cases` 에 넣어 빠진 항목이 없는지 본다.

## 검증

```bash
cd hermes && python3 -m unittest discover -s tests -p 'test_connector_use_cases.py'
cd hermes && python3 -m unittest discover -s tests -p 'test_connector_manifest.py'
cd hermes && python3 -m unittest discover -s tests -p 'test_connectors_contract.py'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_use_cases.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/connector_manifest.py` | 수정 (사례 읽기와 카탈로그 칸) |
| `hermes/connectors/gmail/assistant.json` | 수정 (사례) |
| `hermes/connectors/naver-shopping/assistant.json` | 수정 (사례) |
| `hermes/connectors/naver-blog/assistant.json` | 수정 (사례) |
| `hermes/connectors/tossinvest/assistant.json` | 수정 (사례) |
| `hermes/connectors/README.md` | 수정 (사례 선언) |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 (카탈로그 응답의 사례 칸) |
| `hermes/tests/test_connector_use_cases.py` | 신규 |
| `hermes/tests/test_connectors_contract.py` | 수정 (실제 플러그인의 사례가 모두 통과) |
