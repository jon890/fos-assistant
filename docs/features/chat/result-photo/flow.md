# 결과 항목 사진 흐름

비서가 고른 후보의 사진 주소를 얻어 답에 쓴 때부터 서버가 그 사진을 받아 결과 카드에 보이기까지의 흐름이다.

대조: 2026-12-25 (main eee2891e6f)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md) 이 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자: 상품 찾아 줘]:::web
  choose{모델: 보여 줄 후보를 고른다}:::llm
  find[web_search: 가게 이름과 상품명으로 상세 주소를 찾는다]:::plugin
  read[fos-ctx: product_page_read 가 상품 페이지를 읽어 https 사진 주소를 준다]:::plugin
  pick{모델: 상품마다 대표 사진 주소를 고른다}:::llm
  save[Control Plane: 답을 그대로 저장]:::cp
  draw[화면: 저장된 답의 사진 칸마다 서버 경로를 부른다]:::web
  written{그 답의 결과 블록에 그 주소가 있나}:::rule
  fresh{답이 저장된 지 보이는 기간 안인가}:::rule
  kept{메모리에 받아 둔 사진이 있나}:::rule
  safe{https, 공개 웹 주소, 그림 형식, 한 장 상한}:::rule
  keep[Control Plane: 메모리에 보관]:::cp
  photo[화면: 썸네일 사진]:::web
  fallback[화면: 이모지, 없으면 글만]:::web

  ask --> choose
  choose -->|사진 주소가 있음| pick
  choose -->|"상세 주소를 모르는 후보만 한 번에 나란히, 한 번씩"| find
  find -->|"찾은 후보, 못 찾으면 링크와 사진 없이"| read
  choose -->|"사진 주소가 없는 후보만 한 번에 나란히, 한 번씩"| read
  read -->|"사진 후보, 실패하면 사진 없이"| pick
  pick -->|"item image=https 주소, 못 찾으면 칸을 뺀다"| save
  save --> draw --> written
  written -->|없음 404| fallback
  written -->|있음| fresh
  fresh -->|지남 410| fallback
  fresh -->|안| kept
  kept -->|있음| photo
  kept -->|없음| safe
  safe -->|어긋남 422| fallback
  safe -->|통과| keep --> photo

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef plugin fill:#fce7f3,stroke:#be185d
```

| 단계 | 맡는 층 | 볼 곳 |
| --- | --- | --- |
| 상품 페이지에서 사진 주소 얻기 | 모델, Hermes 플러그인 | 스펙 REQ8, DECISION9, `hermes/plugins/fos-ctx/product_page.py`, `hermes/plugins/fos-ctx/product_page_photos.py` |
| 사진 주소 고르기 | 모델 | 스펙 REQ1, `InstructionCatalog.RESULT_BLOCK` |
| 답에 적힌 주소와 보이는 기간 확인 | Control Plane | 스펙 REQ3, REQ7, `AnswerPhotoService` |
| 받기와 보관 | Control Plane | 스펙 REQ4, REQ5, `PhotoKeeper` |
| 사진과 대신 보일 것 | 화면 | 스펙 REQ2, REQ6, `result-item-photo.tsx` |

- 흐르는 중인 답은 번호가 없어 사진을 부르지 않고 이모지를 보인다. 저장되면 사진을 부른다.
- 받지 못한 주소는 잠시 기억하고 그동안 다시 받지 않는다. 값은 스펙의 결정 표가 갖는다.
- 상품 페이지 읽기의 공급자 순서와 실패 조건은 [상품 페이지 읽기](../agent-found-image/flow.md#상품-페이지-읽기)가 갖는다. 읽지 못한 상품은 다시 읽지 않고 사진 없이 답한다.
