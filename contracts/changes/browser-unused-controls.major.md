웹이 부르지 않는 경로를 없앴다. 브라우저를 만들고 켜고 끄는 `POST /api/v1/browser`, `/api/v1/browser/start`, `/api/v1/browser/stop` 이 없고, `GET /api/v1/browser/screen` 은 시작 주소 `url` 을 받지 않는다. 브라우저는 비서가 쓸 때와 화면을 열 때 서버가 켠다.
