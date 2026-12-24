# rule-61

화면 갱신은 자동 prefetch로 불필요한 요청을 만들거나 입력 상태와 레이아웃을 다시 만들지 않는다.

검사: [사용량 탭](../../web/test/browser/usage.spec.ts), [입력 상태 회귀](../../web/test/browser/composer-send-flow.spec.ts), [리뷰](../../docs/code-review.md)

## 까닭

보이는 링크 수만큼 요청하거나 선택하지 않은 탭의 집계를 미리 읽지 않게 한다.
상태 갱신 때 입력 상태가 사라지거나 레이아웃이 밀리는 일을 막는다.

## 예외와 검토 범위

### 자동 prefetch

줄 수가 정해지지 않은 목록과 사용량 탭은 prefetch를 끈다.
선택 주소와 표시가 함께 바뀌는지도 확인한다.

### 입력 상태와 레이아웃

마우스나 이력 갱신으로 요소가 늦게 생기는지, 부모 교체로 입력창이 unmount되어 첨부가 지워지는지 확인한다.

## 이 저장소의 사례

### 자동 prefetch

[사용량 탭 테스트](../../web/test/browser/usage.spec.ts)에서 선택한 탭의 요청만 보내는지 확인한다.

### 입력 상태와 레이아웃

[composer-send-flow.spec.ts](../../web/test/browser/composer-send-flow.spec.ts)에서 확인한다.
composer-send-flow spec은 메시지 전송 중 입력과 첨부 상태의 흐름을 확인한다.

## 리뷰가 보는 것

### 자동 prefetch

브라우저 테스트는 정해진 화면의 요청 수만 센다.
리뷰는 새로 생긴 줄 수가 정해지지 않은 목록과 비용 큰 탭이 자동 prefetch 를 끄는지, 선택 주소와 표시가 함께 바뀌는지 본다.

### 입력 상태와 레이아웃

브라우저 테스트는 전송 흐름의 입력 상태만 확인한다.
리뷰는 새 갱신이 부모 교체로 입력창을 unmount 해 첨부를 지우지 않는지, 요소가 늦게 생겨 레이아웃이 밀리지 않는지 본다.
