# rule-55

브라우저의 API 호출은 서버 라우트와 lib 도우미를 거친다.

검사: [no-restricted-globals](../../oxlint.config.ts), [fos/no-restricted-syntax](../../oxlint.config.ts), [리뷰](../../docs/code-review.md)

## 까닭

브라우저에 Control Plane 토큰을 주지 않고 호출과 오류 처리를 한 곳에 모은다.

## 예외와 검토 범위

app/api 서버 라우트가 세션에서 사용자를 정한다.
화면은 lib 도우미를 거친다.
lint는 직접 fetch와 일부 응답·본문 처리를 검사하지만 토큰 차단 전체를 증명하지는 않는다.

## 이 저장소의 사례

[oxlint.config.ts](../../oxlint.config.ts)에서 확인한다.
oxlint는 화면의 직접 fetch와 서버 라우트의 직접 본문 파싱을 별도로 검사한다.
서버 라우트 검사는 oxlint에 없는 ESLint의 no-restricted-syntax를 [lint-plugin.mjs](../../web/scripts/lint-plugin.mjs)가 같은 selector로 옮긴 것이다.

## 리뷰가 보는 것

lint 는 직접 fetch 와 일부 응답·본문 처리만 잡는다.
리뷰는 새 호출이 토큰을 브라우저로 흘리지 않는지, 서버 라우트가 세션에서 사용자를 정하는지, lint 가 보지 못하는 다른 방식의 호출이 없는지 본다.
