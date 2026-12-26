# rule-52

문서와 주석은 저장소 언어 규칙을 따르고, 지정한 자리에 두며, 버전은 적지 않고 빌드 파일을 가리킨다.

검사: [문서 참조](../../test/repo/doc-code-references.test.ts), [문서 배치](../../test/repo/doc-files.test.ts), [ADR 목록](../../test/repo/adr-index.test.ts), [문서 버전 표기](../../test/repo/doc-versions.test.ts), [리뷰](../../docs/code-review.md)

## 까닭

읽는 사람이 같은 개념을 다른 말로 오해하지 않게 한다.
문서의 역할과 수명을 정해 끝난 계획을 현재 설계로 읽지 않게 한다.
버전은 빌드 파일이 갖는다. 문서에 옮겨 적은 버전은 올릴 때 함께 고쳐지지 않아 낡는다.
리뷰 프롬프트가 지난 Java 버전을 적은 채로 남은 일이 있었다(사용자 결정 2026-12-03).

## 예외와 검토 범위

### 언어와 용어

식별자·타입·명령·경로는 원문을 쓴다.
루트 `README.md` 는 한국어로 쓰고 `README.en.md` 에 같은 내용을 영어로 쓴다.
기존 영어 주석은 해당 파일을 고칠 때 옮긴다.

선언과 코드가 이미 말하는 것을 주석으로 되풀이하지 않는다. 이름과 타입으로 알 수 없는 뜻(단위, 비었을 때의 뜻)만 한 줄로 적는다.

```java
// 나쁨: insertable, updatable 을 말로 옮겼다
/** 하루 한도다. 엔티티로 쓰지 않고 전용 쿼리로만 고친다. */
// 좋음: 선언에 없는 뜻만 남겼다
/** 하루 비용 한도(마이크로 달러). 비어 있으면 기본 한도를 쓴다. */
@Column(insertable = false, updatable = false)
private Long dailyQuotaMicros;
```
구체 용어 표는 [`docs/glossary.md`](../glossary.md) 가 갖는다.

### 문서의 자리와 수명

기능은 루트 features, ADR은 소유 모듈에 둔다.
끝난 계획은 구현 PR에서 지우고 장기 근거는 docs나 ADR에 남긴다.
코드와 문서는 계획 번호를 참조하지 않는다.
규칙 문서는 code-rules만 좁게 허용한다.

### 버전 표기

런타임은 루트 `.tool-versions`, backend 라이브러리는 `backend/gradle/libs.versions.toml`, web 라이브러리는 `web/package.json`, 운영과 CI 의 MySQL 은 `scripts/checks/migrations/check-mysql-migration.ts` 가 갖는다.
버전에 따라 동작이 달라지는 규칙은 "운영과 CI 의 MySQL" 처럼 쓰고 버전은 그 파일을 가리킨다.
ADR, archive, CHANGELOG, 이미 적용된 마이그레이션, 기능의 spec.md, design.md, tasks 는 그때의 근거라 보지 않는다.
지금 문서 안의 실측 기록처럼 버전이 근거인 줄은 줄 끝에 `<!-- version-ok: 까닭 -->` 을 단다.
Hermes 버전은 소스를 읽어 확인한 기록으로 쓰는 곳이 많아 검사하지 않는다.

## 이 저장소의 사례

### 언어와 용어

루트 [한국어 README](../../README.md)와 [영어 README](../../README.en.md)는 같은 제품 내용을 제공한다.

### 문서의 자리와 수명

[doc-files.test.ts](../../test/repo/doc-files.test.ts)에서 확인한다.
doc-files 테스트는 정해진 문서 경로와 좁은 예외만 허용한다.

### 버전 표기

[self-hosting.md](../self-hosting.md)에서 확인한다.
기술 스택 표는 이름만 적고, 버전은 어느 파일이 갖는지 표 위에서 가리킨다.

## 리뷰가 보는 것

### 언어와 용어

문서 참조 검사는 링크와 경로가 살아 있는지 본다.
리뷰는 새 주석과 문서가 한국어인지, 용어 표와 다른 말을 쓰지 않는지, 고친 파일의 기존 영어 주석을 옮겼는지, 선언을 되풀이하는 주석을 더하지 않았는지 본다.

### 문서의 자리와 수명

도구는 파일 경로와 ADR 목록 형식을 본다.
리뷰는 구현이 끝난 계획서를 같은 PR 에서 지웠는지, 코드와 문서가 계획 번호를 가리키지 않는지, 문서 내용이 구현과 어긋나지 않는지, 대체된 ADR 표시가 맞는지 본다.

### 버전 표기

검사는 정한 이름 뒤에 숫자가 붙은 표기만 잡는다.
리뷰는 검사 목록에 없는 라이브러리 버전과 Hermes 버전을 지금 동작 설명에 새로 적었는지, `version-ok` 의 까닭이 실측 기록인지 본다.
