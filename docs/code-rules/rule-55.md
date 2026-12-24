# rule-55

브라우저의 API 호출은 서버 라우트와 lib 도우미를 거치고, 외부 글은 신뢰하지 않는 Markdown으로 그린다.

검사: [no-restricted-globals](../../oxlint.config.ts), [fos/no-restricted-syntax](../../oxlint.config.ts), [외부 글 렌더러](../../web/test/unit/external-markdown.test.ts), [리뷰](../../docs/code-review.md)

## 까닭

브라우저에 Control Plane 토큰을 주지 않고 호출과 오류 처리를 한 곳에 모은다.
에이전트와 외부 입력의 HTML이 사용자 화면에서 실행되지 않게 한다.

## 예외와 검토 범위

### API 호출

app/api 서버 라우트가 세션에서 사용자를 정한다.
화면은 lib 도우미를 거친다.
lint는 직접 fetch와 일부 응답·본문 처리를 검사하지만 토큰 차단 전체를 증명하지는 않는다.

### 외부 글

react-markdown의 HTML을 신뢰하지 않는 기본값을 바꾸지 않는다.
HTML 문자열을 직접 넣는 것은 mermaid 가 strict 로 정리한 그림뿐이다. 허용하는 파일은 검사 코드가 갖는다.
HTML 결과물의 격리된 미리보기와 Markdown 본문은 다른 경계다.

## 이 저장소의 사례

### API 호출

[oxlint.config.ts](../../oxlint.config.ts)에서 확인한다.
oxlint는 화면의 직접 fetch와 서버 라우트의 직접 본문 파싱을 별도로 검사한다.
서버 라우트 검사는 oxlint에 없는 ESLint의 no-restricted-syntax를 [lint-plugin.mjs](../../web/scripts/lint-plugin.mjs)가 같은 selector로 옮긴 것이다.

### 외부 글

[markdown.tsx](../../web/packages/shared/src/components/chat/markdown.tsx)에서 확인한다.
chat의 markdown 부품은 에이전트 본문을 Markdown으로 렌더한다.

## 리뷰가 보는 것

### API 호출

lint 는 직접 fetch 와 일부 응답·본문 처리만 잡는다.
리뷰는 새 호출이 토큰을 브라우저로 흘리지 않는지, 서버 라우트가 세션에서 사용자를 정하는지, lint 가 보지 못하는 다른 방식의 호출이 없는지 본다.
