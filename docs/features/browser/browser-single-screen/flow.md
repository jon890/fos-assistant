# 비서와 사용자가 같은 브라우저 화면을 보는 흐름

비서가 주소를 열면 그 일의 브라우저에서 지금 화면이 이동한다. 사이트가 연 팝업이 닫히면 두 쪽 모두 앞 화면으로 돌아간다. 브라우저를 어느 일이 쓰는지는 [일마다 브라우저 흐름](../browser-per-subtask/flow.md) 이 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
    turn[그 일의 브라우저 받기]:::work --> page[지금 화면에서 주소 열기, 읽기, 조작]:::screen
    page --> popup[사이트가 연 팝업 따라가기]:::screen
    popup -->|팝업 닫힘| page
    page --> card[확인 카드에서 기다리기]:::card
    card -->|같은 일의 승인| page
    card -->|브라우저를 다시 켠 뒤 승인| again[이유를 알리고 화면 다시 준비]:::work
    page --> finish[일이 끝나면 브라우저 지우기]:::work
    classDef work fill:#e8f1fb,stroke:#467093,color:#182e42
    classDef screen fill:#e3f3ec,stroke:#477759,color:#193c26
    classDef card fill:#fff1cf,stroke:#977329,color:#473713
```

## 사람이 보는 화면

- 원격 화면의 도구 줄에는 지금 화면의 제목과 주소 칸만 있고 탭 고르기가 없다. 사이트가 팝업을 띄우면 제목과 주소가 그 창으로 바뀌고, 닫히면 앞 화면으로 돌아온다.
- 넘기기 카드와 로그인 카드는 시작 탭 없이 지금 화면을 연다. 넘긴 화면의 주소가 바뀌면 "화면이 바뀌었어요. 다 마치셨나요?" 를 묻고, 팝업이 뜨거나 닫히는 것으로는 묻지 않는다.

사건과 응답의 칸은 [설계](design.md)의 "PR2 화면과 API" 가 갖는다.
