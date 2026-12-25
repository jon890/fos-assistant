# rule-45

기준 파일은 기존 위반을 줄이는 목록으로만 쓰고, 백엔드의 타입 없는 Map과 글자 비교는 그 목록보다 늘리지 않으며, 대조가 기대는 운영 클래스의 단순 이름은 겹치지 않는다.

검사: [기준 파일 관리](../../scripts/checks/quality.ts), [타입 없는 코드](../../scripts/checks/check-untyped-code.ts), [SIMPLE_CLASS_NAMES_ARE_UNIQUE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [리뷰](../../docs/code-review.md)

## 까닭

기존 위반을 허용 계약으로 굳히지 않고 새 위반을 막으면서 줄여 간다.
기준 파일은 위반 줄을 패키지 없이 단순 클래스 이름으로 견준다. 이름이 겹치면 새 위반이 기존 줄에 가려진다.
`Map<String, Object>` 와 `"글자".equals(...)` 는 칸 이름이나 값을 잘못 적어도 컴파일이 통과한다. record 와 enum 으로 옮기는 동안 새로 느는 것을 막는다.

## 예외와 검토 범위

### 기준 파일

설계상 suppression과 기존 부채 baseline을 구별한다.
위반을 고치면 기준도 같은 커밋에서 줄이고 불가피하게 늘리면 까닭을 커밋과 PR에 적는다.

### 타입 없는 코드

백엔드 main 코드만 본다. 세는 것은 `Map<String, Object>` 와 그것을 돌려주는 메서드, `Map<?, ?>`, `"글자".equals(...)`, `"status"` 칸에 직접 넣은 글자다.
외부 JSON 을 우리 타입으로 바꾸는 경계 파일은 기준 파일의 `exceptions` 에 까닭과 함께 적는다. 예외 파일은 수를 견주지 않는다.
이 기준은 위 「기준 파일」 과 달리 고친 커밋마다 줄이지 않는다. 줄어든 것은 알리기만 하고, 정리가 끝난 뒤 `check-untyped-code.ts fix` 로 한 번에 낮춘다.
갱신 방법은 [code-architecture.md](../../backend/docs/code-architecture.md)의 「타입 없는 코드의 기준 파일」 이 갖는다.

### 클래스의 단순 이름

최상위 클래스만 본다. 중첩 타입의 이름은 겹쳐도 된다.
겹치면 한쪽의 이름을 바꾼다. 기준 파일은 이 규칙을 얼리지 않는다.

## 이 저장소의 사례

### 기준 파일

[code-architecture.md](../../backend/docs/code-architecture.md)에서 확인한다.
backend 아키텍처 문서는 freeze 기준과 Checkstyle 기준의 갱신 절차를 둔다.

### 클래스의 단순 이름

[ClassNameViolationLineMatcher.java](../../backend/app/src/test/java/com/bifos/assistant/architecture/ClassNameViolationLineMatcher.java)에서 확인한다.
ClassNameViolationLineMatcher가 이 유일성에 기대어 패키지를 지우고 줄을 견준다.

결정과 근거는 [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md)가, 책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다.

## lint 기준 파일 관리

lint(oxlint)의 지금 있는 error 위반은 저장소 root 의 `oxlint-suppressions.json`(oxlint 의 bulk suppressions)에 두고 새 위반만 실패시킨다.
oxlint 는 실행한 폴더의 이 파일만 읽으므로 저장소 root 에서 돌린다. `pnpm --dir web lint` 가 그렇게 돈다.
기준 파일은 파일과 규칙마다 위반 수만 적는다. 같은 파일에서 같은 규칙의 위반이 그 수를 넘으면 실패한다.

**기준에 든 위반은 허용이 아니라 줄여 갈 목록이다.** 위반을 고치면 기준도 같은 커밋에서 줄인다.

| 언제 | 어떻게 |
| --- | --- |
| 기준에 든 위반을 고쳤다 | `pnpm --dir web lint` 가 "There are suppressions that do not occur anymore" 로 실패한다. `pnpm --dir web lint --prune-suppressions` 로 그 줄을 빼고 같은 커밋에 넣는다. `node scripts/checks/quality.ts fix` 도 이 명령을 돌린다 |
| 새 위반이 생겼다 | 고친다 |
| 꼭 받아들여야 한다 | `pnpm --dir web lint --suppress-all` 로 더한 뒤, 받아들일 위반만 기준 파일에 늘었는지 diff 로 확인한다. oxlint 에는 규칙 하나만 더하는 옵션이 없다. 까닭을 커밋 메시지와 PR 본문에 적는다 |
| 규칙을 새로 더했다 | `pnpm --dir web lint --suppress-all` 로 기존 위반을 기준에 둔다. 그 규칙의 위반 수를 커밋 메시지에 적는다 |

책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)에서 이어 읽는다.

## 리뷰가 보는 것

### 기준 파일

도구는 기준 파일에 줄이 있는지만 본다.
리뷰는 기준에 든 위반을 고치고도 기준을 줄이지 않았는지, 새 위반을 기준으로 덮었다면 까닭이 커밋과 PR 에 있는지, 설계상 suppression 과 기존 부채가 섞이지 않았는지 본다.

### 타입 없는 코드

도구는 `Map<String, ?>`, `LinkedHashMap<String, Object>`, `값.equals("글자")`, `switch` 의 글자처럼 모양을 바꾼 것을 세지 않는다.
리뷰는 수를 줄이려고 모양만 바꾸지 않았는지, 새로 적은 예외가 외부 JSON 을 바꾸는 경계인지 본다.
