# 개발 현황의 흐름

웹 이미지를 만들 때 배포 커밋의 문서를 이미지에 넣고, 관리자가 "개발 문서" 화면에서 로드맵과 문서 목록을 열어 읽을 때까지의 흐름이다.

대조: 2026-12-26 (main 1af562c3d)

기능의 핵심과 처음 볼 곳은 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  build[웹 이미지가 배포 커밋의 네 docs 폴더를 복사하고 SOURCE_COMMIT 을 받는다]:::web
  open[관리자가 요약 화면에서 개발 문서를 연다]:::web
  login{로그인했나}:::web
  toLogin[로그인 화면으로 간다]:::web
  role{관리자인가}:::web
  toChat[문서를 읽지 않고 대화로 간다]:::web
  unknown[문서 대신 안내를 보인다]:::web
  roadmap[첫 화면은 prd.md 의 로드맵, 옆에 문서 목록과 커밋 링크]:::web
  pick{고른 경로가 목록에 있나}:::web
  render[react-markdown 으로 그리고 mermaid 는 그 문서를 열 때만 불러 그린다]:::web
  notFound[404]:::web
  link{문서 안 링크가 목록 안인가}:::web
  inside[화면 안으로 가고 절로 내려간다]:::web
  github[같은 커밋의 GitHub 파일을 새 탭으로 연다]:::web

  build --> open --> login
  login -- 아니오 --> toLogin
  login -- 예 --> role
  role -- 아니오 --> toChat
  role -- 읽지 못함 --> unknown
  role -- 예 --> roadmap --> pick
  pick -- 예 --> render --> link
  pick -- 아니오 --> notFound
  link -- 예 --> inside
  link -- 아니오 --> github

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 웹 화면과 그 이미지다. 문서는 Control Plane 과 Hermes 를 거치지 않는다. 역할만 Control Plane 의 내 정보에서 읽는다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 문서를 이미지에 넣기 | 웹 이미지 | [이미지에 담는 방식](#이미지에-담는-방식) |
| 화면 열기와 목록 | 화면 | [개발 문서 화면](#개발-문서-화면) |
| 본문, 링크, 그림 그리기 | 화면 | [개발 문서 화면](#개발-문서-화면) |

## 멈춤과 실패

- 관리자가 아니면 어느 주소든 대화로 간다. 목록에 없는 경로도 같다.
- 역할을 읽지 못하면 "계정 정보를 읽지 못했어요" 안내만 보인다.
- 목록에 없는 경로는 관리자에게 404 다.
- `SOURCE_COMMIT` 이 40자리 소문자 16진수가 아니면 커밋 링크 대신 "커밋 정보 없음" 을 보인다.
- mermaid 문법이 틀린 블록만 원문과 "그림을 그리지 못했어요" 가 보인다.

## 개발 문서 화면

관리자는 관리자 요약 화면(`/admin`)의 「개발 문서」 로 `/dev-docs` 를 열고, 화면은 관리자 틀에서 보인다. 관리자가 아닌 사용자의 설정에는 줄이 없고, 주소를 직접 열면 대화로 간다. 로그인하지 않았으면 로그인 화면으로 간다.
서버는 page 마다 문서 폴더를 읽기 전에 역할을 확인하므로(`web/src/lib/dev-docs/access.ts`) 화면을 옮기거나 미리 읽는 요청의 응답에도 문서 내용이 없다.
첫 화면은 [`docs/prd.md`](../../../prd.md) 의 「로드맵」 절이고, 옆(좁은 화면은 위)에 문서 목록이 있다. 머리에 그 문서를 담은 커밋의 앞 7자리가 GitHub 커밋 링크로 보인다. 고치는 단추는 없고 고치기는 PR 로 한다.

| 묶음 | 담는 것 |
| --- | --- |
| 제품 | `docs/prd.md`, `docs/code-architecture.md`, 모듈의 `code-architecture.md`, `backend/docs/data-schema.md`, [Hermes 계약 목록](../../../../hermes/docs/contract/INDEX.md)과 거기에 등록된 주제 문서 |
| 기능 | `docs/features/*.md` 마다 한 줄. 기능 폴더가 있으면 펼쳐 스펙과 설계를 보인다. 구현 계획 파일은 넣지 않는다 |
| 결정 | 공통, backend, web, hermes 로 나눈다. 나눔마다 그 `INDEX.md` 가 첫 줄이고, 표의 순서와 상태 칸의 첫 문장을 따른다. 보관된 ADR 은 「보관」 에 둔다 |
| 코드 규칙 | `docs/code-rules/INDEX.md` 다음 `rule-N.md` 번호 순 |

- 목록 이름은 문서의 첫 제목이고, ADR 줄은 그 `INDEX.md` 표의 제목 칸(백틱과 링크를 벗긴 글)이다. 찾기 칸은 목록 이름과 확장자를 뺀 파일 이름을 맞추고, 스펙과 설계 줄은 목록 이름만 맞춘다. 스펙이나 설계만 맞으면 그 기능 줄이 펼쳐진 채 남는다.
- 목록에 든 문서만 `/dev-docs/<저장소 경로>` 로 열린다. 나머지 경로는 404 다.
- 본문은 react-markdown 의 기본값으로 그려 문서 안의 HTML 이 돌지 않는다. 목록 안 문서를 가리키는 링크는 화면 안으로 가고 `#절` 로 내려간다. 목록 밖 파일(코드, README, 그림)은 같은 커밋의 GitHub 파일을 새 탭으로 연다. 그림은 그리지 않고 「그림: <이름>」 링크로 바꾼다.
- mermaid 블록은 그 문서를 열 때만 mermaid 를 불러 그린다. 손그림을 지원하는 그림 종류(flowchart, state 등)는 손그림과 `classDef` 색, sequence 는 기본 모양이다. 어두운 테마에서도 흰 바탕에 그린다. 문법이 틀린 블록만 원문과 「그림을 그리지 못했어요」 가 보인다. 그림을 누르면 화면을 덮는 창에서 원래 크기로 보인다([app-shell spec](../../chat/app-shell/spec.md) 의 DECISION26).

`web/test/unit/dev-docs-*.test.ts`, `web/test/node/dev-docs-access.test.ts` 와 `web/test/browser/dev-docs.spec.ts` 가 확인한다.

## 이미지에 담는 방식

웹 이미지가 배포 커밋의 `docs/`, `backend/docs/`, `web/docs/`, `hermes/docs/` 를 `/app/dev-docs/` 에 복사하고 화면이 실행 중에 읽는다. 근거는 [ADR-20261117 / dev-docs-image](../../../../web/docs/adr/ADR-20261117-dev-docs-image.md)에 있다.
운영 빌드는 추가 빌드 문맥 `repo`(배포 커밋의 저장소 root)와 빌드 인자 `SOURCE_COMMIT`(40자리)을 줘야 한다. 문서 위치는 `DEV_DOCS_ROOT`, 커밋은 `SOURCE_COMMIT` 환경 변수로 읽고, 커밋이 40자리 소문자 16진수가 아니면 「커밋 정보 없음」 을 보인다.
`test/repo/web-dockerfile-docs.test.ts` 가 복사 원본이 네 `docs` 폴더뿐인지 지킨다.
