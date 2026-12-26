# rule-45

lint와 Checkstyle 위반은 목록에 쌓지 않고 그 자리에서 고치며 설계상 예외만 까닭과 함께 두고, 구조 규칙의 기준 파일은 줄이기만 하고 그 대조가 기대는 운영 클래스의 단순 이름은 겹치지 않으며, 백엔드의 타입 없는 Map은 기준 파일의 수보다 늘리지 않고 글자 비교가 늘면 알린다.

검사: [기존 위반 목록 없음](../../test/repo/no-lint-baseline.test.ts), [타입 없는 코드](../../scripts/checks/check-untyped-code.ts), [SIMPLE_CLASS_NAMES_ARE_UNIQUE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [리뷰](../../docs/code-review.md)

## 까닭

위반 목록이 있으면 새 위반을 고치는 대신 목록에 더하고 넘어갈 수 있다. lint와 Checkstyle은 있던 위반을 모두 고쳐 목록이 필요 없다.
구조 규칙(ArchUnit)의 기준 파일에는 아직 줄여 갈 위반이 있다.
그 파일은 위반 줄을 패키지 없이 단순 클래스 이름으로 견준다. 이름이 겹치면 새 위반이 기존 줄에 가려진다.
`Map<String, Object>` 와 `"글자".equals(...)` 는 칸 이름이나 값을 잘못 적어도 컴파일이 통과한다. record 와 enum 으로 옮기는 동안 타입 없는 `Map` 이 새로 느는 것은 막고, 글자 비교가 느는 것은 알리기만 한다(사용자 결정 2026-12-26).

## 예외와 검토 범위

### lint와 Checkstyle

기존 위반 목록을 두지 않는다. 위반은 그 자리에서 고치고, 규칙을 새로 더할 때도 있던 위반을 같은 PR에서 고친다.
앞으로도 허용할 설계상 예외만 까닭과 함께 둔다.

- Checkstyle: `backend/config/checkstyle/suppressions.xml`에 까닭 주석과 함께 둔다. 줄의 모양은 [code-architecture.md](../../backend/docs/code-architecture.md)의 「코드 규칙의 예외」가 갖는다.
- lint: 해당 줄 위에 `oxlint-disable-next-line <규칙>`과 까닭을 적는다. 경로 전체에 걸리면 `oxlint.config.ts`의 override에 까닭과 함께 둔다.

oxlint의 `--suppress-all`은 저장소 root에 위반 목록 파일을 만들므로 쓰지 않는다.

### 구조 규칙의 기준 파일

위반을 고치면 기준도 같은 커밋에서 줄이고 불가피하게 늘리면 까닭을 커밋과 PR에 적는다.

### 타입 없는 코드

백엔드 main 코드만 본다. 세는 것은 `Map<String, Object>` 와 그것을 돌려주는 메서드, `Map<?, ?>`, `"글자".equals(...)`, `"status"` 칸에 직접 넣은 글자다.
`Map` 의 세 종류가 늘면 실패한다. 글자의 두 종류가 늘면 `알림:` 으로 파일과 늘어난 수를 보이고 통과한다. 종류마다 어느 쪽인지는 검사의 `KINDS` 가 갖는다.
외부 JSON 을 우리 타입으로 바꾸는 경계 파일은 기준 파일의 `exceptions` 에 까닭과 함께 적는다. 예외 파일은 수를 견주지 않는다.
이 기준은 위 「구조 규칙의 기준 파일」 과 달리 고친 커밋마다 줄이지 않는다. 줄어든 것은 알리기만 하고, 정리가 끝난 뒤 `check-untyped-code.ts fix` 로 한 번에 낮춘다. 늘어난 글자 비교의 기준은 `fix` 가 올리지 않아 고칠 때까지 알림이 남는다.
기준 전체를 지금 수로 새로 쓰는 `check-untyped-code.ts rebuild` 는 이 검사를 처음 넣을 때와 여러 PR 을 한 묶음으로 합칠 때만 쓴다.
파일을 나누거나 합치거나 옮기면 늘어난 파일이 다른 파일에서 줄어든 수를 이어받는다. 종류마다 전체 합이 늘지 않으면 늘어난 것으로 보지 않는다.
갱신 방법은 [code-architecture.md](../../backend/docs/code-architecture.md)의 「타입 없는 코드의 기준 파일」 이 갖는다.

### 클래스의 단순 이름

최상위 클래스만 본다. 중첩 타입의 이름은 겹쳐도 된다.
겹치면 한쪽의 이름을 바꾼다. 기준 파일은 이 규칙을 얼리지 않는다.

## 이 저장소의 사례

### 구조 규칙의 기준 파일

[code-architecture.md](../../backend/docs/code-architecture.md)의 「구조 규칙의 기준 파일」이 갱신 절차를 갖는다.

### 클래스의 단순 이름

[ClassNameViolationLineMatcher.java](../../backend/app/src/test/java/com/bifos/assistant/architecture/ClassNameViolationLineMatcher.java)에서 확인한다.
ClassNameViolationLineMatcher가 이 유일성에 기대어 패키지를 지우고 줄을 견준다.

결정과 근거는 [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md)가, 책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다.

## 리뷰가 보는 것

### 예외와 기준 파일

도구는 위반 목록 파일이 있는지와 구조 규칙의 기준에 줄이 있는지만 본다.
리뷰는 새 예외가 설계상 예외인지와 까닭이 있는지, 고칠 위반을 `suppressions.xml`이나 줄 단위 주석으로 덮지 않았는지, 구조 규칙의 기준을 늘렸다면 까닭이 커밋과 PR에 있는지 본다.

### 타입 없는 코드

도구는 `Map<String, ?>`, `Map<String, @Nullable Object>`, `LinkedHashMap<String, Object>`, `값.equals("글자")`, `Objects.equals("글자", 값)`, `"글자".equalsIgnoreCase(값)`, `switch` 의 글자처럼 모양을 바꾼 것을 세지 않는다.
리뷰는 알림에 나온 글자 비교를 enum 으로 바꿀 수 있는지, 수를 줄이려고 모양만 바꾸지 않았는지, 검사가 이어받았다고 알린 파일이 실제로 옮긴 코드인지, `rebuild` 를 묶음이 아닌 PR 에서 쓰지 않았는지, 새로 적은 예외가 외부 JSON 을 바꾸는 경계인지 본다.
