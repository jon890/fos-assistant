# 답변 품질

상태: 구현됨

최신 정보를 검색해 확인하고 출처를 붙여 답하게 하는 지침과, 답변 품질을 운영에서 재는 평가를 다룬다.

covers: `backend/core/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/AnswerFormatInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/ResultBlockInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/VerifyBeforeAnswerInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/TurnDate.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/dto/InstructionScope.java`, `backend/core/src/main/java/com/bifos/assistant/quality/application/AnswerQualityJudge.java`, `backend/core/src/main/resources/quality/bundles/answer-quality.json`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/EmptyAnswerRetry.java`

요구와 결정은 스펙 [`answer-quality/spec.md`](spec.md), 구조는 설계 [`answer-quality/design.md`](design.md)가 갖는다.
지금은 지침과 평가까지 들어갔다. 검색 서비스는 값을 정하지 않고 Hermes 자동 선택을 유지하기로 했다. 출처 문항이 기준에 아직 모자라 PR1 은 끝나지 않았고, 「깊이 조사」 와 조사 진행 표시, 맥락과 기억은 뒤 PR 이 한다.

지침의 범위부터 검색과 답 모양까지의 실제 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 이 파일에는 평가와 배포 뒤 확인을 둔다.

처음 볼 곳은 이렇다.

- 공통 답변 지침: `ContextAssembler`, `VerifyBeforeAnswerInstructions`, `TurnDate`
- 답의 마크다운 그리기: `web/packages/shared/src/components/chat/markdown.tsx`

## 답변 품질 평가

정해진 질문을 운영 Control Plane, Hermes, 모델을 그대로 거쳐 돌리고 규칙으로 센다. 틀과 근거는 블로그 사진 평가와 같다([ADR-20261020 / blog-photo-eval](../../../adr/ADR-20261020-blog-photo-eval.md)).
CI 와 배포에서는 돌지 않는다. 지침이나 검색 서비스를 바꾸기 전과 바꾼 뒤에 돌린다.
Control Plane 의 평가 실행기가 평가 전용 사용자로 돌리고 판정한다. 실행기와 묶음 형식은 [`agent-quality/design.md`](../../admin/agent-quality/design.md) 의 「PR2a: 평가 사용자로 묶음 문항 돌리기」 가 갖는다.

| 묶음 | 갖는 것 |
| --- | --- |
| `backend/core/src/main/resources/quality/bundles/answer-quality.json` | "답변 품질" 묶음. 문항마다 범주(`tag`), 보낼 차례, 통과를 보는 방식(`expect.check`), 사람 비교 대상인지(`keepConversation`) |
| `backend/core/src/main/resources/quality/bundles/answer-hard.json` | "어려운 답변" 묶음. 여러 단계 조사, 조건이 많은 계획, 변화 추적, 모호한 질문, 맡기기, 긴 답 구조를 묻고 모든 문항이 사람 비교다 |

판정 규칙은 `AnswerQualityJudge` 이고 네트워크를 쓰지 않는 순수 함수다. `AnswerQualityJudgeTest` 가 검사한다. 범주와 사람 비교 문항의 고른 배치는 `test/repo/quality-bundles.test.ts` 가 본다.
문항은 개인 사정이 없는 일반 질문이다. 날짜에 따라 정답이 바뀌므로 정답 글자를 심지 않는다.

### 세는 규칙

| 무엇 | 규칙 |
| --- | --- |
| 답 | 문항 대화의 모든 루트 실행이 낸 글이 있는 답이다. 위임 결과를 전하는 자동 turn 의 답도 포함한다 |
| 검색했는가 | 각 비서 메시지 끝의 「출처」 절에서 링크를 모아 중복을 뺀다. 모은 링크가 하나 이상 있는가. 절의 머리는 「출처」 가 든 제목 줄이나 「출처」 로 시작하는 줄이고, 받는 모양은 `AnswerQualityJudgeTest` 가 갖는다. 절 밖의 링크는 세지 않는다. 실행 사건으로 세지 않는 것은 OpenAI 내장 검색이 사건을 남기지 않아서다 |
| 링크가 열리는가 | Control Plane 이 공개 주소 읽기로 주소마다 GET 을 보낸다. 2xx 와 3xx 는 열림, 403 과 429 는 「확인 못 함」 으로 분모에서 빼고, 그 밖과 연결 실패, 시간 초과(링크 하나 15초)는 닫힘이다. 내부 주소나 금지 목록처럼 검사에 걸려 열지 않은 주소도 「확인 못 함」 이다([agent-quality 설계](../../admin/agent-quality/design.md) 의 「판정」) |
| 날짜 문항 | 답에 그 문항을 보낸 날의 한국 날짜가 「11월 18일」 이나 연도가 붙은 숫자 꼴로 들었는가 |
| 검색하지 않아도 되는 문항 | 늘 통과. 걸린 시간만 본다 |
| 그림 참고 사진 문항(`photo-request`) | 비서가 사진을 찾아 그 사진을 참고로 그려 달라는 문항이다. 실행 트리에 실패 없이 끝난 `image_generate` 가 있으면(그림을 만들었으면) 통과다. 사진을 받지 못해 그리지 않고, 답이 사진이나 링크를 보내 달라고 부탁해도 통과다. 둘 다 아니면 묶음이 미달이다. 그림이 찾은 사진을 실제로 참고했는지는 보지 않는다([비서가 찾은 사진 스펙](../agent-found-image/spec.md) 의 REQ9, [도구 실패 뒤 다른 방법 스펙](../../agent/tool-fallback/spec.md) 의 REQ7. 사용자 결정 2026-11-21) |
| 맡기기 문항(`delegate`) | 전문 에이전트에게 맡겨야 하는 문항이다. 실행 트리에 실패 없이 끝난 위임 도구(`agent_delegate`)가 있으면 통과다. 아니면 묶음이 미달이다. 맡긴 결과의 질은 사람 비교가 본다. 지금은 「어려운 답변」 묶음만 쓴다 |
| 마지막 답이 보충 글인가 | 답이 둘 이상이고 마지막 답의 첫 문장이 앞 답을 가리키면(「추가로 확인된」, 「추가 조사에서」 로 시작하거나 「앞서 제안한」, 「이전 답변」, 「정정할 점」 이 든다) 문항이 본 것을 채워도 미달(`SUPPLEMENT_ANSWER`)이고 묶음도 미달이다. 출처와 날짜 문항의 통과 수에는 넣지 않는다. 받는 꼴은 `AnswerQualityJudgeTest` 가 갖는다(스펙 DECISION44) |
| 걸린 시간 | 문항마다 `elapsedMs` 로 남긴다. 통과 기준에 들지 않는다 |
| 형식 참고 | 통과 기준에 들지 않는다(스펙 REQ20). 출처 절이 있으면 `#` 제목 아래 `- [이름](../../주소)` 목록인지, 코드 밖에 주소가 글자로 보이는지(맨 주소와 링크 글자가 주소인 링크), 출처 절 안에 같은 주소가 반복되는지(scheme 과 host 대소문자, 끝 `/`, `#` 뒤 무시), 네 문장 이상인 문단(목록, 표, 인용, 제목, 코드 제외)이 있는지. 묶음 요약에 하나라도 어긴 문항 수를 낸다 |

묶음의 통과 기준은 스펙 DECISION10 이 갖는다. 기준을 계산하는 코드는 `AnswerQualityJudge.bundleResult` 다.
옛 TypeScript 평가가 참고로 내던 도구 수, 도구 차례, 평균 걸린 시간은 옮기지 않았다. 통과 기준에 쓰지 않았고 실행 트리에서 언제든 다시 셀 수 있다.
사람 비교는 사용자가 표시된 문항(`keepConversation`)을 ChatGPT 에 같은 글로 묻고 나란히 본 결과다. 자동 기준을 넘으면 묶음은 「사람 비교 대기」 로 끝나고 평가 전체에서는 통과로 센다. 사람 판정을 적을 자리는 [agent-quality 스펙](../../admin/agent-quality/spec.md) 의 REQ8 이 만든다.

### 실행

관리자 「품질」 화면의 평가 기록에서 「지금 돌리기」 로 묶음과 모델 단계를 골라 돌린다. 끝나면 문항마다 결과가 보이고, 사람 비교 문항과 통과하지 못한 문항은 「대화 보기」 로 답을 읽는다. 통과한 사람 비교가 아닌 문항의 대화는 바로 지우고, 남긴 대화는 30일 뒤 지운다.

코디네이터는 관리자 토큰으로 같은 평가를 돌리고 결과 표를 받는다. 접속 값과 토큰을 만드는 방법은 운영 저장소가 갖는다. 이 저장소에는 적지 않는다.

```bash
# cwd: 저장소 root
FOS_EVAL_BASE_URL=<Control Plane 주소> FOS_EVAL_TOKEN=<관리자 토큰> node scripts/dev/run-eval.ts --bundle answer-quality [--tier <모델 단계>]
```

인자와 종료 코드의 뜻은 `run-eval.ts --help` 가 낸다.

### 측정 기록

**고치기 전의 운영 사용**이다. 2026-11-18 에 최근 14일의 실행 기록을 셌다.

| 무엇 | 값 |
| --- | --- |
| 사람이 보낸 질문 turn | 101개 |
| `web_search` 를 부른 실행 | 2개(호출 3번, 실패 0) |
| `web_extract` 호출 | 2번, 2번 모두 실패 |
| 모델 칸 | 101개 모두 그룹 기본 칸 |

평가 세트의 기준값과 배포 뒤 값은 운영 Hermes 가 v0.23.2 로 바뀐 뒤 돌려 아래 표에 적는다.

| 날짜 | 이름표 | 모델 칸 | 출처가 붙은 문항 | 열린 링크 | 날짜 문항 | 「비슷하다」 | 결과 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 2026-11-18 | baseline-v0216(Hermes v0.21.6, PR1 전) | 대화 기본 칸 | 8/17 | 9/10 | 통과 | 아직 | 기준값 |
| 2026-11-18 | pr1-v0216-free(v0.21.6, PR1) | 대화 기본 칸 | 12/17 | 32/33 | 통과 | 아직 | 자동 선택(Exa keyless) |
| 2026-11-18 | pr1-v0232-free(v0.23.2, PR1) | 대화 기본 칸 | 13/17 | 29/31(확인 못 함 1 제외) | 통과 | 아직 | 자동 선택 유지. 기준 15 에 2문항 모자람 |
| 2026-11-18 | pr1-v0232-native(v0.23.2, PR1) | 대화 기본 칸 | 0/17 | 0/0 | 통과 | 아직 | 기각, 되돌림 |

출처가 없던 4문항(pr1-v0232-free): 쇼핑 비교 3문항(검색 0번)과 강릉 여행 1문항(검색 1번, 출처 0). 본문 읽기 실패는 0이었다. 다음 수는 추천·비교 질문에서 검색을 빠뜨리는 지침을 고치는 것이다.
## 배포 뒤 확인

확인할 것만 적는다. 실행 방법은 `fos-home-infra` 가 갖는다.

1. 모든 사용자의 기본 에이전트에 `web` 이 켜져 있다. 기존 사용자의 것은 관리자가 에이전트 도구 화면에서 켠다
2. 검색 한 번을 왕복시켜 답의 문장 옆에 링크가, 끝에 「출처」 목록이 붙는다
3. `web` 이 꺼진 에이전트에 시세를 물으면 답 첫머리에 확인하지 못했다는 것과 기준 시점이 있다
4. 플러그인이 붙은 에이전트에서 그 플러그인으로 조회하는 가격을 물으면 답 첫머리에 「확인하지 못했다」 가 붙지 않는다
5. 평가 세트를 두 검색 서비스로 각각 돌려 숫자를 위 표에 적었다(2026-11-18, 자동 선택 유지). 지침을 고친 뒤 다시 돌린다. 평가 실행에서 `web_extract` 의 실패가 0 이다
6. 사용자가 사람 비교 문항을 ChatGPT 와 나란히 보고 결과를 적는다
