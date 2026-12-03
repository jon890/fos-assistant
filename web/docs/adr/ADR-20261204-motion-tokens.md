## ADR-20261204 / motion-tokens: 화면의 움직임은 길이 셋과 곡선 둘의 토큰으로 두고, 줄인 움직임 설정은 한곳의 규칙이 따른다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-051](archive/ADR-051-화면-색은-새벽-보라로-바꾸고-강조-색은-누를-것과-고른-것과-초점에만-쓴다.md)

### 결정

움직임의 길이는 `duration-fast`(120ms), `duration-base`(200ms), `duration-slow`(260ms), 곡선은 `ease-out` 과 `ease-spring` 토큰으로 `globals.css` 에 둔다. 부품은 값을 직접 적지 않고 토큰을 쓴다.

줄인 움직임 설정(`prefers-reduced-motion: reduce`)에서는 이동과 크기 변화를 하지 않고 짧은 흐려짐만 남긴다. `globals.css` 의 미디어 블록 하나가 이것을 정하고 `tw-animate-css` 의 움직임도 따른다. 부품마다 `motion-reduce:` 를 적지 않고, 끝없이 도는 표시와 뼈대의 깜빡임만 부품이 끈다.

화면 전환은 Next 의 View Transitions 를 쓰되 대화 화면은 전환 대상에서 뺀다. 흐르던 답과 입력창이 다시 만들어지면 안 되기 때문이다. 전환은 빌드 인자 하나로 끌 수 있고, 꺼도 화면이 그대로 동작해야 한다.

모션 라이브러리는 더하지 않는다.

### 이유와 결과

화면 전환, 메시지 등장, 펼침에 움직임이 없었고, 대화상자와 시트 움직임은 줄인 움직임 설정을 따르지 않았다(2026-10-01 화면 감사). 토큰과 한곳의 규칙으로 두면 길이와 곡선을 한 번에 바꾸고 줄인 움직임 설정을 부품마다 챙기지 않는다.

필요한 움직임(등장, crossfade, 높이 펼침, 시트와 대화상자)은 CSS 로 된다. `motion` 패키지가 필요한 목록 재배치 화면이 생기면 그때 다시 정한다. View Transitions 는 Next 의 실험 기능이라 끌 수 있게 둔다.

곳마다의 움직임 값은 [`web/docs/code-architecture.md`](../code-architecture.md) 와 `web/src/app/globals.css` 가 갖는다.
