## ADR-20261201 / saved-login: 사이트 로그인 정보는 주인의 데이터 key 로 감싸 보관하고, 꺼낼 때마다 값 없이 기록한다

- **status**: `accepted`
- Date: 2026-12-01
- **decision-type**: `architecture`
- **areas**: `security, browser`
- **현재 규칙의 원본**: [`docs/code-architecture.md`](../code-architecture.md) 「비밀값을 두는 곳」, [`backend/docs/data-schema.md`](../../backend/docs/data-schema.md) 「사용자 브라우저 표」 의 `browser_saved_login`, 설계 [`in-chat-login/design.md`](../features/browser/in-chat-login/design.md) 의 「PR1 로그인 탭과 잠금」, 「PR2 저장 표」, 「PR2 사용 기록」
- 스펙 [`in-chat-login/spec.md`](../features/browser/in-chat-login/spec.md) 의 DECISION1, DECISION4, DECISION6, DECISION29, DECISION34, DECISION37 과 설계 DECISION5, DECISION8, DECISION9, DECISION20 을 옮긴다.

### 결정

**사람이 로그인한 사이트의 아이디와 비밀번호를 묻지 않고 저장한다. 값은 주인의 데이터 key 로 감싼 암호문으로만 `browser_saved_login` 에 두고, Control Plane 만 잠금 아래 새로 연 로그인 탭의 칸에 넣는다. 꺼낼 때마다 값 없이 기록하고 필요 없는 꺼내기는 막고 알린다.**

| 무엇 | 값 |
| --- | --- |
| 자리 | 새 테이블 `browser_saved_login`. 사용자와 1:N 이고 사이트(등록 도메인)마다 한 줄이다. 기록은 그 줄의 JSON 칸이다 |
| 감싸기 | 주인의 데이터 key 와 AES-GCM([ADR-20261008 / data-encryption](../../backend/docs/adr/ADR-20261008-data-encryption.md)). AAD 는 줄 번호, 칸, 주인이다. 줄을 값 없이 넣은 뒤 같은 트랜잭션에서 암호문을 채운다 |
| key 를 쓸 수 없을 때 | 저장하지 않는다. 원문으로 두는 길은 없다 |
| 넣는 곳 | 저장할 때의 로그인 호스트 하나. Control Plane 이 잠금 아래 새로 연 문서에만 넣고, 모델, Hermes, 플러그인에는 값을 건네지 않는다 |
| 막는 사이트 | 로그인 전용 목록과 관리자 목록에 있는 사이트의 저장과 자동 입력을 막는다. 로그인 전용 목록에서 계정 로그인 호스트는 제외한다 |
| 보이는 곳 | 주인의 「저장한 로그인」 목록에만 아이디가 보인다. 비밀번호는 어느 응답에도 없고 관리자 화면에는 줄도 없다 |
| 지우기 | 값만 비우고 줄, 스위치, 기록은 남긴다. 「내 브라우저」 를 지워도 남고, 사용자 정리는 외래 키로 함께 지운다 |
| 기록 | 날과 종류, 까닭으로 묶어 90일 둔다. 아이디, 비밀번호, 대화와 실행 번호, 화면 글은 넣지 않는다 |
| 끄기 | 설정 값 `assistant.browser.saved-login-enabled`. 끄면 저장과 다시 로그인만 멈추고 줄은 남는다 |

2026-12-02 개정에 따라 브라우저 도구에는 그룹 목록만 적용한다. 로그인 정보의 저장과 자동 입력은 이전과 같은 사이트에서 거절된다. [브라우저 결정 기록](ADR-20261128-agent-browser.md)

### 맥락

「내 브라우저」 로그인은 프로필의 쿠키로만 이어져, 끊길 때마다 사람이 원격 화면에서 다시 로그인해야 했다.
사용자는 다른 에이전트 앱처럼 로그인 정보를 보관해 두고, 끊기면 그 값으로 다시 로그인하되 꺼내 쓸 때마다 기록해 감시하기를 원했다(스펙 DECISION1, DECISION29).
비밀값을 데이터베이스에 원문으로 두지 않는 규칙([ADR-20261120 / server-secret](ADR-20261120-server-secret.md))과 사용자 본문 암호화가 이미 있어 같은 KEK 와 데이터 key 를 쓴다.

### 대안 기각

| 대안 | 기각 이유 |
| --- | --- |
| Chrome 의 비밀번호 관리자에 맡긴다 | 프로필 파일에 들어가 플러그인 프로세스가 같은 OS 계정으로 읽을 수 있고, 꺼낸 때를 기록할 수 없다. 그래서 운영 이미지의 정책으로 끄고 프로필의 저장 비밀번호 파일을 켤 때마다 지운다 |
| 서버 비밀값처럼 KEK 로 바로 감싼다 | 사용자에게 속한 값이라 사용자 정리 때 데이터 key 와 함께 풀 수 없게 되어야 한다 |
| KEK 가 없으면 평문으로 저장한다(대화 메시지처럼) | 비밀번호는 원문이 한 번 남으면 되돌릴 수 없다 |
| `app_user` 의 JSON 칸이나 `user_browser` 에 둔다 | 사이트마다 한 줄인 제약을 DB 가 지키지 못하고 갱신마다 사용자 줄을 고쳐 쓴다. `user_browser` 는 브라우저를 지우면 사라진다 |
| 기록을 `decision_feedback_event` 에 둔다 | 제안 기록과 뜻이 섞이고 대화를 지울 때 함께 지워져 「지워도 남는다」 를 지키지 못한다 |
| 원문을 다시 보이는 단추 | 화면과 브라우저 기록으로 원문이 나갈 길을 만든다 |

### 결과

- 데이터베이스 dump 만으로는 값을 읽지 못한다. KEK 를 빼면 저장과 다시 로그인이 멈추고 목록과 지우기는 된다.
- 운영 조회 계정은 두 암호문 칸을 읽지 않는다([`backend/docs/data-schema.md`](../../backend/docs/data-schema.md) 「본문 칸과 운영 조회」).
- 저장을 부르는 카드 운전기와 원격 화면 제출 감지, 저장한 값을 꺼내는 다시 로그인은 이 결정 위에서 뒤 PR 이 더한다. 그때도 값은 바이트로만 다니고 기록에는 값이 없다.
