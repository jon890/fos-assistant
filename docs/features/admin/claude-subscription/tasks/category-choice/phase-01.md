# PR2 범주와 단계 고르기, 실행 해석

설계 [「PR 나눔」](../../design.md) 의 PR2 다. 요구사항은 스펙 REQ5, REQ14, REQ17, REQ18 이다. 이 계획서는 구현 PR 에서 머지 전에 지운다.

## 범위

| 단계 | 하는 일 | 검사 |
| --- | --- | --- |
| 1 | `conversation.model_category`, `app_user.model_default_category` 컬럼과 짝 갱신 쿼리 | `JpaAuditingTest`, MySQL 검사(CI) |
| 2 | `ModelCategoryAvailability` 판정과 토큰 상태 port `PersonalCredentials`(구현은 PR3) | `ModelCategoryResolutionTest` |
| 3 | `ModelTierService` 의 실행 해석. 사용자 turn 은 대화의 범주, 자동 turn 과 대화 밖 실행은 공용, 맡긴 실행은 부모의 범주 | `ModelCategoryResolutionTest`, `AgentRunner*` |
| 4 | 단계 목록 응답의 `categories`, `selectedCategory` 와 범주 고르기 저장 규칙 | `ModelCategoryResolutionTest`, `ChatServiceTest` |
| 5 | 입력창의 범주 고르기 | `model-category.spec.ts`, `model-choice.spec.ts` |
| 6 | 기능 README, 모델과 사용량, 예약 작업, 데이터 스키마 문서와 품질 묶음 | `check-local.ts --fast` |

## 범위 밖

토큰 저장과 화면(PR3), profile 에 쓰기와 실행 시작 잠금, 사진 판정, 공용 실행의 토큰 읽기 막기(PR4), 실패 분류와 비용(PR5).
