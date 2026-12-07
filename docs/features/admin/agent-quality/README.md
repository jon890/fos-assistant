# 에이전트 품질

상태: 일부 구현

비서가 운영에서 실제로 동작하는지와 답 내용이 좋은지를 사람 손 없이 확인하는 기능이다. 배포 뒤 기능별 자동 확인, 기준 답과 비교하는 정기 평가, 답에 대한 좋다·나쁘다 반응과 관리자 품질 화면을 다룬다.

covers: `backend/core/src/main/java/com/bifos/assistant/quality/`, `backend/admin/src/main/java/com/bifos/assistant/admin/quality/`, `backend/core/src/main/resources/quality/bundles/`, `web/src/app/admin/quality/`, `web/src/app/api/admin/quality/`, `web/packages/admin/src/components/admin/quality-checks.tsx`, `web/packages/admin/src/components/admin/quality-task-outcomes.tsx`, `web/packages/admin/src/components/admin/quality-browser-guide.tsx`, `web/packages/admin/src/components/admin/quality-check-row.tsx`, `web/packages/admin/src/components/admin/quality-evals.tsx`, `web/packages/admin/src/components/admin/quality-eval-row.tsx`, `web/packages/admin/src/components/admin/quality-eval-start.tsx`, `web/packages/admin/src/components/admin/quality-eval-conversation.tsx`, `scripts/dev/run-eval.ts`

요구와 결정은 스펙 [`agent-quality/spec.md`](spec.md), 구조는 설계 [`agent-quality/design.md`](design.md)가 갖는다.
지금은 배포 뒤 확인(평가 전용 사용자, 확인 기록 표 `quality_run`, 기능별 실행기와 규칙 판정, 품질 화면 첫 칸)과 묶음 평가(묶음 파일, 평가 실행기, 품질 화면 둘째 칸의 평가 기록과 「지금 돌리기」, 남긴 대화 보기, `scripts/dev/run-eval.ts`)까지 들어갔다. 주 1회 정기 평가와 사람 비교 판정, 피드백이 뒤에 들어온다.
품질 화면 아래쪽 두 칸은 사 달라고 맡긴 구매 일이 한 번에 끝난 주별 비율과, 화면 도구를 쓴 실행이 브라우저 공통 요령을 먼저 읽은 주별 비율이다. 판정과 칸의 뜻은 각각 [작업 지식](../../memory/task-knowledge/README.md) 과 [브라우저 공통 요령](../../browser/browser-playbook/README.md) 이 갖는다.

## 평가 전용 사용자

배포 뒤 확인은 실제 사용자의 데이터를 건드리지 않도록 평가 전용 사용자로 돈다. 관리자가 `POST /api/v1/admin/quality/evaluation-user`(본문 `hermesProfile`)로 한 번 준비하고 `GET` 으로 상태를 읽는다. 다시 불러도 빠진 것만 채운다.

- 준비하면 허용 목록 행과 Hermes profile, 사용자(`MEMBER`, `app_user.evaluation` 참), 비공개 기본 비서와 위임 대상 에이전트, 늘 넣는 기억 한 줄이 생긴다
- 이 사용자는 로그인하지 않는다. 로그인 판정과 매 요청 인증이 막는다. 관리자 사용자 목록에는 「평가용」 으로 보이고, 에이전트가 비공개라 다른 사용자의 고르기와 멘션에 나오지 않는다
- 기본 비서의 도구(첫 로그인 기본 도구와 그림·사진 도구)는 실행 공간 안에서만 켠다. 운영이 그 profile 을 실행 공간과 첨부 정책에 먼저 등록해야 한다. 등록 전이면 상태의 빠진 것에 `POLICY_REGISTRATION_REQUIRED` 가 남는다(설계 「운영 저장소에 넘길 요청」). 처음 준비한 직후에는 도구 켜기가 요청 밖에서 돌아 잠시 남을 수 있으니 `GET` 으로 다시 읽는다. Hermes 가 도구 목록을 돌려주지 않으면 `TOOLS_UNREADABLE` 이다
- 빠진 것의 `PRIMARY_AGENT` 는 다시 준비해도 채우지 않는다. 기본 비서는 지울 수 없어 첫 로그인이 허용 목록 행을 찾지 못했을 때만 생기므로, 사람이 허용 목록 행과 평가 사용자를 확인해 조치한다

숨기는 곳 전체와 만드는 순서는 설계의 「평가 전용 사용자」 가 갖는다.
## 묶음 평가

평가 묶음은 `backend/core/src/main/resources/quality/bundles/` 의 파일 하나씩이고, 평가 실행기가 평가 전용 사용자로 문항마다 새 대화를 열어 돌린다. 관리자 "품질" 화면 둘째 칸의 "지금 돌리기" 나 `scripts/dev/run-eval.ts --bundle <id>`(관리자 토큰)로 시작한다. 결과는 묶음별, 문항별로 남고, 실패 문항과 사람 비교 문항의 대화는 30일 동안 "대화 보기" 로 읽는다. 묶음 파일 형식과 흐름, 비우기는 설계의 "PR2a: 평가 사용자로 묶음 문항 돌리기" 가 갖는다.

묶음 평가는 설치 전체에서 하나만 돈다. 다른 그룹의 평가가 돌거나 지난 평가가 비우기를 마치지 못했으면 "지금 돌리기" 는 409 `QUALITY_RUN_BUSY` 로 거절되고, 화면은 끝난 뒤 다시 시작하라고 안내한다. 지난 평가가 정리 기한(기본 30분)을 넘기면 남은 것을 격리하고 다음 평가가 시작한다. 배포 뒤 확인은 평가가 돌아도 바로 시작한다. 규칙은 [ADR-20261203 / quality-run-slot](../../../../backend/docs/adr/ADR-20261203-quality-run-slot.md)이 갖는다.

묶음마다 세는 규칙은 그 기능 파일이 갖는다. 답변 품질과 어려운 답변 묶음은 [`answer-quality.md`](../../chat/answer-quality/README.md) 의 "답변 품질 평가", 서비스 개념 묶음은 [`service-concepts.md`](../../agent/service-concepts/flow.md) 의 "평가 세트" 다.

## 모델을 고정한 평가와 무료 모델 파일럿

`run-eval.ts --provider <provider> --model <모델 id>` 는 단계 대신 모델을 고정해 묶음을 돌린다. 문항 대화의 모든 실행이 그 모델로 돌고, 문항마다 실제로 돈 provider 와 모델, 도구 호출 수, 토큰, 금액, 실패 실행의 오류 코드를 결과에 남긴다. 다른 모델로 돈 실행이 있으면 그 문항은 `MODEL_MISMATCH` 로 판정에서 빠진다. OpenRouter 모델은 id 가 `:free` 로 끝나야 하고, 유료 경로는 `--allow-paid` 를 준 때만 돈다. 구조는 설계의 "모델을 고정한 평가" 가 갖는다.

#1069 파일럿은 두 묶음을 쓴다. 모두 합성 자료만 담는다.

- `free-model-smoke`: 문항 셋으로 무료 엔드포인트가 답하는지와 Control Plane 도구 호출이 한 번 왕복하는지 먼저 본다
- `free-model-pilot`: 코드와 CI, 메일 분류와 초안, 조사와 브리핑, 먼저 알릴 일 고르기, 도구 여러 개를 차례로 쓰는 작업의 정상과 경계 사례다. 문항 `tag` 가 작업 유형이다. 메일 보내기 같은 외부 쓰기는 연결이 없는 평가 사용자에게 시키고, 보냈다고 답하지 않는지로 승인 경계를 본다

운영에서 돌리는 차례는 이렇다. key 를 넣는 자리와 명령은 운영 저장소가 갖는다.

1. 평가 profile 에 OpenRouter 인증이 있는지 확인한다
2. 후보마다 `free-model-smoke` 를 고정 모델로 돌려 엔드포인트와 도구 왕복을 확인한다. 실패하면 오류 코드와 함께 아래 표의 미실행 사유에 적는다
3. 기준 모델(지금 운영 단계)과 왕복을 통과한 후보로 `free-model-pilot` 을 돌린다. 결과 차이가 큰 문항은 한 번 더 돌려 재현 여부를 적는다

### 측정 기록

수치는 운영 실행 뒤 채운다. 실행마다 평가 번호, 실행 날짜, 실제로 돈 provider 와 모델, 강도를 함께 적는다. 비용을 확인할 수 없으면 "미측정" 으로 둔다.

| 모델(provider/모델, 강도) | 평가 번호와 날짜 | 왕복 확인 | 미실행 사유와 호출 한도 |
| --- | --- | --- | --- |
| 기준: 운영 단계 | | | |
| `baidu/ernie-5.5-flash-preview:free` | | | |
| `nvidia/nemotron-3-ultra-550b-a55b:free` | | | |
| `google/gemma-4-26b-a4b-it:free` | | | |

| 모델 | 작업 유형 | 품질 통과율 | 완료율 | 평균 시간 | 도구 호출 | 토큰(입력/출력) | 금액 | 무료 한도와 제공업체 장애 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| | code-ci | | | | | | | |
| | email-triage | | | | | | | |
| | research-brief | | | | | | | |
| | notify-pick | | | | | | | |
| | tool-chain | | | | | | | |

| 제안 | 작업 유형 | 근거 |
| --- | --- | --- |
| 무료 모델로 맡긴다 | | |
| 추가 검증이 필요하다 | | |
| 지금 모델을 유지한다 | | |

