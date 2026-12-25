한국어 | [English](README.en.md)

# fos-assistant

fos-assistant는 가족이나 작은 그룹이 자기 서버에서 함께 쓰는 AI 비서다. 그룹 안에서도 사용자마다 에이전트와 기억을 따로 관리하고, 기본 비서와 한 대화에서 질문하거나 일을 맡긴다. 비서는 필요할 때 전문 에이전트에게 일을 나눠 맡긴다. [제품 소개](docs/prd.md)

## 화면에서 하는 일

- **대화**에서 기본 비서에게 말을 걸고, 비서가 도구를 쓰거나 다른 에이전트에게 일을 맡기는 과정을 본다. [대화 화면](docs/features/chat/chat/README.md)
- **할 일**에서 비서가 먼저 알려 준 내용과 사람이 처리할 일을 확인한다. [먼저 알리기와 할 일](docs/features/proactive/attention/README.md)
- **연결**에서 외부 서비스 계정을 연결하고, 그 연결을 쓸 에이전트를 정한다. Gmail, 구글 캘린더, GitHub, 토스증권 같은 플러그인이 있다. [플러그인 연결](docs/features/connectors/connector/README.md)
- **설정**에서 에이전트와 기억을 관리하고, 지난 대화를 보관함에서 읽는다. [기능 문서](docs/features/README.md)

## 브라우저로 일 맡기기

비서는 범용 브라우저 도구로 사이트의 화면을 읽고 조작한다. 작업 지식에 저장한 공통 요령과 사이트별 playbook을 읽어 다음 단계를 고른다. [브라우저 작업 지식](docs/features/browser/browser-playbook/README.md), [작업 지식](docs/features/memory/task-knowledge/README.md)

로그인이나 결제 인증처럼 사람이 처리해야 하는 단계에 이르면 비서가 대화에 카드를 띄운다. 사용자가 브라우저 화면을 넘겨받아 필요한 단계를 마치면 비서가 이어서 진행할 수 있다. [브라우저 넘겨받기](docs/features/browser/handoff-screen/README.md)

구매 흐름의 마지막 선택 카드는 상품과 옵션 등 주문 조건을 사람이 고르는 곳이다. 카드 화면과 서버 처리는 구현했고, 일반 대화에서 이 흐름으로 구매 요청을 받는 전환이 남아 있다. [구매 흐름과 구현 상태](docs/features/connectors/purchase-flow/README.md)

## 구성

| 위치 | 맡은 일 |
| --- | --- |
| `web/` | Next.js로 대화와 관리 화면을 제공한다. |
| `backend/` | Spring Boot로 만든 Control Plane이 사용자 권한과 실행, 승인, 기억 접근을 관리한다. |
| `hermes/` | 실행 환경인 Hermes Agent에 설치할 플러그인과 profile 틀을 담는다. |
| `connectors/` | 외부 서비스에 연결하는 플러그인을 담는다. |

Control Plane은 요청자에게 연결된 Hermes profile로 실행을 요청한다. Hermes Agent는 모델과 도구를 사용해 작업을 수행한다. [코드 구조](docs/code-architecture.md)

## 로컬에서 검증하기

[로컬 실제 검증 안내](infra/local/README.md)에 따라 실제 Control Plane과 Hermes Agent를 띄워 모델을 호출한다. 브라우저가 필요한 흐름은 Chromium으로 실제 사이트에서 확인한다.

변경을 올리기 전에 저장소 루트에서 `node scripts/dev/check-local.ts --fast`로 가벼운 검사를 실행한다. 올린 뒤에는 처음부터 Ready PR을 열어 전체 CI와 리뷰를 함께 돌린다. 머지 전에 실제로 검증하는 PR만 Draft로 연다. 백엔드와 Hermes 테스트는 이 전체 CI가 돌리므로 로컬에서 미리 돌리지 않아도 된다. 개발 규칙과 문서를 읽는 순서는 [AGENTS.md](AGENTS.md), 외부 서비스 플러그인을 추가하는 방법은 [플러그인 기여 안내](connectors/README.md)에 있다.

## 라이선스

[Apache License 2.0](LICENSE)
