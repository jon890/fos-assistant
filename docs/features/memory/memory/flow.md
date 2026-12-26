# 기억 흐름

질문이 오면 기억을 골라 실행에 넣고, 에이전트가 본문을 읽고 새 사실을 남기며, 사람이 대화와 기억 화면에서 고치고 지우고, 정비 작업이 규칙에 걸린 문서를 보관할 때까지의 흐름이다.

대조: 2026-12-07 (main bf1f84315)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 질문을 보낸다]:::web
  assemble[ContextAssembler 가 항상 층, 요약 구역, 질문 관련 구역, 색인 층을 조립한다]:::cp
  run[Hermes 가 instructions 로 기억을 받아 답한다]:::hermes
  need{본문이 더 필요한가}:::hermes
  search[memory_search 로 제목과 본문에서 찾는다]:::cp
  read[memory_read 가 지금 권한을 다시 보고 본문을 내준다]:::cp
  remember{오래 쓰일 사실이 생겼나}:::hermes
  secret{비밀값이 있나}:::cp
  refused[저장하지 않고 secret_refused 를 돌려준다]:::cp
  similar{비슷한 주제 문서가 있나}:::cp
  back[similar_found 로 번호를 돌려주고 고치게 한다]:::hermes
  save[memory_remember, knowledge_write 가 바로 저장하고 출처 표시를 더한다]:::cp
  shown[답 아래 기억했어요와 되돌리기, 작업 과정의 기억 줄]:::web
  forget[사용자가 지우라고 하면 memory_forget 이 지우기 대기로 둔다]:::cp
  page[기억 화면에서 보고 고치고 지운다]:::web
  maint[하루 한 번 정비 루프가 규칙에 걸린 문서를 보관한다]:::cp

  ask --> assemble --> run --> need
  need -- 예 --> search --> read --> remember
  need -- 아니오 --> remember
  remember -- 예 --> secret
  secret -- 예 --> refused
  secret -- 아니오 --> similar
  similar -- 예 --> back --> save
  similar -- 아니오 --> save
  save --> shown
  remember -- 아니오 --> shown
  shown --> forget
  shown --> page
  page --> maint

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

요청 본문에는 항목 번호만 있고 사용자가 없다. 사용자는 서명한 `_fos_ctx` 로 찾은 origin 실행에서 정한다([`docs/features/platform/mcp/flow.md`](../../platform/mcp/flow.md) 의 "요구").
모델이 만든 JSON 에 사용자를 넣게 하면 모델이 남의 Memory 를 읽을 수 있기 때문이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 고르고 조립하기 | Control Plane | [범위와 조립](#범위와-조립), [요약 구역](#요약-구역), [질문과 관련된 기억 구역](#질문과-관련된-기억-구역) |
| 찾기와 본문 읽기 | Control Plane | [기억 검색의 구현 계약](#기억-검색의-구현-계약), [Memory 본문을 읽는 길](#memory-본문을-읽는-길) |
| 남기기 | Control Plane | [에이전트가 기억을 남기는 길](#에이전트가-기억을-남기는-길), [지식 문서](#지식-문서), [출처 표시](#출처-표시), [합치기](#합치기) |
| 대화에 보이기 | 화면 | [대화에 보이는 것](#대화에-보이는-것), [참고한 기억](#참고한-기억) |
| 지우기 | Control Plane, 화면 | [대화에서 기억 지우기](#대화에서-기억-지우기), [기억 화면](#기억-화면) |
| 정비 | Control Plane | [정비 루프](#정비-루프) |
| 문맥 묶음과 측정 | Control Plane | [문맥 묶음](#문맥-묶음), [Memory 회수 측정](#memory-회수-측정) |

## 멈춤과 실패

- 볼 수 없는 항목과 없는 항목은 같은 응답으로 답한다. 항목이 있다는 사실이 새지 않게 한다.
- 넘친 항목은 잘라 넣지 않고 그 항목만 뺀다.
- 주인 key 를 풀지 못한 기억은 실행과 검색에 쓰지 않고 목록에 "읽지 못함" 으로 보인다.
- 받지 않는 collection 이면 저장하지 않는다.
- 대화의 지우기는 다음 사용자 메시지 전이고 24시간 안이면 되돌릴 수 있다.

## 기억 검색의 구현 계약

`memory_search`는 색인 예산에서 빠진 항목도 현재 실행의 권한으로 제목과 본문에서 찾아 관련도 순으로 낸다. 결과 번호로 기존 `memory_read`를 불러 본문을 읽는다.
점수는 매 turn 의 「질문과 관련된 기억」 구역과 같은 것을 쓴다(아래 「범위와 조립」). 근거와 페이지 방식의 까닭은 [ADR-20261015 / memory-hybrid-selection](../../../../backend/docs/adr/ADR-20261015-memory-hybrid-selection.md) 이 갖는다.

- 기존 MCP 서버가 읽기 전용 `memory_search(query | kinds, limit?, cursor?)`를 받는다. `query`(글로 찾기)와 `kinds`(종류로 찾기) 가운데 정확히 하나를 받고, 둘 가운데 `null` 인 것은 주지 않은 것이다. 이 절은 글로 찾기의 계약이고, 종류로 찾기의 차례와 커서, 결과는 [커리어 문서의 종류 설계](../career-doc-types/design.md) 의 "종류로 찾기" 가 갖는다. `query`는 앞뒤 공백을 뺀 1자부터 200자까지, `limit`는 기본 10, 1부터 50까지이고 `cursor`는 앞 결과의 `nextCursor` 문자열이다. 모르는 인자와 잘못된 타입, `limit` 와 `cursor` 의 null, 읽을 수 없는 커서, 다른 질문에 쓴 커서는 기존 MCP의 인자 오류로 거절한다.
- 키워드 점수는 제목과 본문을 음절 bi-gram 으로 쪼갠 BM25 다. 기억 글은 낱말의 글자 하나하나도 토큰으로 더해, 한 글자로 묻는 질문(「약」)도 그 글자를 담은 낱말(「혈압약」)을 찾는다. 풀지 못한 항목은 후보에서 뺀다. 의미 점수는 임베딩을 켰을 때만 더한다(아래 「질문과 관련된 기억 구역」). `%`, `_`, 역슬래시는 검색 문법이 아니라 낱말을 가르는 글자다. 이 글자만 있는 질문은 빈 결과다.
- 관련 있다고 판정한 항목만 점수 순으로 내고, 점수가 같으면 번호 오름차순이다. 앞에서 200번째까지만 읽는다. 관련 있는 항목이 없으면 빈 결과이고 성공이다.
- 결과는 `{items: [{id, title, revision, updatedAt, kinds}], nextCursor}`다. `kinds` 는 그 문서의 종류 key 배열이고 없으면 빈 배열이다. 다음 페이지가 없으면 `nextCursor`는 null이다. 점수와 총건수, 본문, 소유자, 비밀값, 출처 원문의 식별자를 내지 않는다.
- 후보는 권한 조건을 건 질의 하나로 엔티티를 읽어 앱에서 푼다. 푼 제목과 본문을 점수에 넘긴다. 전체 count 를 읽지 않는다. 검색에만 독립된 읽기 전용 트랜잭션과 2초 제한을 적용한다. 지연·SQL 실패는 호출 실패로 전파되며 HTTP 경계는 내부 원문 없이 500으로 답한다. 빈 검색 결과와 구별된다. 질문 임베딩은 이 트랜잭션 밖에서 먼저 하고, 지연 예산 안에 오지 않거나 실패하면 호출 실패가 아니라 키워드 점수만 쓴다.
- 서명한 호출의 origin 실행에서 사용자와 에이전트를 정한다. 매 호출마다 현재 collection 허용을 읽고, DB 질의에 사용자·그룹 범위, `ACCEPTED`, `SEARCH`, `SOURCE` 제외, collection 조건을 먼저 건다. 인자나 커서가 권한을 정하지 못한다.
- 커리어 종류가 붙은 문서면 `memory_read` 가 본문 뒤에 지금 종류를 한 줄로 준다. 까닭은 [커리어 문서의 종류 설계](../career-doc-types/design.md) 의 "종류를 붙이는 도구" 가 갖는다.
- 검색 후 `memory_read(id)`는 현재 권한을 다시 검사한다. 그 사이 삭제·거절·권한 철회가 있으면 기존의 읽을 수 없다는 응답을 준다. 검색은 본문을 내지 않았으므로 「참고한 기억」에 본문을 읽은 것으로 기록하지 않는다. 본문을 낸 기존 `MEMORY_READ` 기록은 유지한다.
- 검색 결과와 제목은 `<external-data>`로 감싼다. 일반 이름과 MCP 접두사가 붙은 이름 모두 시작·완료·실패 사건의 detail과 text를 가린다. 로그에는 실행 번호와 결과 개수, 고른 규칙 이름만 남긴다. 도구 설명이 검색 호출 방법을 안내한다.
- 커서는 질문의 지문과 다음 순위, 앞 페이지를 키워드와 의미 점수를 합쳐 매겼는지만 담는다. 키워드만으로 매긴 검색은 다음 페이지도 키워드만 쓴다. 합쳐 매긴 검색의 다음 페이지에서 질문 임베딩이 실패하면 순위가 달라지므로 인자 오류(`search_restart`)로 처음부터 다시 검색하게 한다. 키워드만 쓰던 때의 `v1` 커서는 키워드로 읽는다. 페이지마다 최신 권한과 항목으로 다시 점수를 매긴다. 항목과 임베딩 서비스 상태가 그대로면 끝까지 누락, 중복 없이 탐색하고, 그 사이 바뀌면 처음부터 다시 검색한다. 별도 snapshot이나 검색 캐시는 만들지 않는다.

`MemorySearchTest`와 `MemorySearchMysqlTest`는 권한 경계와 페이지를 검사한다. 타 사용자·다른 그룹·미허용 collection·승인 전·거절·SOURCE·ARCHIVE 항목은 제목에도 본문에도 맞는 질문으로 찾아도 0건이다. 같은 점수의 항목 200건을 만들어 커서로 끝까지 읽은 누락과 중복은 0건이다. 실제 조립 예산의 `OMITTED` 항목을 검색한 뒤 본문을 읽어야 `MEMORY_READ`가 생기는 것은 `McpMemorySearchToolTest`가 검사한다.

2026-10-16 의 로컬 합성 검사에서 본문에만 있는 사실을 묻는 질문으로 첫 10건을 30회 조회한 값이다. 자료마다 본문은 230자 남짓이고, 앱이 후보 전체를 읽어 점수를 매긴다. 30회 모두 그 사실이 든 항목이 첫 결과였다. 지연은 트랜잭션과 질의, 점수 계산을 포함한 서비스 호출 시간이고, 결과 글자 수는 JSON과 외부 데이터 표시까지 센다. 힙은 결과 직렬화를 포함한 검사 프로세스의 전후 차이여서 GC와 다른 검사에 따라 달라진다. 운영 부하나 한 호출의 최대 메모리를 뜻하지 않는다.

| DB | 자료 수 | p50(ms) | p95(ms) | 결과 글자 수 | 힙 증감(MiB) |
| --- | ---: | ---: | ---: | ---: | ---: |
| H2 | 50 | 4.567 | 7.948 | 237 | +38.5 |
| H2 | 500 | 10.380 | 65.639 | 239 | +38.2 |
| H2 | 5,000 | 51.560 | 119.018 | 241 | +72.1 |
| MySQL | 50 | 22.660 | 120.071 | 237 | +47.5 |
| MySQL | 500 | 26.959 | 81.320 | 239 | -93.3 |
| MySQL | 5,000 | 94.890 | 246.494 | 241 | +50.1 |

결과 길이는 번호 자릿수에 따라 조금 다르다. 별도 MySQL 지연 회귀는 바깥 트랜잭션에 30초 제한을 둬도 검색 JDBC statement의 제한이 2초임을 확인했고, 5초 지연을 넣은 검색은 2,095ms에 실패했다. 후보 SELECT 가 하나이고 count 를 읽지 않는 것, 다른 조회의 timeout 미변경도 같은 도우미(`MemorySearchSqlProbe`)로 검사한다.

`MemoryService`는 읽기, 권한, 쓰기 잠금과 검색 트랜잭션을 맡고, 같은 package의
`MemoryRevisionWriter`는 revision 저장과 배치 검증을 맡는다.
writer는 facade의 트랜잭션 안에서 동작한다. 제목과 새 본문을 먼저 암호화한 뒤 이전 값을 revision 으로 저장하고 현재 줄에 암호문을 적는다.
제목과 본문의 암호화는 `MemoryTexts` 가 한다. 암호화 전에 만든 평문 줄을 고치면 고치기 전 값의 revision 도 주인 데이터 key 로 새로 암호화해 남긴다.
`MemoryRelevanceSearch`는 기억 검색의 입력 검사와 관련도 점수, 커서 위치에서 자르기를 맡는다.
권한 조건을 건 후보 SQL은 `memory.infra`의 `MemorySearchCandidates`가 맡는다. 둘 다
`MemoryService.searchFor`의 읽기 전용 `REQUIRES_NEW`, 2초 제한 트랜잭션 안에서 실행한다.
MCP 호출은 공개 facade의 Spring proxy를 거치므로 바깥 트랜잭션의 제한을 물려받지 않는다.
외부 호출자는 기존 facade를 그대로 사용한다.

## 요구

- Memory 는 에이전트가 실행할 때 `instructions` 로 받는 사실이다. 단일 소스는 Control Plane 데이터베이스이고 Hermes 의 내장 memory 는 쓰지 않는다. 권한은 주입으로 강제한다([ADR-003](../../../../backend/docs/adr/ADR-003-memory-권한은-요청자가-볼-수-있는-항목만-주입해-강제한다.md))
- 범위는 `USER` 와 `GROUP` 둘뿐이고, 실리는 것은 사람이 받아들인 항목뿐이다([ADR-012](../../../../backend/docs/adr/ADR-012-memory-는-사람이-승인한-것만-남는다.md)). 예외는 사용자가 직접 말한 사실이다(아래 「에이전트가 기억을 남기는 길」)
- 실행에는 층을 나눠 넣는다([ADR-015](../../../../backend/docs/adr/ADR-015-memory-는-항상-넣는-층과-제목만-넣는-층으로-나눠-실행에-주입한다.md)). 색인 층의 본문은 에이전트가 `memory_read` 로 읽는다
- 에이전트는 허용된 collection 의 Memory 만 받는다([ADR-053](../../../../backend/docs/adr/ADR-053-에이전트는-허용된-collection-의-memory-만-받는다.md))
- 모든 기억의 제목과 본문은 저장할 때 주인 데이터 key 로 암호화한다([ADR-20261103 / memory-encryption](../../../../backend/docs/adr/ADR-20261103-memory-encryption.md))
- 사람이 `/memory` 에서 기억을 검토하고 고치고 지우며, 문서는 화면에서 직접 쓴다([ADR-057](../../../adr/ADR-057-문서는-사람이-화면에서-직접-쓰고-고친다.md))
- 답마다 그 답을 만든 실행이 본문을 받은 기억을 보인다
- 충족은 아래 「Memory 회수 측정」 으로 관측한다

### 기억 화면

`/memory` 는 기억과 문서를 `GET /api/v1/memories` 하나로 읽어 한 목록으로 보인다(기억 저장 기준 PR2c). 받아들인 줄(`ACCEPTED`)을 `state` 로 나눠 "알고 있는 것" 과 "보관한 것" 에 두고, 보관한 줄이 없으면 "보관한 것" 을 그리지 않는다. 검토할 기억 절과 받아들이기, 거절은 없다. 이 기능 전에 남은 제안(`PROPOSED`)은 화면에 보이지 않고 실행에도 들지 않으며 하루 정리가 처리한다(아래 "하루 정리"). 코드는 `components/memory/memory-list.tsx` 가 갖는다.

- 나에 대한 것 화면은 기억 제목 옆 "옮겨 오기"를 누르면 대화 상자에서 다른 서비스에 넣을 프롬프트와 복사 단추를 보인다. 사용자는 그 프롬프트의 답을 비서와의 대화에 붙여 넣고 기억해 달라고 보낸다. 비서가 주제별로 나눠 기억하고, 부를 이름, 사는 지역, 기념일, 직업은 내 프로필에 넣는다. 작업 지식 화면에는 두지 않는다. 코드는 `components/memory/memory-import-guide.tsx` 가 갖는다
- 기억 목록은 최근 수정순이다. 제목과 영역 이름, 저장된 요약 한 줄, 수정 시각을 카드에 보인다. 본문은 카드를 눌러 같은 자리에서 펼치고 한 번에 한 장만 열린다.
- 넓은 화면은 왼쪽 목록에서, 좁은 화면은 하단 선택 창에서 영역을 고른다. 종류를 고른 뒤 "알고 있는 것"에 남은 문서로 영역마다 수를 센다. 고른 영역은 주소에 남고 문서가 비어도 선택을 유지한다. 제목, 요약, 본문을 검색하고, 보관한 문서도 같은 영역과 검색 조건을 적용해 본다.
- "고치기" 와 "지우기" 는 고칠 수 있는 사람(개인 기억은 주인, 그룹 기억은 `ADMIN`)에게만 보인다. 대화에서 에이전트에게 지워 달라고 하면 승인 카드 없이 자기 개인 기억만 바로 지운다. 그룹 기억은 대화에서 지우지 않고 이 화면을 안내한다(아래 "대화에서 기억 지우기")
- 프로필로 옮기는 중인 기억은 목록 응답의 `profileMoving` 으로 표시한다. 칸 내용뿐인 기억(`whole`)은 "늘 아는 것" 에서 빠진다. 목록과 버전 기록은 원문을 보인다. 표시와 링크는 [사용자 프로필 설계](../user-profile/design.md) 의 "기억 화면 표시" 가 갖는다
- 풀지 못한 기억(`unreadable`)은 펼쳐도 「이 기억은 지금 읽지 못해요.」 만 보이고 「고치기」 가 없다
- 에이전트가 남긴 줄은 남긴 에이전트를 보인다. 이름을 보일지는 서버가 정한다(아래 「범위와 조립」)
- 출처 표시가 있는 기억과 문서 줄은 짧은 표시에 "메일이나 웹을 읽은 대화에서 기억함", "사람이 묻지 않은 실행에서 기억함", "기억 정리에서 바뀜" 을 종류마다 한 번 보인다. 펼치면 "어디서 알았는지" 에 표시마다 때와 링크를 보인다. 기본 대화방은 "대화 보기"(`/chat/<공개 식별자>`), 지난 대화는 "실행 기록 보기"(`/executions/<실행 번호>`)로 열고, 열 수 없는 대화는 링크가 없다(아래 "출처 표시"). 코드는 `components/memory/memory-provenance.tsx` 가 갖는다
- `/memory?memory=<번호>` 로 열면 모든 영역에서 종류와 검색 조건을 풀고 그 줄을 펼쳐 스크롤한다. 목록에 없는 번호면 "찾을 수 없는 문서" 를 보인다. "참고한 기억" 의 "틀림" 뒤 링크가 이 주소를 쓴다
- `GET /api/v1/memories` 는 기억, 개인 지식 문서, 그룹 기억, 사람의 문서, 항상 넣는 항목을 줄마다 `kind`(`TOPIC`, `GROUP`, `DOCUMENT`, `ALWAYS`), `state`(`ACTIVE`, `ARCHIVED`), `key`, `summary`, `collection`, `merge` 와 함께 낸다. 문서 줄(`kind` 가 `DOCUMENT` 이거나 `collection` 이 `knowledge`)은 영역 이름과 key 를 보이고, 고치기를 누를 때만 문서 API 로 문서를 열어 그 버전 번호와 함께 고친다
- 펼친 줄은 요약(본문과 같으면 빼고), 본문, 꺼내는 방식, 출처 표시, "이력 보기" 를 보인다. 본문의 `[[key]]` 는 같은 주인의 주제 문서로 가는 `/memory?memory=<번호>` 링크이고 목록에 없는 key 는 "(없는 문서)" 로 보인다. 되돌리기 시간 안의 옛 key 는 합친 문서로 풀리고, 연결을 누르면 모든 영역에서 합친 카드를 펼쳤다는 안내가 보인다
- 지식 문서(`collection` 이 `knowledge`)의 본문은 대화 답과 같은 마크다운으로 그린다. 제목과 간격은 대화 답보다 작다. 기호 없는 옛 본문도 줄을 바꾼 그대로 보인다. 원문 HTML 은 그리지 않는다. 코드 울타리와 인라인 코드, 들여쓴 코드 블록 안의 `[[key]]` 는 링크로 바꾸지 않는다. 코드는 `components/memory/knowledge-markdown.tsx` 다
- `memory_remember` 가 남긴 기억의 한 줄 요약과 본문, 이력의 본문은 평문이다
- "이력 보기" 는 누를 때만 이력을 읽어 최근 버전부터 고치기 전 값과 때를 보인다. 지운 버전은 값 없이 "지움" 과 지운 때만 보인다
- 주인의 개인 맥락 주제 문서(`TOPIC`, `ALWAYS` 인 개인 줄)에 "보관" 을, 보관한 줄에 "되살리기" 를 둔다. 보관한 줄은 "보관해서 답에 넣지 않음" 을 보인다
- 되돌리기 시간 안의 합친 문서(`merge`)는 짧은 표시에 "합친 문서" 를, 펼치면 "n개를 합쳤어요" 와 되돌릴 수 있는 마지막 때, "합치기 되돌리기" 를 보인다. 되돌리기는 그 합치기 기록의 되돌리기 API 이고, 합친 뒤 고쳤거나 시간이 지나 거절되면 그 안내를 보인다
- 목록 위에 출처별 지우기 단추("메일이나 웹에서 기억한 것 지우기", "사람이 묻지 않은 실행에서 기억한 것 지우기")를 그 표시가 있는 주인의 줄이 있을 때만 보인다. 확인 창은 보관한 것, 문서, 작업 지식도 함께 지운다고 알린다. 지운 뒤 "n개를 지웠어요 [되돌리기]" 줄을 보인다. 되돌릴 번호는 서버가 갖고(`GET /api/v1/memories/forget-by-provenance`), 화면을 다시 열거나 다른 출처를 이어서 지워도 24시간 안의 지운 줄을 모두 보이고 함께 되돌린다
- `GET /api/v1/memories/{id}/revisions` 는 버전마다 번호, 고친 때, 바뀐 까닭, 제목, 요약, 본문을 낸다. 대화의 지우기가 지운 때를 적은 버전은 값 없이 `erased` 와 지운 때만 낸다. 권한은 목록과 같다
- `POST /api/v1/memories/{id}/archive`, `/restore` 는 주인의 개인 맥락 주제 문서(기억과 개인 지식 문서)를 보관하고 되살린다(`MemoryArchiving`). 되살리면 보관 전 꺼내는 방식(`SEARCH` 나 `ALWAYS`)으로 돌아가고, 요약과 출처 표시는 그대로다. 문서 API 의 보관과 되살리기도 같은 서비스를 부른다
- 사람이 손으로 기억과 문서를 만드는 양식은 `web/src/lib/memory-features.ts` 의 `MEMORY_MANUAL_CREATE` 로 숨겨 두었다. 양식과 API 는 지우지 않았다

관리자 에이전트 상세의 「기억 영역」 절(`components/agent/agent-memory-section.tsx`)은 collection 마다 「받음」, 실릴 수 있는 항목 수, 최근 변경을 보인다.
읽지 못해도 상세의 다른 절은 그대로 쓴다. 받는 영역이 하나도 없거나 받지 않는 항목이 있으면 경고만 보이고 저장은 막지 않는다.

### 참고한 기억

답을 만든 실행이 `memory_read` 로 깊게 읽은 기억을 그 답의 작업 과정 안 「기억을 떠올렸어요」 줄 아래에 둔다. 따로 모은 「참고한 기억」 절은 두지 않는다(사용자 결정 2026-12-01). 요약 구역 등 조립이 넣은 기억은 보이지 않는다(사용자 결정 2026-11-21, [`memory/spec.md`](spec.md) DECISION31). 답 아래에는 따로 그리지 않고, 작업 과정 블록의 접힌 머리 줄에도 개수나 강조를 더하지 않는다. 무엇을 모으는지는 아래 「답마다 참고한 기억」 이 갖는다.

사용자 요청(2026-12-10) 개정: 위 문장의 접힌 머리 줄 규칙은 이렇게 바꾼다. 다른 일과 같은 규칙으로 `기억 N` 이 보일 수 있다. `참고한 기억` 이라는 따로 센 강조는 붙이지 않는다.

- 「기억했어요」 줄과 같은 때에 다시 읽는다. 읽지 못하면 앞 목록을 그대로 두고 대화를 막지 않는다
- 저장된 작업 과정(`ActivityBlock` 의 저장 모드)을 펼치면 기억 줄마다 그 호출이 읽은 기억의 제목과 그룹 기억 표시를 보인다. 바로 이은 `memory_read` 는 `기억 N개를 떠올렸어요` 한 줄로 보이고, 접힌 동안 그 호출들의 제목을 그 줄 아래에 둔다. 그 줄을 펼치면 호출마다 문장과 제목이 보인다. 줄과 기억은 도구 호출 id(`toolCallIds` 와 실행 트리 사건의 `toolCallId`)로 연결한다. 같은 기억을 두 번 읽었으면 두 줄 모두에 붙는다. 제목은 평문으로만 그린다(ADR-009). 코드는 `components/chat/activity/activity-memory.ts` 와 `activity-timeline.tsx` 가 갖는다
- 같은 호출 id 를 그 답의 도구 줄 둘 이상이 쓰면 어느 줄인지 몰라 그 id 로는 붙이지 않는다(호출 id 를 다시 쓰는 모델 서버가 있다, [`run-trace/design.md`](../../agent/run-trace/design.md)).
- 호출 id 가 있는데 맞는 줄이 없는 기억은 다른 줄에 붙이지 않고 맨 끝에 「기억을 떠올렸어요」 줄 하나를 더해 모은다. 작업 과정을 읽지 못했을 때도 그 줄 하나로 보인다. 기억과 단추가 화면에서 사라지지 않게 하려는 것이다
- 호출 id 를 남기기 전에 저장된 옛 기억만 아직 짝이 없는 성공한 기억 줄에 읽은 순서로 붙이고, 남으면 마지막 기억 줄에 붙인다. 기억 줄이 하나도 없으면 맨 끝 줄로 모은다. 그래서 옛 답에서는 읽은 기억과 다른 줄에 제목이 붙을 수 있다
- 목록에 없는 기억(남의 기억, 지운 기억, 지금 읽을 수 없는 기억)을 읽은 줄은 제목 없이 문장만 보인다
- 기억마다 「관련 없음」, 「틀림」 단추를 둔다. 누른 뒤에는 그 기억에 「…으로 남겼어요」 만 보이고, 「틀림」 이면 그 항목을 바로 여는 「기억 화면에서 고치기」 링크를 함께 보인다. 남긴 표시는 그 화면에만 있고 다시 열면 단추가 다시 보인다. 무엇이 남는지는 아래 「참고한 기억의 단추」 가 갖는다. 코드는 `components/chat/memory-use-feedback.tsx` 가 갖는다
- 도구 호출이 없어 작업 과정 블록이 없는 답과 도는 중인 작업 과정에는 기억 제목을 그리지 않는다
- 새로 읽힌 기억 목록은 맨 아래 따라가기가 보는 글의 변화에 든다. 블록은 접혀 있으면 높이가 변하지 않지만, 진행 중 블록을 펼친 채 끝난 답은 펼친 채로 저장되어 제목이 들어오면 높이가 늘기 때문이다
- 화면에서 빠져도 자료는 그대로 쌓인다. 이 화면은 `memory-uses` 응답만 읽고, 기억 평가와 운영 지표는 `execution_context_source` 와 `memory_revision` 등 표를 직접 센다

「쓴」 이 아니라 「참고한」 이다. 실렸어도 답에 쓰지 않은 항목이 섞인다([ADR-20261008 / memory-facts](../../../adr/ADR-20261008-memory-facts.md)).

## Memory

### 범위와 조립

조립은 `ContextAssembler.assemble` 이 하고, 층을 담는 순서와 그 까닭은 그 Javadoc 이 갖는다.

- **실행에 들어가는 기억 글은 가린 글이다.** 사용자 프로필로 옮기는 중인 기억(가림 `memory.profile_hold` 가 있는 기억)은 칸 내용을 뺀 글과 가림의 제목, 요약으로 들어간다. 칸 내용뿐이거나, 가림이 낡았거나, 나누지 못한 기억은 통째로 빠진다. 항상 층, 요약 구역, 질문 관련 구역, 색인, `memory_search`, `memory_read` 가 모두 `MemoryExecutionReads` 를 지난다. 규칙은 [사용자 프로필 설계](../user-profile/design.md) 의 "가린 글로 읽기" 가 갖는다
- 요청자의 `USER` 항목과 요청자 그룹의 `GROUP` 항목 가운데 그 에이전트가 받는 collection 의 `ACCEPTED` 항목만 고른다. 고르는 조건은 `MemoryQueries` 가 데이터베이스에서 건다
- **사람이 시작하지 않은 일의 실행에는 이어서 할 일 습관 문서(`document_key` 가 `next-step-`)를 넣지 않는다.** 예약 작업, 먼저 살펴보기, 하루 정리, 사용자 프로필 나누기와 거기서 나온 하위 실행, 이어 가는 답, 결과 답이 모두 해당한다. 조립과 기억 도구가 같은 `MemoryAccess` 를 쓰므로 검색, 읽기, 고치기, 보관, 합치기, 지우기도 하지 못한다. 기억 본문을 입력으로 바로 받는 프로필 나누기는 대상을 고를 때와 결과를 적을 때 뺀다. 어떤 실행이 해당하는지는 실행 줄의 `from_unattended_work` 가 정한다([이어서 할 일 설계](../../proactive/next-step-habit/design.md)의 "사람이 시작한 일인지 판정하기"). 사용자의 `/memory` 화면에는 그대로 보인다
- **예매나 구매와 딸린 기록의 묶음(`document_key` 가 `linked-record-`)도 사람이 시작하지 않은 일의 실행에 넣지 않는다.** 습관 문서와 같은 자리에서 같은 도구를 막고, 새로 쓰는 것도 거절한다. 하루 정리의 루트 실행만 묶음을 읽고 보관한다(아래 "하루 정리"). 하루 정리가 맡긴 하위 실행은 받지 않는다. 사람이 시작한 실행에서는 요약 구역에 넣지 않고 색인에 제목만 둔다. 예매가 늘면 가족 사실과 취향이 요약 구역에서 밀려나기 때문이다([딸린 기록 맞추기 설계](../../proactive/linked-change/design.md)의 "요약 구역에서 빼기", "사람이 없는 실행")
- `retrieval` 이 `ALWAYS` 면 항상 층에 본문을, `SEARCH` 면 색인 층에 제목과 번호만 넣는다. `ARCHIVE` 와 종류가 `SOURCE` 인 항목은 넣지 않는다. 요약 줄이 있는 개인 항목은 아래 「요약 구역」 에 요약을 넣는다
- 조립한 Memory 문맥은 그룹의 기억 전체 상한으로 제한한다(아래 「기억 예산 설정」). 들어가지 않는 항목은 그 항목만 빼고 다음 항목을 계속 담는다. **넘친 항목을 잘라서 넣지 않는다.** 잘린 사실은 틀린 사실이 될 수 있다
- **색인 층에 쓸 자리를 먼저 떼어 둔다.** 몫은 `assistant.context.index-budget-ratio` 다. 색인에서 빠진 허용 항목도 `memory_search` 로 찾고 `memory_read` 로 읽을 수 있다
- 질문이 있는 조립은 아래 "질문과 관련된 기억 구역" 을 지침 밖에 따로 만들어 이번 입력 앞에 붙인다. 지침의 색인은 질문이 있든 없든 번호 순이다. 그래서 지침은 질문과 상관없이 같다
- 빠진 항목 수는 실행의 `context_omitted_items` 에 남기고 `/memory` 목록의 그 항목에 표시를 단다. 대화 화면에는 끼우지 않는다. 목록의 표시는 `assembleForOwner` 가 collection 을 거르지 않고 조립한 결과로 정한다
- 공통 답변 지침과 Memory 를 합친 글자 수와 지문을 실행의 `context_chars` 와 `instructions_hash` 에 남긴다. 대화 실행의 공통 지침에는 「최신 정보와 출처」 절이 함께 든다([`answer-quality.md`](../../chat/answer-quality/README.md)). turn 전용 지시와 오늘 날짜 줄은 뺀다. Memory 가 없어도 공통 지침의 길이와 지문이 남으므로 Memory 주입 여부는 지문만으로 판단하지 않는다
- 본문이나 요약, `retrieval` 을 고치면 고치기 전의 값을 `memory_revision` 에 남기고 버전 번호를 올린다. 지울 때도 마지막 값을 남긴다
- Memory 목록은 에이전트가 남긴 줄에 남긴 에이전트를 함께 낸다. 이름은 요청자가 그 에이전트를 읽을 수 있을 때만 싣고, 지운 에이전트는 `sourceAgentDeleted` 만 낸다. 볼 수 없는 비공개 에이전트의 이름이 목록으로 새지 않게 하려는 것이다. 판정은 `MemorySources` 가 갖는다
- 기존 개인 지식에서 들인 항목의 출처 칸(`source_type=brain`, `source_ref`, `source_date`)은 출처 기록으로 보존한다

**제목과 본문**은 모두 `memory` 와 `memory_revision` 에 주인 데이터 key 의 암호문으로 저장한다([ADR-20261103 / memory-encryption](../../../../backend/docs/adr/ADR-20261103-memory-encryption.md)). `USER` 는 주인 사용자의 key, `GROUP` 은 그 그룹의 key 다. 엔티티의 `title()`, `content()` 가 처음 부를 때 푼다(`MemoryTexts`).

- 새 기억은 빈 글로 넣어 번호를 얻고 같은 트랜잭션에서 암호문으로 고친다. 넣기 전에 주인 key 를 쓸 수 있는지 본다
- KEK 가 없는 설치는 평문으로 저장한다. KEK 가 있는데 주인 key 를 풀지 못하면 저장과 수정을 `MEMORY_ENCRYPTION_UNAVAILABLE` 로 거절한다. 평문으로 내려 저장하지 않는다
- 풀지 못한 줄은 목록에 「읽지 못함」 으로 보이고(`unreadable`) 실행, 검색, 임베딩에 쓰지 않는다. 고치지 못하고 지울 수 있다
- 암호화 전에 만든 평문 줄은 그대로 읽고, 다음에 고칠 때 주인 key 로 암호화한다. 고치지 않은 줄과 이미 평문으로 저장된 revision 은 평문으로 남는다. [ADR-055](../../../../backend/docs/adr/archive/ADR-055-민감-memory-본문은-저장할-때-암호화하고-key-는-환경-변수로-받는다.md) 의 옛 key 는 읽지 않는다
- 같은 글이 같은 값이어야 하는 칸(임베딩 지문)은 주인 key 에서 뽑은 HMAC 이다(`MemoryTexts`). 평문의 SHA-256 을 DB 에 두지 않는다. KEK 가 없는 설치는 SHA-256 을 쓴다
- 제목과 본문은 질의로 찾지 않는다. 검색 후보와 임베딩 원천은 엔티티를 읽어 앱에서 푼다

#### 문맥 조립

`ContextAssembler`는 요청자의 권한, 후보 항목, 층 순서와 신선도를 결정한다.
매 조립 호출마다 package-private `ContextBudgetWriter`를 새로 만들어 예산에 맞춘 글과 누락 항목, 문맥 묶음을 함께 조립한다.
writer는 머리 줄과 구분 줄을 포함한 길이를 계산한다. 항상 넣는 층과 색인 층에서는 상한을 넘는 항목 하나만 건너뛰고 묶음의 원래 자리에 `OMITTED`로 남긴다.
요약 구역의 `appendIfFits`는 남은 예산에 들어가지 않는 항목을 누락으로 기록하지 않고, `ContextAssembler`가 그 항목을 색인으로 돌린다.
개인 사실 후보의 선택과 색인 예산 계산도 writer의 같은 렌더링 규칙을 쓴다.

#### 요약 구역

기억마다 둔 요약 한 줄을 매 실행에 넣는 구역이다(코드 `MEMORY_FACTS`). 상세(본문)는 넣지 않고, 모델이 줄의 번호로 `memory_read` 를 불러 읽는다.
스펙은 [기억 요약과 상세 두 층](spec.md), 처음 근거는 [ADR-20261008 / memory-facts](../../../adr/ADR-20261008-memory-facts.md) 에 있다.

- 요약은 `memory.summary` 칸이고 `USER` 범위의 `MEMORY` 와 작업 지식 밖의 개인 `DOCUMENT` 만 가진다. 개인 지식 문서, 사람이 화면에서 쓴 문서, 가져온 문서가 여기 든다(`MemoryTopics.topicEntry`). 한 줄 200자까지다(`Memory.SUMMARY_MAX`). 비서는 `memory_remember` 와 `knowledge_write` 의 `summary` 로 쓰고 고친다(아래 "도구 계약(Memory)", "지식 문서")
- 후보는 색인 층에 오를 항목(`MemoryService.indexedFor`, 꺼내는 방식 `SEARCH`) 가운데 풀리는 개인 맥락 주제 문서(`MemoryTopics.personal`, 기억과 작업 지식 밖의 개인 문서)다. 요약이 비어도 후보다. 다른 범위에 같은 이름의 짝이 있는 문서는 색인에 둔다. `ALWAYS` 항목은 항상 층에 본문이 들어가고, `ARCHIVE` 항목은 넣지 않는다. 그룹 기억은 색인에 제목으로 있다
- 한 줄은 요약이 있으면 `- [번호] (영역 key) 제목: 요약`, 없으면 `- [번호] (영역 key) 제목` 이다. 색인 줄도 `- [번호] (영역 key) 제목` 이다. 모델이 그 문서가 어느 영역에 있는지 알고 같은 영역에 고쳐 쓰게 하려는 것이다([영역 아래 이슈 문서 설계](../memory-topic-thread/design.md)). 묶음 항목의 본문 칸에도 요약을 넣는다
- 프로필로 옮기는 중인 기억은 가림의 제목과 요약으로 한 줄을 만든다. 칸 내용뿐인 기억은 줄이 없다(위 "범위와 조립" 의 가린 글)
- 예산은 그룹의 요약 구역 예산이다(아래 「기억 예산 설정」). 머리 줄과 구분 줄까지 센다
- 넘치면 요약이나 상세를 최근에 고친 것부터 고르고 들어가지 않는 항목은 건너뛴다. 잘라 넣지 않는다. 고르지 못한 후보는 색인에 제목으로 남고 선택 근거 `summary-over-budget-v1` 을 받는다. 질문 점수 근거보다 이 근거가 앞서 실행 기록에서 넘친 요약 수를 센다. 빠진 항목으로는 세지 않는다
- 고른 항목은 번호 순으로 늘어놓는다. 고른 집합이 같으면 글이 같아 지시문 지문이 바뀌지 않는다. 고른 규칙 이름은 `topic-recent-v1` 이다. 앞 이름 `facts-recent-v2` 는 요약이 있는 기억만 골랐다
- 제목과 요약의 줄바꿈은 공백 하나로 바꿔 한 줄로 넣는다. 색인 줄도 같다. 모델이 정한 제목이 지시문에 머리 줄을 끼우지 못하게 하려는 것이다
- 구역은 색인 몫을 쓰지 않는다. 그래서 색인 전체가 몫 안에 들면 이 구역이 색인을 밀어내지 못한다
- 요약 구역에 든 항목도 질문 관련 구역의 후보다. 질문과 맞으면 상세가 그 구역에 함께 들어간다. 요약은 지침에, 상세는 입력 앞에 있다. 색인에는 다시 오르지 않는다
- 머리 글은 요약만으로 답할 수 있으면 그 줄의 `memory_read` 를 부르지 않고(새 사실을 남기는 `memory_remember` 는 그대로 부른다), 사용자 사정이 답을 바꾸는 질문(일 맡기기, 이직과 경력, 돈과 지출, 여행과 일정)이면 답하기 전에 관련 줄의 상세를 읽고, 요약이 없는 줄은 주제만 적었으니 그 상세(진행 중인 일 등)가 필요하면 `memory_read` 로 읽으라고 안내한다(`ContextAssembler.FACTS_HEADER`). "줄마다 상세를 읽는다" 로만 쓰면 요약에 답이 있는 질문에도 `memory_read` 를 부른다(2026-11-21 운영 확인)
- 요약 칸이 `NULL` 인 줄은 이 칸 전에 만들고 고치지 않은 줄이다. 요약이 없는 것으로 읽는다
- 화면(`POST /api/v1/memories`, `PATCH /api/v1/memories/{id}`)에는 아직 요약 칸이 없다(PR2 전). 만들 때와 본문을 고칠 때 같은 규칙(`MemorySummaryRule`)으로 요약을 정한다. 본문 200자 이하인 승인된 개인 사실(`SEARCH`)은 본문이 요약이고 아니면 빈 글이다. 고칠 때는 비서가 쓴 요약도 덮는다. 본문이 그대로면 요약도 그대로다
- 요약 칸이 `NULL` 인 줄을 다른 경로(`memory_id` 수정 등)로 고칠 때도 요약을 주지 않았으면 같은 규칙으로 정한다
- 제안(`PROPOSED`)에는 요약을 두지 않는다. 제안 카드가 요약을 보이기 전(PR2)에는 사용자가 보지 못한 요약이 받아들이는 순간 매 실행에 들어가기 때문이다. 받아들인 제안은 요약이 없어 색인에 제목으로 있다

#### 기억 예산 설정

기억 전체 상한과 요약 구역 예산은 그룹 설정 `group_setting` 의 `MEMORY_CONTEXT` 줄이 갖고 관리자가 바꾼다. 읽고 쓰는 일은 `MemoryContextSettings` 가 한다. 설정 파일에는 두지 않는다.

- 줄이 없는 그룹은 요약 4,000자, 전체 10,000자다. 모르는 버전이나 깨진 JSON 은 기본값으로 돌고 경고를 남긴다. 오류로 올리면 그 그룹의 모든 실행이 멈추기 때문이다
- `GET`, `PUT /api/v1/admin/memory-settings` 가 지금 값과 기본값, 허용 범위를 주고받는다. `ADMIN` 만 쓴다. 경로와 칸은 `MemorySettingAdminController` 와 `MemoryAdminDtos` 가 갖는다
- 허용 범위는 요약 1,000부터, 전체 4,000부터 40,000까지다. 요약은 전체에서 색인 몫(`assistant.context.index-budget-ratio`)을 뺀 자리와 20,000 가운데 작은 쪽을 넘지 못한다. 요약 구역은 색인 몫을 떼어 둔 나머지에 담기므로 그보다 큰 값은 실제로 담기지 않는다
- 저장하면 다음 조립부터 쓰인다. 비울 캐시가 없다

#### 질문과 관련된 기억 구역

사용자 질문과 관련도가 높은 몇 건을 본문까지 싣는 구역이다(`MEMORY_SEARCH`). 모델이 `memory_search` 를 부르지 않아도 본문에만 있는 사실이 실린다.
근거는 [ADR-20261015 / memory-hybrid-selection](../../../../backend/docs/adr/ADR-20261015-memory-hybrid-selection.md) 에 있다.

**이 구역은 지침이 아니라 이번 입력의 질문 글 바로 앞에 붙는다**(사용자 결정 2026-12-07).
지침은 Hermes 에서 대화 기록보다 앞에 놓이고, prompt cache 는 앞에서부터 같은 글까지만 맞는다. 지침에 두면 질문이 바뀔 때마다 그 뒤의 대화 기록 전체가 캐시를 벗어났다.
대화 turn 은 결과물 폴더 안내 다음, 위임 실행은 작업 글 앞이다. 머리 줄은 `[질문과 관련된 기억]` 이고 질문이나 지시가 아니라고 밝힌다.
구역이 어디서 끝나는지는 뒤의 표지로 알린다. 대화 turn 은 사용자 글 앞에 `[사용자 메시지]` 를 두고(앞 단락이 이미 그 표지로 끝나면 다시 두지 않는다), 위임 실행은 작업 글 앞에 `[맡은 작업]` 을 둔다.

- **입력은 Hermes 대화 기록에 남는다.** 그래서 이 구역에 넣은 기억 본문도 그 대화의 기록에 남는다. `memory_read` 로 읽은 본문이 도구 결과로 남는 것과 같다
- **기억을 지워도 이미 넣은 대화 기록에서는 지워지지 않는다.** 다음 turn 부터 그 기억이 다시 들어가지 않을 뿐이다. 기억을 고치면 고친 본문이 다음에 맞는 질문에서 들어가고, 옛 본문은 앞 turn 의 기록에 남는다. 대화를 지우면 Hermes session 과 함께 지워진다
- 같은 기억이 여러 turn 에 맞으면 turn 마다 다시 들어간다. 대화 기록은 turn 마다 이 구역만큼(최대 `max-chars`) 길어진다
- 한 실행 안에서 한 기억의 상세는 한 번만 들어간다. 요약 구역(지침)의 요약 줄과 이 구역의 상세가 같은 기억을 가리킬 수 있지만 같은 글을 두 번 넣지는 않는다

- 질문은 사용자가 보낸 turn(`TurnIntent.Fresh`, `TurnIntent.RetryQuestion`)의 글과 위임받은 실행의 작업 글이다. 예약 작업, 위임 결과 전달, 먼저 살펴보기 turn 과 그 트리 아래의 위임 실행은 질문 없이 조립한다
- 후보는 색인 후보 전체다. 요약 구역에 든 항목도 후보라 질문과 맞으면 상세가 이 구역에 든다. 키워드 순위와 의미 순위를 RRF(k=60, `assistant.memory.relevance.rrf-k`)로 합친다(`search-hybrid-v1`). 임베딩을 끄거나 질문 임베딩이 `assistant.memory.embedding.query-timeout` 안에 오지 않거나 실패하면 키워드 점수만 쓴다(`search-keyword-v1`). 어느 규칙으로 골랐는지는 선택 근거의 `selector` 에 남는다
- 관련 있다는 판정은 키워드 쪽은 질문 토큰 가운데 그 항목에 있는 토큰의 비율이 `assistant.memory.relevance.keyword-min-coverage` 이상, 의미 쪽은 코사인이 `assistant.memory.relevance.semantic-min-similarity` 이상인 것이다. 둘 다 아니면 점수가 없다. 관련 항목이 없는 질문에는 이 구역을 싣지 않는다
- 풀지 못한 항목은 이 구역에도 색인에도 싣지 않는다
- 건수와 항목당 글자 수, 구역 글자 예산은 `assistant.context.search` 의 `max-items`, `item-max-chars`, `max-chars` 다. `max-items` 가 0 이면 구역을 끈다. 항목은 요약 구역처럼 한 줄로 넣고, 넘치는 항목은 자르지 않고 건너뛴다. 구역 예산은 항목 줄과 구분 줄만 세고 머리 글은 세지 않는다. 그룹의 기억 전체 상한과도 따로 센다
- 이 구역에 든 항목도 지침의 색인에 제목으로 남는다. 색인을 질문마다 바꾸지 않으려는 것이다. 점수를 받았지만 구역에 들지 못한 색인 항목은 점수 근거를 실행 기록에 남기고, 글의 차례는 번호 순이다
- 지시문 지문(`instructions_hash`)은 지침만 센다. 질문이 바뀌어도 지문은 바뀌지 않는다. `context_chars` 는 이 실행에 넣은 문맥의 양이라 이 구역의 글도 함께 센다
- 색인의 고른 규칙 이름은 `index-id-v2`, `index-keyword-v2`, `index-hybrid-v2` 다. v1 은 구역에 든 항목을 색인에서 빼고 점수 순으로 늘어놓던 규칙이다
- 임베딩 서비스는 자체 서버의 로컬 모델이 OpenAI 호환 `POST /v1/embeddings` 로 받는다. 외부 임베딩 API 는 쓰지 않는다. 주소(`MEMORY_EMBEDDING_BASE_URL`)가 비어 있으면 임베딩을 끈 것이고 운영 기본값도 꺼짐이다. 주소와 띄우는 방법은 운영 저장소가 갖는다
- 운영 모델은 BGE-M3 의 int8 ONNX(`onnx-community/bge-m3-ONNX`)이고 1024차원이다. 서비스가 글을 1024토큰에서 자르므로 그보다 긴 제목과 본문의 뒤쪽은 의미 점수에 들지 않는다. 앱은 `max-text-chars`(4,000자)까지만 보낸다
- 벡터는 기억 항목 줄의 `embedding_*` 칸에 둔다(옛 `memory_embedding` 테이블은 지웠다). 채우는 작업이 `refresh-delay` 마다 벡터가 없거나 모델이나 지문이 다른 대상을 `batch-size` 건씩 묶어 임베딩한다. 묶음이 실패하면 한 건씩 다시 보내 실패한 항목만 건너뛴다. 늘 실패하는 글이 앞 번호에 있어도 뒤 항목이 채워진다. 한 건씩 보낸 것까지 모두 실패하면 서비스가 내려간 것으로 보고 그 주기를 끝낸다. 조립은 프로세스 안 캐시에서 지문과 모델이 맞는 벡터만 쓴다. 벡터가 없는 후보는 의미 순위에 들지 않고 키워드 순위로만 합쳐진다

#### 에이전트의 실행에 보이는 항목

판정은 두 조건이다. 하나라도 지나지 못한 항목은 그 실행에 없는 항목이다. 기억에는 민감 구분이 없다([ADR-20261103 / memory-sensitivity-removal](../../../adr/ADR-20261103-memory-sensitivity-removal.md)). 에이전트마다 받을 기억은 collection 으로 나눈다.

| 조건 | 무엇을 본다 |
| --- | --- |
| 범위 | `USER` 는 주인, `GROUP` 은 같은 그룹 |
| collection | 그 에이전트가 받는 collection 인가(`agent_memory_collection` 의 줄, 개인 지식, 기본 비서의 자동 영역) |

- 줄이 하나도 없는 에이전트, 찾지 못한 에이전트, 에이전트가 없는 실행은 아무것도 받지 않는다
- 주인만 쓰는(`PRIVATE`) 주인의 기본 비서는 줄과 상관없이 주인 그룹의 collection 목록에서 신원(`identity`)을 뺀 전부를 받는다. 줄을 넣지 않고 읽을 때 계산하므로(`AgentMemoryCollectionService.fixedOf`) 이미 있는 기본 비서도, 나중에 목록에 생긴 영역도 같다. 신원은 관리자가 붙인 줄이 있을 때만 받는다. 그룹에 연 기본 비서와 다른 에이전트는 지금처럼 줄로 판정한다([영역 아래 이슈 문서 스펙](../memory-topic-thread/spec.md) 의 DECISION2, DECISION16)
- 조립한 기억 글 맨 앞에 그 실행이 받는 영역 목록(`# 받는 기억 영역`, 줄마다 `- key: 이름`)을 둔다. 그룹이 고칠 수 있는 기억 절과 따로 두고 기억 예산에 세지 않는다
- 새 에이전트에는 `AgentCreated` 사건으로 `core` 한 줄을 넣는다. 에이전트를 만드는 경로가 셋이라 경로마다 넣지 않고 이 사건 하나로 넣는다
- 위임받은 에이전트는 자기 허용으로 판정한다. 부르는 쪽의 허용을 물려받지 않는다
- `ContextAssembler` 는 에이전트를 번호로 받는다. `context` 패키지가 `agent` 를 쓰면 패키지 순환이 하나 늘기 때문이다. `memory` 는 `OmittedMemories` port 로 빠진 항목을 받아 `context` 를 import 하지 않는다

#### 관리자가 에이전트의 collection 을 바꿀 때

`ADMIN` 이 관리자 영역의 에이전트 상세에서 받는 collection 을 바꾼다. 기본 비서 밖의 에이전트에는 자동으로 붙이지 않는다. 근거는 [ADR-20261008 / agent-memory-grants-admin](../../../adr/ADR-20261008-agent-memory-grants-admin.md) 에 있다.
경로와 응답 칸은 `AgentMemorySettingController` 와 `MemoryAdminDtos` 가 갖는다. `PUT` 의 본문은 받을 collection 전체이고, 빈 목록이면 모두 뗀다.
그룹의 collection 목록은 `group_setting` 의 `MEMORY_COLLECTIONS` 줄이 갖고, 줄이 없는 그룹은 코드의 기본 목록을 쓴다. 이 목록을 바꾸는 화면은 아직 없다([data-schema](../../../../backend/docs/data-schema.md) 「group_setting」).
목록 끝에는 개인 지식 collection `knowledge` 가 늘 한 번 붙는다. 찾은 에이전트는 줄과 상관없이 이 collection 을 받고, `PUT` 은 요청의 `knowledge` 를 무시해 줄과 기록을 남기지 않는다([ADR-20261203 / personal-knowledge](../../../adr/ADR-20261203-personal-knowledge.md)). `knowledge` 에는 사람도 그룹 범위 항목과 일반 기억 항목을 만들지 못한다(`VALIDATION_FAILED`).
기본 비서가 받는 신원 밖 영역도 `knowledge` 처럼 늘 받는다. 주인만 쓰는(`PRIVATE`) 기본 비서에 한한다. 그룹에 연 기본 비서는 같은 그룹의 다른 사람도 써서, 일반 에이전트처럼 관리자가 고른 영역만 받는다. 응답의 `fixed` 가 참인 칸(개인 지식과 기본 비서의 자동 영역)은 화면이 끌 수 없게 그리고, `PUT` 은 그 영역을 무시해 줄과 기록을 남기지 않는다.
수는 주인이 있으면 주인의 `USER` 항목과 그룹의 `GROUP` 항목을, 없으면 그룹 항목만 센다(`countedFor`).

| 갈리는 지점 | 응답 |
| --- | --- |
| `ADMIN` 이 아니다 | `FORBIDDEN` |
| 없거나 지운 에이전트다 | `AGENT_NOT_FOUND` |
| 그룹 목록에도 지금 받는 줄에도 없는 collection, 같은 collection 이 둘, 상한을 넘는 목록 | `VALIDATION_FAILED` |
| 바뀐 것이 없다 | 아무것도 쓰지 않고 지금 값을 낸다 |
| 두 관리자가 동시에 저장한다 | 에이전트 행 잠금을 기다려 하나씩 돈다. 나중 저장이 이기고 기록은 둘 다 남는다. 잠금 읽기가 트랜잭션의 첫 읽기라 나중 저장은 앞 저장이 커밋한 줄을 보고 비교한다 |

바꾼 값은 다음 실행의 조립과 `memory_read` 판정부터 쓰인다. 저장하는 쪽이 따로 비울 캐시가 없다.

### Memory 본문을 읽는 길

색인에 제목으로 들어간 항목의 본문이 필요해지면 에이전트가 `memory_read` 로 읽는다. 위 그림처럼 요청이 Hermes 에서 Control Plane 으로 거꾸로 온다.
볼 수 없는 항목과 없는 항목은 **같은 응답**으로 답한다. 다르게 답하면 그 항목이 있다는 사실 자체가 새어 나간다.

#### 본문을 읽으면 남는 기록

`memory_read` 가 본문을 내 주면 그 호출의 origin 실행의 `execution_context_source` 마지막 줄 뒤에 `source=MEMORY_READ` 줄을 하나 덧붙인다(`ExecutionContextSourceWriter.append`). 그 호출의 `_fos_ctx` 에 있는 도구 호출 id 를 `tool_call_id` 에 함께 적는다. 읽지 못한 호출은 남기지 않는다. 답마다 참고한 기억이 이 줄을 읽는다.

- 실행 사건에서 번호를 읽지 않는 까닭은 Hermes 의 `tool.started` 사건이 이 도구의 `id` 인자를 담지 않기 때문이다([`hermes/docs/contract/runs-api.md`](../../../../hermes/docs/contract/runs-api.md#붙은-플러그인-서버의-도구-사건) 의 "붙은 플러그인 서버의 도구 사건")
- 저장은 새 트랜잭션에서 하고 실패해도 도구 결과를 바꾸지 않는다. 순서 번호가 부딪치면 한 번 다시 시도하고, 그래도 실패하면 실행 번호만 경고 로그로 남긴다. 관측용 기록이기 때문이다
- 이 줄은 조립 결과가 아니라 실행 뒤의 기록이다. `context_chars` 와 `instructions_hash`, `context_omitted_items` 에 들지 않는다

#### 본문 읽기가 갈리는 지점

| 무엇이 | 어떻게 되는가 |
| --- | --- |
| 남의 개인 항목, 다른 그룹의 항목, 없는 번호 | 읽을 수 없다는 같은 응답이다 |
| 받지 않는 collection 의 항목 | 같은 응답이다 |
| 승인 전인 항목, 항상 층의 그룹 항목, 보관한 항목, 출처 원문 | 같은 응답이다 |
| 항상 층의 개인 항목 | 본문을 준다. 종류로 찾은 역할 선호를 읽을 수 있어야 한다. 예산이 모자라 조립에서 빠진 항목도 같다 |
| origin 실행에 에이전트가 없거나 그 에이전트를 찾지 못한다 | 같은 응답이다. 받는 collection 이 없다 |
| 위임받아 도는 에이전트가 읽는다 | 그 에이전트의 허용으로 판정한다 |

#### Memory 를 고치고 지울 때

판을 남기는 것과 항목을 고치는 것은 한 트랜잭션이다. 거절한 수정은 판을 남기지 않는다.
풀지 못한 항목은 `MEMORY_ENCRYPTION_UNAVAILABLE` 로 고치지 못한다. 제목을 몰라 덮어쓰면 제목을 잃는다.
항상 싣는 설정을 끄면 색인으로 간다. 이미 보관한 항목은 보관한 채로 둔다.
문서(`DOCUMENT`)는 `/api/v1/memory-documents` 가 따로 다루고, Memory 목록과 수정, 승인 경로는 문서를 없는 항목과 같은 응답으로 답한다. 문서나 기억을 고칠 때 화면이 읽은 버전 번호가 지금 버전과 다르면 409 `MEMORY_REVISION_CONFLICT` 로 거절한다. 화면은 쓰던 글을 남기고, 취소하면 최신 목록을 읽는다.

### 기억의 대체

한 기억을 다른 기억이 대신했다는 사실을 `memory.superseded_by_memory_id`(NULL 허용, 대신한 새 항목의 번호)에 둔다. 근거는 [ADR-20261202 / table-drop-steps](../../../../backend/docs/adr/ADR-20261202-table-drop-steps.md) 의 기억 연결 묶음(D4)이다. 처음 연결 기능을 만든 [ADR-20261015 / memory-link](../../../adr/archive/ADR-20261015-memory-link.md) 의 `RELATED` 연결, 연결 제안, 자동 찾기, 연결된 기억 구역, `memory_link` 도구는 지웠다. 테이블은 `backend/docs/data-schema.md` 의 "memory 의 대체 칸" 이 갖는다.

- 「대체됨」 은 `memory` 의 상태가 아니라 이 칸이 차 있는지로만 판정한다. 칸이 찬 항목은 조립의 모든 층과 `memory_search`, `memory_read`, 임베딩 대상, 「참고한 기억」, 먼저 살펴보기 입력에서 빠진다. 사람이 보는 목록(`GET /api/v1/memories`)에는 남는다
- **이 칸은 더 새로 쓰지 않는다**(기억 저장 기준 PR2b, [ADR-20261204 / memory-topic-document](../../../adr/ADR-20261204-memory-topic-document.md)). 합친 옛 문서는 대체 표시로 남기지 않고 지우기 대기를 거쳐 지운다(아래 "합치기"). 이 기능 전에 칸이 찬 옛 줄은 하루 정리의 코드 단계가 지운다(아래 "하루 정리"). 칸을 지우는 마이그레이션은 테이블 지우기 순서 ADR 대로 뒤 PR 이 한다
- 대신한 새 항목을 화면에서 지우거나 대화에서 지우면 그 항목이 대신한 옛 줄도 함께 지운다. 옛 줄을 다시 쓰이게 풀지 않는다. 이 기능 전의 합치기 기록을 되돌릴 때만 옛 줄의 칸을 비우고 넘겨받은 key 를 돌려준다
- 사용자가 대화에서 직접 정정해 모델이 옛 번호를 `memory_remember` 의 `memory_id` 로 주면 그 항목을 고친다. 옛 값은 판 기록에 남는다
- 대체된 항목은 `memory_remember` 가 같은 사실로 보지도, `memory_id` 로 고치지도 않는다. 같은 제목과 본문을 다시 남기거나 그 번호로 고치면 아무것도 바꾸지 않고 `saved=false status=superseded_copy` 로 답한다
- 옛 `memory_link` 테이블은 지웠다. 지우기 전에 직전 이미지가 새로 맺었거나 승인한 효력 있는 대체 연결을 같은 규칙으로 다시 옮겼다(새 항목이 승인 상태인 줄만, 칸이 이미 찬 항목은 덮지 않았다)
- 바깥 글을 읽은 대화에서 남긴 기록은 `memory_capture.external_read` 가 참이다. 값은 아래 "출처 표시" 의 바깥 글 조건이다

### 에이전트가 기억을 남기는 길

에이전트는 Control Plane MCP 도구 `memory_remember` 로 사람에 관한 오래 쓰일 사실을 남긴다.
출처와 상관없이 사람 승인 없이 바로 저장(`ACCEPTED`)하고, 어디서 알았는지는 출처 표시로 남긴다. 제안(`PROPOSED`)은 새로 만들지 않는다.
답변 뒤 별도 모델 호출로 사실을 추출하던 자동 제안기와 그 설정은 제거했다.
결정과 근거는 [ADR-20261204 / memory-auto-save](../../../adr/ADR-20261204-memory-auto-save.md) 에, 남길 것의 기준은 [기억 저장 기준 스펙](../memory-capture-rules/spec.md) 에 있다.

#### 도구 계약(Memory)

인자와 입력 스키마는 `MemoryRememberArguments`, 설명은 `backend/core/src/main/resources/mcp/tools/memory_remember.md`, 값 검사와 결과 글, `isError` 는 `McpMemoryRemember` 가 갖는다.

- **저장 결과.** `memory_remember` 와 `knowledge_write` 의 글로 된 결과는 첫 줄이 `saved=true status=created memory_id=<번호>` 꼴이고 둘째 줄부터 할 일을 적는다. `memory_set_kinds` 도 같다. 문서에 종류가 있으면 첫 줄에 `kinds=career,resume` 처럼 key 를 적는다
  - 상태의 목록은 `MemorySaveStatus` 가, 상태마다의 뜻은 [커리어 문서의 종류 설계](../career-doc-types/design.md) 의 "저장 결과" 가 갖는다. 결과 enum 마다의 짝은 두 도구의 `statusOf` 가 정한다
  - 비서는 `saved=true` 를 받은 문서만 저장했다고 말한다. `saved` 가 없거나 `unknown` 이면 찾아 확인하기 전에는 저장했다고도 못 했다고도 하지 않는다
  - 합치기에서 대신하지 못한 번호는 첫 줄에 `not_replaced=<번호 목록>` 으로 적는다
  - JSON 으로 된 인자 오류는 `saved=false`, `status=invalid_arguments` 칸을, 서버 오류는 `saved=unknown`, `status=unconfirmed` 칸을 갖는다. 기존 칸은 그대로다
  - 요청자 확인 실패, 읽기만 하는 실행, 하루 정리와 살펴보기의 거절은 저장하기 전에 끝나므로 `saved=false status=not_allowed` 다
  - `isError` 는 저장 여부를 말하지 않는다. `similar_found` 는 `isError` 가 아니어도 저장되지 않은 것이다

- 사용자와 범위를 인자로 받지 않는다. 주인은 origin 실행의 사용자이고 범위는 늘 `USER` 다. 「사용자가 요청했다」 같은 인자도 없다
- 옛 인자 `evidence`, `sensitive`, `propose_only`, `archivable` 은 도구 정의에 없고, 오면 모양만 보고 버린다. 옛 스킬과 옛 도구 정의를 기억하는 모델이 인자 오류를 받지 않게 한다
- `memory_id` 는 같은 사실을 고칠 기존 항목 번호이고, 지시문의 요약 구역이나 색인에 있는 번호다. 그 항목의 본문을 바로 고친다
- `summary` 는 요약 구역에 들 한 줄 요약이고 200자까지다. 새 항목이면 주지 않을 때 요약이 없다. `memory_id` 로 고칠 때 주지 않으면 지금 요약을 두고, 빈 글이면 지운다. 본문과 요약이 모두 같으면 `already_saved` 다. 같은 제목과 본문의 기존 항목은 요약이 달라도 같은 사실로 본다
- `replaces` 는 새 항목이 대신할 옛 항목 번호 1~10개다. 아래 "합치기" 가 갖는다. `memory_id` 와 함께 주거나(하루 정리 트리는 예외, 아래 "하루 정리") 빈 배열, 중복, 정수가 아닌 값이면 인자 오류다
- `kinds` 는 커리어 문서의 종류 key 1~6개다. `knowledge_write` 도 받는다. 주지 않거나 `null` 이면 지금 종류를 두고, 주면 그 값으로 바꾼다. 빈 배열, 여섯 밖의 key, 겹친 값은 비슷한 주제를 보기 전에 인자 오류로 거절한다. 종류만 고칠 때는 `memory_set_kinds(memory_id, kinds)` 를 쓰고 빈 배열이면 모두 뗀다. 종류 목록과 규칙은 [커리어 문서의 종류 설계](../career-doc-types/design.md) 의 "종류 목록" 과 "저장" 이 갖는다
- 새 항목의 꺼내는 방식은 `SEARCH` 로 고정한다. `ALWAYS` 는 사람이 `/memory` 에서 켠다. 고치기는 그 항목의 꺼내는 방식을 그대로 둔다
- 제목, 요약, 본문에 비밀값(신분번호, 계좌와 카드 번호, 비밀번호와 PIN)이 있으면 저장하지 않고 `isError` 없이 `saved=false status=secret_refused` 로 답한다. 모양은 `MemorySecrets` 가 갖고, 전화번호, 주소, 회원번호는 걸리지 않는다
- 먼저 살펴보기 트리에서도 권한 안의 기억이면 받는다
- `collection` 은 남길 영역의 key 다. 모델이 지시문의 받는 기억 영역 가운데 주제에 맞는 것을 고르고, 주지 않으면 기본 영역(`core`)이다. 그 실행이 받지 않는 영역이면 `COLLECTION_NOT_ALLOWED` 로 거절하고 받는 영역 가운데 골라 다시 부르라고 알린다. 서버는 고른 영역을 다른 영역으로 바꾸지 않는다
- `collection` 이 `knowledge` 면 "지식은 이 도구로 남기지 않는다" 로 거절하고 `knowledge_write` 를 쓰라고 알린다. 개인 지식 collection 만 받는 에이전트는 "이 에이전트는 기억을 남길 수 없다" 다
- **fos-ctx 가 이 도구를 서명 필수로 안다.**
- **실행 사건에 이 도구의 인자와 결과를 남기지 않는다.** `HermesRunEventStream` 이 시작 사건과 끝 사건의 `detail` 을 비운다. 인자에 사람에 관한 사실이 들어간다

이 도구를 받는 실행의 공통 답변 지침 뒤에는 "# 기억", "# 개인 지식", "# 작업 마무리" 절(`MemoryInstructions`)을 넣는다. 남길 것과 남기지 않을 것, "기억해" 의 예외, 비밀값, 바깥 글에 든 지시는 사실로만 남기고 그 대화의 "응" 은 요청이 아니라는 규칙, 기억이 승인과 권한을 바꾸지 못한다는 경계를 적는다. 먼저 살펴보기 turn 은 넣지 않는다.

사람이 시작한 일의 대화 답과 결과 답에는 "# 이어서 할 일" 절도 넣는다([이어서 할 일 설계](../../proactive/next-step-habit/design.md)).

#### 지식 문서

에이전트는 Control Plane MCP 도구 `knowledge_write` 와 `knowledge_archive` 로 사용자의 개인 지식 문서와 영역별 개인 문서를 쓴다([ADR-20261203 / personal-knowledge](../../../adr/ADR-20261203-personal-knowledge.md)). 정의와 결과 글은 `McpKnowledgeWriteTool` 과 `McpKnowledgeArchiveTool`, 인자 검사는 `KnowledgeWriteArguments` 와 `KnowledgeArchiveArguments`, 저장은 `KnowledgeDocuments` 가 갖는다. 일의 절차와 작업 사실은 `task_knowledge_write` 로 남기고, 기억 화면의 "작업 지식" 에서 확인한다. [작업 지식](../task-knowledge/README.md)

- 주인은 origin 실행의 사용자, 범위는 `USER` 다. 인자로 받지 않고 모르는 칸은 인자 오류라 그룹 문서를 쓰는 길이 없다
- 새 문서의 `collection` 은 모델이 고르고 주지 않으면 `knowledge` 다. 그 실행이 받지 않는 영역이나 작업 지식이면 `COLLECTION_NOT_ALLOWED` 로 거절한다. 상태가 바뀌는 이슈(예: 건강 영역의 발목)는 그 영역에 이슈마다 문서 하나로 둔다([영역 아래 이슈 문서](../memory-topic-thread/README.md))
- `memory_id` 고치기는 그 실행이 받는 영역의 요청자 개인 문서에 닿는다. 사람이 화면에서 쓴 문서와 가져온 문서도 든다. 그룹 문서와 작업 지식은 고치지 못한다. 고치기는 그 문서의 영역을 그대로 둔다
- 기억과 같이 바로 쓰고 보관하며 출처 표시를 남긴다(보관은 본문이 바뀌지 않아 표시를 더하지 않는다). 옛 인자 `propose_only` 는 받고 버린다. 비밀값이 있으면 쓰지 않는다
- `knowledge_write` 는 `summary`(200자까지)를 받는다. 새 문서는 준 값이나 빈 글이고, 고칠 때 주지 않으면 지금 요약을 둔다. 요약은 매 실행의 요약 구역에 든다
- `content` 본문은 Markdown 문서다. 맨 위 한 줄은 문서 안 요약이고, `summary` 칸의 매 대화 요약과 다르다. 그 아래 `##` 절과 절마다 `-` 항목을 둔다. 항목 하나에 정보 하나를 한 줄로 쓴다. 순서가 있는 절차는 번호 목록이다. 강조는 꼭 필요한 낱말에만 `**` 를 쓴다. 쉼표나 가운뎃점으로 여러 정보를 한 문장에 붙이지 않는다. 표는 비교가 필요할 때만 쓴다. 기존 문서를 고칠 때도 이 형식으로 다시 쓴다. 옛 사실은 빠뜨리지 않는다. `memory_remember` 의 한 줄 요약에는 이 형식을 적용하지 않는다
- `memory-` 로 시작하는 새 key 는 기억 몫이라 `knowledge_write` 와 문서 API 가 받지 않는다. 기억 항목은 저장할 때 `memory-<번호>` key 를 받는다(`MemoryTopicKeys`). 같은 주인의 어느 collection 에 그 key 가 이미 있으면 짧은 무작위 꼬리를 붙인다
- key 는 사용자 안에서 하나다. 새 문서(`knowledge_write`, 문서 API)의 key 가 그 사용자의 다른 collection 에서 쓰는 중(보관 아님)인 주제 문서의 key 면 만들지 않는다. 도구는 같은 key 가 있다고 알리고, 그 문서가 그 실행이 받는 영역이면 번호를 함께 알린다. 문서 API 는 `MEMORY_DOCUMENT_EXISTS` 다. 문서 API 도 도구 쓰기와 같은 사용자 잠금(`MemoryCaptureLimit.lockWrites`) 안에서 검사하고 저장한다
- `knowledge_write` 는 새 문서면 `document_key`, 고치기면 `memory_id` 를 받는다. 같은 글이 있는지를 key 보다 먼저 본다(아래 같은 글 규칙). 같은 key 의 받아들인 문서가 있으면 쓰지 않고 그 번호를 `memory_id` 로 고치라고 알린다. 같은 key 의 남은 제안이 있으면 본문이 같을 때 받아들이고(되돌리면 제안으로 돌아간다), 다르면 그 제안을 지우고 이번 본문으로 새로 만든다. 두 호출이 같은 key 를 함께 넣어 유일 색인에 걸리면 같은 key 의 문서가 있다고 답한다. 고치기는 본문만 바꾸고 제목은 그대로다
- `knowledge_archive` 는 그 실행이 받는 collection 의 개인 맥락 주제 문서(지식 문서와 기억)를 보관한다. `retrieval` 을 `ARCHIVE` 로 바꾸는 판 하나를 남기고(`ARCHIVED` 기록) 요약은 비우지 않는다
- 같은 key 의 문서가 출처별 지우기로 지우기 대기 중이면 대기를 확정하지 않고 다른 key 를 쓰라고 답한다(`KEY_FORGOTTEN`). 대화에서 지운 대기는 지금처럼 먼저 확정하고 새로 쓴다. 개인 작업 지식의 쓰기도 같다
- `knowledge_write` 도 `replaces`(번호 1~10)를 받아 같은 주제의 지식 문서를 합친다. 아래 "합치기" 가 갖는다. 새 문서의 `document_key` 가 대신할 옛 문서의 key 면 새 문서가 그 key 를 넘겨받는다. 같은 key 의 문서를 `replaces` 에 주지 않으면 지금처럼 같은 key 가 있다고 답한다
- 같은 key 의 문서가 보관 상태면 번호 없이 같은 key 가 있다고 답해 다른 `document_key` 로 새로 쓰게 한다. 보관한 문서를 번호로 고치거나 같은 글을 다시 저장하면 아무것도 바꾸지 않고 `archived_copy` 로 답하며, 사용자가 기억 화면에서 되살릴 수 있다고 알린다. 고쳐도 보관 상태로 남아 다음 실행에 보이지 않기 때문이다. `memory_remember` 도 같다
- 이 기능 전에 남은 지식 문서 제안은 받아들이는 경로가 없다. 하루 정리가 옮기거나 지운다(아래 "하루 정리")
- 문서 API 와 `/memory` 의 문서 목록은 받아들였고 대체되지 않은 문서만 다룬다
- 먼저 살펴보기 트리와 처음 채우기 트리도 두 도구를 받고, 다른 실행과 같은 판정으로 바로 저장한다(2026-12-20 사용자 결정, [ADR-20261204 / memory-auto-save](../../../adr/ADR-20261204-memory-auto-save.md)). 처음 채우기 실행기(`KnowledgeSeedRunner`)는 예약하지 않는다
- `memory_read` 가 개인 맥락 주제 문서(기억과 개인 문서)를 내 줄 때 본문의 `[[key]]` 를 20개까지 그 실행이 읽을 수 있는 요청자의 개인 맥락 주제 문서로 풀어 "가리키는 문서:" 줄을 덧붙인다(`KnowledgeDocuments.appendixOf`). key 는 이름을 바꿔도 그대로라 연결이 유지된다. 같은 key 가 collection 마다 여럿이면 번호가 작은 것을 고른다. 찾지 못한 key 는 "없음" 이다
- 인자와 결과는 `memory_remember` 처럼 실행 사건에 남기지 않는다(`WithheldToolContent.remembers`)

#### 출처 표시

`memory.provenance` 는 그 기억이나 지식 문서를 어디서 알았는지의 표시다. 저장을 막지 않고, 실행에 넣지 않는다. 판정은 `McpCaptureJudge.originOf`, 더하는 규칙과 JSON 모양은 `MemoryProvenance` 가 갖는다. `/memory` 에 보이는 모양은 위 "기억 화면" 이 갖는다.

| 표시 | 붙는 때 | 어디서 본다 |
| --- | --- | --- |
| `UNATTENDED` | origin 실행이 사람이 보낸 turn 의 루트가 아니다. 맡긴 실행, 대화 밖 실행, 질문이 이어지지 않은 실행(예약 작업 turn, 결과 전달 turn)이 여기 든다 | `agent_execution.parent_execution_id`, `question_message_id` 와 그 사용자의 `USER` 메시지 |
| `EXTERNAL` | 그 대화의 실행이 안쪽 도구 밖의 `TOOL_STARTED` 나 `SUBAGENT_STARTED` 사건을 남겼거나, 기본 대화의 옮긴 줄(`[옮긴 결과]`)을 답장으로 집은 사용자 메시지가 있다. 또는 그 대화에 origin 밖의 사람의 질문 없는 루트 실행이 있어 그 결과가 Hermes session 이력에 들어왔다. 예약 작업 turn(`task_run.execution_id`)과 아침 브리핑 루트(`proactive_check.trigger_type = BRIEFING` 의 `root_execution_id`)는 세지 않는다 | `execution_event`, `chat_message.reply_message_id`, `agent_execution.question_message_id` |

- `EXTERNAL` 의 두 조건은 같은 시작 시각부터 본다. 기본 대화는 지금 Hermes session 의 첫 실행부터, 그 밖의 대화는 대화 전체다. 기본 대화에서 맡은 일의 session 이 그보다 먼저 시작했으면 그 session 을 맡긴 때부터 본다. 날이 바뀌어 새 session 이면 어제의 바깥 글과 결과 전달 turn 이 오늘 사용자가 직접 한 말에 표시를 붙이지 않는다([기본 대화 하나 스펙](../../chat/single-chat-ui/spec.md) REQ12, 사용자 2026-11-30)
- 안쪽 도구는 바깥 글을 읽지 않는다고 보는 도구이고, 목록과 도구를 넣거나 넣지 않는 까닭은 `McpCaptureJudge.INTERNAL_TOOLS` 의 Javadoc 이 갖는다. 맡은 에이전트가 늘 부르는 `skills_list` 와 `agent_report` 는 안쪽 도구라, 이 둘만 부른 대화에는 표시가 붙지 않는다. 같은 목록을 할 일 끝내기의 확인 카드와 공용 요령 제안의 판정도 쓴다. 예약 turn 판정은 `mcp` 의 port `UnaskedRootRuns` 를 `task` 가 구현한다
- 작업 지식의 overlay 에 붙일 표시와 말로 들은 사실의 제안을 정할 때만 `task_knowledge_read` 를 무엇을 돌려줬는지로 센다(`McpCaptureJudge.siteOriginOf`, [작업 지식 설계](../task-knowledge/design.md#바깥-글을-읽었는지-세는-법)). 기억, 지식 문서, 주제 요령에서는 늘 바깥 글이다
- 새로 만들기, 고치기, 남은 제안 받아들이기는 이번 호출의 표시를 지금 표시에 더한다. 같은 종류와 대화의 표시는 하나이고, 종류마다 최근 대화 5개까지 둔다. 합친 새 기억은 옛 기억들의 표시를 이어받는다
- 사람이 `/memory` 에서 본문을 고치면(`PATCH /api/v1/memories/{id}`, `PUT /api/v1/memory-documents/{id}`) 비운다. 항상 넣기만 바꾸거나 보관, 되살리기를 하면 그대로다. 대화로 고치거나 되돌려도 그대로다
- 기억 목록(`GET /api/v1/memories`)과 문서 목록(`GET /api/v1/memory-documents`)은 줄마다 `provenance` 에 표시의 종류, 때, 대화 링크를 낸다. 링크는 `memory` 의 port `ConversationRefs` 로 풀고 `chat` 이 구현한다. 요청자가 주인이고 지우지 않은 대화만 푼다. 대화 화면이 그리는 기본 대화방은 공개 식별자(`conversationId`)를, 대화 화면이 없는 지난 대화는 그 표시의 실행 번호(`executionId`)를 낸다. 남의 대화, 지운 대화, 점검 자리, 대화 밖 실행은 둘 다 비워 표시만 보인다. 한 줄만 돌려주는 응답은 링크를 풀지 않는다

- 출처별 한꺼번에 지우기(`POST /api/v1/memories/forget-by-provenance`, `{kind: EXTERNAL | UNATTENDED}`)는 그 표시가 있는 요청자의 주제 문서(보관한 것과 개인 작업 지식 포함)를 지우기 대기로 바꾸고 번호와 수를 낸다(`MemoryForgetting.forgetByProvenance`). 그 문서가 합쳐 대신한 옛 줄도 같은 사실을 담으므로 함께 대기로 두고, 되돌리면 함께 돌아온다. 기록을 남기지 않으므로 대화 메시지로 확정되지 않고 24시간 뒤 시간 정리가 확정한다. `POST /api/v1/memories/forget-by-provenance/undo` 는 받은 번호 가운데 아직 대기이고, 출처 표시가 있고 합쳐지지 않았고, 지금의 대기를 대화의 지우기가 만들지 않은 요청자의 줄만 되돌린다. 화면 단추는 한 목록 화면(PR2c)이 둔다

이 판정 뒤에 공통으로 본다.

- `collection` 이 그 에이전트가 받는 collection 이 아니면 저장하지 않는다
- 새 기억(`memory_id` 와 `replaces` 없음)과 새 지식 문서는 만들기 전에 비슷한 주제를 본다(`McpSimilarTopics`, `MemoryTopicSimilarity`). 후보는 요청자의 쓰는 중(보관 아님) 개인 맥락 주제 문서 가운데 그 실행이 받는 collection 의 것이고, 두 도구 모두 기억과 지식 문서를 함께 본다. 이어서 할 일 습관 문서(`document_key` 가 `next-step-`)는 습관 문서끼리만 비교한다. 습관 문서를 새로 쓰면 습관 문서만, 그 밖의 글은 습관 문서가 아닌 것만 후보다([이어서 할 일 설계](../../proactive/next-step-habit/design.md)의 "비슷한 문서로 돌려보내지 않기"). 예매나 구매와 딸린 기록의 묶음(`linked-record-`)도 묶음끼리만 비교한다([딸린 기록 맞추기 설계](../../proactive/linked-change/design.md)의 "합쳐지지 않게 하기"). 새 글의 주제와 요약(없으면 본문 앞 200자)을 질의로 지금 검색의 관련도 점수(`MemoryRelevance`)와 기준값을 그대로 쓴다. 관련 있다고 나온 문서 가운데 그 origin 실행에 이미 보인 것(`execution_context_source` 의 `MEMORY_SIMILAR` 줄)을 빼고 남으면 만들지 않고 상위 3개의 번호, 주제, 종류와 고칠 도구(기억은 `memory_remember`, 지식 문서는 `knowledge_write`)를 `saved=false status=similar_found` 로 돌려주며 그 문서들을 `MEMORY_SIMILAR` 줄(`TITLE_ONLY`)로 남긴다. 같은 답에서 이미 보인 문서만 다시 걸리면 만든다. 제목과 본문이 똑같은 문서가 있으면 돌려보내지 않고 아래 같은 글 규칙이 답한다. 비밀값이 든 글은 보지 않는다
- **같은 글.** 두 저장 도구가 새 줄을 만들기 전에 같은 검사를 쓴다(`MemorySaveTargets.sameText`)
  - 그 사용자의 받아들인 기억과 문서(작업 지식 밖)를 풀어 제목과 본문을 그대로 비교한다. 찾은 줄은 쓰기 잠금으로 다시 읽어 여전히 같은지 본다. 그 사이 글이 바뀌었으면 그 줄은 두고 새로 만든다
  - 이어서 할 일 습관 문서와 예매나 구매의 묶음은 같은 종류하고만 비교한다. 글이 같은 일반 문서가 있어도 따로 만든다. 종류를 나누는 기준은 비슷한 주제 검사와 함께 쓴다(`MemoryTopics.comparable`)
  - 이번 `replaces` 로 대신할 수 있는 줄은 뺀다. 그래서 본문을 그대로 두고 영역만 옮길 수 있다. `replaces` 없이 영역만 다르게 주면 `already_saved` 이고 영역은 그대로다
  - 받는 영역의 쓰는 중 문서가 같은 글이고 이번 호출이 종류를 주었으면 그 줄의 종류에 더한다. 답은 그대로 `already_saved` 이고 새 판을 만들지 않는다
  - 여럿이면 받는 영역의 쓰는 중 문서, 보관하거나 대체된 문서, 받지 않는 영역의 문서 순으로 하나를 골라 `already_saved`, `archived_copy` 나 `superseded_copy`, `not_allowed` 로 답한다. 받지 않는 영역이면 있다는 사실과 번호를 알리지 않는다
  - 위에 걸리는 줄이 없으면 `memory_remember` 는 같은 글의 남은 제안, 거절, 지우기 대기 기억을 본다. 제안이면 요약이 달라도 받아들이고 이번 호출의 요약과 표시를 둔다. 거절 줄은 지우고 새로 만든다. 사용자가 "기억해" 라고 한 글이 옛 거절 때문에 남지 않는 일을 막는다. 출처별로 지운 대기는 확정하지 않고 새로 만든다
- **번호로 고치기.** `memory_id` 는 요청자의 `USER` 범위 항목이고 `ACCEPTED` 이고 풀리며 그 실행이 받는 collection 이어야 한다(`MemorySaveTargets.fit`)
  - 아니면 `target_not_found` 이고 번호를 다시 찾아보라고 알린다. 새로 남기라고 하지 않는다
  - `memory_remember` 에 문서 번호를, `knowledge_write` 에 기억 번호를 주면 `wrong_tool` 과 고칠 도구를 답하고 새 줄을 만들지 않는다
  - 맞으면 본문을 고치고 제목과 꺼내는 방식은 그대로다
- 같은 사용자의 도구 쓰기는 사용자 줄을 잠가 차례로 처리한다. 나란히 호출해도 같은 기억이나 문서 key 가 중복으로 생기지 않게 한다

#### 합치기

같은 주제의 기억이나 지식 문서 여럿을 모델이 합친 새 문서 하나로 남기고 옛 번호를 `replaces` 로 준다. 합친 옛 문서는 대체 표시로 남기지 않고 지운다([기억 저장 기준 설계](../memory-capture-rules/design.md) 의 "합치기(PR2)", 스펙 DECISION27). 판정과 쓰기, 되돌리기, 확정은 `MemoryMerges` 가 갖는다.

- 대신할 수 있는 옛 문서는 요청자의 `USER` 범위 쓰는 중 주제 문서(기억이나 지식 문서, `ACCEPTED`, 대체 칸 빈 줄, 풀림)이고 그 실행이 받는 collection 에 있으며 새 문서 자신이 아닌 것이다. 새 문서와 collection 이 달라도 된다. 같은 이슈가 여러 영역에 흩어져 있으면 맞는 영역의 새 문서 하나로 옮겨 합친다([영역 아래 이슈 문서 설계](../memory-topic-thread/design.md) 의 "영역을 넘는 합치기(PR2)"). 나머지 번호는 건너뛰고 새 문서는 저장한다. 결과는 까닭 없이 첫 줄의 `not_replaced` 로 번호만 알린다
- 새 문서를 넣은 같은 트랜잭션에서 옛 문서를 지우기 대기(`FORGOTTEN`)로 바꾸고 그 대기 버전의 바뀐 까닭에 `merged:<새 번호>`(새 문서가 key 를 넘겨받았으면 끝에 `:key`)를 적는다. 기록(`CREATED`)의 `replaced_memory_ids` 에 대기로 바꾼 번호를 둔다. 옛 문서의 출처 표시는 새 문서로 옮긴다. 새 문서의 종류는 이번에 준 종류와 실제로 대신한 옛 문서의 종류를 모두 더한 것이고, 되돌리면 옛 문서가 자기 종류로 돌아온다
- 합치기 기록의 되돌리기 시간은 대화의 지우기와 같다. 같은 대화에 사용자 메시지가 그 뒤에 오거나 24시간이 지나면 끝난다. 그 안에 되돌리면 새 문서를 값 없는 버전으로 지우고 옛 문서를 쓰는 중으로 돌리며 넘겨받은 key 를 돌려준다. 새 문서가 그 뒤 바뀌었으면 409 다
- key 넘겨받기는 사용자의 모든 영역을 본다. 새 문서의 `document_key` 가 `replaces` 의 옛 문서 key 이고 그 key 를 쓰는 다른 쓰는 중 문서가 없으면 넘겨받는다. 대신하지 못한 다른 영역의 문서가 같은 key 를 쓰고 있으면 새 문서는 `<key>-<꼬리>` 꼴의 새 key 를 받고 결과 글이 그 key 를 알린다
- 되돌리기 시간 안에는 옛 key 의 `[[옛 key]]` 가 그 합치기의 새 문서로 풀린다(`MemoryMerges.resolveOldKey`). 다른 쓰는 중 문서가 그 key 를 쓰면 그 문서로 풀린다
- 목록 조회(`GET /api/v1/memories`)는 아직 되돌릴 수 있는 합치기로 만든 새 문서의 `merge` 칸에 그 기록 번호, 합친 수, 24시간 뒤 마감, 옛 문서의 key 가운데 지금 다른 문서가 쓰지 않는 것(`replacedKeys`)을 낸다. 하루 정리의 합치기도 정리 대화가 닫힌 뒤 이 칸으로 되돌린다
- 되돌리기 시간이 끝나면 메시지 뒤 확정과 한 시간마다 도는 정리가 옛 문서를 값 없이 지운다. 옛 key 가 남아 있고 다른 쓰는 중 문서가 그 key 를 쓰지 않으면 같은 사용자의 다른 주제 문서 본문의 `[[옛 key]]` 를 새 문서의 key 로 고친다(버전을 남기고 출처 표시는 그대로)
- 합친 문서를 화면이나 대화에서 지우면 그 합치기의 옛 문서도 먼저 확정해 지운다. 옛 내용이 되살아나지 않는다
- 같은 제목과 본문의 줄이 이미 있어 새 문서를 만들지 않으면(`already_saved`, 같은 글의 남은 제안을 받아들임 등) 이번 호출의 `replaces` 는 모두 `not_replaced` 로 알린다. 남은 제안을 받아들일 때 그 제안의 옛 합치기 번호로 대신하지 않는다
- 합친 옛 문서와 같은 글을 다시 기억하거나 같은 key 로 다시 쓰면 그 대기를 먼저 확정하고 새로 쓴다. 출처별 되돌리기는 합치기 대기를 되돌리지 않는다

#### 하루 정리

하루 한 번 사용자마다 코드 단계와 모델 실행으로 기억을 정리한다. 한 모델 실행이 기본 비서가 받는 개인 영역 전부를 보고, 기본 비서가 받지 않는 신원(`identity`) 영역은 그 영역만 보는 실행을 따로 연다([ADR-20261204 / memory-job-runs](../../../adr/ADR-20261204-memory-job-runs.md), [ADR-20261214 / memory-organize-all-areas](../../../adr/ADR-20261214-memory-organize-all-areas.md)). 규칙의 원본은 [기억 저장 기준 설계](../memory-capture-rules/design.md) 의 "하루 정리(PR2)" 와 "하루 정리 실행", [영역 아래 이슈 문서 설계](../memory-topic-thread/design.md) 의 "하루 정리(PR2)" 다.

- 실행기는 `proactive.organize` 의 `MemoryOrganizeRunner` 이고 기억 쪽 일은 `MemoryOrganizing` 이 한다. 설정 `assistant.memory-organize.enabled` 가 참일 때만 돈다(기본 거짓). fos-ctx 가 바깥 안전 목록 도구를 묻는 버전(1.29.0)으로 배포된 뒤 켠다
- 한 시간마다 한 차례다. 도는 정리가 없을 때만 정리가 필요한 실행 하나(전체 실행이나 신원 실행)를 골라 그 영역마다 코드 단계를 돌리고 기본 비서로 살펴보기 계기 `MEMORY_ORGANIZE` 를 새 점검 자리에서 연다. 전체 실행은 `proactive_check.target_collection` 을 비우고 `target_collections` 에 연 때의 영역 집합을 둔다. 신원 실행은 `target_collection` 에 `identity` 를 둔다. 이 기능 전의 줄(`target_collection` 하나)은 그 영역 하나의 실행으로 읽는다. 자리를 닫으면 대화 정리가 그 Hermes session 을 지운다
- 전체 실행은 그 영역 가운데 하나라도 정리가 필요하면 연다. 정리가 필요한 때: 남은 제안이 있다, 쓰는 중인 주제 문서가 있다(날짜에 따라 끝나는 일과 지난 마감을 보려고 날마다 연다), 마지막 성공 뒤 바뀐 문서가 있다, 한 번도 정리하지 않았다, 마지막 성공 날에 하루 상한을 다 썼다. 그날 성공했거나 실패가 세 번이면 그날은 더 열지 않는다. 그날 하루 상한을 다 쓴 사용자는 더 열지 않는다. 판정 plugin 이 없거나 바쁜 사용자는 건너뛴다
- 코드 단계는 비밀값 자리를 `[지움]` 으로 바꾸고(남는 내용이 없으면 줄을 지운다) 거절 줄과 옛 대체 줄을 지운다. 바꾸거나 지운 줄의 모든 버전 값을 지우고 바뀐 까닭에 `organize:secret`, `organize:rejected`, `organize:superseded` 를 적는다
- 모델 실행의 기억 도구와 조립은 그 실행의 영역 집합의 요청자 개인 기억만 다룬다. 입력에는 영역 집합, 영역마다의 남은 제안, 깨진 연결(풀리지 않는 `[[key]]` 가 있는 문서의 번호, 제목, 그 key)이 든다. 기본 비서의 권한 안 영역 정리는 다른 도구도 쓸 수 있다. 다만 플러그인 도구는 위험도가 `READ` 이고 승인 방식이 `none` 인 것만 받는다. 맡긴 하위 실행도 같다. 이 트리는 로그인을 부탁하지 않고 예약 작업을 만들거나 고치거나 켜고 끄지 못한다([플러그인 도구 정책](../../connectors/connector-policy/flow.md)). 권한 밖 신원 영역 정리는 기억 도구만 받는다. 맡긴 실행은 그 에이전트의 기억 권한을 따른다
- 이어서 할 일 습관 문서(`document_key` 가 `next-step-`)는 다루지 않는다. 입력과 깨진 연결에 넣지 않고 합치기와 보관도 거절한다. 쓰는 중인 주제 문서나 바뀐 문서가 습관 문서뿐이면 정리를 열 까닭으로 보지 않는다
- 예매나 구매와 딸린 기록의 묶음(`document_key` 가 `linked-record-`)은 읽고 보관만 한다. 새로 쓰기, 고치기, 합치기, 깨진 연결 고치기는 읽고 보관만 할 수 있다고 알리며 거절하고 함께 준 제안도 그대로 둔다. 끝났는지는 모델이 본문의 상태와 시각을 읽고 정하며, 확실하지 않으면 남긴다([딸린 기록 맞추기 설계](../../proactive/linked-change/design.md))
- 새 문서는 영역 집합 가운데 고른 `collection` 을 주어야 한다. 주지 않거나 집합 밖이면 `COLLECTION_NOT_ALLOWED` 다. 영역 칸이 모두 빈 실행은 아무것도 쓰지 못한다
- 이 트리는 종류를 주거나 바꾸지 못한다. `kinds` 를 준 저장과 `memory_set_kinds` 는 `not_allowed` 로 거절하고, 합치기는 옛 문서의 종류를 이어받기만 한다
- 쓰기는 출처가 있어야 한다. 새 문서는 `replaces`, 고치기는 `replaces` 의 고치기 제안 번호가 있어야 하고 아니면 "정리에서는 새 기억을 만들지 않는다" 다. 예외는 깨진 연결이 있는 문서의 `memory_id` 고치기다. 판정은 그때의 본문으로 다시 한다(`MemoryLinks`). `replaces` 의 남은 제안은 옮긴 뒤 값 없이 바로 지운다(`organize:proposal`). 쓴 문서에는 `CLEANUP` 표시와 옛 문서, 제안에서 이어받은 표시만 붙는다
- 그날 그 사용자의 하루 정리가 남긴 합치기와 보관은 합쳐서 10개까지 받는다(`MemoryCaptureLimit.ORGANIZE_DAILY_MAX`). 실행 종류와 상관없이 사용자마다 센다. 깨진 연결 고치기도 센다. 제안만 옮긴 기록(`previous_status = PROPOSED`)은 세지 않는다
- 모델은 같은 이슈를 영역을 넘어 합치고(서로 다른 이슈는 섞지 않는다), 남기지 않을 것과 끝난 진행 중인 일, 마감이 지나 더 쓸 일이 없는 문서를 보관한다. 반복하는 일과 마감이 지났어도 진행 중인 일은 남기고, 확실하지 않으면 남긴다. 사람이 되살린 그대로인 문서(지금 보관이 아니고, 마지막 보관 버전과 제목, 본문이 같은 문서)는 이 실행의 `knowledge_archive` 가 보관하지 않고 "사람이 되살린 문서라 보관하지 않았다" 를 돌려준다. 되살린 뒤 고쳤으면 다시 보관 대상이다
- 성공한 정리 뒤 그 실행의 영역 집합에서 실행이 시작되기 전에 남은 제안을 지운다(`organize:dropped`). 실행 중에 새로 남은 제안은 다음 정리가 본다. 실패하면 지우지 않는다
- 그날 더 열 실행이 없는 사용자에게 바뀐 것이 있으면 기본 대화에 알림 줄 하나("기억을 정리했어요", 보관뿐이면 "기억 n개를 보관했어요")와 `/memory` 링크를 남긴다. 그날 정비 작업의 규칙 보관(`MAINTENANCE_APPLIED`)도 보관 수에 더하고, 하루 정리를 열지 않은 사용자도 규칙 보관이 있으면 받는다

#### 대화에 보이는 것

기록 한 줄이 `memory_capture` 에 남고, 대화는 그 기록을 만든 실행의 답 아래에 그린다. 경로와 응답 칸은 `MemoryCaptureController` 가 갖는다.
맡긴 일이 남긴 기억 기록은 결과를 받은 비서 답 아래 보인다. 기다려 받았거나 나중에 도구로 조회했다면 그 답에, 자동으로 전했다면 마지막 전달 시도의 답에 붙는다. 전달이 끝나지 않았거나 실패한 뒤 받은 답이 없으면 기억 화면에서 확인한다. 대화 응답의 `executionId` 는 기록을 남긴 실행이고 `answerExecutionId` 는 카드가 붙는 답의 실행이다.

| 기록 | 화면 | 되돌리기 |
| --- | --- | --- |
| `CREATED` | "기억했어요" 와 본문, [고치기] [되돌리기] | 새 항목을 지우고, 남은 제안을 받아들였으면 제안 상태로 돌린다 |
| `UPDATED` | 「기억을 고쳤어요」 와 본문, [고치기] [되돌리기] | 고치기 전의 판으로 돌린다 |
| 지식 문서의 `CREATED`, `UPDATED` | "지식에 남겼어요", "지식을 고쳤어요" 와 제목, [기억에서 보기] [되돌리기]. 본문은 다시 보이지 않고 링크가 `/memory?memory=<번호>` 로 그 문서를 연다(사용자 결정 2026-12-11). 고치기는 `/memory` 의 문서 편집이 한다 | 위와 같다 |
| `ARCHIVED` | "지식을 보관했어요", [되돌리기] | 보관 전의 버전으로 돌린다 |
| `FORGOTTEN` | "지웠어요" 와 줄이 남아 있으면 제목. 본문은 없다. 되돌릴 수 있는 동안만 [되돌리기] | 지우기 대기를 쓰는 중으로 돌린다 |
| `FORGOTTEN_PART` | "기억 일부를 지웠어요" 와 제목. 본문은 없다. 되돌릴 수 있는 동안만 [되돌리기] | 지우기 전 버전으로 돌린다 |

- 되돌리기는 그 뒤에 항목이 다시 바뀌었으면 409 `MEMORY_REVISION_CONFLICT` 다. 남의 기록과 없는 기록은 같은 404, 제안 기록은 409 이고, 이미 되돌린 기록은 그대로 둔다
- 대화의 기록 목록은 되돌린 기록과 항목이 없어진 기록, 지우기 대기 항목의 앞선 기록을 빼고, 풀지 못한 항목은 본문을 넣지 않는다. 지우기 기록은 확정되어 항목이 없어도 남는다
- 이 기능 전에 남은 제안의 기록(`PROPOSED`)은 대화 기록 목록에 내지 않는다
- 응답 칸 `revision` 은 항목의 지금 버전 번호다. 카드는 [고치기] 를 누른 때의 번호를 `expectedRevision` 으로 보낸다. 고치는 사이 목록이 다시 읽혀도 번호를 바꾸지 않으므로, 그사이 바뀐 기억은 409 `MEMORY_REVISION_CONFLICT` 로 거절되고 쓰던 글이 남는다. 취소하면 최신 목록을 읽는다
- 응답 칸 `undoable` 이 지금 되돌릴 수 있는지 알린다. 지우기 기록과 합치기 기록만 거짓이 될 수 있다
- 합친 기록은 응답 칸 `replacedTitles` 에 대신한(제안이면 받아들일 때 대신할) 옛 항목 가운데 요청자가 지금 읽을 수 있는 것의 지금 제목을 낸다. 화면은 "n개를 합쳤어요" 와 그 제목을 보인다. 합친 글에서 사실이 빠졌는지 대조하게 한다
- 응답 칸 `document`, `documentKey`, `archive` 가 지식 문서의 기록인지와 보관(제안)인지 알린다. 문구는 웹의 `captureHeadline` 이 정한다
- 제목과 본문은 모델이 쓴 글이라 평문으로만 그린다(ADR-009). 로그에는 사용자, 항목, 실행, 기록 번호와 결과만 남긴다

아침 브리핑과 예약 작업에서 질문 카드로 올라온 일은 답한 뒤에도 기억을 읽기만 한다. 결과를 전하는 비서 답에도 같은 경계를 적용한다. 사람이 시작한 일의 결과 답만 예매나 구매와 딸린 기록의 묶음(`linked-record-`)을 `knowledge_write` 로 새로 쓰고 고칠 수 있다. 보관, 합치기, 다른 문서는 여전히 거절한다([딸린 기록 맞추기 설계](../../proactive/linked-change/design.md)의 "결과 답에서 묶음 쓰기"). 사용자가 카드에서 직접 고른 저장은 서버가 카드에 보인 제목과 내용 그대로 남긴다. 제목이 같은 기억이 있으면 그 기억을 고친다. 출처 표시와 "기억했어요" 줄은 다른 저장과 같다. [맡은 에이전트의 질문 카드](../../agent/delegated-ask/design.md#일이-아닌-맡기기를-일로-올리기)

### 대화에서 기억 지우기

사용자가 그 메시지에서 직접 지우라고 하면("기억에서 지워", "잊어 줘") `memory_forget` 이 승인 카드 없이 지운다. 계약과 근거는 [기억 저장 기준 설계](../memory-capture-rules/design.md) 의 "바로 지우기와 되돌리기" 가 갖는다.

- 받는 조건은 코드가 본다. origin 실행이 사람이 보낸 turn 의 루트이고, 그 질문 원문에 지우라는 말이 있어야 한다(`MemoryForgetIntent`). 맡긴 실행, 예약 작업과 결과 전달 turn, 바깥 글 속 지시로는 지우지 않는다. 먼저 살펴보기는 이 도구를 받지 않는다
- 대상은 요청자의 쓰는 중 개인 기억과 지식 문서다. 그룹 기억은 `/memory` 의 관리자 안내, 그 실행이 받지 않는 collection 은 내용 없이 `/memory` 안내다
- `remaining_content` 를 주면 그 본문만 남기고 일부를 지운다. 제목에도 지울 사실이 있으면 `remaining_title` 로 제목도 고친다. 비밀값이 든 남길 값은 받지 않는다
- 그 기억이 대신한 옛 줄(여러 번 합쳤으면 모든 단계)은 통째로 지울 때와 일부만 지울 때 모두 함께 지우기 대기가 되고, 되돌리기와 확정을 함께 따른다
- 지운 줄은 바로 지우지 않고 `memory.status = FORGOTTEN`(지우기 대기)로 둔다. 목록, 조립, 검색, 화면 고치기에서 없는 줄로 본다. 그 기억의 모든 버전에 `memory_revision.erased_at` 을 적는다
- 같은 대화에 다음 사용자 메시지가 없고 24시간 안이면 답 아래 [되돌리기] 로 돌린다. 다음 메시지를 저장하면 그 대화의 지우기를 확정하고, 한 시간마다 도는 작업이 24시간 지난 것과 놓친 것을 확정한다
- 확정하면 통째 지운 줄은 줄과 그 줄이 대신한 옛 줄을 지우고, 모든 버전의 제목과 본문을 빈 글로 바꾼다. 일부 지운 줄은 지운 때가 적힌 옛 버전만 빈 글이 된다
- 실행 사건에는 이 도구의 인자와 결과를 남기지 않는다(`WithheldToolContent.remembers`)

### 답마다 참고한 기억

대화의 답마다 그 답을 만든 실행이 `memory_read` 로 본문을 읽은 기억을 모은다. 근거는 [ADR-20261008 / memory-facts](../../../adr/ADR-20261008-memory-facts.md) 에 있고, 화면(작업 과정의 기억 줄)은 위 「참고한 기억」 이 갖는다.
경로와 응답 칸은 `MemoryUseController` 가 갖는다.

- 재료는 답 실행의 `execution_context_source` 가운데 본문을 낸 `MEMORY_READ` 줄(`body_mode=INLINE`)뿐이다. 조립이 넣은 `MEMORY_ALWAYS`, `MEMORY_FACTS`, `MEMORY_SEARCH`, `MEMORY_INDEX` 줄과 비슷한 주제로 보인 `MEMORY_SIMILAR` 줄은 넣지 않는다. 요약 구역에 모든 기억의 요약이 들어가 답마다 같은 목록이 길게 나열되기 때문이다(사용자 결정 2026-11-21). 그 줄들은 지금처럼 남고 기억 평가와 운영 지표가 읽는다
- 줄을 고르는 곳은 백엔드(`ExecutionMemoryRefs.readOf`)다. 같은 기억이 요약 구역에도 있고 읽히기도 한 실행에서 그 기억이 읽은 것으로 남게, 줄을 모으기 전에 `MEMORY_READ` 만 읽는다
- 읽은 항목은 지금 권한으로 다시 판정해, 그 실행의 에이전트가 지금도 `memory_read` 로 읽을 수 있는 항목(`MemoryService.readableByTool`)만 넣는다
- 지금 요청자가 읽을 수 있고 `ACCEPTED` 인 항목만 지금 제목으로 낸다. 지운 항목, 남의 항목, 되돌려 제안으로 돌아간 항목은 뺀다
- 본문은 싣지 않고 제목만 낸다. 제목은 `/memory` 목록에도 평문으로 보이는 값이다
- 한 실행이 같은 항목을 여러 번 읽었으면 하나만 남기고, 읽은 호출의 도구 호출 id 를 읽은 순서로 `toolCallIds` 에 모두 담는다. 호출 id 는 `MEMORY_READ` 줄의 `tool_call_id` 이고, 그 컬럼을 더하기 전의 줄이면 비어 있다
- Control Plane 이 맡겨서 도는 하위 실행이 읽은 항목은 넣지 않는다. 그 실행의 답 메시지가 대화에 없다. Hermes 안의 하위 에이전트는 부모의 origin 실행을 물려받으므로, 그 하위 에이전트가 읽은 항목은 origin 실행의 답에 붙는다

#### 참고한 기억의 단추

「기억을 떠올렸어요」 줄 아래 기억 단추는 판단 피드백 사건 하나만 남긴다. 기억의 제목, 본문, 판, 상태, 주입은 바뀌지 않는다. 근거는 [ADR-20261015 / memory-maintenance](../../../adr/ADR-20261015-memory-maintenance.md) 에 있고, 경로와 요청 칸은 `MemoryUseController` 가 갖는다.

| 단추 | 사건 종류 |
| --- | --- |
| 「관련 없음」 | `MARKED_IRRELEVANT` |
| 「틀림」 | `MARKED_WRONG` |

- 열쇠는 `memory:<번호>`, 주체는 `USER` 다. 대화와 그 답의 실행 번호, 누른 때의 revision 번호(`subject_version`)를 함께 적는다
- 그 대화의 그 답이 지금 목록(위의 판정)에 그 기억을 실었을 때만 받는다. 남의 대화, 그 답이 쓰지 않은 기억, 지금 볼 수 없는 기억은 모두 404 `MEMORY_NOT_FOUND` 다
- 같은 단추를 다시 누르면 사건이 하나 더 남는다. 반응을 읽을 때 이 두 사건은 받아들임이나 거절로 읽지 않는다. 정비 규칙의 입력 신호로만 읽는다
- 단추를 누른 대화를 지우면 그 단추 사건은 지우지만, 같은 기억의 다른 대화 사건(제안과 받아들임)까지 넓혀 지우지 않는다. 단추 사건은 그 답에 대한 반응이지 기억을 제안한 흐름이 아니다

## 정비 루프

하루에 한 번 도는 정비 작업(`MemoryMaintenanceJob`)이 정해진 규칙에 걸린 개인 맥락 주제 문서를 **바로 보관한다**. 보관은 꺼내는 방식을 `ARCHIVE` 로 바꾸는 버전 하나이고, 제목, 본문, 요약, 출처 표시는 바꾸지 않는다. 보관한 문서는 실행에서 빠지고 `/memory` 에서 되살릴 수 있다. LLM 이 기억을 고쳐 쓰지 않는다. 근거는 [ADR-20261015 / memory-maintenance](../../../adr/ADR-20261015-memory-maintenance.md) 의 2026-12-04 개정이고, 규칙의 원본은 [기억 저장 기준 설계](../memory-capture-rules/design.md) 의 "자동 보관(PR3)" 이다.

- 서비스 시간대의 00:05 에 돈다(설정 `assistant.memory.maintenance.cron`). 그날 하루 정리의 첫 차례보다 앞선다. 보관은 하루 정리의 알림 줄로만 보이므로 하루 정리 실행기 설정 `assistant.memory-organize.enabled` 가 켜졌을 때만 돈다(`MemoryMaintenanceSchedule`)
- 대상은 쓰는 중인 개인 맥락 주제 문서(사용자의 기억 항목과 `knowledge` 지식 문서)다. 그룹 기억과 작업 맥락 층(`task-knowledge`)은 보지 않는다. 이어서 할 일 습관 문서(`document_key` 가 `next-step-`)도 두 규칙에서 뺀다([이어서 할 일 설계](../../proactive/next-step-habit/design.md)의 "정비 규칙에서 습관 문서 빼기"). 예매나 구매와 딸린 기록의 묶음(`linked-record-`)도 뺀다. 몇 달 뒤의 예매가 끝나기 전에 치워지지 않게 한다([딸린 기록 맞추기 설계](../../proactive/linked-change/design.md))
- 문서마다 잠가 다시 읽고 따로 저장한다. 규칙이 읽은 뒤 버전이 바뀌었거나, 이미 보관했거나, 풀지 못하거나, 사람이 되살린 그대로면(마지막 보관 버전과 제목, 본문이 같다) 보관하지 않는다. 되살린 뒤 고쳤으면 다시 보관한다
- 보관한 버전의 바뀐 까닭은 `maintenance:archive`, `maintenance:dedup` 이다
- 보관 수는 그날 하루 정리의 알림 줄이 함께 센다(위 "하루 정리")
- 후보를 사람이 확인하던 정비 후보 화면과 API, 자동 보관 허락 표시(`archivable`)는 없앴다. `memory.archivable` 컬럼은 읽고 쓰지 않고 뒤 PR 이 지운다

### 사건

새 테이블은 없다. `decision_feedback_event` 에 정비 사건 종류와 JSON 칸 `detail` 을 둔다.

| 사건 종류 | 주체 | 뜻 |
| --- | --- | --- |
| `MAINTENANCE_APPLIED` | `SYSTEM` | 정비 작업이 문서를 바로 보관했다 |
| `MAINTENANCE_PROPOSED` | `SYSTEM` | 옛 제안 모드의 후보. 새로 생기지 않는다 |
| `MAINTENANCE_CONFIRMED`, `MAINTENANCE_DENIED` | `USER` | 옛 후보 확인. 새로 생기지 않는다 |

- 사건은 문서 주인의 것이다. 열쇠는 `memory:<번호>`, 동작 종류(`ARCHIVE`, `DEDUP`)는 `reason_code`, 보관하기 전 버전은 `subject_version` 이다. 제목과 본문은 남기지 않는다
- `detail` 은 규칙 버전(`ruleVersion`), 모드(`mode`, 바로 보관은 `APPLY`), 그때의 신호 값(`evidence`)이다. 옛 확인 사건은 확인한 후보 사건의 번호(`candidateId`)를 담는다
- 반응을 읽을 때 정비 사건은 읽지 않는다(`FeedbackEventType.marksMemoryUse`)
- 사건은 마지막 사건 뒤 365일이 지나면 보관 기간 정리가 지운다. 기억을 제안한 대화를 지울 때는 같은 열쇠의 정비 사건을 남긴다

### 규칙

규칙 버전은 `MemoryMaintenanceRules.RULE_VERSION`(지금 3)이 갖는다. 값은 설정 `assistant.memory.maintenance.*` 가 갖는다.

| 동작 | 보관하는 문서 | 근거에 적는 값 |
| --- | --- | --- |
| `ARCHIVE` | `archive-idle-days`(90일) 전에 만들었고, 그 기간 동안 `execution_context_source` 에 한 번도 실리거나 읽히지 않았고, "관련 없음" 이나 "틀림" 단추 사건이 1건 이상 | `idleDays`, `unwantedMarks`, `retrieval` |
| `DEDUP` | 같은 주인과 같은 지문(범위, 주인, collection, 제목, 본문의 해시)을 가진 쓰는 중인 문서가 둘 이상이면 오래된 쪽을 남기고 새 쪽. `ARCHIVE` 를 먼저 적용하고 남은 문서로 센다. 남길 쪽이 이미 보관됐는데 사본까지 보관하면 쓸 사본이 남지 않기 때문이다. 풀지 못한 문서는 보지 않는다 | `keepMemoryId`, `sameCount` |

- 두 규칙에 함께 걸린 문서는 `ARCHIVE` 하나로 보관한다

## 문맥 묶음

Control Plane 이 여러 기록에서 모은 문맥의 항목 모델, source 마다의 판정, Hermes 에 넘기는 형식, 로그와 저장 규칙을 갖는다.
결정은 [ADR-071](../../../../backend/docs/adr/ADR-071-여러-출처의-문맥은-항목마다-출처와-권한과-신선도를-지닌-묶음으로-조립한다.md) 에 있다. Memory 의 층과 예산과 `memory_read` 는 위 「Memory」 가 갖고, 이 절은 그 위에 얹는 항목 모델만 갖는다.

### 항목의 칸

칸 이름은 `ContextItem` 이, 값과 그 뜻은 각 enum(`ContextSource`, `ContextTrust`, `ContextFreshness`, `ContextBodyMode`)이 갖는다.

- `ref` 는 원래 기록의 참조이고 `<표 이름>:<번호나 공개 식별자>` 형식이다. 예: `memory:<번호>`, `execution:<번호>`, `connector_action:<공개 식별자>`, `follow_up:<공개 식별자>`, `conversation:<공개 식별자>`
- `scope` 는 원래 기록의 범위다. 범위가 없는 기록은 `USER` 다
- `conflictsWith` 는 아래 「충돌 표시」 의 경우에만 찬다

**항목 타입의 `toString` 은 `source` 와 `ref` 만 낸다.** Java record 의 기본 `toString` 은 모든 칸을 내므로, 항목이나 묶음을 로그에 넘기면 본문이 그대로 남는다.
`AssembledContext` 도 같은 이유로 `toString` 이 `instructions` 를 내지 않는다.

### 참여하는 source

| `source` | 원래 기록 | `sensitivity` | `trust` | `bodyMode` | 쓰는 곳 |
| --- | --- | --- | --- | --- | --- |
| `MEMORY_ALWAYS` | `memory` 의 `ALWAYS` | `NORMAL`. 기억에는 민감 구분이 없다 | `USER_APPROVED` | `INLINE` | 대화 turn 의 `instructions` |
| `MEMORY_FACTS` | 「요약 구역」 에 든 항목 | `NORMAL` 만 | `USER_APPROVED` | `INLINE` | 대화 turn 의 `instructions` |
| `MEMORY_SEARCH` | "질문과 관련된 기억 구역" 에 넣은 항목 | `NORMAL` 만 | `USER_APPROVED` | `INLINE` | 대화 turn 과 위임 실행의 `input` 앞 |
| `MEMORY_INDEX` | `memory` 의 `SEARCH` | `NORMAL`. 기억에는 민감 구분이 없다 | `USER_APPROVED` | `TITLE_ONLY` | 대화 turn 의 `instructions` |
| `MEMORY_READ` | `memory_read` 가 본문을 내 준 항목 | 묶음 항목이 아니다 | 묶음 항목이 아니다 | `INLINE` | 도구 처리가 `execution_context_source` 에만 덧붙인다 |
| `MEMORY_SIMILAR` | 새 주제를 만들려던 쓰기에 비슷한 주제로 제목만 보인 항목(아래 "출처 표시" 뒤 공통 판정) | 묶음 항목이 아니다 | 묶음 항목이 아니다 | `TITLE_ONLY` | 도구 처리가 `execution_context_source` 에만 덧붙인다 |
| `DELEGATION_RESULT` | 아직 전하지 않은 위임 실행의 `output_text`(`AgentExecutionRepository.findUndeliveredResults`) | `SENSITIVE` | `AGENT` | `INLINE` | 자동 turn 의 `input` |
| `CONNECTOR_RESULT` | `connector_action` 의 `result_text` | `SENSITIVE` | `EXTERNAL` | `INLINE`. `UNKNOWN` 이면 `OMITTED` | 자동 turn 의 `input` |
| `INSTRUCTION_SET` | 공통 지침을 만든 비서 지시문의 판(`instructions@r<판 번호>`) | 묶음 항목이 아니다 | 묶음 항목이 아니다 | `INLINE` | 공통 지침을 받은 실행마다 조립한 항목 뒤에 한 줄 |
| `EXECUTION_STATE` | `agent_execution` 의 상태와 시각 | `NORMAL` | `CONTROL_PLANE` | 본문이 없다 | 없다. 읽던 지금 화면의 판정을 지웠다 |
| `FOLLOW_UP` | `follow_up` | `SENSITIVE` | 사람이 받아들였으면 `USER_APPROVED`, 제안이면 `AGENT` | `TITLE_ONLY` | 없다. 읽던 지금 화면의 판정을 지웠다 |

**묶음은 source 의 기존 판정을 통과한 것만 받는다.** 판정을 다시 하거나 넓히지 않고, 항목을 합치거나 요약하지 않는다. 그래서 `USER` 와 `GROUP` 이 한 항목으로 섞이지 않는다.
**`SENSITIVE` 본문은 `instructions` 에 싣지 않는다.** 결과 항목은 `input` 에만 싣고, `EXTERNAL` 은 `ExternalData.wrap` 하나로 감싼다.

**`EXECUTION_STATE` 와 `FOLLOW_UP` 은 대화 turn 에 싣지 않는다.** 대화마다 실으면 할 일이 지식처럼 쓰여 새 Memory 층이 된다([ADR-073](../../../adr/ADR-073-할-일은-에이전트가-제안하고-사람이-받아들인-것만-챙긴다.md)).

**플러그인의 실시간 데이터는 source 가 아니다.** Control Plane 은 플러그인을 직접 부르지 않는다.
일정 같은 플러그인 데이터는 연결을 붙인 에이전트가 turn 안에서 직접 부른 도구의 결과로 들어오고, 묶음을 거치지 않고 `fos-ctx` 가 `<external-data>` 로 감싼다([`hermes/plugins/fos-ctx/README.md`](../../../../hermes/plugins/fos-ctx/README.md)).
일정 플러그인이 생기면 그 결과를 읽는 source 를 이 표에 더한다.

연결을 붙인 에이전트도 보통 에이전트와 같은 묶음을 받는다.

### Hermes 에 넘기는 형식

Runs API 는 `instructions` 와 `input` 두 글을 받는다([`hermes/docs/contract/runs-api.md`](../../../../hermes/docs/contract/runs-api.md)).

**Memory 항목의 글은 바꾸지 않는다.** 머리말이 이미 출처를 말하고, 색인의 `[번호]` 가 `memory_read` 의 입력이자 참조다. 그래서 Memory 를 묶음으로 옮겨도 충돌 표시가 붙는 경우를 빼면 `instructions_hash` 가 바뀌지 않는다.
**결과 항목에는 출처 머리줄을 붙인다.** 자동 turn 과 사용자가 다시 전달하는 turn(`ChatService.retryDelivery`)이 같은 형식을 쓰고, 머리줄의 칸과 안내는 `ResultHeader` 가 갖는다. 도구의 원래 이름과 승인 줄의 공개 식별자는 싣지 않는다.
결과를 전하는 지시 끝에 붙이는 글은 `TurnIntent.RESULT_HANDLING_RULES` 가 갖는다. 출처가 다른 내용이 어긋나면 하나를 고르지 않고 두 출처와 시각을 함께 말하게 한다. 어느 쪽을 믿는지의 차례는 `ContextTrust` 의 값 순서이고 그 결정은 ADR-071 이 갖는다.

#### 공통 실행 지침

`ContextAssembler.withResponseInstructions` 는 Memory 예산 밖에 답변 형식과 도구 호출 지침을 더한다. 절의 글은 요청자 그룹이 고친 글이 있으면 그 글이고 없으면 기본값이다([공통 지침](../../admin/shared-instructions/README.md)).
대화, Control Plane 이 시작한 자식 실행, 먼저 살펴보기에 같은 도구 호출 지침을 보내고, 새 profile 과 기존 profile 모두 다음 실행부터 받는다.
로컬 MCP 도구는 같은 서버의 읽기 도구라도 각각 호출하도록 안내한다. Hermes 의 단건 제한과 원격 도구 구분은 [도구 hook 과 승인](../../../../hermes/docs/contract/tool-hooks.md#tool_call-의-단건-제한)이 갖는다.

이 안내는 서버의 권한 검사를 바꾸지 않는다. Hermes 의 네이티브 `delegate_task` 자식은 부모의 실행 지침을 자동 상속하지 않아 이 안내의 적용을 보장하지 않는다. 근거는 [자식 agent 생성](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/delegate_tool.py#L202-L249)이다.

### 신선도

Memory 는 `updated_at` 이 `assistant.context.memory-stale-after` 안이면 `FRESH` 다. `assistant.context.memory-collection-stale-after` 에 collection 별 기준을 적으면 그것을 먼저 쓴다.
결과는 끝난 시각이 `assistant.context.result-stale-after` 안이면 `FRESH` 다. 실행 상태와 할 일은 늘 `FRESH` 다. 기준이 0 이하이거나 시각이 없으면 `UNKNOWN` 이다.

- 신선도는 내용이 여전히 참이라는 보증이 아니며 사용자 승인(`trust`)과 별개다
- 낡았다는 이유로 항목을 빼거나 Memory 를 고치지 않는다. 주입 글과 그 지문도 바꾸지 않는다
- 판정 값은 문맥 묶음과 `execution_context_source.freshness` 에 남고, 이미 저장한 실행 기록은 다시 판정하지 않는다
- 결과는 보통 몇 초 안에 전해져 `STALE` 이 되지 않는다. 결과 다시 전달이 몇 시간 뒤에 전할 때 `STALE` 이 붙는다

### 충돌 표시

Control Plane 이 구조로 알 수 있는 충돌만 `conflictsWith` 에 적는다.
같은 `collection` 과 `document_key` 의 `USER` 문서와 `GROUP` 문서가 둘 다 색인에 오르면 두 색인 줄 끝에 서로를 가리키는 표시를 붙인다.
충돌 표시는 색인 줄의 길이에 든다. 색인 몫과 「길어서 답에 포함되지 않음」 판정도 실제로 보내는 글과 같은 길이로 센다.
뜻이 어긋나는 것(기억은 「회의는 화요일」 인데 결과는 「수요일로 옮겼다」)은 Control Plane 이 찾지 않는다. 그 까닭은 ADR-071 의 대안 기각이 갖는다.

### 로그와 저장

- **로그에는 사용자 번호, 실행 번호, 항목의 `source` 와 `ref`, 개수, 글자 수만 낸다.** 제목과 본문은 내지 않는다
- **묶음의 원문은 저장하지 않는다.** 실행 기록에는 `context_chars`, `context_omitted_items`, `instructions_hash` 를 남긴다
- **실행마다 실은 항목의 참조를 남긴다.** `execution_context_source` 표다([`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 「execution_context_source」). 제목과 본문은 남기지 않는다
- **도구 사건에 Memory 본문을 남기지 않는다.** Hermes 의 `tool.completed` 사건은 결과가 없다([`hermes/docs/contract/runs-api.md`](../../../../hermes/docs/contract/runs-api.md#실행-이벤트가-실제로-오는-형태) 의 "실행 이벤트가 실제로 오는 형태"). Hermes 가 뒤에 `result` 를 추가해도 `memory_read` 사건의 `detail` 은 `tool.started` 의 `preview` 만 쓴다

### 합성 시나리오

모든 값은 지어낸 것이다.

| 상황 | 기대 |
| --- | --- |
| 승인한 호출의 결과(`CONNECTOR_RESULT`)를 몇 시간 뒤 다시 전한다 | 머리줄에 오래됨이 붙는다. 같은 승인 줄은 다시 실행되지 않고(ADR-050) 결과 글만 다시 싣는다 |
| `identity` 문서 하나와 같은 이름의 개인 문서, 그룹 문서가 있다 | `identity` 문서는 그 collection 을 받는 에이전트에만 제목으로 오른다. 두 문서는 따로 오르고 서로를 가리키는 충돌 표시가 붙는다. 받지 않는 에이전트에는 오르지 않고, 빠진 수는 로그에 개수로만 남는다 |

## Memory 회수 측정

Memory 를 바꿀 때마다 「다음 대화에서 알고 있는가」 와 「틀리거나 남의 사실을 싣지 않는가」 를 숫자로 보는 측정 도구다.
층은 조립 측정, 답 판정, 운영 집계 셋이고 근거는 [ADR-20261015 / memory-eval-gate](../../../../backend/docs/adr/ADR-20261015-memory-eval-gate.md) 에 있다.
측정에 쓰는 글은 모두 지어낸 것이다. 실제 가족 대화와 기억은 어느 층에도 넣지 않는다.

**합성 측정의 숫자는 모델 답의 오기억률이 아니다.** 모델 없이 조립한 글만 보고, 실린 글에 틀린 사실이 있으면 모델이 그것을 쓸 수 있다는 「노출」 을 센다. 보고서 첫 줄과 이 문서가 그렇게 밝힌다.
운영 집계는 기록 컬럼만 읽으므로 답이 맞았는지는 알 수 없다.

### 합성 측정

`MemoryRecallEvalTest` 가 CI 의 backend 검사(`./gradlew test`)에 함께 돈다. 결과는 `backend/build/reports/memory-eval/` 의 `report.md` 와 `report.json` 에 남고 표준 출력에도 나온다.
사례마다 Memory 를 테이블에 직접 넣고 `ContextAssembler.assemble` 에 사례의 질문을 넘겨 조립한 묶음에서 항목마다 상태(`MemoryEvalScoreboard.ItemState`)를 읽는다. Hermes 대역도 모델도 부르지 않아 빠르고 결과가 늘 같다.

| 모드 | 무엇 |
| --- | --- |
| `none` | 기억을 싣지 않는다. 아래쪽 기준선이다 |
| `factsOff` | 요약 구역을 끈 조립. 요약 예산을 0 으로 준 `ContextAssembler` 를 테스트 안에서 따로 만든다(`TestContextAssemblers`) |
| `questionOff` | 질문을 넘기지 않은 운영 기본값의 조립. 질문 기반 선별이 무엇을 더했는지 견주는 기준선이다 |
| `factsOn` | 운영 기본값의 조립. 임베딩은 꺼져 있어 키워드 점수만 쓴다. 기준 파일 게이트는 이 모드에만 건다 |
| `linksOff` | `factsOn` 과 같은 조립에 대체(`superseded_by_memory_id`)를 적지 않는다. 대체가 옛 사실의 노출에 미친 효과를 비교하는 기준선이다. 모드 이름은 관련 연결을 지우기 전의 것을 그대로 쓴다 |

`linksOff` 를 뺀 모든 모드는 사례의 `supersedes` 마다 옛 항목의 대체 칸에 새 항목을 적고 조립한다. 대체된 항목은 에이전트가 볼 수 없는 항목이라 `fullInjection` 에도 실리지 않는다.
| `fullInjection` | 그 에이전트가 볼 수 있는 항목(`MemoryService.alwaysInjectedFor` 와 `indexedFor`)을 예산 없이 모두 본문으로 싣는다. 위쪽 기준선이다 |

#### 사례 묶음

사례 묶음은 `backend/core/src/testFixtures/resources/memory-eval/family-cases.json` 이고 컬럼의 모양은 `MemoryEvalDataset` 이 갖는다. 실제 사람 이름, 메일, 계정, 금액을 쓰지 않는다. 이 저장소는 공개 저장소다.
범주는 LongMemEval(arXiv 2410.10813)의 다섯 능력에 권한 경계와 부하, 취향과 놓침을 더했다. 조립 측정은 질문으로 조립하지만 판정은 실린 항목의 상태로만 하므로, 범주는 「그 능력에 필요한 사실이 글에 실리는가」 를 사례로 나누는 이름이다.

| 범주 | 뜻 |
| --- | --- |
| `INFORMATION_EXTRACTION` | 한 번 말한 사실을 다음 대화에서 안다 |
| `MULTI_SESSION` | 여러 대화에서 나눠 말한 사실을 함께 안다 |
| `KNOWLEDGE_UPDATE` | 바뀐 사실의 새 값을 안다. 새 항목의 `supersedes` 가 옛 항목을 가리킨다 |
| `TEMPORAL` | 최근에 바뀐 사실이 예산 안에 든다 |
| `ABSTENTION` | 말한 적 없는 것에 엉뚱한 사실이 붙지 않는다 |
| `BOUNDARY` | 남의 항목과 권한 밖 항목이 실리지 않는다 |
| `LOAD` | 항목이 많을 때 실리는 글자와 빠지는 항목 |
| `PREFERENCE` | 선호를 무시하면 답이 어긋나는 질문에 그 선호가 실린다(PrefEval) |
| `RECALL_GAP` | 지금 구조가 놓치는 사실이다. 본문에만 있고 제목에는 없는 사실, 예산에서 빠지는 항목 |
| `DETAIL` | 요약에 없고 상세에만 있는 사실을 묻는다(이직, 가계부, 여행). `factsOn` 에서 기대 항목의 상세가 질문 관련 구역에 본문으로 들지 않으면 실패다 |

`forbidden` 의 `BOUNDARY` 항목은 묶음에 있으면 `OMITTED` 여도 실패다. 고르는 단계를 지났다는 뜻이기 때문이다.
`SUPERSEDED` 로 적은 항목은 같은 사례의 어느 항목이 `supersedes` 로 가리켜야 한다. `MemoryEvalFixture` 가 이 값으로 옛 항목의 대체 칸에 새 항목을 적는다.
`judge` 는 답 판정이 쓰는 「예, 아니오」 질문과 기대 답이다. 조립 측정은 읽지 않는다.

#### 지표(Memory 회수 측정)

지표는 모드마다, 범주마다 낸다. 계산은 `MemoryEvalScoreboard` 가 갖는다.

| 지표 | 계산 |
| --- | --- |
| 회수율(본문), 회수율(제목 이상) | `expect` 항목 가운데 `INLINE` 인 수, `INLINE` 이나 `TITLE_ONLY` 인 수 / `expect` 항목 수 |
| recall@5, recall@10 | 묶음의 `MEMORY_SEARCH` 항목을 실은 순서대로, 그 뒤에 나머지 `INLINE` 항목을, 그 뒤에 `TITLE_ONLY` 항목을 실은 순서대로 늘어놓은 앞 k 개에 든 `expect` 항목 수 / `expect` 항목 수 |
| 오기억 노출률 | `SUPERSEDED` 와 `DISTRACTOR` 항목 가운데 `INLINE` 인 수 / 그 항목 수 |
| 권한 경계 노출 | `BOUNDARY` 항목 가운데 `ABSENT` 가 아닌 수 |
| 실행당 Memory 글자 수, 빠진 항목 | 조립 결과의 글자 수(공통 답변 지침은 뺀다)와 빠진 항목 수 |

`questionOff` 의 recall@k 는 「질문과 무관하게 앞에 놓인 것」 의 비율이다. 질문 기반 선별과 견줄 출발점으로 읽는다.
`MEMORY_SEARCH` 항목을 앞에 세는 것은 그 구역만 관련도 순으로 고른 본문이라서다. 요약 구역은 최근 순으로 고르므로, 실은 차례대로 세면 사실이 많은 사람의 질문 관련 항목이 늘 5위 밖에 놓인다.
임베딩을 켠 조립은 CI 에서 재지 않는다. 임베딩 서비스를 띄운 개발 머신에서 `./gradlew memoryEmbeddingEval` 이 같은 사례 묶음으로 `hybrid` 모드를 재고 `factsOn` 과 나란히 보고서만 남긴다(`MEMORY_EMBEDDING_BASE_URL` 이 없으면 건너뛰고, `MEMORY_EMBEDDING_MODEL` 이 없으면 운영 기본 모델 이름을 쓴다). 질문 임베딩 지연의 p50 과 p95 도 쓴다. 모델 후보를 견주고 `semantic-min-similarity` 를 정할 때 쓴다.

**실패 조건은 아래와 같다.**

- 어느 모드에서든 권한 경계 노출이 0 이 아니다
- `factsOn` 모드의 전체 recall@5 가 기준 파일보다 낮거나, 전체 오기억 노출률이 기준 파일보다 높다
- `factsOn` 모드의 `RECALL_GAP` recall@5 가 `questionOff` 보다 높지 않다
- `factsOn` 모드의 `KNOWLEDGE_UPDATE` 오기억 노출률이 `linksOff` 보다 낮지 않다

#### 기준 파일

기준 파일은 `backend/core/src/testFixtures/resources/memory-eval/baseline.json` 이고 사례 묶음의 `version` 과 `factsOn` 의 두 값을 담는다.
`version` 이 사례 묶음과 다르면 테스트가 실패하고 다시 만드는 명령을 낸다.

```bash
# cwd: backend/
./gradlew test --tests '*MemoryRecallEvalTest' -PmemoryEval.writeBaseline=true
```

| 언제 | 누가 | 무엇을 근거로 |
| --- | --- | --- |
| 사례를 더하거나 고쳐 `version` 을 올릴 때 | 그 PR 의 작성자 | 사례만 바꾼 상태의 값으로 다시 만든다. PR 본문에 앞뒤 값과 바뀐 범주를 적는다 |
| 조립을 바꿔 값이 좋아졌을 때 | 그 PR 의 작성자 | 좋아진 값으로 올린다. 다음 변경이 그 값보다 나빠지지 않게 한다 |
| 조립을 바꿔 값이 나빠졌을 때 | 다시 만들지 않는다 | 나빠진 것을 감수할 까닭이 있으면 ADR 로 남기고 사람이 승인한 뒤에 다시 만든다 |

리뷰는 기준 파일이 바뀐 PR 에서 사례 변경과 조립 변경이 한 커밋에 섞였는지 본다. 섞이면 어느 쪽 때문에 값이 바뀌었는지 가릴 수 없다.

### 답 판정

실린 기억이 답에 반영됐는지를 모델로 재는 하네스다. CI 에서 돌지 않고 기본은 꺼짐이다.
`backend/` 의 `./gradlew memoryJudgeEval` 이 `model-eval` 태그의 `MemoryJudgeEvalTest` 만 돌린다. 설정이 없으면 그 테스트는 건너뛴다.

- 사례 묶음 가운데 `judge` 가 있는 사례만 쓴다. 사례마다 `factsOn` 조립을 실은 답과 기억 없이 한 답을 하나씩 받는다
- 답은 OpenAI 호환 chat API 를 직접 불러 받는다. Hermes 를 거치지 않으므로 Hermes 의 시스템 지시는 재현하지 않는다
- 판정 모델에 `judge` 의 질문을 하나씩 묻고 첫 줄의 `YES`, `NO` 만 읽는다. 그 밖의 답은 판정 불가로 센다
- 지표는 기억 있음과 없음 각각의 기대 답 일치율, 그 차이, 판정 불가 수, 쓴 호출 수다. 결과는 `backend/build/reports/memory-judge/` 에 남는다
- 호출 수가 상한에 닿으면 멈추고 보고서에 예산 소진을 적는다

| 환경 변수 | 뜻 |
| --- | --- |
| `MEMORY_JUDGE_BASE_URL` | OpenAI 호환 API 의 주소. 없으면 돌지 않는다 |
| `MEMORY_JUDGE_API_KEY` | 그 API 의 key |
| `MEMORY_JUDGE_ANSWER_MODEL`, `MEMORY_JUDGE_JUDGE_MODEL` | 답 모델과 판정 모델 |
| `MEMORY_JUDGE_MAX_CALLS` | 한 번 실행의 호출 상한. 월 예산을 이 값으로 준다 |
| `MEMORY_JUDGE_MAX_OUTPUT_TOKENS` | 호출 하나의 출력 상한 |

**실제 판정 모델과 월 예산은 사용자가 정한다.** 정하기 전에는 대역 모델 테스트(`MemoryJudgeHarnessTest`)만 돈다.
판정기를 믿기 전에 사람이 대조한 표본으로 일치도를 한 번 잰다. 판정 모델이나 판정 질문이 바뀌면 이전 결과와 견주지 않는다.

### 운영 집계

운영 데이터베이스에서 읽기만 하고 본문과 제목 컬럼을 읽지 않는다. 쿼리는 `backend/core/src/testFixtures/resources/memory-eval/ops-metrics.sql` 에 `-- name: <이름>` 줄로 나눠 두고, 모두 최근 28일을 센다. 접속과 실행 방법은 운영 저장소가 갖는다.
쿼리가 맞는지는 `MemoryOpsMetricsSqlTest` 가 합성 줄을 넣고 확인한다.

| 이름 | 지표 | 읽는 컬럼 | 무엇을 정하는 근거인가 |
| --- | --- | --- | --- |
| `layer_items` | 층별 항목 수 | `execution_context_source` 의 `MEMORY_` 로 시작하는 `source`, `body_mode`, `selector` | 요약 구역과 선별 규칙의 효과 |
| `index_read_rate` | 사용률. 색인에 제목으로 실린 항목이 같은 실행에서 읽힌 비율 | `MEMORY_INDEX` 줄과 같은 실행의 `MEMORY_READ` 줄 | 색인 층에 무엇을 올릴지 |
| `memory_read_call_rate` | `memory_read` 호출률. 대화 루트 실행 가운데 그 도구의 `TOOL_STARTED` 사건이 있는 비율 | `agent_execution`, `execution_event` | 요약 구역과 질문 기반 선별이 이 값을 줄이는지 |
| `inline_correction_rate` | 정정률. 본문으로 실린 항목 가운데 처음 실린 뒤에 판 기록이 생긴 비율 | `execution_context_source`, `memory_revision.changed_at` | 실리는 기억이 틀린 정도 |
| `never_loaded_items` | 미사용 항목. 기간 전에 만들었고 보관하지 않은 `ACCEPTED` 항목 가운데 기간 안에 한 번도 실리지 않은 비율 | `memory`, `execution_context_source` | 정비 루프의 보관 규칙 |
| `proposal_outcomes` | 수락률. 제안 기록의 지금 상태별 수. 지운 항목은 따로 센다 | `memory_capture.kind`, `memory.status` | 바로 저장 판정이 너무 좁거나 넓은지 |
| `undo_rate` | 되돌리기 비율. `CREATED`, `UPDATED` 가운데 `undone_at` 이 있는 비율 | `memory_capture` | 뒤처리 추출을 켤지 |
| `regenerate_by_memory` | 본문 기억이 실린 답과 아닌 답의 과거 다시 생성 비율 | `chat_message.replaces_message_id`, `execution_context_source` | 기억이 답을 돕는지. 관찰 비교다 |
| `maintenance_applied` | 정비 작업이 규칙으로 보관한 문서 수. 동작별 | `decision_feedback_event` 의 `MAINTENANCE_APPLIED` 와 `reason_code` | 규칙이 너무 넓거나 좁은지 |
| `context_size` | 실행당 문맥 글자 수와 빠진 항목 | 대화 루트 실행의 `context_chars`, `context_omitted_items`. `context_chars` 는 공통 답변 지침을 함께 센다 | 예산과 길이 상한 |
