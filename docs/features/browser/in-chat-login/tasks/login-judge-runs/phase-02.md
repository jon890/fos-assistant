# Phase 02. 판단 답 확인

**Execution profile**: standard

## 목표

모델이 답한 판단 JSON 을 화면 요약과 맞춰 확인한다. 모델이 속아도 요약에 없는 번호나 종류가 다른 요소가 쓰이지 않게 한다.

**범위 외**: 화면 요약을 만드는 식(`digest`)과 판단을 부르는 쪽, 카드에 보일 글 꺼내기(안내 100자, 단추 40자). 다음 계획이다.

## 컨텍스트

**요구사항**: REQ22 (모델이 판단한 화면만 카드로 옮김의 결과 확인 부분)

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR8 판단 호출" 의 판단 결과와 결과 확인

## 의도 메모

- 화면 요약은 확인에 쓰는 칸(글 덩어리 번호, 요소의 번호, 태그, 종류, 역할, 이름)만 `LoginScreenDigest` 로 둔다. 요약을 만드는 식은 다음 계획이 이 모양을 채운다.
- 링크 제출 단추의 등록 도메인 확인은 누르기 직전의 경계라 다음 계획이다.

## 작업 항목

### 1. 판단 결과 모양

`JudgeStage`, `LoginScreenDigest`, `LoginJudgment` 를 `browser.login.domain` 에 둔다.

### 2. 판단 답 읽기

`LoginJudgmentReader.read(answer, digest)` 가 설계의 결과 확인을 한다.

### 3. 이 phase 를 검증하는 `LoginJudgmentReaderTest`

맞는 답, JSON 앞뒤의 글, 요약에 없는 번호, 종류가 다른 요소, 모르는 단계, 등록 도메인이 아닌 제공자, 목록 자르기와 남은 초를 본다.

## 검증

```bash
cd backend && ./gradlew test --tests '*LoginJudgmentReaderTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/type/JudgeStage.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/LoginScreenDigest.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/LoginJudgment.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginJudgmentReader.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgmentReaderTest.java` | 신규 |
