# 네이버 블로그 플러그인 ADR 목록

네이버 블로그 플러그인 하나의 코드가 지키는 결정이다.
여러 모듈과 플러그인에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-20261009 / naver-blog-overwrite](ADR-20261009-naver-blog-overwrite.md) | 네이버 블로그 임시저장 글 덮어쓰기는 원본 사본을 먼저 남기고, 승인 카드의 지문과 바뀌는 내용을 작업이 다시 대조한다 | Accepted. [ADR-20261204 / naver-blog-draft-reading](ADR-20261204-naver-blog-draft-reading.md) 의 읽기 도구 위에 쓰기 도구를 더한다 |
| [ADR-20261011 / content-snapshot-compiler](ADR-20261011-content-snapshot-compiler.md) | 원고 compiler는 별도 private process로 호출한다 | Accepted |
| [ADR-20261204 / naver-blog-draft-reading](ADR-20261204-naver-blog-draft-reading.md) | 네이버 블로그 임시저장 글 목록은 승인 없이 읽고, 글 하나를 읽는 것은 쓰기로 보고 매번 승인받는다 | Accepted |
| [ADR-20261204 / naver-blog-writing-style](ADR-20261204-naver-blog-writing-style.md) | 네이버 블로그 플러그인은 도구만 주고, 글의 말투와 구성은 사용자의 기억이 갖는다 | Accepted |

## 보관

결정 전체가 대체되거나 퇴역한 ADR 이다. 파일은 `archive/` 에 있다.

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-20261009 / naver-blog-primitives](archive/ADR-20261009-naver-blog-primitives.md) | 네이버 블로그 커넥터는 임시저장 글을 읽는 기본 도구를 갖고, 글을 어떻게 쓸지는 모델과 Memory 가 정한다 | Superseded ([ADR-20261204 / naver-blog-draft-reading](ADR-20261204-naver-blog-draft-reading.md), [ADR-20261204 / naver-blog-writing-style](ADR-20261204-naver-blog-writing-style.md)) |
