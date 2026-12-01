# 계획 검사

파일 길이의 언어별 적용 범위와 상한은 [rule-44](../docs/code-rules/rule-44.md)가 가리키는 검사기를 따른다.
계획에서는 운영 Java 파일을 먼저 확인한다.

| 값 | 값 |
| --- | --- |
| 파일 길이 상한 | `500` |
| 파일 길이 대상 | `backend/src/main/**/*.java` |

## 저장소 배치

| 값 | 값 |
| --- | --- |
| tasks 경로 | 새 기능은 `docs/features/<영역>/<기능>/tasks/`, 기존·기능 없는 작업은 `tasks/` |

구현 PR 이 기능 README 의 `상태:` 줄을 바꾸면 `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.
