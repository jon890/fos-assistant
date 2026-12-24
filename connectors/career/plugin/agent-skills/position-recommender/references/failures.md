# 포지션 추천 실패 처리

실패 항목에는 아래 코드만 넣고 외부 오류 원문이나 모델 응답 전문을 복사하지 않는다.

| 코드 | 적용 대상 | 처리 |
| --- | --- | --- |
| `posting_body_missing` | 공고 분석 | 역할과 요건을 판단할 본문이 없으면 분석 실패로 남긴다. 회사 판정에는 쓰지 않는다. |
| `research_unavailable` | 회사 판정 | 조사 자체를 수행할 수 없을 때 회사 평가 실패로 남긴다. 공개 근거가 없다는 이유만으로 쓰지 않는다. |
| `model_unavailable` | 둘 다 | 모델 호출을 완료하지 못한 항목만 실패로 남기고 다음 실행에서 다시 판단한다. |
| `contract_rejected` | 둘 다 | 결과 형식이나 값이 계약을 벗어나면 원문을 저장하지 않고 형식을 고쳐 다시 판단한다. |
| `internal_error` | 둘 다 | 다른 코드로 설명할 수 없는 내부 처리 실패만 남기고 성공한 항목은 보존한다. |

`posting_body_missing` 으로 실패한 공고는 같은 내용이 다시 수집되는 동안 분석 큐에 넣지 않고 그 자리를 다른 공고가 받는다.
공고는 숨기지 않고 리포트의 「본문 보완 필요」 에 남기며, 공고 본문이나 파서가 바뀌어 읽은 내용이 달라지면 다시 큐에 든다.
그래서 모델 호출이나 결과 형식의 문제를 `posting_body_missing` 으로 적지 않는다. 다른 세 코드는 다음 실행에서 다시 분석한다.

근거 출처 하나가 실패했지만 다른 근거로 일부 축을 판정할 수 있으면 회사 평가 실패가 아니다.
근거가 하나도 없을 때도 세 축이 모두 `unknown`인 정상 결과로 저장한다.

## 실행기 실패

실행기 명령이 0 이 아닌 코드로 끝났거나, 출력 없이 죽었거나(메모리 초과, 시간 초과), 셸이 끊겨 결과를 받지 못했으면 그 단계는 끝나지 않은 것이다.

- 표준 오류가 내가 쓴 결과 파일(`company-tier-updates.json`, `analysis-updates.json`)의 빠진 칸이나 형식을 가리키면 그 파일을 고쳐 같은 명령을 다시 실행한다.
- `collect` 가 `수집 전 확인 실패` 로 멈췄으면 넘긴 파일이 없거나 입력 폴더의 보통 파일이 아니다. `SKILL.md` 의 「시작 전: 맥락 문서」 대로 입력 폴더에 다시 쓰고 `collect` 를 한 번 더 실행한다. 역할 선호 기억이 없는 것은 멈출 까닭이 아니다.
- `collect` 가 기준을 받은 뒤 수집하다 실패했으면 파일 인자 없이 `<CAREER_LOCAL> position collect --run <RUN_DIR>` 로 한 번 다시 실행할 수 있다. 그 실행 폴더에 남은 기준과 지원 이력을 다시 쓴다. 다시 실패하면 아래를 따른다.
- `prepare` 가 `posting-order.json` 의 번호나 형식을 가리키며 멈췄으면 그 파일의 `order` 를 고쳐 `prepare` 를 다시 실행한다.
- 그 밖에는 다음 명령으로 넘어가지 않는다. `collect` 가 실패했는데 `finalize` 를 부르지 않는다.
- 실패한 명령 이름과 표준 오류 첫 줄(없으면 종료 코드)을 최종 답변 첫 줄에 적고 끝낸다.
- 웹 검색이나 웹 페이지 읽기로 공고를 찾아 대신하지 않고, 큐나 추천 JSON, 리포트 HTML 을 직접 만들지 않는다. 리포트가 없으면 「내 파일」 에 넣을 것도 없다.

아래 「저장소와 설정」 의 code 는 다시 실행하지 않고 그 표의 처리를 따른다.

## 저장소와 설정

실행기가 아래 code 로 끝나면 판정을 이어 가지 않는다. 표준 오류 첫 줄을 최종 답변 첫 줄에 적는다.

| 실행기 출력 | 뜻 | 처리 |
| --- | --- | --- |
| `CAREER_STORE_BUSY` | 다른 실행이 데이터 파일을 쓰고 있다 | 다시 시도하지 않고 끝낸다. 다음 실행이 이어 간다 |
| `CAREER_STORE_CORRUPT` | 데이터 파일을 읽을 수 없다. 실행기는 덮어쓰지 않았다 | 사용자에게 알린다. 작업 폴더의 `state/career.sqlite` 와 같은 이름의 `-wal`, `-shm` 파일을 지우면 빈 상태로 다시 쌓인다. 지우는 것은 사용자가 정한다 |
| `CAREER_STORE_SCHEMA_NEWER` | 이 실행기보다 새 실행기가 만든 파일이다. 파일은 멀쩡하다 | 파일을 지우지 않는다. 플러그인을 최신 버전으로 올려야 한다고 알린다 |
| `POLICY_NOT_CONFIGURED` | 저장된 분석 정책의 형식이 깨졌다. 정책을 정한 적이 없을 때는 이 오류가 나지 않고 기본값으로 돈다 | 값을 지어내지 않는다. 사용자에게 정책 값을 받아 JSON 파일로 쓰고 `<CAREER_LOCAL> position configure-policy --input <파일>` 로 넣는다 |

정책을 정한 적이 없으면 공고 분석 5건(우선 3, 오래 기다린 공고 2), 회사 판정 5곳, 유효 기간 공고 30일과 회사 90일, 기본 회사 등급 2 로 돌고 저장하지 않는다. 사용자가 값을 말하면 나머지 칸은 이 값으로 채워 `configure-policy` 로 저장한다. 다음 추천부터 그 값을 쓴다.

```json
{"schemaVersion":2,"dailyAnalysisLimit":5,"prioritySlots":3,"agingSlots":2,"staleAfterDays":30,"defaultCompanyTier":2,"dailyCompanyTierLimit":5,"companyTierStaleAfterDays":90}
```

`prioritySlots` 와 `agingSlots` 의 합은 `dailyAnalysisLimit` 과 같아야 한다.

사람이 정하는 설정은 아래 명령으로 읽고 바꾼다. 바꾸기 전에 바꿀 내용을 사용자에게 보여 주고 확인받는다.

```bash
<CAREER_LOCAL> position configure-policy --input <분석 정책 JSON>
<CAREER_LOCAL> position configure-companies --input <회사 선호 JSON>
<CAREER_LOCAL> position exclusions get
<CAREER_LOCAL> position exclusions put --input <제외 규칙 JSON>
```

`exclusions put` 은 규칙 목록 전체를 바꾼다. 규칙 하나를 더할 때도 `exclusions get` 의 출력에 더해 전체를 다시 넣는다.
공고 제외 규칙은 이 명령으로만 바꾼다. 커넥터의 공고 제외 도구는 이 저장소를 읽지 않는다.

반영 결과가 `partial`이면 실패한 항목만 다시 판단한다.
같은 항목을 결과와 실패 양쪽에 넣지 않으며, 큐에 남은 항목을 빠뜨리지 않는다.
