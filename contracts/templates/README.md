# Java 응답 record 생성

백엔드 빌드가 2단계로 옮긴 영역의 응답 record 와 enum 을 `java-record/` 템플릿으로 계약에서 만든다. 생성할 스키마 목록은 `backend/build.gradle.kts` 의 `contractModels` 설정에 둔다.

| 영역 | 생성하는 응답 |
| --- | --- |
| 기억 | 기억과 개인 작업 지식 |
| 할 일 | 공통 계약의 할 일과 확인 카드, 대화 계약의 할 일 목록 항목 |
| 플러그인 연결 | 연결, 플러그인 목록, OAuth와 상시 허락 |
| 공통 | 오류, 연결 상태와 바인딩, 승인과 상품 제안. 승인에 붙는 원고, 금융, 주문서와 결제 카드 표시 모델, 끝난 일과 실행 트리가 함께 쓰는 첨부와 진행 상황, 대화 자리, 도구 묶음 응답도 포함한다 |
| 대화 | 끝난 일 |
| 에이전트 | 실행 트리 |
| 관리자 | 도구 묶음 목록, 공용 작업 지식의 정리 까닭 |

- 생성 작업은 영역 폴더마다 하나(`generateContract<영역>`)이고 `compileJava` 가 그 작업에 기댄다. 결과는 `backend/shared/build/generated/openapi/<영역>` 에 생기고 커밋하지 않는다.
- 패키지는 `com.bifos.assistant.shared.contract.<영역 폴더 이름>` 이다. 컨트롤러는 이 record 를 돌려주고, 칸을 채우는 코드만 직접 쓴다. `GeneratedResponseTypesTest` 가 옮긴 영역의 컨트롤러가 생성 타입만 돌려주는지 본다.
- 이름이 `Request` 로 끝나는 스키마는 만들지 않는다. 요청 record 는 Bean Validation 을 달아 직접 쓴다. 요청 칸의 값이 계약 enum 이면 생성 enum 을 그 칸의 타입으로 쓴다.
- 시각(`format: date-time`)은 `Instant`, 날짜는 `LocalDate`, `uuid` 는 `UUID` 가 된다. 필수 칸의 `null`은 응답에 남긴다. 생략할 수 있고 `null`을 허용하지 않는 칸은 값이 없으면 생략한다. 공통 오류 응답의 `reason`이 그 예다.
- 생성 record의 로그에 남길 칸은 스키마의 `x-log-fields`에 적는다. 할 일과 확인 카드는 식별자와 상태만 남긴다.
- 칸 안에 enum 값을 바로 적지 않는다. 템플릿이 칸 안의 enum 타입을 만들지 않아 컴파일이 실패한다. 독립 스키마로 빼고 `$ref` 로 가리킨다.
- 스키마 이름은 Java 최상위 클래스 이름이 되므로 운영 코드 전체에서 하나여야 한다(rule-45). 같은 값을 가진 직접 쓴 클래스는 지우고 생성 타입을 쓴다. 뜻이 다른 클래스와 겹치면 스키마 이름에 `View` 를 붙인다.
- 도메인 파일이 공용 폴더 `common/` 의 스키마를 가리키면 그 스키마는 `common` 생성 작업이 만든다. `commonModels` 에 이름을 더하면 다른 영역 작업이 그 클래스를 가리킨다.
- 생성기는 한 파일로 합친 계약을 읽는다. 합치는 일은 `build.gradle.kts` 의 `mergedContract` 가 하고, 결과는 `backend/shared/build/contract-specs/<영역>` 에 있다.
- 상품 원문과 선택 값은 임의의 JSON을 그대로 전달하므로 Jackson의 `JsonNode`로 매핑한다.
- 백엔드 이미지는 저장소 root 를 `repo` build context 로 받아 `contracts/` 를 빌드 단계에 복사한다(`backend/Dockerfile`).
