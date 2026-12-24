# rule-59

web import는 별칭을 쓰되 Node 테스트가 읽는 런타임 모듈은 상대 import를 쓰고, 브라우저 테스트는 빌드·실행 환경을 분리하며 타이밍 가정을 두지 않는다.

검사: [no-restricted-imports](../../oxlint.config.ts), [fos/no-restricted-syntax](../../oxlint.config.ts), [리뷰](../../docs/code-review.md)

## 까닭

파일 이동에 안전한 import를 쓰되 Node 실행기가 별칭을 못 푸는 문제를 피한다.
빌드 때 굳은 설정과 우연한 대기 시간이 테스트 결과를 좌우하지 않게 한다.

## 예외와 검토 범위

### import

NODE_TEST_READ_FILES와 그 런타임 의존은 상대 import를 쓴다.
실행 시 지워지는 import type은 별칭을 써도 된다.

### 브라우저 테스트

운영 이미지처럼 자리표시자로 빌드하고 실행 때 값을 준다.
고정 대기나 한 화면 폭의 우연에 기대지 않는다. 시간이 흘러야 하는 검사는 `page.clock` 으로 넘긴다.
독립성·포트·기다림은 browser README를 따른다.

## 이 저장소의 사례

### import

[oxlint.config.ts](../../oxlint.config.ts)에서 확인한다.
NODE_TEST_READ_FILES가 Node 테스트가 런타임에 읽는 모듈을 별도로 지정한다.

### 브라우저 테스트

[README.md](../../web/test/browser/README.md)에서 확인한다.
browser README는 개발 서버와 빌드 서버의 차이 및 테스트의 독립성을 설명한다.

## 리뷰가 보는 것

### import

lint 는 별칭 import 를 금지한 파일 목록만 지킨다.
리뷰는 Node 테스트가 런타임에 읽는 새 모듈이 `NODE_TEST_READ_FILES` 에 올랐는지, 그 의존이 상대 import 인지 본다.

### 브라우저 테스트

oxlint 는 `waitForTimeout` 만 막는다.
직접 만든 타이머로 기다리는 코드, 빌드와 실행 환경의 분리, 한 화면 폭에서만 맞는 가정은 리뷰가 본다.
