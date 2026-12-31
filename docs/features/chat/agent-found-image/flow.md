# 비서가 찾은 사진 흐름

비서가 웹 검색과 페이지 읽기로 사진 주소를 찾은 때부터 그 주소를 그림의 바탕이나 참고로 받아 그림에 쓰고, 화면에 "비서가 찾음" 을 붙일 때까지의 흐름이다.

대조: 2026-12-08 (main e2829eabd)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다. 그림을 만들고 보관하는 길은 [비서가 만든 이미지 흐름](../generated-image/flow.md) 이 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  search[비서가 web_search 나 web_extract 를 부른다]:::hermes
  product[product_page_read 가 Firecrawl, Jina Reader, 사용자 브라우저 차례로 상품 페이지를 읽는다]:::plugin
  hook[fos-ctx 결과 hook 이 결과에서 주소를 뽑아 알린다]:::plugin
  record[그 대화 행에 주소의 해시만 남긴다]:::cp
  gen[비서가 image_generate 의 바탕이나 참고에 link 를 적는다]:::hermes
  check{사용자 메시지나 그 대화의 해시에 있는가}:::cp
  fetch[사용자가 보낸 링크와 같은 검사로 사진을 받는다]:::cp
  ok[찾은 주소로 표시해 그림을 올리고 화면이 비서가 찾음 을 붙인다]:::web
  retry[결과의 다른 사진으로 다시 부르게 한다]:::plugin
  giveup[세 번 넘게 못 받으면 사진을 올리거나 링크를 보내 달라고 알린다]:::hermes

  search --> hook --> record
  search -.-> product --> hook
  record --> gen --> check
  check -- 예 --> fetch
  check -- 아니오 --> retry
  fetch -- 받음 --> ok
  fetch -- 못 받음 --> retry
  retry --> gen
  retry -.-> giveup

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 Hermes 플러그인이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 상품 페이지 읽기 | 플러그인 | [상품 페이지 읽기](#상품-페이지-읽기) |
| 주소 기록과 받기 | 플러그인, Control Plane | [흐름](#흐름), [찾은 주소로 보는 것](#찾은-주소로-보는-것) |

## 멈춤과 실패

- 주소가 사용자 메시지에도, 그 대화에서 찾은 주소에도 없으면 받지 않는다.
- 받지 못하면 결과의 다른 사진으로 다시 부르게 하고, 그림 한 장에 다른 사진 3장까지 해 본 뒤 그리지 않고 다른 길을 알린다.
- 상품 페이지는 두 공급자와 사용자 브라우저까지 읽지 못하면 그림에 참고할 사진은 다른 판매처나 사진 주소를 쓰고, [결과 카드의 사진](../result-photo/spec.md)은 더 찾지 않고 사진 없이 답하라고 안내한다. 판매처가 4xx 로 답했거나 이동한 주소가 막히면 그 자리에서 멈추고 같은 페이지를 다른 경로로 다시 열지 않는다. 그림의 대체 사진은 모델·색상 등 사용자 조건이 같은 상품으로 확인된 다른 판매처에 한한다. 화면에서 상품명을 확인하거나 사진 후보 주소를 찾았더라도 실제 사진을 받았다는 뜻은 아니다.

## 상품 페이지 읽기

상품 사진용 도구는 먼저 무료 Firecrawl로 HTML을 읽고, 공급자 한도나 시간 초과 등으로 읽지 못하면 키 없이 Jina Reader로 이어 읽는다. 설치할 때 `FOS_PRODUCT_PAGE_PROVIDERS`에 `jina,firecrawl`처럼 쉼표로 구분한 공급자 이름을 주면 순서를 바꾸거나 일부를 뺄 수 있다. 두 공급자에서 모두 다음 공급자로 넘어갈 수 있는 실패가 나면, 켜져 있고 에이전트 사용이 허용된 사용자의 브라우저에서 묻지 않고 읽는다. 세 경로 모두 요청 주소와 응답이 알려 준 최종 주소에 같은 웹 안전 검사를 적용한다. 판매처가 4xx로 답했거나 이동한 주소가 차단되면 그 자리에서 멈춘다. 브라우저까지 읽을 수 없으면 위 "멈춤과 실패"의 다음 방법을 안내한다.

공급자 목록에 하나만 두면 그 공급자가 실패했을 때 같은 다음 방법을 안내한다.

Jina Reader는 JSON 응답으로 받는다. HTML을 요청하면 `data.html`에 원문, `data.url`에 최종 주소가 온다. 대상 사이트의 HTTP 오류는 `data.warning`에 표시되므로 Reader API 자체의 응답 상태와 구분한다. [Reader API](https://r.jina.ai/docs), [응답 변환 코드](https://github.com/jina-ai/reader/blob/a9c8d46c1e4f8a2f4a4fe19e0f154c115d2aa974/src/services/snapshot-formatter.ts)

Hermes 로그의 `product_page_read ` 뒤에 호출당 JSON 한 줄을 남긴다. 성공한 공급자, 넘김 횟수, 시도한 공급자별 결과를 담는다. 사용자 브라우저로 읽은 공급자는 `browser`다. 예를 들어 `http_429`는 공급자 한도, `origin_503`은 판매처 응답, `timeout`은 읽기 시간 초과다. 주소가 막히거나 무료 읽기가 꺼지는 등 공급자 요청 전에 멈춘 이유도 `error_type`에서 확인할 수 있다. 로그에는 페이지 주소와 본문을 넣지 않는다. 결과 hook은 `_read`를 빼고 모델에 페이지 기준 주소와 사진 후보를 전달한다.

관리자는 로그에서 이 표지 뒤 JSON만 줄마다 뽑아 `product-page-reads.jsonl`에 모은 뒤 DuckDB에서 다음 쿼리로 기간별 공급자 호출 수와 실패율을 본다. 집계는 실제 공급자 요청만 센다. `paid_tier`는 공급자가 유료로 설정되어 실제 요청하지 않은 경우다.

```sql
SELECT a.provider, count(*) AS calls, avg(CASE WHEN a.outcome = 'ok' THEN 0.0 ELSE 1.0 END) AS failure_rate
FROM read_json('product-page-reads.jsonl', columns = {ended_at: 'DOUBLE', attempts: 'STRUCT(provider VARCHAR, outcome VARCHAR)[]'}),
     UNNEST(attempts) AS t(a)
WHERE to_timestamp(ended_at) >= TIMESTAMPTZ '2026-12-06 00:00:00+09:00'
  AND to_timestamp(ended_at) < TIMESTAMPTZ '2026-12-07 00:00:00+09:00'
  AND a.outcome <> 'paid_tier'
GROUP BY a.provider;
```

## 흐름

1. 비서가 `web_search` 나 `web_extract` 를 부르면 fos-ctx 의 결과 hook 이 결과에서 주소를 뽑아 Control Plane 에 알린다. 결과 글은 바뀌지 않는다
2. Control Plane 은 서명한 호출 맥락으로 그 실행의 대화를 찾아 주소의 해시를 대화 행에 남긴다. 주소 원문은 남기지 않는다
3. 비서가 `image_generate` 의 바탕이나 참고에 `link:<결과에 나온 주소>` 를 적으면 fos-ctx 가 받기 경로로 보낸다
4. 받기 경로는 그 주소가 사용자 메시지에 있는지 보고, 없으면 그 대화의 해시에 있는지 본다. 둘 다 아니면 받지 않는다
5. 통과한 주소는 사용자가 보낸 링크와 같은 검사(공개 https 주소, 내부망과 금지 목록 차단, 사진 형식, 크기, 제한 시간)로 받는다
6. 해시로 통과한 주소면 받기 경로가 응답 머리로 알리고, fos-ctx 가 그림 올리기에 찾은 주소로 함께 보낸다. 그림 행은 링크마다 찾은 것인지 표시를 남기고 화면이 「비서가 찾음」 을 붙인다. 그림을 저장한 뒤 모델에게 해당 호출에서 받은 링크의 호스트만 `source_sites` 로 돌려준다. 앞의 실패한 주소나 후보 주소, 경로 및 쿼리는 싣지 않는다. 모델은 원본 사진을 받지 못한 까닭과 다른 사진을 쓴 사실을 구분하고 사이트 이름과 화면의 정확한 참고 링크를 안내한다
7. 받지 못하면 fos-ctx 의 막는 글이 결과의 다른 사진으로 다시 부르게 한다. 그림 한 장에 다른 사진 3장까지이고, 끝내 없으면 그리지 않고 사진을 올리거나 링크를 보내는 길을 알린다

사용자가 보낸 링크, 올린 사진, 만든 그림을 쓰는 흐름은 [`generated-image.md`](../generated-image/README.md) 가 갖는다.

## 찾은 주소로 보는 것

- 검색 결과에 나온 주소와, 읽은 페이지의 본문에 나온 주소다. 비서가 읽기 도구에 스스로 적어 넣은 주소 자체는 아니다
- 요청자의 그 대화에서 찾은 것만이다. 앞선 답에서 찾은 주소도 포함한다. 대화를 지우면 기록도 지운다
- 결과에 `&amp;`, `//`, 상대 주소 꼴로 적힌 주소는 Control Plane 이 정해진 대로 풀어 같은 주소로 본다. 비서는 완전한 주소로 적는다

같은 주소로 보는 정확한 규칙과 상한은 설계의 「같은 주소로 보는 규칙」 과 「저장」 이 갖는다.
