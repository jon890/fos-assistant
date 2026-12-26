# web ADR 목록

화면(`web/`) 한 층의 코드가 지키는 결정이다.
여러 모듈에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-009](ADR-009-에이전트의-답은-신뢰하지-않는-글로-그린다.md) | 에이전트의 답은 신뢰하지 않는 글로 그린다 | Accepted |
| [ADR-023](ADR-023-화면-컴포넌트는-shadcn-ui-를-저장소에-복사해-쓴다.md) | 화면 컴포넌트는 shadcn/ui 를 저장소에 복사해 쓴다 | Accepted. 색 값을 그대로 둔다는 부분은 [ADR-20261203 / warm-palette](ADR-20261203-warm-palette.md) 가 대체한다 |
| [ADR-087](ADR-087-같은-도구의-승인-줄은-묶음으로-보이고-상시-허락을-줄-수-있는-줄만-한꺼번에-승인한다.md) | 같은 도구의 승인 줄은 묶음으로 보이고 상시 허락을 줄 수 있는 줄만 한꺼번에 승인한다 | Accepted. ADR-050 의 승인 카드에 화면 쪽 조건을 더한다 |
| [ADR-20261117 / dev-docs-image](ADR-20261117-dev-docs-image.md) | 개발 문서는 배포 커밋의 문서 폴더를 웹 이미지에 복사해 읽기 전용으로 보인다 | Accepted |
| [ADR-20261203 / warm-palette](ADR-20261203-warm-palette.md) | 화면 색은 따뜻한 동반자로 바꾸고 주색을 사람 말풍선에도 쓴다 | Accepted. 팔레트, 모서리, 그림자 표는 [ADR-20261224 / theme-packs](ADR-20261224-theme-packs.md) 가 대체한다 |
| [ADR-20261204 / motion-tokens](ADR-20261204-motion-tokens.md) | 화면의 움직임은 길이 셋과 곡선 둘의 토큰으로 두고, 줄인 움직임 설정은 한곳의 규칙이 따른다 | Accepted |
| [ADR-20261204 / no-side-panel](ADR-20261204-no-side-panel.md) | 대화 옆 할 일 패널을 없애고, 일은 대화 흐름에서 하고 할 일과 끝난 일은 메인 내비게이션 "할 일" 화면에서 본다 | Accepted. `connector-policy.md` 의 승인 영역 40% 규칙을 대체한다 |
| [ADR-20261204 / semantic-colors](ADR-20261204-semantic-colors.md) | 상태는 의미 색과 아이콘을 함께 써서 보이고 색만으로 뜻을 전하지 않는다 | Accepted |
| [ADR-20261210 / handoff-stage](ADR-20261210-handoff-stage.md) | 넘겨받은 화면과 보기 화면은 한 껍데기와 얇은 줄로 열고, 열린 동안 Esc 와 뒤로 가기는 화면만 접는다 | Accepted. [ADR-20261111 / connector-handoff](../../../docs/adr/ADR-20261111-connector-handoff.md) 의 카드가 새 창을 여는 부분을 대체한다. 넓은 화면의 자리와 "전체 화면" 은 [ADR-20261222 / handoff-side-panel](ADR-20261222-handoff-side-panel.md) 이 대체한다 |
| [ADR-20261222 / handoff-side-panel](ADR-20261222-handoff-side-panel.md) | 넘겨받은 화면과 보기 화면은 문서 맨 위에 그리고, 넓은 화면에서는 창 오른쪽에 열어 "전체 화면" 을 오간다 | Accepted |
| [ADR-20261224 / theme-packs](ADR-20261224-theme-packs.md) | 화면의 값은 테마 팩 파일에 두고 생성기가 CSS 와 팩 목록을 만든다 | Accepted |
