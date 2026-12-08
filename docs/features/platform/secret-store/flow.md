# 서버 비밀값의 흐름

관리자가 "서버 비밀값" 화면에서 비밀값을 새로 만들거나 지운 때부터, Control Plane 이 그 값을 KEK 로 감싸 저장하고 그 값을 쓰는 곳(브라우저 중계, 웹 푸시)이 뒤따라 바뀔 때까지의 흐름이다.

대조: 2026-12-08 (main d4d538a55)

기능의 핵심과 처음 볼 곳은 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  screen[관리자 화면이 입력됨 여부, 앞부분, 마지막 변경만 보인다]:::web
  action{무엇을 하나}:::web
  store[서버가 새 값을 만들어 KEK 로 감싸 server_secret 에 쓴다]:::cp
  clear[server_secret 의 값을 지운다]:::cp
  kind{어느 비밀값인가}:::cp
  gateway[브라우저 중계 서명 비밀. 옛 서명은 바로 무효다]:::cp
  reinstall[새로 만들었으면 브라우저를 쓰는 플러그인 바인딩을 모두 다시 설치한다]:::hermes
  vapid[웹 푸시 VAPID 키. 웹 푸시는 이 값만 읽는다]:::cp
  devices[모든 사용자의 등록 기기를 비운다]:::cp
  notice[만들 때는 기기가 있던 사용자마다 알림 받기가 해제됐다는 알림을 남긴다]:::web
  later[profile API key, provider API key 와 Hermes 동기화]:::future

  screen --> action
  action -- 새로 만들기 --> store --> kind
  action -- 지우기 --> clear --> kind
  kind -- 중계 --> gateway --> reinstall
  kind -- VAPID --> vapid --> devices --> notice
  kind -.-> later

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 쪽 설치, 회색 점선은 아직 하지 않은 자리다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 화면과 저장 | 화면, Control Plane | [지금 들어온 것](#지금-들어온-것) |
| 브라우저 중계 비밀 | Control Plane, Hermes | [지금 들어온 것](#지금-들어온-것) |
| 웹 푸시 VAPID 키 | Control Plane, 화면 | [지금 들어온 것](#지금-들어온-것) |
| 남은 비밀값 | 아직 없음 | [README](README.md#남은-것) |

## 멈춤과 실패

- KEK 가 없으면 `SECRET_STORE_UNAVAILABLE` 로 거절한다.
- 비밀 원문은 화면과 응답에 보이지 않는다. VAPID 줄만 공개 키 원문을 보인다.
- VAPID 키를 만들 때 남기는 알림은 푸시로 보내지 않는다.

## 지금 들어온 것

- `server_secret` 저장소와 KEK 암호화. 칸과 뜻은 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 「server_secret」 이 갖는다
- 관리자 「서버 비밀값」 화면(`/admin/secrets`). 원문은 보이지 않고 입력됨 여부, 앞부분, 마지막 변경만 보인다
- 브라우저 중계 서명 비밀. 서버가 새로 만들고, 다시 만들면 브라우저를 쓰는 플러그인 바인딩을 모두 다시 설치한다. 옛 환경 변수 값은 기동 때 한 번 가져온다

- 웹 푸시 VAPID 키(PR1b). 서버가 만들고 지울 수 있고(`POST /api/v1/admin/secrets/vapid/regenerate`, `DELETE .../vapid`), 웹 푸시는 이 값만 읽는다. 만들거나 지우면 모든 사용자의 등록 기기를 비우고, 만들 때는 기기가 있던 사용자마다 「알림 받기가 해제됐어요」 알림을 남긴다. 푸시로는 보내지 않는다. 관리자 「서버 비밀값」 화면에 VAPID 줄이 있다(공개 키 원문, 연락처 입력, 기기 해제 확인 창)
