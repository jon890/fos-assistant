# 안정 플러그인과 실험 플러그인 기술 설계

스펙: [`spec.md`](spec.md)(확인 2026-12-02). 지금 동작은 [플러그인 연결](../connector/flow.md) 과 [`connectors/README.md`](../../../../connectors/README.md) 가 갖고, 이 설계는 바뀌는 곳만 적는다.
PR 은 스펙 DECISION5 대로 둘이다. PR1 은 대표 설명만, PR2 는 등급 선언부터 화면과 사용 사례 추천까지다.
경로는 플러그인 폴더를 루트 `connectors/` 로 모은 #1001 뒤의 main 기준이다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | PR1. 저장소 플러그인 다섯의 `assistant.json` `description` 을 고쳐 쓴다. 목록 카드(`connector-catalog.tsx`)와 상세 머리(`connector-identity.tsx` 의 `ConnectorHeading`)는 이미 같은 칸을 그리므로 화면 코드는 바꾸지 않는다. 쓰는 기준은 `connectors/README.md` 에 적고, 로그인 문구가 다시 들어오지 않게 계약 테스트가 본다(아래 "PR1 대표 설명") |
| REQ2 | PR2. `assistant.json` 의 새 선택 칸 `tier` 를 대시보드 plugin 이 `stable` 이나 `experimental` 로 정규화해 카탈로그에 낸다. `stable` 이 아니면 모두 실험이다. Control Plane 은 `ConnectorAppearance` 로 받아 연결 목록 응답에 넣고, 웹이 그 칸으로 구역을 고른다(아래 "PR2 등급 선언" 부터 "PR2 연결 화면") |
| REQ3 | PR2. 웹이 연결 목록을 안정, 실험 구역으로 나누고 위쪽 탭이 같은 화면의 구역으로 스크롤한다. 필터와 저장한 로그인은 [대화로 하는 서비스 연결](../chat-service-connection/design.md) PR3 이 만들고, 두 PR 가운데 나중에 머지되는 쪽이 합친다(아래 "PR2 연결 화면"). 등급은 연결 권한 판정에 들어가지 않는다 |
| REQ4 | PR2. `UseCases.board` 가 안정이 아닌 플러그인의 사례를 위와 아래 묶음 모두에서 뺀다. 플러그인이 필요 없는 사례(`use-cases/general.json`)는 그대로다 |
| REQ5 | PR2. 등급은 화면 구역과 사용 사례 묶음에만 쓴다. 연결, 바인딩, 도구 정책, 승인, 설치 코드는 `tier` 를 읽지 않는다. 카탈로그에서 빠진 연결은 `ConnectorAppearance.NONE` 이라 실험 구역에 보이고 지금처럼 상태 확인과 해제가 된다 |

## 책임과 경계

등급의 원본은 플러그인 폴더의 `assistant.json` 이다(스펙 DECISION4). 데이터베이스에 두지 않는다.

| 자리 | 맡는 것 |
| --- | --- |
| 플러그인 폴더 | `assistant.json` 의 `description`(PR1)과 `tier`(PR2) |
| 대시보드 plugin(`hermes/plugins/dashboard-profile-api/`) | `connector_manifest.py` 가 `tier` 를 정규화해 manifest 와 카탈로그 응답에 넣는다 |
| Control Plane `hermes` | `ConnectorAppearances.read` 가 `tier` 를 다시 정규화해 `ConnectorAppearance` 에 담는다 |
| Control Plane `connector.connection` | 연결 목록 응답 `ConnectorView` 에 `tier` 를 넣는다. 저장하지 않는다 |
| Control Plane `usecase` | `UseCases.board` 가 안정 플러그인의 사례만 묶음에 넣는다 |
| 웹 | 응답의 `tier` 를 복사하고, `/connections` 의 구역과 탭을 그린다 |

Control Plane 과 웹은 플러그인 이름을 모른다(rule-65, `test/repo/connector-neutral.test.ts`). 새 코드는 `stable`, `experimental` 두 값만 다루고, 어느 플러그인이 안정인지는 선언이 정한다.

에이전트 도구를 기본으로 여는 일이 같은 날 따로 진행된다. 등급이 도구 권한을 막는 데 쓰이지 않게, `tier` 를 읽는 곳은 위 표의 화면 표시와 사용 사례 묶음뿐이다. `ConnectorToolPolicies`, 바인딩 설치, MCP 도구, 승인 판정은 바꾸지 않는다.

## 인터페이스와 데이터

### PR1 대표 설명

대상은 `connectors/{gmail,naver-blog,naver-shopping,tossinvest}/assistant.json` 과 `connectors/career/assistant.json` 의 `description` 이다. 금융 워크벤치는 다른 저장소의 플러그인이고 스펙 REQ1 의 대상이 아니다.

쓰는 기준은 `connectors/README.md` 의 "assistant.json" 표에서 `title`, `description` 줄에 더한다.

- 지금 구현된 동작으로 할 수 있는 일을 쓴다. 읽기와 쓰기를 나눠 적는다
- 사용자 승인이 필요한 중요한 작업과 하지 않는 일(발행하지 않음, 결제는 사용자가 함)을 밝힌다
- 로그인 절차나 로그인한 브라우저를 전제로 하는 문구("내 브라우저" 에 로그인해 둔, 로그인한 계정으로)를 쓰지 않는다. 사이트 로그인 안내는 [대화 안 로그인 카드](../../browser/in-chat-login/spec.md)가 맡는다(스펙 DECISION8)
- 도구마다의 세부 규칙(일반 브라우저 도구의 화면 조작 승인 등)은 대표 설명에 늘어놓지 않는다. 그 내용은 도구 설명과 README 가 갖는다

네이버 쇼핑은 PR1 시점에 머지된 동작을 쓴다. 대화로 하는 쇼핑 구매(#1087)가 결제 범위를 바꾸면 그 구현 PR 이 대표 설명도 함께 고친다.
문구 자체는 구현 계획에서 정한다.

`assistant.json` 은 설치되는 파일이라 [플러그인 버전](../plugin-version/design.md)의 검사가 다섯 플러그인 모두의 버전 올림과 `CHANGELOG.md` 항목을 요구한다. 항목 줄은 "플러그인 소개 문구를 다듬었어요" 처럼 사용자 말로 쓴다.

**자동 생성 자료.** `test/resources/connector-argument-catalog.json` 과 `connector-argument-masked-catalog.json` 이 Gmail, 네이버 블로그의 `description` 원문과 카탈로그 칸 목록을 담는다. `hermes/plugins/dashboard-profile-api/tests/test_connector_argument_labels.py` 가 `export_argument_catalog.py --check` 로 대조하므로 PR1(설명)과 PR2(`tier` 칸) 모두 이 자료를 다시 만든다. PR2 는 `test_connector_manifest.py` 의 카탈로그 칸 집합 단언에도 `tier` 를 더한다.

**로그인 문구 검사.** `hermes/tests/connectors/test_connectors_contract.py` 가 저장소 플러그인의 `description` 에 `로그인` 과 `내 브라우저` 가 없는지 본다. 기준을 README 에만 두면 다음 플러그인이 같은 문구를 다시 쓴다.

### PR2 등급 선언

`assistant.json` 의 새 선택 칸이다.

| 칸 | 규칙 |
| --- | --- |
| `tier` | `"stable"` 이면 안정이다. 없거나 `"experimental"` 이면 실험이다. 그 밖의 값은 실험으로 읽고 대시보드가 경고 한 줄(플러그인 번호와 칸 이름)을 남긴다 |

정규화는 `link_kind` 와 같되, 모르는 값에 경고 한 줄을 더한다. 틀린 값 하나로 플러그인을 카탈로그에서 빼지 않는다. 카탈로그는 도구 정책 판정과 바인딩 설치에도 쓰이기 때문이다.
알 수 없는 값을 안정으로 올리지 않는 쪽이 기본이다. 안정 구역은 플러그인 관리자가 명시한 것만 보인다(스펙 REQ2 의 "등급 선언이 없으면 실험").

| 플러그인 | 선언 |
| --- | --- |
| Gmail, 네이버 블로그, 네이버 쇼핑, GitHub | `"tier": "stable"` |
| 토스증권, 커리어, 금융 워크벤치, 표준 플러그인(`assistant.json` 없음), 그 밖의 원격 플러그인 | 선언 없음. 실험으로 읽는다 |

실험 플러그인은 `"experimental"` 을 따로 적지 않는다. 토스증권처럼 보호 선언이 있는 플러그인은 `assistant.json` 이 바뀔 때마다 열린 승인이 무효가 되므로(아래 "실패와 일관성"), 뜻이 같은 선언으로 그 비용을 한 번 더 치르지 않는다. `test_connectors_contract.py` 는 저장소 플러그인의 `tier` 가 있으면 두 값 가운데 하나인지 본다.
PR2 는 안정 셋의 `assistant.json` 만 바꾸므로 그 셋의 버전을 올리고 `CHANGELOG.md` 항목을 쓴다.

### PR2 카탈로그 응답(대시보드 → Control Plane)

`_load_connector` 가 manifest 에 `"tier"` 를 넣고 `_connector_catalog_response` 가 항목마다 `"tier": "stable" | "experimental"` 을 늘 낸다. 표준 플러그인은 `"experimental"` 이다.
옛 Control Plane 의 `ConnectorCatalogDecoder` 는 칸을 이름으로 꺼내 읽으므로 모르는 칸을 무시한다(rule-66). 원본 문서는 [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 카탈로그 절이다.

### PR2 Control Plane

`ConnectorAppearance` 에 `String tier` 를 더한다. compact 생성자가 `"stable"` 이 아니면 `"experimental"` 로 바꾸고, `boolean stable()` 을 둔다. `linkKind` 와 같은 꼴이다. 기존 짧은 생성자와 `NONE` 은 실험이다.
`ConnectorAppearances.read` 가 카탈로그 항목의 `tier` 를 읽는다. 문자열이 아니면 null 로 넘겨 실험이 된다.

| 자리 | 바뀌는 것 |
| --- | --- |
| `ConnectorAppearance` | `tier` 칸과 `stable()` |
| `ConnectorAppearances.read` | `tier` 읽기 |
| `ConnectionDtos.ConnectorView` | `tier` 칸(`"stable"`, `"experimental"`) |
| `UseCases.board` | `summary.available()` 다음에 `summary.appearance().stable()` 이 아니면 건너뛴다. 위 묶음(쓸 수 있는 사례)과 아래 묶음(연결하면 쓸 수 있는 사례) 모두다 |

### PR2 연결 화면

| 자리 | 바뀌는 것 |
| --- | --- |
| `web/packages/shared/src/lib/connection.ts` | `ConnectorSummary` 에 `tier?: "stable" \| "experimental"` |
| `web/src/lib/connection-route.ts` 의 `safeSummary` | `item.tier === "stable" ? "stable" : "experimental"` 로 복사한다. 옛 응답에는 칸이 없어 모두 실험이다 |
| `web/src/components/connector/connector-catalog.tsx` | 플러그인을 "안정", "실험" 구역으로 나누고 위쪽에 두 탭을 둔다 |

화면 규칙은 이렇다.

- 구역 순서는 안정, 실험이다. 항목이 없는 구역은 그리지 않는다. 탭은 구역이 둘일 때만 그린다
- 탭은 페이지를 옮기지 않고 같은 화면의 구역 제목으로 스크롤한다. 주소의 질의(`filter`)를 바꾸지 않는다. 앵커로 할지 `scrollIntoView` 로 할지는 구현 계획에서 정한다
- 탭은 이동 링크이고 선택 상태를 갖는 탭 목록(`role="tablist"`)이 아니다. 이동한 구역 제목에 초점이 가게 한다
- 구역 안의 카드와 "연결하기" 는 등급과 상관없이 같다. 실험 구역이라고 단추를 감추거나 연결을 막지 않는다(스펙 DECISION1, DECISION6)

**대화로 하는 서비스 연결 PR3 과의 순서.** 그 PR3 이 필터("전체", "연결함", "연결 안 함")와 저장한 로그인 목록, "연결하기" 의 대화 이동을 만든다. 이 PR2 는 그 PR 을 기다리지 않는다.

| 먼저 머지되는 것 | 이 PR2 의 화면 | 나중 PR 이 할 일 |
| --- | --- | --- |
| 이 PR2 | 지금 화면의 "연결한 서비스", "연결할 수 있는 서비스" 두 묶음을 등급 구역으로 바꾼다. 구역 안은 연결한 것을 먼저, 연결하지 않은 것을 뒤에 둔다. 카드의 연결 상태 표시는 지금처럼 있다 | 대화 연결 PR3 이 필터를 등급 구역보다 먼저 적용하고, 구역 안의 순서를 서비스 이름 순으로 바꾸고, 저장한 로그인을 등급 구역 뒤에 둔다 |
| 대화 연결 PR3 | 필터를 통과한 플러그인을 등급 구역으로 나누고, 저장한 로그인과 "지운 로그인의 기록" 은 등급 구역 뒤에 둔다 | 없음 |

어느 쪽이 먼저든 마지막 화면은 스펙 REQ3 과 같다. 스펙 REQ3 의 필터 유지와 "연결하기" 의 대화 이동은 두 PR 이 모두 머지된 뒤 확인한다.
먼저 나가는 경우에 두 묶음을 지우는 것은 등급 구역과 연결 상태 묶음이 겹쳐 네 묶음이 되지 않게 하려는 것이다. 연결 상태는 카드 표시로 계속 보인다.

## 실패와 일관성

트랜잭션과 경쟁은 해당 없다. 등급은 저장하지 않고 카탈로그를 읽을 때마다 선언에서 만든다.
`tier` 가 틀리면 그 플러그인은 실험으로 보이고 나머지 동작은 그대로다. 카탈로그를 읽지 못하면 사용 사례 탭은 지금처럼 플러그인이 필요 없는 사례만 보인다.

배포 순서는 결과의 정확성에 영향이 없고, 사이에 화면이 잠시 다르게 보일 뿐이다.

| 배포 상태 | 결과 |
| --- | --- |
| 새 대시보드 plugin, 옛 Control Plane | `tier` 를 읽지 않아 지금 화면과 사용 사례 그대로다 |
| 옛 대시보드 plugin, 새 Control Plane | 모든 플러그인이 실험이다. 연결 화면에는 실험 구역만 보이고, 사용 사례 탭에는 플러그인이 필요 없는 사례만 보인다. 대시보드 plugin 을 배포하면 풀린다 |
| 새 Control Plane, 옛 웹 | 웹이 `tier` 를 읽지 않아 연결 화면은 지금 그대로다. 사용 사례 묶음은 서버가 정하므로 새 규칙이 적용된다 |

둘째 줄을 짧게 하려고 운영 배포는 대시보드 plugin 을 Control Plane 과 같은 배포나 그 앞에 둔다. 배포 절차는 운영 저장소가 갖는다.

**보호 선언의 해시.** 대시보드 plugin 은 보호 선언(`execution_guard`)이 있는 플러그인의 `assistant.json` 전체를 해시해 `execution_guard_manifest_sha256` 로 낸다(`connector/guard/core.py`). `description` 과 `tier` 도 그 안에 든다. 바인딩에 저장된 해시와 다르면 준비가 거절된다(`connector/guard/core.py`, `connector_prepare.py`).

| PR | 해시가 바뀌는 플러그인 | 결과 |
| --- | --- | --- |
| PR1 | 토스증권, 네이버 쇼핑 | 배포 때 열린 금융 승인과 구매 승인이 무효가 된다. 연결 자동 반영([ADR-20261204 / connector-apply](../../../../connectors/docs/adr/ADR-20261204-connector-apply.md))이 바인딩에 새 선언을 넣을 때까지 두 플러그인의 준비가 거절된다 |
| PR2 | 네이버 쇼핑 | 같다. 토스증권은 선언을 바꾸지 않아 그대로다 |

[토스증권 조건주문 설계](../tossinvest-conditional-order/design.md) 의 PR4 도 운영 manifest 를 바꿔 같은 영향이 있다. 두 PR 의 배포는 정기 작업과 열린 승인이 없는 시간에 한다. 배포한 뒤 두 플러그인의 바인딩이 새 선언을 받아 준비가 다시 되는지 확인하고, 자동 반영이 맞추지 못하면 첫 실제 사용 전에 연결을 다시 동기화한다. 배포 절차는 운영 저장소가 갖는다.

카탈로그에서 빠진 연결(`available` 거짓)은 `NONE` 이라 실험 구역에 보인다. 안정 플러그인이 잠시 운영 목록에서 빠져도 그 연결은 실험 구역에서 상태 확인과 해제가 된다. 지금도 그 연결은 "쓸 수 없는" 표시로 따로 보이므로 등급이 바뀌는 것보다 연결을 놓치지 않는 쪽을 택한다.

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | `test_connectors_contract.py` 가 저장소 플러그인 `description` 의 로그인 문구를 본다. 다섯 문구는 diff 로 읽어 스펙 REQ1 의 기준(할 수 있는 일, 승인 범위, 네이버 쇼핑의 결제 범위)과 대조한다. 목록과 상세가 같은 칸을 그리는 것은 기존 웹 테스트가 본다. 로그인 카드는 PR1 이 바꾸지 않으므로 기존 대화 안 로그인 테스트가 계속 본다 |
| REQ2 | 대시보드 plugin 테스트(`hermes/plugins/dashboard-profile-api/tests/test_connector_manifest.py` 쪽)가 `stable`, `experimental`, 없음, 틀린 값, 표준 플러그인을 보고, 계약 테스트가 저장소 플러그인의 선언 값이 두 값 가운데 하나인지 보고, 안정 셋의 선언은 diff 로 확인한다. 금융 워크벤치 사본(`hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology/`)이 실험으로 나오는지 `test_connector_workbench_plugin.py` 가 본다. Control Plane 의 decoder 테스트가 같은 입력을 다시 정규화하는지 본다 |
| REQ3 | 웹 컴포넌트 테스트가 두 구역의 순서, 빈 구역과 탭이 빠지는 것, 탭 이동 뒤 주소의 질의가 그대로인 것, 실험 구역의 "연결하기" 를 본다. 대화 연결 PR3 과 합친 뒤의 필터 조합은 나중에 머지되는 PR 의 웹 테스트가 본다 |
| REQ4 | `UseCases` 단위 테스트가 실험 플러그인의 사례가 연결 여부와 관계없이 두 묶음에서 빠지는 것과, 플러그인이 필요 없는 사례가 남는 것을 본다 |
| REQ5 | Control Plane 테스트가 카탈로그에서 빠진 연결이 실험으로 나오는지 본다. 도구 정책, 바인딩, 승인 코드가 `tier` 를 읽지 않는 것은 diff 로 확인한다(`git grep` 으로 `tier` 의 사용처를 위 "책임과 경계" 표와 대조) |

배포한 뒤 코디네이터가 "외부 서비스 연결" 화면의 두 구역과 탭, 사용 사례 탭을 한 번 확인한다. PR1 과 PR2 의 배포 뒤에는 위 "보호 선언의 해시" 의 플러그인이 연결 확인에서 준비된 상태로 돌아오는지도 본다. 대화 동작을 바꾸지 않으므로 품질 묶음 문항은 더하지 않는다.

## 다른 기능의 규칙 변경

| 변경 | 고칠 파일 | 언제 |
| --- | --- | --- |
| 대표 설명의 기준 | [`connectors/README.md`](../../../../connectors/README.md) 의 "assistant.json" 표 | PR1 |
| `tier` 칸 | 같은 표, [ADR-20261008 / connector-card](../../../../connectors/docs/adr/ADR-20261008-connector-card.md) 의 칸 표에 `link_kind` 와 같은 규칙의 한 줄, [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 카탈로그 절. 이 README 는 rule-65 검사(`test/repo/connector-neutral.test.ts`)가 보는 `hermes/plugins` 아래라 서비스 이름을 예로 쓰지 않는다 | PR2 |
| 사용 사례 묶음에서 실험 플러그인을 뺌 | [기본 대화 하나 설계](../../chat/single-chat-ui/design.md) 의 "사용 사례(PR1, PR2)" 에 한 줄 | PR2 |
| 연결 화면의 등급 구역과 저장한 로그인의 자리 | [대화로 하는 서비스 연결 설계](../chat-service-connection/design.md) 의 "PR3 연결 관리 화면" | 이 설계 PR. 저장한 로그인을 플러그인과 이름 순으로 섞던 문장을 등급 구역 뒤로 바꾸고 이 설계를 가리킨다 |
| 연결 화면의 목록 순서 | [플러그인 연결](../connector/flow.md) 의 옛 "외부 서비스 연결 화면" 에서 "연결한 서비스를 먼저, 연결할 수 있는 서비스를 다음에" 문장을 등급 구역으로 바꾸고 이 기능을 가리킨다 | PR2 |
| 연결 화면에 보이는 것 | 이 기능의 [`README.md`](README.md) | PR2 |

## 결정 기록

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 등급을 플러그인 선언에서 읽어 카탈로그로 전한다 | architecture | 필요 없음. 스펙 DECISION4 와 [ADR-20261008 / connector-card](../../../../connectors/docs/adr/ADR-20261008-connector-card.md) 의 카드 칸 처리 안의 선택이다 | `connectors/README.md` 의 "assistant.json"(PR2 가 쓴다) |
| 등급은 화면과 사용 사례 묶음에만 쓴다 | domain-policy | 필요 없음. 스펙 DECISION6 이 정했고 이 설계의 "책임과 경계" 가 자리를 정한다 | 이 설계 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 선언 칸의 이름과 값 | `tier`, `"stable"` 과 `"experimental"` | 작성자 | 기능 이름(`connector-tiers`)과 같고, 값이 화면의 "안정", "실험" 과 하나씩 맞는다 |
| DECISION2 | 모르는 값의 처리 | 실험으로 읽고 경고 한 줄. 플러그인은 빼지 않는다 | 작성자 | 스펙 REQ2 가 선언 없음을 실험으로 정했다. 오타가 안정으로 올라가면 확인하지 않은 플러그인이 안정 구역에 보인다. `link_kind` 와 같은 정규화에 경고 한 줄을 더했다. 대시보드와 Control Plane 이 같은 입력에 같은 값을 낸다 |
| DECISION3 | 등급이 Control Plane 안에서 타는 길 | `ConnectorAppearance` 에 둔다 | 작성자 | 아이콘, 링크, 버전과 같이 화면의 겉모습 칸이다. 같은 길을 타면 `ConnectorSummary` 생성자를 늘리지 않고, 카탈로그에서 빠진 연결도 `NONE` 으로 저절로 실험이 된다(REQ5) |
| DECISION4 | Java 의 값 타입 | enum 대신 정규화한 문자열과 `stable()` | 작성자 | 저장하지 않는 화면 분류이고 Control Plane 의 안전 판정에 쓰지 않는다("모델 판단을 구조로 정하는 범위"). `linkKind` 와 같은 꼴로 둔다 |
| DECISION5 | 실험 플러그인의 명시 선언 | 적지 않는다. 안정 셋만 `"stable"` 을 적는다 | 작성자 | 선언 없음이 실험이라 뜻이 같다. 토스증권의 `assistant.json` 을 바꾸면 보호 선언의 해시가 바뀌어 열린 금융 승인이 무효가 되므로, 표시만을 위한 선언으로 그 비용을 치르지 않는다 |
| DECISION6 | 대표 설명의 로그인 문구 | 계약 테스트가 `로그인`, `내 브라우저` 를 막는다 | 작성자 | 스펙 REQ1 의 "로그인 문구를 빼고 쓴다" 를 README 의 안내만으로 두면 다음 플러그인이 다시 쓴다 |
| DECISION7 | 대화 연결 PR3 과의 순서 | 기다리지 않는다. 나중에 머지되는 쪽이 필터와 등급 구역을 합친다 | 작성자 | 대화 연결 PR3 은 아직 시작하지 않았다. 마지막 화면은 어느 순서든 스펙 REQ3 과 같고, 먼저 나가는 경우의 중간 화면도 연결 상태 표시를 잃지 않는다 |
| DECISION8 | 먼저 나가는 경우 지금 두 묶음의 처리 | 등급 구역으로 바꾸고, 구역 안은 연결한 것을 먼저 둔다 | 작성자 | 연결 상태 묶음과 등급 구역을 겹치면 네 묶음이 되어 탭 하나가 가리키는 자리가 흐려진다 |
| DECISION9 | 탭의 접근성 모양 | 이동 링크. 선택 상태를 갖는 탭 목록이 아니다 | 작성자 | 탭이 내용을 바꾸지 않고 같은 화면의 구역으로 스크롤만 한다(스펙 DECISION1). 탭 목록 역할을 쓰면 화면 읽기 도구가 내용이 바뀐다고 읽는다 |
