## 접근과 로그인 {#access}

전용 도구는 연결된 "내 브라우저"의 네이버 로그인을 사용한다. 비밀번호, 인증번호, 카드 정보는 대화나 도구 인자로 받지 않는다.


로그인, 보안 확인, 새 기기 확인, 예상 밖 화면에서 멈추면 오류가 아니라 `status` 가 `HUMAN_ACTION_REQUIRED` 인 결과가 온다. 성공이 아니고 결과가 없다. 코드는 `handoff.code` 에 있고 아래 표의 해당 줄을 따른다. 나머지 실패는 `error.code` 로 온다.

| 코드 | 사용자에게 |
| --- | --- |
| `NAVER_SHOPPING_LOGIN_REQUIRED` | "내 브라우저" 에서 네이버에 다시 로그인해 달라고 한다 |
| `NAVER_SHOPPING_CAPTCHA` | "내 브라우저" 를 열면 보안 확인 화면의 탭이 남아 있다. 직접 풀고 다시 요청해 달라고 한다 |
| `NAVER_SHOPPING_DEVICE_CHECK` | "내 브라우저" 의 새 기기 확인 화면을 직접 마치고 다시 요청해 달라고 한다 |
| `NAVER_SHOPPING_PAGE_CHANGED` | 네이버 화면이 예상과 달라 읽지 못했다. "내 브라우저" 에 남은 탭의 화면을 확인해 달라고 하고, 사용자가 확인했다고 하기 전에는 다시 부르지 않는다 |
| `NAVER_SHOPPING_BROWSER_IN_USE` | 사용자가 "내 브라우저" 를 직접 쓰고 있어 멈췄다. 다 쓰면 "돌려주기" 를 눌러 달라고 하고, 돌려줬다고 하기 전에는 다시 부르지 않는다 |
| `NAVER_SHOPPING_BROWSER_UNREACHABLE` | 브라우저를 켜는 중일 수 있다. 잠시 뒤 다시 요청해 달라고 한다 |
| `NAVER_SHOPPING_NOT_FOUND` | 상품이 없거나 판매가 끝났다고 알린다 |

사용자가 "풀었다" 고 하면 멈춘 그 도구를 한 번 다시 부른다.
