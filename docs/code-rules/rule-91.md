# rule-91

지금 동작 문서와 에이전트 지침은 프레임워크와 런타임 버전을 적지 않고 빌드 파일을 가리킨다.

검사: [문서 버전 표기](../../test/repo/doc-versions.test.ts), [리뷰](../../docs/code-review.md)

## 까닭

버전은 빌드 파일이 갖는다. 문서에 옮겨 적은 버전은 올릴 때 함께 고쳐지지 않아 낡는다.
리뷰 프롬프트가 지난 Java 버전을 적은 채로 남은 일이 있었다(사용자 결정 2026-12-03).

## 예외와 검토 범위

런타임은 루트 `.tool-versions`, backend 라이브러리는 `backend/gradle/libs.versions.toml`, web 라이브러리는 `web/package.json`, 운영과 CI 의 MySQL 은 `scripts/checks/check-mysql-migration.ts` 가 갖는다.
버전에 따라 동작이 달라지는 규칙은 "운영과 CI 의 MySQL" 처럼 쓰고 버전은 그 파일을 가리킨다.
ADR, archive, CHANGELOG, 이미 적용된 마이그레이션, 기능의 spec.md, design.md, tasks 는 그때의 근거라 보지 않는다.
지금 문서 안의 실측 기록처럼 버전이 근거인 줄은 줄 끝에 `<!-- version-ok: 까닭 -->` 을 단다.
Hermes 버전은 소스를 읽어 확인한 기록으로 쓰는 곳이 많아 검사하지 않는다.

## 이 저장소의 사례

[self-hosting.md](../self-hosting.md)에서 확인한다.
기술 스택 표는 이름만 적고, 버전은 어느 파일이 갖는지 표 위에서 가리킨다.

## 리뷰가 보는 것

검사는 정한 이름 뒤에 숫자가 붙은 표기만 잡는다.
리뷰는 검사 목록에 없는 라이브러리 버전과 Hermes 버전을 지금 동작 설명에 새로 적었는지, `version-ok` 의 까닭이 실측 기록인지 본다.
