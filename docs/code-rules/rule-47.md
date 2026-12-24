# rule-47

실행 대상은 요청자의 바인딩에서, Memory와 자료의 접근 권한은 Control Plane에서 정하고, 비밀 원문 저장과 테스트용 우회를 두지 않으며 실패 실행도 남긴다.

검사: [요청자 바인딩](../../test/e2e/scenarios/binding.ts), [대화의 profile 유지](../../test/e2e/scenarios/chat.ts), [기억 비밀값 회귀](../../web/test/unit/memory-secrecy.test.ts), [남의 대화 접근 거절](../../test/e2e/scenarios/chat.ts), [테스트 환경 분기](../../test/repo/test-only-branches.test.ts), [리뷰](../../docs/code-review.md)

## 까닭

본문을 바꿔 남의 profile이나 credential로 실행할 수 없게 한다.
기억의 내용과 사용자의 비밀을 권한 밖 실행에 싣지 않게 한다.
남의 자료가 있다는 사실을 감추고 실패한 실행도 추적할 수 있게 한다.
테스트 전용 인증 우회가 운영에 남지 않게 한다.

## 예외와 검토 범위

### 실행 profile은 요청자의 바인딩에서만 고른다

요청자의 바인딩에서 실행 대상을 정한다.
클라이언트가 준 사용자나 profile 값으로 권한을 대신하지 않는다.

### Memory 권한은 Control Plane이 정하고 비밀 원문은 DB에 두지 않는다

Hermes 내장 memory 도구는 주지 않는다.
제목만 주입한 항목은 Control Plane이 고르는 MCP 응답으로 읽는다.
실행 밖 서비스에 Memory 문서를 읽는 경로는 두지 않는다.
key 원문을 DB에 넣는 것과 사용자 본문의 암호화 저장은 다르다.

### 남의 자료는 없는 것과 같은 응답을 주며 실패 실행도 남긴다

대화·실행·기억·첨부의 구체 응답은 각 기능 문서가 갖는다.
실행 시작 기록을 만들고 종료 상태를 갱신한다.

### 운영 코드에 테스트 전용 인증·상태 우회를 만들지 않는다

테스트는 NextAuth 세션 쿠키를 직접 만든다.
테스트 환경일 때만 인증을 건너뛰는 운영 분기는 두지 않는다.
운영 코드는 실행 환경의 이름(`NODE_ENV`, Spring profile)을 읽지 않는다. 인증, 사용자 상태와 상관없는 예외 파일은 검사 코드가 까닭과 함께 갖는다.

## 이 저장소의 사례

### 실행 profile은 요청자의 바인딩에서만 고른다

[binding.ts](../../test/e2e/scenarios/binding.ts)에서 확인한다.
binding 시나리오는 없는 에이전트를 거절하고 chat 시나리오는 처음 선택한 profile을 유지하는지 확인한다.

### Memory 권한은 Control Plane이 정하고 비밀 원문은 DB에 두지 않는다

[memory-secrecy.test.ts](../../web/test/unit/memory-secrecy.test.ts)에서 확인한다.
memory-secrecy 테스트가 비밀 본문이 응답에 남는 경로를 확인한다.

### 남의 자료는 없는 것과 같은 응답을 주며 실패 실행도 남긴다

[ExecutionRecorder.java](../../backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionRecorder.java)에서 확인한다.
ExecutionRecorder는 실행을 시작할 때 만든 기록을 종료 때 갱신한다.

### 운영 코드에 테스트 전용 인증·상태 우회를 만들지 않는다

[README.md](../../web/test/browser/README.md)에서 확인한다.
browser README의 로그인 절차는 테스트가 세션을 준비하는 방식을 설명한다.

## 리뷰가 보는 것

### 실행 profile은 요청자의 바인딩에서만 고른다

시나리오는 정해진 요청만 확인한다.
리뷰는 새 경로가 요청 본문의 사용자나 profile 값으로 실행 대상을 정하지 않는지, 바인딩에서 꺼낸 값만 쓰는지 본다.

### Memory 권한은 Control Plane이 정하고 비밀 원문은 DB에 두지 않는다

회귀 테스트는 알려진 비밀 경로만 막는다.
리뷰는 새 코드가 Hermes 내장 memory 도구를 주거나, 실행 밖 서비스에 Memory 문서를 읽는 경로를 만들거나, key 원문을 DB 에 넣는지 본다.

### 남의 자료는 없는 것과 같은 응답을 주며 실패 실행도 남긴다

시나리오는 확인한 응답만 본다.
리뷰는 새 경로가 남의 자료에 없는 것과 다른 응답을 주지 않는지, 실패한 실행에도 시작 기록과 종료 상태가 남는지 본다.

### 운영 코드에 테스트 전용 인증·상태 우회를 만들지 않는다

검사는 web 과 backend 의 운영 코드에서 환경 이름과 테스트 도구의 변수를 읽는 곳을 찾는다.
이름으로 드러나지 않는 우회, 곧 특정 사용자나 헤더, 설정 값으로 인증과 상태를 건너뛰는 코드는 리뷰가 본다.
