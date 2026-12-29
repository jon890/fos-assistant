# 네이버 메일 플러그인 설계

요구와 사용자 결정은 [스펙](spec.md)이 갖는다.

## 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask([사용자가 대화에서 부탁]) --> judge{사람이 있는 실행인가}
  judge -- 아니오 --> deny[Control Plane 이 거절]
  judge -- 예 --> gate{멈춤 중이거나 횟수를 넘었나}
  gate -- 예 --> why[접속하지 않고 까닭을 답함]
  gate -- 아니오 --> imap[네이버에 읽기 전용으로 접속]
  imap -- 거절이나 경고 --> stop[10분 동안 멈춤]
  stop --> why
  imap -- 성공 --> answer([찾은 메일로 답함])
  classDef person fill:#fde68a,stroke:#b45309,color:#000
  classDef check fill:#bfdbfe,stroke:#1d4ed8,color:#000
  classDef work fill:#bbf7d0,stroke:#15803d,color:#000
  classDef halt fill:#fecaca,stroke:#b91c1c,color:#000
  class ask,answer person
  class judge,gate check
  class imap work
  class deny,stop,why halt
```

## 도구

공식 MCP 서버는 찾지 못해 도구를 직접 만든다. 셋 모두 `READ` 이고 승인 카드가 없다.

| 도구 | 인자 | 하는 일 |
| --- | --- | --- |
| `list_naver_mail_folders` | 없음 | 메일함의 `ref` 와 보이는 `name`. 연결 확인도 이 도구로 한다 |
| `search_naver_mail` | `subject`, `from`, `since`, `before`, `folder`, `max_results`, `page_token` | 메일함 하나에서 새것부터 찾는다. 머리만 읽는다 |
| `read_naver_mail` | `message_id`, `folder`, `body_start` | 메일 한 통의 본문과 첨부 이름 |

찾기와 읽기 둘로는 모자라 메일함 목록을 더했다. 연결을 확인할 때마다 메일을 읽지 않게 하고, 네이버가 다른 메일함으로 나눠 담은 메일도 찾게 하려는 것이다.

찾기와 읽기의 `folder` 에는 목록의 `ref` 를 넣는다. 가려지지 않은 메일함은 `ref` 가 이름과 같아 그 이름을 그대로 넣어도 된다.

메일 번호는 `<UIDVALIDITY>-<UID>` 다. 메일함이 새로 만들어지면 앞 숫자가 달라져 옛 번호가 다른 메일을 가리키지 않는다.

## 부탁했을 때만 쓰기

세 도구에 `attended_only` 를 선언한다. 예약 작업과 먼저 살펴보기, 그 실행이 맡긴 일이 부르면 Control Plane 이 `ATTENDED_ONLY` 로 거절한다([도구 호출 판정](../connector-policy/flow.md#도구-호출-판정)). 새 메일 감시에 쓰는 `event_watch` 는 선언하지 않는다. 새 정책은 만들지 않았다.

## 상한

값은 `src/constants.ts` 가 갖는다.

| 대상 | 값 |
| --- | --- |
| 찾기 한 번 | 기본 10건, 최대 20건. 조건이 없으면 최근 30일 |
| 본문 | 한 번에 2만 자, 모두 6만 자. 조각 하나는 512 KiB, 조각 10개 |
| 접속 | 10분에 30번, 한 번에 하나 |
| 시간 | 메일함 목록 8초, 나머지 25초 |

접속 횟수와 멈춤은 플러그인 프로세스의 메모리에 둔다. 프로세스가 다시 뜨면 처음부터 센다. 연결 확인은 다른 프로세스에서 돌아 여기 세지 않고, [사용자별 호출 제한](../connector-policy/flow.md#사용자별-호출-제한)이 맡는다.

## 오류

| 코드 | 때 | 다음 접속 |
| --- | --- | --- |
| `NAVER_MAIL_UNAUTHORIZED` | 칸이 비었거나 로그인을 거절당했다. 대화에 연결 카드가 뜬다 | 거절이면 10분 동안 멈춤 |
| `NAVER_MAIL_BLOCKED` | 서버가 경고(`ALERT`)를 주거나, 막았다는 코드로 거절하거나, 먼저 끊었다(`BYE`) | 10분 동안 멈춤 |
| `NAVER_MAIL_PAUSED` | 위 두 코드 뒤에 멈춘 동안 불렀다. 접속하지 않고 멈춘 까닭(`reason`)을 준다. | `retry_after_seconds` 뒤. 새 비밀번호로 다시 연결하면 프로세스가 다시 떠 멈춤이 끝난다. 비밀번호가 틀린 경우에만 그 접속이 된다. 같은 비밀번호면 멈춤이 남는다 |
| `NAVER_MAIL_SEARCH_UNSUPPORTED` | 서버가 한글 검색을 받지 않았다. 모델이 기간으로 목록을 받아 고른다 | 바로 됨 |
| `NAVER_MAIL_NOT_FOUND` | 메일이나 메일함이 없다 | 바로 됨 |
| `NAVER_MAIL_INVALID_INPUT` | 입력이 틀렸다. 접속하지 않는다 | 바로 됨 |
| `NAVER_MAIL_RATE_LIMITED` | 접속 횟수를 넘었다 | `retry_after_seconds` 뒤 |
| `NAVER_MAIL_UNAVAILABLE` | 시간 초과, 끊김, 깨진 응답 | 바로 됨. 플러그인이 스스로 다시 시도하지는 않는다 |

네이버가 준 글은 옮기지 않고, 그 글의 낱말로 까닭을 판단하지도 않는다. IMAP 표준의 상태와 대괄호 코드만 본다. 그래서 네이버가 코드 없이 거절하면 비밀번호가 틀린 것과 보호 조치를 구분하지 못하고, 안내가 두 까닭을 모두 적는다. 바로 다시 연결하면 된다는 말은 비밀번호가 틀린 경우로 좁힌다.

## 보안

- **보내는 명령을 코드가 고정한다.** `LOGIN`, `LIST`, `EXAMINE`, `UID SEARCH`, `UID FETCH`, `LOGOUT` 뿐이다. 메일함은 읽기 전용(`EXAMINE`)으로 열고 내용은 `BODY.PEEK` 로만 받는다. 대역 테스트가 그 밖의 명령을 실패로 본다
- **첨부로 표시한 multipart 의 안은 본문으로 읽지 않는다.** `Content-Disposition: attachment` 이거나 파일 이름이 있으면 그 조각 한 건만 첨부 목록에 두고, 안의 글은 받지 않는다
- **인자가 명령이 되지 않는다.** 줄바꿈과 제어 문자는 접속하기 전에 거절하고, 나머지는 따옴표 글이나 길이를 적은 글로 보낸다
- **TLS 인증서를 확인한다.** 주소는 `imap.naver.com:993` 하나로 고정한다
- **메일은 바깥 글이다.** 결과에 지시가 아니라는 `notice` 를 넣는다. `fos-ctx` 와 Hermes 가 Gmail 과 똑같이 한 번씩 더 감싼다. 서버는 메일 글을 낱말로 판단하지 않는다
- **연결 아이디와 애플리케이션 비밀번호는 성공한 도구 결과에 남기지 않는다.** 받는 사람 주소나 본문에 있어도 내보내기 전에 `[가림]` 으로 바꾼다. 긴 본문은 나눌 위치보다 먼저 전체를 가리고, 이어 읽기 위치는 가린 글 기준이다. 그 값이 없는 다른 주소는 그대로 둔다. 진단 줄에는 단계와 까닭 낱말만 남긴다
- **메일함 이름에 연결 값이 있어도 그 메일함을 다시 연다.** 보이는 `name` 만 가리고, `folder` 로 주고받는 `ref` 에는 그 값을 넣지 않는다. `ref` 는 이 프로세스의 메모리에서만 원래 이름으로 바뀐다
- **비밀번호의 권한은 좁힐 수 없다.** 애플리케이션 비밀번호로는 보내기와 지우기도 할 수 있어 `sandbox_required` 를 선언한다. 셸이 비밀값 파일을 읽을 수 있는 에이전트에는 붙지 않는다
- 두 칸은 모두 `secret` 이고, 보관은 [비밀값을 두는 곳](../../../code-architecture.md#비밀값을-두는-곳)의 플러그인 연결 값과 같다

속은 모델이 읽은 메일의 내용을 그 대화의 답이나 다른 도구로 옮기는 것은 이 플러그인이 막지 못한다. 범위는 [읽은 데이터의 흐름](../connector-policy/flow.md#플러그인-read-데이터의-흐름)이 갖는다.

## 고른 것

- **IMAP 라이브러리를 더하지 않았다.** 쓰는 명령이 여섯이라 Bun 의 TLS 소켓으로 직접 쓴다. 라이브러리에는 지우기와 옮기기도 들어 있다. 의존성은 Gmail 이 이미 쓰는 `entities` 뿐이다
- **메일 글 변환은 Gmail 과 함께 쓴다.** 머리 해석과 HTML 변환을 `connectors/core/runtime/mail-text.ts` 로 옮겼다. 옮기면서 닫히지 않은 `<` 가 이어진 메일에서 몇 분씩 멈추던 것을 고쳤다

## 실제 계정으로 확인

사용자가 비밀번호를 넣은 뒤 코디네이터가 한다. 앞에서 막히면 다시 시도하지 않고 멈춘다.

1. 연결이 되고 메일함 이름이 한글로 보인다
2. 한글 제목으로 찾아진다. `NAVER_MAIL_SEARCH_UNSUPPORTED` 가 나오면 기간으로 찾아 고르는지 본다
3. 안 읽은 메일을 읽은 뒤 네이버 화면에서 안 읽음 그대로다
4. 정상 접속에서 `NAVER_MAIL_BLOCKED` 가 나오지 않는다. 나오면 네이버가 평소에도 `ALERT` 를 주는지 본다
5. 예약 작업에서 부르면 거절된다

메뉴와 약관은 2026-12-29 에 원문으로 확인했다. IMAP 은 [메일 도움말](https://help.naver.com/service/30029/contents/21344) 의 PC 환경설정, POP3/IMAP 설정, IMAP/SMTP 설정에서 사용함이다. 애플리케이션 비밀번호는 [네이버ID 도움말](https://help.naver.com/service/5640/contents/8584?lang=ko) 의 보안설정, 기본보안설정, 2단계 인증 관리, 애플리케이션 비밀번호 관리에 있다. [네이버 이용약관](https://policy.naver.com/policy/service.html) 은 사전 허락 없는 자동 로그인과 서비스 이용 제한을 적는다. 이 비서의 자동 접근을 개별 허용했다는 근거는 없다. 애플리케이션 비밀번호의 글자 수는 안내마다 달라 형식을 강하게 검사하지 않는다.
