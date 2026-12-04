# fos-assistant

[English](README.md) | 한국어

모델에도 어떤 제품에도 종속되지 않고, 쓰는 사람 자신의 것인 개인 AI 비서다.
Nous Research 의 [Hermes Agent](https://github.com/NousResearch/hermes-agent) 위에 얹는 self-hosted Control Plane 과 웹이고, 범용 플러그인과 자기 에이전트를 연결해 자기만의 agentic workflow 를 만든다.
기억에는 사용자가 직접 말하거나 쓰거나 받아들인 것만 남는다.
에이전트는 묻기 전에 먼저 살펴보고 제안할 수 있지만, 무엇까지 할지는 모델이 아니라 Control Plane 의 규칙이 정한다.
같은 목적을 가진 사람들은 그룹(예: 가족)으로 함께 쓰고, 에이전트는 각자 갖는다.

제품 이름은 아직 정하지 않았다. 지금은 `fos-assistant` 라고 부른다.

## 한눈에 보기

아래 화면에 보이는 값은 모두 지어낸 데모 데이터다.
브라우저 검사와 같은 로컬 구성에서 스크립트가 찍었고, 실제 운영 화면은 찍지 않았다.

**비서와 대화한다.** 대화는 기본 비서와의 대화 하나다. 넓은 화면은 옆 막대, 휴대폰은 아래 탭 바로 대화, 사용 사례, 연결, 설정 네 곳을 오간다. 글을 쓰거나 추천 질문을 누르고, 모델 단계는 Instant 부터 Pro 까지에서 고른다.

![옆 막대의 네 곳과, 입력창 위에 Instant 부터 Pro 까지 다섯 단계를 펼친 목록, 추천 질문 넷이 있는 대화 첫 화면](docs/images/tour-01-conversation.png)

**일하는 과정을 본다.** 답을 만드는 동안 도구 호출과 도우미 에이전트가 한 줄씩 보인다.

![기억 읽기, 검색, 도우미 에이전트 둘, 웹 페이지 읽기가 한 줄씩 보이는 진행 중인 답](docs/images/tour-02-working.png)

**쓰기 전에 승인한다.** 외부 서비스에 쓰는 플러그인 호출은 보낼 내용을 그대로 보이는 카드에서 승인을 기다린다. 카드는 옆 패널의 「맡긴 일」 탭에 있다.

![옆 패널의 맡긴 일 탭에 메모의 제목과 본문, 승인과 거절 단추가 있는 플러그인 쓰기 승인 카드](docs/images/tour-04-approval.png)

**무엇을 기억할지 정한다.** 바깥 글을 읽지 않은 대화에서 직접 말한 사실은 에이전트가 바로 기억하고, 답 아래에서 고치거나 되돌릴 수 있다. 그 밖에 에이전트가 남기는 기억은 제안으로 남고, 사용자가 받아들인 뒤에야 다음 대화에 쓰인다.

![설정 안의 기억 화면에, 생활 비서가 남긴 검토할 기억 둘과 그 아래 받아들인 개인 기억과 그룹 기억이 있다](docs/images/tour-05-memory.png)

<details>
<summary>화면 더 보기: 휴대폰, 실행 트리, 문서, 에이전트 설정, 외부 서비스 연결, 사용 사례, 사용량과 비용</summary>

**휴대폰.** 휴대폰에서는 네 곳이 아래 탭 바에 있다.

![아래 탭 바 위에 나들이 장소를 묻는 질문과 비서의 답이 있는 휴대폰 대화 화면](docs/images/tour-09-phone.png)

**실행 트리.** 끝난 답을 열면 그 답이 한 일을 옆 패널에서 차례로 본다.

![표가 있는 끝난 답과, 그 실행의 도구 호출과 도우미 에이전트를 나열한 옆 패널](docs/images/tour-03-run-tree.png)

**문서와 collection.** 긴 글은 collection 에 속한 문서로 둔다. 모든 문서는 암호화해 저장한다.

![기억 화면의 문서 탭에 건강과 집 collection 에 속한 문서 둘이 있다](docs/images/tour-08-documents.png)

**에이전트 설정.** 에이전트의 성격과 소개를 쓴다.

![성격을 쓰는 글 칸과 그 아래 이름과 한 줄 소개를 쓰는 소개 절이 있는 에이전트 상세 화면](docs/images/tour-06-agent.png)

**외부 서비스 연결.** 쓰는 서비스의 계정을 플러그인마다 연결한다.

![연결할 수 있는 서비스로 메모와 가족 일정 카드 둘이 있고 각각 연결하기 단추가 있는 연결 화면](docs/images/tour-10-connections.png)

**사용 사례.** 지금 맡길 수 있는 일을 카드로 보고, 고르면 비서에게 바로 맡긴다.

![날씨 정리, 저녁 메뉴, 나들이 코스 같은 카드마다 시작하기 단추가 있는 사용 사례 화면](docs/images/tour-11-use-cases.png)

**사용량과 비용.** 관리자는 에이전트별 실행 수를 보고, 구독제로 돌린 실행은 API 가격으로 환산한 금액으로 본다.

![이번 달 합계와 에이전트별 실행 수, 환산 비용, 토큰 수 표가 있는 사용량 화면](docs/images/tour-07-usage.png)

</details>

사진을 찍는 스크립트는 `web/test/screenshots/tour.shots.ts`(`web/` 에서 `pnpm screenshots`)다.
예약 작업 화면은 아직 이 둘러보기에 찍지 않았다.

## 만드는 까닭

특정 모델이나 제품에 종속되지 않고, 자유로운 개인 누구나 자기 비서를 갖게 되기를 바란다.
그러려고 여러 범용 플러그인을 연결해 자기만의 agentic workflow 를 만들 수 있게 하는 것이 목표다.

- **모델에 종속되지 않는다.** 대화는 Instant, Medium, High, Extra High, Pro 가운데 한 단계를 고르고, 그 단계가 실제로 어느 모델인지는 Control Plane 의 데이터베이스가 정책으로 갖는다. 런타임도 떨어져 있다. 에이전트를 돌리는 것은 Hermes Agent 이고, 이 저장소는 누가 무엇을 쓸 수 있는지 정하고 화면을 만들고 쓴 것을 기록한다.
- **제품에 종속되지 않는다.** 플러그인은 plugin 의 `assistant.json` 이 선언하고, Control Plane 은 범용 흐름만 갖는다. 서비스마다 다른 동작은 플러그인이 갖고, Control Plane 은 원격 서버 주소를 대시보드 카탈로그에서 받는다. 플러그인을 더할 때는 plugin 에 `assistant.json` 을 두고 Hermes 대시보드의 플러그인 목록에 등록한다([ADR-20261204 / connector-generic-connection](backend/docs/adr/ADR-20261204-connector-generic-connection.md)).
- **자기 것이다.** 에이전트가 쓰는 도구와 기억, 대화가 쓰는 모델 단계를 그 사람이 정한다.
- **이 비서가 사용자에 대한 장기 지식의 기준 원본이다.** 에이전트는 허용된 collection 만 읽고, 모든 항목의 제목과 본문은 암호화해 저장한다.

범용 플러그인은 이 저장소의 `connectors/` 에 두고 여기서 유지보수한다([ADR-20261203 / general-purpose-plugins](hermes/docs/adr/ADR-20261203-general-purpose-plugins.md)).
지금 있는 플러그인은 아래와 같다.

- **Gmail**: 메일과 필터를 찾고 읽는 것은 묻지 않고 하고, 초안 만들기와 보내기와 답장, 라벨 관리와 필터 변경은 승인한 뒤에만 한다. 메일을 휴지통으로 옮기거나 지우지 않는다.
- **네이버 블로그**: 「내 브라우저」 에 로그인해 둔 네이버 계정으로, 승인한 글을 대화에 올린 사진과 함께 네이버 블로그에 임시저장한다. 발행하지 않는다.
- **네이버 쇼핑**: 「내 브라우저」 에 로그인해 둔 네이버 계정으로 상품과 지난 구매 내역을 찾고 상품 정보를 읽으며, 승인한 상품 하나를 네이버 주문서까지 채운다. 결제 단추는 누르지 않고 결제는 사람이 하며, 결제 뒤 주문이 들어갔는지 확인한다.
- **토스증권**: 자기 계좌의 보유 종목과 시세, 주문 가능 현금, 주문 내역, 조건주문을 읽고, 업종과 순위, 시장 지표를 조회한다. 승인한 일반 주문과 조건주문만 한 건씩 넣거나 취소하고, 정정은 하지 않는다. 연결 하나는 실행 공간이 있는 에이전트 하나에만 붙는다.

한 집이나 한 조직만 쓰는 서비스의 플러그인은 그 서비스의 저장소에 둔다. 지금 붙어 있는 가계부가 그렇다.
커리어 플러그인만 예외다. 이 서비스 전용이지만 이 저장소의 `connectors/career/` 에 둔다. GitHub 프로필 README 와 원티드 이력서를 읽고 승인받아 반영하며, 지원 준비를 돕는 스킬을 갖는다([`docs/features/connectors/connector/README.md`](docs/features/connectors/connector/README.md), [커리어 ADR 목록](connectors/career/docs/adr/INDEX.md)).
서비스가 MCP 를 직접 열면 그 저장소의 플러그인을 원격 MCP 플러그인으로 받는다. 금융 워크벤치가 그렇다. 투자 결정과 근거 사슬을 읽고, 승인한 체결 기록과 제안만 쓴다. 토스증권과 같은 에이전트에 붙여 보유 종목과 투자 근거를 함께 본다([ADR-20261026 / remote-mcp-plugin](hermes/docs/adr/ADR-20261026-remote-mcp-plugin.md)).
범용 플러그인을 늘리는 것은 진행하고 있는 방향이고, 이미 끝난 일이 아니다.

## 다른 선택지와 다른 점

비슷한 일을 하는 도구가 이미 있고, 그 가운데 여럿은 이 프로젝트보다 훨씬 성숙했다.
아래 표는 각 도구가 무엇인지를 되도록 그 도구의 공식 문서에 적힌 대로 옮기고, 이 프로젝트가 다르게 하는 것을 적는다.

| 선택지 | 무엇인지 | 이 프로젝트가 다른 점 |
| --- | --- | --- |
| ChatGPT, Claude 같은 호스팅 비서 앱 | 모델을 만든 회사가 운영하고 설치할 것이 없다. 예를 들어 Claude 는 [대화하는 동안 기억을 저장](<https://support.claude.com/en/articles/11817273-using-claude-s-chat-search-and-memory-to-build-on-previous-context>)하고, 사용자는 설정에서 그 기억을 읽고 고치고 지운다. | 자기 서버에서 돈다. 단계가 어느 모델인지는 자기 데이터베이스의 정책 행이 정한다. 에이전트가 바로 기억하는 것은 사용자가 대화에서 직접 말한 사실뿐이고, 나머지는 사람이 받아들이기 전에는 쓰이지 않는다. |
| [Open WebUI](https://docs.openwebui.com/), [LibreChat](https://www.librechat.ai/docs) 같은 자체 호스팅 채팅 화면 | Open WebUI 는 스스로를 Ollama 와 OpenAI 호환 API 를 지원하는 self-hosted AI platform 이라고 소개한다. LibreChat 은 agent 와 MCP, custom endpoint 를 갖춘 self-hosted web application 이다. | 이 프로젝트는 모델 API 를 직접 부르지 않고 에이전트 런타임 위에 얹는다. 거기에 사람마다 격리된 Hermes profile, 어느 에이전트가 어느 기억을 받는지 정하는 collection, 플러그인 쓰기의 승인 단계, 에이전트 사이의 위임과 실행 트리, 사용량을 API 가격으로 환산하는 원장을 더한다. |
| [Hermes Agent](https://hermes-agent.nousresearch.com/docs/) 를 혼자 쓰는 경우 | CLI 나 메시징 gateway 로 쓰는 자율 에이전트이고, 자체 persistent memory 와 skill 과 subagent 를 갖는다. | 여러 사람이 함께 쓰는 웹 화면을 더한다. 실행할 profile 은 요청자의 바인딩에서 꺼낸다. 기억은 Control Plane 만 거치고, Hermes 내장 memory 도구는 에이전트에 주지 않는다. 모든 기억은 암호화한다. 플러그인은 범용 구조 하나를 따른다([ADR-20261204 / connector-generic-connection](backend/docs/adr/ADR-20261204-connector-generic-connection.md)). |

### 맞는 사람과 맞지 않는 사람

이런 사람에게 맞는다.

- 자기 서버를 운영하고, 가족이나 작은 그룹이 비서 하나를 함께 쓰되 에이전트와 기억은 각자 갖기를 바라는 사람
- 쓰는 제품은 그대로 두고 대화 뒤의 모델만 바꾸고 싶은 사람
- 되풀이되는 일을 에이전트와 플러그인에 맡기되, 외부에 쓰는 일은 사람이 승인하고 기억은 사람이 말하거나 받아들인 것만 남기를 바라는 사람

이런 사람에게는 아직 맞지 않는다.

- 설치 없이 바로 쓰고 싶은 사람
- 누구나 가입하는 서비스를 찾는 사람
- Hermes Agent 를 직접 설치하고 운영하기 어려운 사람. 단계별 self-hosting 안내서가 아직 없고 API 와 스키마도 바뀔 수 있다. [상태](#상태) 절을 본다.

## 지키는 원칙

1. **자기 것이다.** 에이전트의 도구와 기억, 대화의 모델을 그 사람이 정한다.
2. **섞이지 않는다.** 남의 기억과 credential 이 자기 실행에 들어오지 않는다.
3. **지휘한다.** 하나가 끝나기를 기다리지 않고 여러 에이전트에 나눠 돌리고 합친다. 무엇을 나눌지는 에이전트가 정하고, 누가 무엇을 볼 수 있는지는 Control Plane 이 정한다.
4. **남는다.** 한 번 알아낸 것을 다음 대화가 다시 묻지 않는다.

네 원칙을 받치는 것이 하나 더 있다. **사람이 늘어도 같은 방식으로 는다.**
한 사람을 더하는 일은 관리자의 판단 하나로 끝나고, 그 사람 때문에 다른 사람이 느려지거나 남의 것을 보게 되지 않는다.

## 하는 일

### 대화와 에이전트

- **비서와의 대화 하나.** PC 와 휴대폰 모두 기본 비서와의 기본 대화 하나로 쓴다. 휴대폰은 아래 탭 바, 넓은 화면은 옆 막대에 같은 네 곳(대화, 사용 사례, 연결, 설정)을 둔다. 지난 대화는 설정의 보관함에서 읽기만 한다([`docs/features/chat/single-chat-ui/README.md`](docs/features/chat/single-chat-ui/README.md), [`docs/features/chat/chat/README.md`](docs/features/chat/chat/README.md)).
- **비서가 전문 에이전트에게 맡긴다.** 사용자는 늘 기본 비서와 대화한다. 직접 만든 전문 에이전트와 서비스를 연결할 때 생긴 전문 에이전트는 비서가 일을 맡긴다. 비서는 맡긴 결과를 정한 시간까지 기다려 같은 답에 넣고, 그 시간을 넘기면 다음 답으로 전한다. 오래 걸리거나 사람이 봐야 하는 맡긴 일은 카드로 보이고, 비서 이름 아래 한 줄이 진행 중인 일과 확인할 일을 센다([`docs/features/chat/assistant-hub/README.md`](docs/features/chat/assistant-hub/README.md), [`docs/features/agent/agent-team/README.md`](docs/features/agent/agent-team/README.md), [`docs/features/chat/mobile-default-chat/README.md`](docs/features/chat/mobile-default-chat/README.md)).
- **직접 만드는 에이전트.** 화면에서 에이전트를 만들고 성격을 쓰고 도구와 스킬을 고른다. 맡긴 실행도 요청자의 권한으로만 돌고, 각자의 기억과 대화는 서로 보이지 않는다([`docs/features/agent/agent-skill/README.md`](docs/features/agent/agent-skill/README.md)).
- **스킬과 `/커맨드`.** 에이전트에 스킬을 올린다. 입력창에 `/` 를 치면 내 스킬과 함께 비서가 맡길 수 있는 전문 에이전트의 스킬이 보인다([`docs/features/agent/agent-skill/README.md`](docs/features/agent/agent-skill/README.md)).
- **모델 단계.** 대화마다 Instant, Medium, High, Extra High, Pro 가운데 하나를 고른다. 관리자가 채운 단계만 보이고, 고른 단계가 다음 대화의 기본값이 된다. provider 나 모델을 직접 고르는 길은 없다([`docs/features/admin/model-usage/README.md`](docs/features/admin/model-usage/README.md)).
- **대화로 서비스 기능 쓰기.** 예약 작업, 기억, 할 일, 연결을 평소 말로 부탁하면 비서가 직접 처리하거나 그 화면으로 안내한다. 예약 작업과 기억을 지우는 일은 승인 카드를 거친다([`docs/features/agent/service-concepts/README.md`](docs/features/agent/service-concepts/README.md)).
- **대화 답장.** 대화의 메시지나 그림을 집어 답장하면 비서가 그것을 보고 답한다([`docs/features/chat/chat-reference/README.md`](docs/features/chat/chat-reference/README.md)).
- **사진과 그림, HTML 결과물.** 사진을 올려 에이전트에게 보인다. 그림을 부탁하면 비서가 답 안에 그리고, 필요하면 웹에서 찾은 사진을 참고 그림으로 쓴다. 에이전트가 만든 HTML 페이지는 옆 패널에서 보고, 그 페이지의 스크립트는 돌지 않는다([`docs/features/chat/attachment/README.md`](docs/features/chat/attachment/README.md), [`docs/features/chat/generated-image/README.md`](docs/features/chat/generated-image/README.md), [`docs/features/chat/agent-found-image/README.md`](docs/features/chat/agent-found-image/README.md)).
- **파일 공간.** 비서가 만들어 준 파일은 「내 파일」 에 남고, 에이전트 작업 폴더의 파일도 열어 본다([`docs/features/agent/workspace/README.md`](docs/features/agent/workspace/README.md)).
- **실행 트리와 비용 환산.** 실패한 실행까지 모두 기록한다. 실행 하나를 열면 그 안에서 부른 도구와 자식 실행이 트리로 보인다. 구독제로 돌린 실행도 API 가격으로 환산해 보여, 관리자가 설정별 비용을 비교한다. 가격표는 하루 한 번 새로 받는다([`docs/features/agent/execution/README.md`](docs/features/agent/execution/README.md), [ADR-004](backend/docs/adr/ADR-004-구독제에서도-실행-비용을-api-가격으로-환산해-보인다.md), [ADR-20261201 / pricing-sync](backend/docs/adr/ADR-20261201-pricing-sync.md)).

### 플러그인과 승인

- **한 번 연결하면 전문 에이전트가 맡는다.** 플러그인은 에이전트에게 외부 서비스의 도구를 쥐어 주어 그 에이전트의 역할을 넓힌다. 외부 서비스 연결 화면에서 key 를 넣거나, 플러그인이 지원하면 단추를 눌러 로그인해 계정을 한 번 연결한다. 연결을 마치면 「<서비스> 담당」 비공개 전문 에이전트가 저절로 생겨 그 연결이 붙고, 비서가 그 서비스의 일을 그 에이전트에게 맡긴다. 대화에서 연결해 달라고 부탁해도 된다([`docs/features/connectors/connector/README.md`](docs/features/connectors/connector/README.md), [`docs/features/connectors/connector-oauth/README.md`](docs/features/connectors/connector-oauth/README.md), [`docs/features/connectors/chat-service-connection/README.md`](docs/features/connectors/chat-service-connection/README.md)).
- **붙이면 재시작 없이 반영된다.** 처음 붙인 플러그인은 공유 gateway 를 재시작하지 않고 잠시 뒤의 실행부터 쓰인다. 그동안 다른 사용자의 대화가 끊기지 않는다([ADR-20261007 / connector-live-reload](docs/adr/ADR-20261007-connector-live-reload.md)).
- **외부 서비스 연결 화면의 플러그인 카드.** 플러그인마다 아이콘과 소개 링크, 도구 요약을 카드로 보인다. 아이콘은 plugin 안의 파일만 쓰고 외부 주소를 부르지 않는다([ADR-20261008 / connector-card](docs/adr/ADR-20261008-connector-card.md), [`docs/prd.md`](docs/prd.md)).
- **쓰기는 승인 카드에서.** 외부 서비스에 쓰는 호출은 보낼 내용을 그대로 보이는 카드에서 기다리고, 사용자가 승인한 뒤에 승인한 인자 그대로 한 번만 실행된다. 상시 허락을 줄 수 있는 도구는 사용자가 허락한 기간 동안 카드 없이 실행되고, 외부로 내보내는 도구는 상시 허락을 막아 둔다. 같은 도구의 승인은 묶어 보인다([`docs/features/connectors/connector-policy/README.md`](docs/features/connectors/connector-policy/README.md)).

### 먼저 하는 일과 할 일

- **아침 브리핑.** 매일 오전 7시에 비서가 기본 대화에 짧은 브리핑을 남긴다. 기본으로 켜져 있고 설정에서 시각을 바꾸거나 끈다. 전문 에이전트는 브리핑을 위해 읽기만 하고, 무엇을 넣을지는 모델이 고른다([`docs/features/proactive/proactive/README.md`](docs/features/proactive/proactive/README.md)).
- **먼저 살펴보기.** 사용자가 묻지 않아도 에이전트가 사용자의 맥락을 보고 제안이나 질문을 내거나 침묵한다. 사용자는 살펴보기를 단추로 시작하거나, 매일 깨우기를 켜서 정한 시각에 돌린다. 매일 깨우기는 기본 꺼짐이다. 관리자가 쓰기 도구를 허용하지 않은 에이전트의 살펴보기는 읽기만 하고, 그 경계는 Control Plane 이 강제한다([`docs/features/proactive/proactive/README.md`](docs/features/proactive/proactive/README.md)).
- **사건 감지.** 붙인 플러그인에서 켜 두면 새 항목이 생길 때 에이전트가 스스로 살펴본다. 처음 지원하는 것은 Gmail 새 메일이다. 기본 꺼짐이고, 새 항목이 있는지 확인하는 데에는 모델을 부르지 않는다([`docs/features/proactive/proactive/README.md`](docs/features/proactive/proactive/README.md), [ADR-20261105 / event-watch](docs/adr/ADR-20261105-event-watch.md)).
- **예약 작업.** 정한 시각에 기본 비서가 사용자의 권한으로 기본 대화에서 돈다. 작업은 화면에서 만들고 고치거나, 대화로 부탁해 만들고 고친다. 그 실행이 외부에 쓰려 하면 승인 카드와 알림이 생긴다([`docs/features/proactive/schedule/README.md`](docs/features/proactive/schedule/README.md)).
- **문맥 조립.** Memory, 맡긴 일의 결과, 승인한 플러그인 호출의 결과, 실행 상태, 할 일에서 모은 문맥을 항목마다 출처와 권한과 신선도를 지닌 묶음으로 조립한다([`docs/features/memory/memory/README.md`](docs/features/memory/memory/README.md)).
- **한곳에 모인다.** 사람이 없을 때 생긴 결과, 브리핑, 할 일 제안, 알림이 기본 대화 하나에 모이고, 「할 일」 단추가 옆 패널을 연다. 사용자가 묻지 않았는데 먼저 알리는 것(먼저 알리기)은 기본값이 알리지 않음이고, Control Plane 기록에서 정한 신호만 보인다([`docs/features/chat/single-chat-ui/README.md`](docs/features/chat/single-chat-ui/README.md), [`docs/features/proactive/attention/README.md`](docs/features/proactive/attention/README.md)).
- **할 일.** 에이전트가 사용자가 해야 하거나 끝나기를 기다리는 일을 제안하고, 사람이 받아들인 것만 챙긴다([`docs/features/proactive/attention/README.md`](docs/features/proactive/attention/README.md)).
- **사용 사례.** 사용 사례 탭이 지금 비서에게 맡길 수 있는 일을 위에, 서비스를 연결하면 맡길 수 있는 일을 아래에 보인다([`docs/features/chat/single-chat-ui/README.md`](docs/features/chat/single-chat-ui/README.md)).
- **웹 푸시와 홈 화면 앱.** 승인 요청 같은 알림은 등록한 기기마다 웹 푸시로 간다. 휴대폰 홈 화면에 추가한 앱도 받는다([`docs/features/proactive/attention/README.md`](docs/features/proactive/attention/README.md), [ADR-20261120 / web-push](docs/adr/ADR-20261120-web-push.md)).

### Memory

- **말한 것은 바로, 나머지는 제안으로.** 사용자가 이번 메시지에서 직접 말한 오래 쓰일 사실은 에이전트가 바로 기억하고, 그 답 아래에 「기억했어요」 와 고치기, 되돌리기가 보인다. 사용자가 직접 말한 사실은 모델이 본문을 다듬어도 바로 저장한다. 부정이 메시지와 본문 가운데 한쪽에만 있거나 글이 민감해 보이면 제안으로 남는다. 바깥 글을 읽었거나 사람이 보내지 않은 실행(맡긴 일의 결과 같은 것)이 섞인 대화에서 나온 것과 에이전트가 민감하다고 표시한 것은 늘 제안으로 남고 사람이 받아들여야 쓰인다([ADR-20261007 / memory-remember](docs/adr/ADR-20261007-memory-remember.md), [ADR-20261008 / memory-remember-guard](docs/adr/ADR-20261008-memory-remember-guard.md), [`docs/features/memory/memory/README.md`](docs/features/memory/memory/README.md)).
- **collection.** 항목은 collection 에 속하고, 에이전트는 허용된 collection 만 받고, 관리자가 관리자 영역의 에이전트 상세에서 그 허용을 고친다. 모든 항목의 제목과 본문은 주인의 데이터 key 로 암호화해 저장한다. 항목을 고치거나 지워도 그 전의 값이 남는다([ADR-053](backend/docs/adr/ADR-053-에이전트는-허용된-collection-의-memory-만-받는다.md), [ADR-20261103 / memory-encryption](backend/docs/adr/ADR-20261103-memory-encryption.md)).

collection 목록을 고치는 화면과 항목의 이전 버전을 읽는 화면처럼 Memory 의 일부 화면은 아직 만들지 않았다. 지금 목록은 [`docs/features/memory/memory/README.md`](docs/features/memory/memory/README.md) 의 「Memory 에서 아직 만들지 않은 것」 에 있다.

### 실행 공간과 브라우저

- **사용자별 docker 실행 공간.** 셸, 파일, 코드 실행 도구는 운영 정책에 등록한 profile 에서 docker 실행 공간에서 돈다. 컨테이너는 profile 마다 하나이고, 작업 디렉터리는 사용자마다 따로 붙는다. 그 안에서는 다른 사용자의 파일과 다른 profile 의 비밀값, Hermes 설정에 닿지 않는다. 운영자가 읽기 전용으로 붙인 경로만 예외다. 정책에 등록하지 않은 profile 은 셸과 파일 도구를 아예 쓰지 못하고, 운영자는 `isolate_unlisted` 설정으로 모든 profile 을 격리할 수 있다([ADR-086](docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md), [ADR-20261120 / no-local-shell](docs/adr/ADR-20261120-no-local-shell.md), [`hermes/README.md`](hermes/README.md), [`hermes/docs/contract/sandbox.md`](hermes/docs/contract/sandbox.md)).
- **계산은 스크립트가 한다.** 플러그인이 기간 전체의 목록을 그 에이전트의 실행 공간에 읽기 전용 파일로 내고 경로만 돌려주면, 합계와 통계는 모델이 어림하지 않고 스크립트가 계산한다. 이 기능을 쓰려면 그 플러그인이 파일 출력을 선언하고, 그 profile 이 출력 경로를 둔 실행 공간 정책에 등록돼 있고, 그 에이전트에 코드 실행 도구가 켜져 있어야 한다. 이 저장소의 플러그인은 아직 파일 출력을 선언하지 않는다([ADR-20261008 / connector-output-files](hermes/docs/adr/ADR-20261008-connector-output-files.md)).
- **사용자별 브라우저.** 사용자마다 브라우저 하나를 Control Plane 이 관리하고, 웹의 「내 브라우저」 화면에서 사용자가 직접 서비스에 로그인한다. 플러그인은 그 브라우저에 Control Plane 의 중계로만 닿는다. 사용자가 켜면 에이전트가 탭을 읽고, 승인한 화면에서만 양식을 채운다. 일이 로그인이나 결제에서 멈추면 대화의 카드가 그 화면을 사람에게 넘기고, 사람이 마치면 일을 이어 간다([`docs/features/browser/user-browser/README.md`](docs/features/browser/user-browser/README.md), [`docs/features/browser/agent-browser/README.md`](docs/features/browser/agent-browser/README.md), [`docs/features/browser/in-chat-login/README.md`](docs/features/browser/in-chat-login/README.md), [`docs/features/chat/mobile-default-chat/README.md`](docs/features/chat/mobile-default-chat/README.md)).

### 품질과 개발

- **품질 평가.** 배포 뒤 기능별 확인과 문항 묶음이 실제 사람이 아닌 평가 전용 사용자로 돈다. 관리자는 품질 화면에서 결과를 읽고 묶음을 바로 돌린다. 주 1회 정기 평가와 답에 대한 반응은 뒤에 들어온다([`docs/features/admin/agent-quality/README.md`](docs/features/admin/agent-quality/README.md)).
- **개발 문서 화면.** 로그인한 사용자는 「개발 문서」 화면에서 이 저장소의 개발 문서와 로드맵을 본다([`docs/features/admin/dev-overview/README.md`](docs/features/admin/dev-overview/README.md)).
- **런타임 경계(실험).** Control Plane 은 실행 port 하나로 Hermes 를 부르고, 다른 Agent Runtime 을 비교하려고 ACP 런타임을 붙일 수 있다. 기본은 꺼짐이다([`docs/features/platform/runtime-abstraction/README.md`](docs/features/platform/runtime-abstraction/README.md)).
- **이미지 게시.** 문서만 바꾼 것을 뺀 main 의 commit 마다 backend, web, 플러그인 묶음 이미지를 빌드 출처 증명과 함께 GHCR 에 게시한다([ADR-20261201 / publish-images](docs/adr/ADR-20261201-publish-images.md)).

전체 범위와 항목별 확인 방법은 [`docs/prd.md`](docs/prd.md) 에 있다.

## 하지 않는 일

- **Hermes core 를 고치지 않는다.** profile, API server, plugin hook 이라는 공식 확장 지점만 쓴다.
- **사용자가 말하지 않은 것을 바로 기억하지 않는다.** 바로 저장하는 것은 사람이 보낸 대화에서 사용자가 직접 말한 사실뿐이고, 나머지는 사람이 받아들여야 쓰인다. Hermes 내장 memory 도구를 에이전트에 주지 않는다. 기억에 닿는 길은 Control Plane 하나다.
- **모델의 판단만으로 행동 범위를 넓히지 않는다.** 스스로 시작하는 것은 아침 브리핑, 사용자가 켠 매일 깨우기와 사건 감지, 예약 작업뿐이다. 플러그인의 쓰기 호출은 늘 승인 카드나 사용자가 준 상시 허락을 거친다([ADR-20261101 / proactive-suggestion](docs/adr/ADR-20261101-proactive-suggestion.md), [ADR-20261130 / morning-briefing](docs/adr/ADR-20261130-morning-briefing.md)).
- **비밀값을 원문으로 데이터베이스에 넣지 않는다.** 서버 비밀값은 KEK 로 감싸 `server_secret` 에 둔다([ADR-20261120 / server-secret](docs/adr/ADR-20261120-server-secret.md)). 구독 로그인 파일과 플러그인 보관 파일은 Hermes 쪽에 둔다. 브라우저의 로그인 세션도 데이터베이스에 넣지 않는다. profile 을 나눴다고 AI 계정이 갈리지는 않는다. OAuth 로그인은 여러 profile 이 함께 쓸 수 있다. 무엇이 갈리고 무엇을 함께 쓰는지는 [`hermes/docs/contract/extension-points.md`](hermes/docs/contract/extension-points.md#oauth-credential-은-여기서-빠진다) 의 "OAuth credential 은 여기서 빠진다" 에 있다.
- **누구나 가입하는 서비스가 아니다.** 그룹에 사람을 더하는 것은 관리자가 한다.
- **에이전트가 만든 페이지의 스크립트를 돌리지 않는다.**
- **운영 절차를 갖지 않는다.** 배포와 환경마다 다른 값은 운영하는 쪽이 갖는다.

## 구조

```mermaid
flowchart LR
    U[사용자] --> W["Web (web/)"]
    W --> C["Control Plane (backend/)"]
    C --> DB[(데이터베이스)]
    C --> A
    C --> G
    subgraph H[Hermes Agent]
        A[API server]
        P[사용자별 profile]
        G["Hermes plugin 과 범용 플러그인 (hermes/)"]
    end
    P -. "MCP 호출, plugin 이 서명" .-> C
    P --> S["사용자별 실행 공간 (docker)"]
```

| 층 | 맡는 일 |
| --- | --- |
| Hermes Agent | 에이전트 실행, 도구 호출, subagent, session |
| Control Plane (`backend/`) | 사용자, 에이전트 접근 권한, Memory 접근 권한, 모델 라우팅, 플러그인 승인, 예약 작업과 먼저 살펴보기, 알림, 사용량 집계 |
| Web (`web/`) | 기본 대화, 실행 상태, 승인 카드, 연결, Memory 확인, 관리 화면 |
| Hermes 쪽 코드 (`hermes/`) | 자기 Hermes 에 설치하는 plugin 과 profile 틀, 범용 플러그인 |
| 사용자별 실행 공간 | 셸, 파일, 코드 실행 도구를 돌린다. 운영 정책 밖의 profile 은 셸과 파일 도구를 받지 않는다 |

실행할 profile 은 언제나 요청자의 바인딩에서 꺼낸다.
요청 본문이 profile 을 정하지 못한다.

## 상태

초기 단계의 프로젝트다.
한 가족이 실제로 쓰고 있고, 배포된 곳은 아직 그 하나다.

- 공개 API 와 데이터베이스 스키마는 예고 없이 바뀔 수 있다.
- 결정만 기록하고 아직 구현하지 않은 것이 있다. [ADR 색인](docs/adr/INDEX.md)이 그것을 표시한다.
- 지금과 다음에 하는 일은 [`docs/prd.md`](docs/prd.md) 의 「로드맵」 에 있다. 네이버 쇼핑 구매 에이전트 개선, 답변 품질(최신 정보 검색과 출처, 조사 진행 표시, 품질 평가), 런타임 경계의 ACP 구현을 하고 있고, 다음은 실행 중 브라우저를 함께 보고 넘겨받는 일이다.
- 단계별 self-hosting 안내서는 아직 없다.

## 시작하기

### 요구 버전

Java, Node.js, pnpm, Bun, Python 의 버전은 저장소 root 의 [`.tool-versions`](.tool-versions) 가 정하고 CI 도 같은 파일을 읽는다.
저장소 root 에서 `mise install`(또는 `asdf install`)로 그 버전을 맞춘다.

macOS 의 Homebrew mise 가 2026.12.2 보다 낮으면 `mise install` 이 pnpm 서명 확인에서 실패한다.
그 빌드의 HTTP 클라이언트는 Sigstore 신뢰 루트 서버가 요구하는 TLS 1.3 으로 접속하지 못한다.
pnpm 버전을 내려도 같은 오류로 실패한다.
12.21.0 과 12.25.1 모두 릴리스 워크플로 서명이 있고, 이미 받아 둔 바이너리만 동작한다.
mise 2026.12.2 이상은 그 접속에 rustls 를 써서 서명 확인을 통과한다.
Homebrew stable 이 그보다 낮으면 [mise 릴리스](https://github.com/jdx/mise/releases)의 바이너리를 쓴다.
서명 확인은 끄지 않는다.

| 도구 | 버전 |
| --- | --- |
| Java, Node.js, pnpm, Bun, Python | [`.tool-versions`](.tool-versions). Python 은 Hermes plugin 검사에 쓰고 메이저.마이너만 고정한다 |
| Hermes Agent | [`hermes/tests/hermes_contract.py`](hermes/tests/hermes_contract.py) 의 `HERMES_VERSION` 버전 |

### 서버 없이 전체 흐름 보기

`test/e2e` 가 Hermes Runs API 대역을 같은 프로세스에 띄우므로 Hermes 를 설치하지 않아도 된다.
backend 는 이 검사가 직접 띄우므로 Java 는 있어야 한다.

```bash
node test/e2e/run.ts
```

로그인 토큰 발급부터 에이전트 등록, 대화 한 번, 사용량 기록과 비용 환산까지 한 번에 돌린다.
시나리오는 `test/e2e/scenarios/` 에 하나씩 나뉘어 있다.

### Hermes 설치 묶음 만들기

`hermes/bundle.sh` 가 plugin 과 profile 틀을 담은 설치 묶음을 만든다.

```bash
hermes/bundle.sh --out <디렉터리> --mcp-url <Control Plane MCP 주소>
```

묶음의 모양과 설치할 때 받는 값은 [`hermes/README.md`](hermes/README.md) 에 있다.
환경 변수와 기술 스택은 [`docs/self-hosting.md`](docs/self-hosting.md) 에 있다.

## 기여

이슈와 PR 은 영어와 한국어를 모두 받는다.
내부 문서(`docs/`, `AGENTS.md`, 커밋 메시지)는 한국어로 쓴다. 이 글이 가리키는 문서도 한국어다.
이 프로젝트가 Hermes 를 어떻게 쓰는지는 [`hermes/docs/contract/INDEX.md`](hermes/docs/contract/INDEX.md) 에 있다.

- [`AGENTS.md`](AGENTS.md) 에 저장소의 규칙이 있다. 공개 저장소에 적으면 안 되는 것도 거기 있다.
- 문서를 읽는 순서는 [`AGENTS.md`](AGENTS.md) 의 「읽기 순서」 절에 있다. 모듈마다 자기 `docs/` 디렉터리에 문서를 둔다.
- [`docs/adr/INDEX.md`](docs/adr/INDEX.md) 는 되돌리기 어려운 결정의 목록이다.
- push 전에 `node scripts/dev/check-local.ts --fast` 를 돌린다. 공개 정보 검사를 포함한 빠른 검사만 돌고, 무거운 검사는 PR CI 에 맡긴다. `--fast` 없이 돌리면 전체를 돌리고, 브라우저 spec 을 인자로 주면 브라우저 검사를 그 spec 으로 줄인다. 머지는 PR CI 의 필수 검사 통과로 판정한다. 기본은 지금 main 을 포함한 상태의 통과이고, CI 뒤 main 에 들어온 변경이 PR 에 영향을 주지 않으면 직전 결과를 쓴다(조건은 `AGENTS.md`). CI 가 돌지 못하면 로컬에서 전체 검사를 돌린다. 자세한 것은 [`AGENTS.md`](AGENTS.md) 의 「확인」 절과 「머지는 PR 로 한다」 절에 있고, 머지 판정은 `node scripts/pr/merge-ready.mjs <PR>` 가 한다.

### 플러그인 기여

범용 플러그인은 `connectors/<id>/` 디렉터리 하나다. 플러그인을 더하는 PR 은 아래를 갖춘다.

- `schema: 2` 인 `assistant.json`. MCP 서버가 내는 도구를 모두 선언하고, 도구마다 위험도와 그 까닭을 플러그인 문서에 적는다.
- 쓰는 호출은 승인을 받는다. 데이터를 계정 밖의 사람에게 보내는 도구는 `"grant": false` 도 선언해 호출마다 사람이 승인한다. 사용자 데이터를 지우는 도구는 열지 않는다. Gmail 필터처럼 다시 만들 수 있는 설정을 지우는 도구는 매번 승인받는다.
- 비밀값은 `fields` 에 선언한 환경 변수로만 받고, 동작하는 가장 작은 OAuth scope 나 권한을 쓴다.
- MCP 서버는 TypeScript 로 쓰고 의존성까지 검사와 패키징 때 Bun 용 JavaScript 파일 하나로 묶는다. 생성된 실행 파일은 커밋하지 않는다. 전용 테스트는 소스 옆에 두고 실제 서비스를 흉내 낸 로컬 대역으로 돌린다.
- `connectors/<id>/README.md` 의 설정 안내와 `.github/CODEOWNERS` 의 소유자 한 줄.

`hermes/tests/test_connectors_contract.py` 가 `connectors/` 아래 디렉터리를 모두 찾아 계약을 본다. 새 플러그인은 더하는 순간 검사 대상이 된다.
자세한 안내는 [`connectors/README.md`](connectors/README.md) 에 있고, 따라 할 본보기는 [`connectors/gmail/`](connectors/gmail) 이다.

## 라이선스

[Apache License 2.0](LICENSE)
