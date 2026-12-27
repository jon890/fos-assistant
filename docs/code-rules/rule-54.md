# rule-54

서버 HTTP 클라이언트는 timeout을 정하고, 테스트는 설정 파일 이름을 분리하며 HTTP 클라이언트를 요청마다 닫지 않는다.

검사: [테스트 HttpClient 닫기](../../test/repo/test-http-client.test.ts), [테스트 설정 이름](../../test/repo/test-config-name.test.ts), [HTTP_CLIENTS_SET_TIMEOUTS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [리뷰](../../docs/code-review.md)

## 까닭

기본 구성이 없는 HTTP 클라이언트나 테스트 설정이 실제 실행을 멈추지 않게 한다.
테스트가 `HttpClient` 를 요청마다 만들고 try-with-resources 로 닫으면 가상 스레드에서 `close()` 가 수 초 멈춰 대기 상한이 있는 테스트가 흔들린다.

## 예외와 검토 범위

RestClient.Builder는 자동 구성되지 않으므로 직접 만들고 요청 factory에 연결과 응답 timeout을 준다. JDK `HttpClient` 는 연결 timeout을, 그 요청은 요청 timeout을 준다.
테스트 설정을 application.yml로 두면 smokeRun이 실제 설정 대신 읽는다.
테스트는 클래스의 `static final HttpClient` 하나를 함께 쓰고 요청이나 테스트마다 닫지 않는다.
픽스처가 끝날 때 한 번 닫는 것은 괜찮다.

## 이 저장소의 사례

[HttpHermesRunsClient.java](../../backend/core/src/main/java/com/bifos/assistant/hermes/infra/client/HttpHermesRunsClient.java)에서 확인한다.
HttpHermesRunsClient는 직접 만든 HTTP 클라이언트의 timeout을 설정한다.

## 리뷰가 보는 것

구조 검사는 클래스마다 클라이언트를 만드는 호출과 timeout 을 정하는 호출의 수를 비교한다. 정한 값이 알맞은지, 그 값이 만든 클라이언트에 쓰이는지는 리뷰가 본다.
테스트에서 `close()` 를 직접 불러 닫는 코드도 리뷰가 본다.
