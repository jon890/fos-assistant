# 금융 워크벤치 플러그인

상태: 구현됨

covers: `hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology/`, `hermes/plugins/dashboard-profile-api/tests/test_connector_workbench_plugin.py`

사용자의 금융 온톨로지 워크벤치를 조회하고, 체결을 기록하고, 해석을 제안으로 올리는 플러그인을 이 저장소가 받는 방식이다.
투자 판단을 "세상의 변화 → 병목 → 산업 → 기업 → 밸류에이션(시나리오) → 투자 결정" 으로 연결한 그래프이고, 근거 문서와 검토 상태가 있는 주장, 개념, 사용자별 공부 목록을 갖는다.
연결, 조회, 기록과 제안, 오류의 흐름과 등록 칸, 도구 정책, 보안은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 요구는 [스펙](spec.md) 이 갖는다.

**체결 사실은 바로 저장하고, 모델이 해석한 것은 제안으로 올린다.** 사용자 결정(2026-10-25)이다.
토스증권 체결은 금액과 수량까지 워크벤치에 들어가고 워크벤치에서 주인만 본다.
투자 결정 만들기, 체결과 결정 연결하기, 근거 연결하기, 공부 메모, 온톨로지 변경은 사람이 워크벤치의 "더보기 → 제안" 에서 승인해야 반영된다. 워크벤치 쪽 결정은 그 저장소의 ADR-013 이다.

**도구 정책은 워크벤치 저장소의 `plugin/assistant.json` 이 선언한다.** `.mcp.json` 에는 헤더가 없어 선언 없이 받으면 토큰 칸이 생기지 않고, 헤더를 `.mcp.json` 에 넣으면 Claude Code 와 Codex 의 OAuth 사용자가 깨진다(사용자 결정 2026-11-02).

처음 볼 곳은 이렇다.

- 플러그인 본체: 워크벤치 저장소 [`jon890/fos-graphrag`](https://github.com/jon890/fos-graphrag) 의 `plugin/`(이름 `valuation-ontology`, 화면 제목 "금융 워크벤치"). 도구는 그 저장소의 서버가 연 원격 MCP(`/mcp`)에 있고, 도구의 입력과 결과, 오류는 그 저장소 API 계약 문서의 "원격 MCP" 절이 갖는다.
- 이 저장소의 사본과 검사: `hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology/` 는 그 플러그인의 사본이고(`assistant.json` 과 Claude Code manifest 는 서비스 주소만 예시 값으로 바꿨고, `.mcp.json` 의 주소도 바꿔 둔 예시 값이다. Codex manifest 와 스킬은 검사에 필요한 칸만 남겼다) `test_connector_workbench_plugin.py` 가 카탈로그와 설치, 정책을 본다. 워크벤치의 `assistant.json` 이 바뀌면 사본도 고친다.
- 받는 규칙은 [ADR-20261026 / remote-mcp-plugin](../../../../connectors/docs/adr/ADR-20261026-remote-mcp-plugin.md) 이 갖고, 플러그인 공통 계약은 [플러그인 연결](../connector/flow.md) 과 [플러그인 도구 정책](../connector-policy/flow.md) 이 갖는다.

## 실제 계정으로 확인할 것

배포 뒤 소유자가 자기 워크벤치 계정으로 한 번 확인한다. 실행 방법과 운영 값은 운영 저장소가 갖는다.

1. 운영 목록을 바꾼 뒤 카탈로그에 「금융 워크벤치」 가 보이는지
2. 워크벤치에서 발급한 토큰으로 등록하면 확인 도구가 표시 이름과 범위를 읽는지, 폐기한 토큰은 거절되는지
3. 토스증권을 붙인 에이전트에 함께 붙는지
4. 대화에서 보유 종목 하나를 물으면 토스증권의 보유와 워크벤치의 결정, 시나리오가 함께 나오는지
5. 그 결정으로 근거 따라가기를 물으면 비어 있는 단계가 그렇다고 나오는지
6. 「조회와 기록」 토큰으로 토스증권 체결 하나를 기록하면 승인 카드를 거쳐 워크벤치의 내 체결에 금액과 수량이 보이고, 같은 체결을 다시 시키면 `existing` 으로 끝나는지
7. 체결과 결정을 잇는 제안이 워크벤치의 「더보기 → 제안」 에 대기로 보이는지
8. 「조회만」 토큰으로 바꾸면 기록이 범위 부족으로 끝나고 새 토큰을 발급하라는 안내가 나오는지
