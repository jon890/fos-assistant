# 관리자 코드 모듈 분리

상태: 구현됨

서버와 웹에서 관리자 전용 코드를 모듈로 나눠, 사용자 기능 코드가 관리자 코드를 부르지 못하게 하는 기능이다.

covers: `docs/features/admin/admin-module-split/spec.md`, `docs/features/admin/admin-module-split/design.md`

요구와 결정은 스펙 [`admin-module-split/spec.md`](spec.md), 구조와 PR 나눔은 설계 [`admin-module-split/design.md`](design.md) 가 갖는다.
서버는 `core`, `admin`, `app` Gradle 모듈로 나뉘고, 웹 관리자 화면은 `@fos/admin` 패키지에 있다.
관리자 영역의 메뉴와 첫 화면은 [`admin-area`](../admin-area/README.md) 가 갖는다.
