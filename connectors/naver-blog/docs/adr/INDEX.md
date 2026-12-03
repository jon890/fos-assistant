# 네이버 블로그 플러그인 ADR 목록

네이버 블로그 플러그인 하나의 코드가 지키는 결정이다.
여러 모듈과 플러그인에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-20261009 / naver-blog-overwrite](ADR-20261009-naver-blog-overwrite.md) | 네이버 블로그 임시저장 글 덮어쓰기는 원본 사본을 먼저 남기고, 승인 카드의 지문과 바뀌는 내용을 작업이 다시 대조한다 | Accepted. [ADR-20261009 / naver-blog-primitives](ADR-20261009-naver-blog-primitives.md) 의 읽기 도구 위에 쓰기 도구를 더한다 |
| [ADR-20261009 / naver-blog-primitives](ADR-20261009-naver-blog-primitives.md) | 네이버 블로그 커넥터는 임시저장 글을 읽는 기본 도구를 갖고, 글을 어떻게 쓸지는 모델과 Memory 가 정한다 | Accepted. [ADR-20261007 / naver-blog-connector](../../../../docs/adr/ADR-20261007-naver-blog-connector.md) 에 읽기 도구를 더하고, 문체를 비공개 스킬로 둔다는 부분을 Memory 로 바꾼다 |
| [ADR-20261011 / content-snapshot-compiler](ADR-20261011-content-snapshot-compiler.md) | 원고 compiler는 별도 private process로 호출한다 | Accepted |
