# 비서와 사용자가 같은 브라우저 화면을 보는 흐름

비서가 주소를 열면 사용자의 브라우저에서 지금 화면이 이동한다. 사이트가 연 팝업이 닫히면 두 쪽 모두 앞 화면으로 돌아간다. 카드가 화면을 붙잡는 조건은 [설계](design.md)의 붙잡기 절을 따른다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
    turn[브라우저 차례 받기]:::work --> page[지금 화면에서 주소 열기, 읽기, 조작]:::screen
    page --> popup[사이트가 연 팝업 따라가기]:::screen
    popup -->|팝업 닫힘| page
    page --> card[확인 카드에서 기다리기]:::card
    card -->|같은 일의 승인| page
    card -->|화면을 다른 일에 넘긴 뒤 승인| again[이유를 알리고 화면 다시 준비]:::work
    page --> finish[일이 끝나면 지금 화면만 남기기]:::work
    classDef work fill:#e8f1fb,stroke:#467093,color:#182e42
    classDef screen fill:#e3f3ec,stroke:#477759,color:#193c26
    classDef card fill:#fff1cf,stroke:#977329,color:#473713
```
