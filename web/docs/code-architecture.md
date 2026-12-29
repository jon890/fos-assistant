# web 화면의 구조

화면 목록과 화면 틀, 부품을 두는 자리, 화면 전체에 걸리는 규칙을 갖는다.
화면이 보이는 것과 화면 전환, 부르는 순서는 [`docs/features/`](../../docs/features/) 의 기능 파일이 갖는다.

## 디렉터리 배치

- `web/src` 는 Next.js 앱이다. 사용자 화면과 `/admin`, `/api/admin` 의 라우트를 갖는다.
- `@fos/shared` 는 양쪽 화면이 쓰는 UI 부품과 호출 도우미를 갖는다.
- `@fos/admin` 은 관리자 화면과 관리자 전용 호출을 갖는다. 앱의 관리자 라우트에서 불러온다.

Next.js가 두 패키지의 소스를 앱과 함께 컴파일하고 하나의 웹 이미지로 빌드한다.

| 폴더 | 넣는 것 | 넣지 않는 것 |
| --- | --- | --- |
| `src/app/` | 경로와 서버에서 읽는 것 | 화면을 이루는 부품 |
| `src/components/` | 화면을 이루는 부품. 화면마다 폴더를 나눈다 | 관리자 화면의 부품 |
| `src/lib/` | 화면과 라우트가 쓰는 함수와 API 호출 | 화면 부품 |
| `src/themes/` | 테마 팩과 그 생성물 | |
| `src/avatars/` | 비서 아바타 팩과 그 생성물([설계](../../docs/features/chat/assistant-avatars/design.md)) | |
| `packages/shared/` | 양쪽 화면이 쓰는 UI 부품과 호출 도우미 | 한 화면만 쓰는 부품 |
| `packages/admin/` | 관리자 화면과 관리자 전용 호출 | 라우트 |
| `test/` | 웹 테스트. 폴더마다의 구분은 [테스트의 자리](../../docs/code-architecture.md#화면을-검증하는-방법)가 갖는다 | 여러 모듈의 파일을 읽는 테스트 |

## 새 파일을 둘 자리

`app/` 은 경로와 서버에서 읽는 것만 담고, 화면을 이루는 부품은 `components/` 에 둔다.
`components/ui/` 는 어느 화면에도 속하지 않는 조각이고, 그 밖의 파일은 한 화면의 부품이다. `components/account/` 는 「내 프로필」 과 대화 카드가 함께 쓰는 저장한 계좌의 양식과 번호 보기다.

**서버에서 데이터를 읽는 화면 경로는 `loading.tsx` 를 함께 둔다.** 옮기는 동안 보일 뼈대다.
뼈대는 그 화면의 바깥 틀(최대 폭, 제목 자리, 목록이나 표의 줄 높이)을 `page.tsx` 와 같게 둔다.
화면 머리 틀을 쓰는 화면은 같은 틀을 `busy` 로 그려 폭과 제목 자리를 맞추고, 본문은 화면과 상관없이 같은 `ListSkeleton` 을 둔다. 읽는 중의 모양을 화면마다 같게 하려는 것이라 줄 높이는 맞추지 않는다.
`/` 에는 두지 않는다. 로그인 확인 말고는 서버에서 읽는 데이터가 없다.

**`components/ui/` 를 shadcn/ui 에서 복사한 부품으로 채운다.** 근거는
[ADR-023](adr/ADR-023-화면-컴포넌트는-shadcn-ui-를-저장소에-복사해-쓴다.md) 에 있다.
대화상자, 메뉴, 서랍, 알림 풍선을 직접 만들지 않는다.

## 의존 방향

앱의 `@/` 별칭은 먼저 앱을 찾고 이어서 공용 소스를 찾는다. 패키지에서는 상대 경로나 패키지 이름을 쓴다. lint(oxlint)가 사용자 화면과 공용 코드의 관리자 패키지 참조를 막는다.

- `@fos/admin` 은 `@fos/shared` 를 쓰고 반대는 없다([ADR-20261205 / admin-module-split](../../docs/adr/ADR-20261205-admin-module-split.md)).
- import 를 적는 법과 예외는 [rule-59](../../docs/code-rules/rule-59.md) 가 갖는다.

## 이름 규칙

- 서버 라우트는 Next.js 의 `route.ts`, 화면은 `page.tsx`, 옮기는 동안의 뼈대는 `loading.tsx` 다.
- 브라우저 테스트는 `*.spec.ts`, 나머지 테스트는 `*.test.ts` 다.
- 화면에 보이는 이름은 아래 「화면 문구와 제품 용어」 를 따른다.

## 화면 목록

아래가 화면이고, 나머지는 이 화면들을 이루는 부품이다.

| 경로 | 화면 |
| --- | --- |
| `/` | 기본 대화를 열어 `/chat/{id}` 로 넘긴다. 기본 비서가 없으면 그 자리에서 안내와 잠긴 입력창. 알림이 붙인 `?todo=open`, `?handoff=<대화 번호 또는 open>` 과 보드의 `?retry=<승인 공개 번호>` 는 넘길 주소에 옮긴다 |
| `/settings` | 「설정」. 오른쪽 위의 이름 단추로 연다. 두 폭 모두 묶음 목록만 보인다. 아래 「설정 틀」 |
| `/settings/notifications` | 설정의 "알림". 이 기기에서 웹 푸시를 받을지와 내 기기 목록, 조용한 시간([`docs/features/proactive/attention/flow.md`](../../docs/features/proactive/attention/flow.md) 의 "웹 푸시") |
| `/settings/briefing` | 설정의 "아침 브리핑". 켜짐과 시각(한국 시간)을 바꾼다([`docs/features/proactive/proactive/flow.md`](../../docs/features/proactive/proactive/flow.md) 의 "아침 브리핑") |
| `/settings/appearance` | 설정의 "화면 모양". 테마 팩, 비서 모습(고를 팩이 둘 이상일 때), 화면 밝기, 투명도 줄이기를 고르고 저장 단추 없이 바로 바뀐다([`docs/features/platform/ui-redesign/spec.md`](../../docs/features/platform/ui-redesign/spec.md) 의 REQ3, REQ4) |
| `/settings/profile` | 설정의 "내 프로필". 사용자 프로필의 다섯 칸을 칸마다 저장하고 비우며, 기억에서 가져온 확인 전 칸을 확인한다. `?confirm=<칸 키>` 는 기억 화면 표시에서 온 주소이고 그 칸으로 스크롤해 강조한다([`docs/features/memory/user-profile/design.md`](../../docs/features/memory/user-profile/design.md) 의 "화면(PR3)"). 아래에 본인 정보 카드와 저장한 계좌 카드([`docs/features/memory/account-numbers/design.md`](../../docs/features/memory/account-numbers/design.md) 의 "API 와 화면")가 있다 |
| `/n/{id}` | 푸시를 누르면 여는 주소. 알림을 읽음으로 바꾸고 그 알림이 가리키는 곳으로 넘긴다. 화면을 그리지 않는다 |
| `/now` | 전의 "지금 볼 것" 주소. `/` 로 넘긴다([`docs/features/proactive/attention/flow.md`](../../docs/features/proactive/attention/flow.md) 의 "주소와 화면") |
| `/chat/{id}` | 대화 하나. `{id}` 는 대화의 공개 식별자 |
| `/c/{번호}` | 옛 주소. 주인이면 `/chat/{id}` 로, 없거나 남의 대화면 `/` 로 넘긴다. 그 밖의 실패는 오류 화면이다 |
| `/signin` | 로그인 |
| `/privacy` | 데이터 보관 안내. 로그인 없이 열리며 로그인 화면에서 안내 링크로 간다. [`docs/privacy.md`](../../docs/privacy.md)의 대화 보관·암호화 한계·모델 제공사 전달·삭제와 연결 해제 안내를 다섯 절로 요약한다. 공개 화면 틀을 쓰며 로그인 없는 렌더는 Control Plane을 부르지 않는다. 로그인한 사용자가 열면 설정 틀 안에 보이고 로그인 안내와 「로그인 화면으로」 를 그리지 않는다 |
| `/memory` | "보관함" 곳의 "기억" 탭. 에이전트가 남긴 기억의 검토와 고치기, 개인 문서. 구성은 [`docs/features/memory/memory/README.md`](../../docs/features/memory/memory/README.md) |
| `/new` | 전의 새 대화 주소. `/` 로 넘긴다 |
| `/todo` | "할 일" 곳. "진행 상황" 과 "추천" 두 탭이고 고른 탭은 주소 질의 `tab=recommend` 로 남는다(없거나 모르는 값이면 "진행 상황"). "추천" 은 비서의 제안과 지금 맡길 수 있는 템플릿 카드, 누르면 단계를 보이는 상세 창이다([`docs/features/agent/task-catalog/`](../../docs/features/agent/task-catalog/README.md)). "진행 상황" 은 대기, 진행 중, 완료 세 열의 작업 보드(1024px 미만은 위에서 아래로)이고 탭 이름 옆에 대기 열의 수를 보인다. 사람을 기다리며 멈춘 비서의 일 카드는 "이어 하기" 를 보인다. 대기와 진행 중은 `/api/work-tree`, 완료는 `/api/finished-work` 를 읽는다([`docs/features/agent/work-tree/flow.md`](../../docs/features/agent/work-tree/flow.md)). 실행하지 못한 승인의 "다시 시도" 는 `/?retry=<승인 공개 번호>` 로 기본 대화에 들어가 대화 화면이 한 번 보낸다. 카드와 완료 줄의 "대화에서 보기" 는 `/chat/{id}?at=<실행 번호>&card=<카드 열쇠>`(질문 메시지 아래 카드면 `atMessage=<메시지 번호>`)로 가고 대화 화면이 한 번 읽고 지운다([`docs/features/chat/todo-screen/README.md`](../../docs/features/chat/todo-screen/README.md)) |
| `/settings/history` | 지난 대화의 옛 주소다. `/settings` 로 넘긴다 |
| `/executions/{id}` | 실행 하나의 도구와 하위 에이전트 실행 트리 |
| `/agents` | "연결" 곳의 화면. 내가 쓸 수 있는 에이전트 목록과 「새 에이전트」. 같은 목록이 `/connections` 맨 아래의 "함께 일하는 비서" 묶음에도 있다. `?new=1` 이면 「새 에이전트」 창이 열린 채로 보이고, 뒤로 가기나 새로 고침에 다시 열리지 않게 주소에서 `new=1` 을 지운다 |
| `/agents/{code}` | 에이전트 하나의 설정. 성격, 도구, 스킬, 먼저 살펴보기와 매일 깨우기. 주인과 `ADMIN` 에게 지우기 |
| `/agents/{code}/skills/new` | 새 스킬. 주인과 `ADMIN` |
| `/agents/{code}/skills/{name}` | 올린 스킬 편집. 주인과 `ADMIN` |
| `/connections` | "연결" 곳의 "외부 서비스 연결". 플러그인 카드와 저장한 로그인을 한 목록으로 보고 끊는다. 위의 "전체", "연결함", "연결 안 함" 필터는 주소의 `filter` 에 남고, "연결하기" 는 대화로 간다([`docs/features/connectors/chat-service-connection/design.md`](../../docs/features/connectors/chat-service-connection/design.md) 의 "PR3 연결 관리 화면"). [`docs/features/connectors/connector/flow.md`](../../docs/features/connectors/connector/flow.md) 의 "연결 뒤 붙이기" 를 따른다. 카드마다 아이콘, 이름, 연결 상태, 설명, 링크, 도구 수와 위험도별 수, 붙인 에이전트 수를 보인다([ADR-20261008 / connector-card](../../connectors/docs/adr/ADR-20261008-connector-card.md)) 맨 아래 "브라우저" 칸(`#browser`)에 "에이전트가 이 브라우저를 쓰게 하기" 스위치와 "모든 사이트에서 로그아웃" 만 둔다. 없앤 `/browser` 는 이 칸으로 보낸다([`docs/features/browser/handoff-screen/spec.md`](../../docs/features/browser/handoff-screen/spec.md) REQ9, REQ10) |
| `/connections/{id}` | 플러그인 하나의 외부 서비스 연결 화면. 머리에 아이콘, 이름, 설명, 링크를 보이고, 계정을 연결하고, 이 연결을 붙인 에이전트를 보인다 |
| `/connections/oauth/callback` | 단추 연결의 서비스 화면에서 돌아오는 주소. 결과를 그 연결 화면으로 넘긴다([`docs/features/connectors/connector-oauth/design.md`](../../docs/features/connectors/connector-oauth/design.md) 의 「웹 화면」) |
| `/connections/accountbook` | 옛 주소. `/connections/{id}` 로 넘긴다 |
| `/files` | 파일 공간. "내 파일" 목록을 먼저 보이고 "에이전트 작업 폴더" 는 링크로 들어간다. 옛 실행 공간 주소(`?path=`, `?file=`)는 `/files/workspace` 의 같은 자리로 넘긴다. 메뉴의 "보관함" 이 여는 화면이다. [`docs/features/agent/workspace/flow.md`](../../docs/features/agent/workspace/flow.md) 의 "파일 공간" |
| `/files/workspace` | 에이전트 작업 폴더. 내 에이전트들이 함께 쓰는 실행 공간의 목록, 미리보기, 내려받기, 지우기. `?path=` 는 연 디렉터리이고 `?file=` 은 미리 보는 파일이다 |
| `/tasks` | 할 일 화면을 "예약 작업" 묶음 자리에서 연다. 묶음에 내 예약 작업 목록과 "새 작업" 이 있다([`docs/features/proactive/schedule/flow.md`](../../docs/features/proactive/schedule/flow.md) 의 "화면(예약 작업)") |
| `/tasks/new` | 예약 작업 만들기 |
| `/tasks/{id}` | 예약 작업 하나. 고치기, 멈추기와 다시 켜기, 지우기, 최근 실행 |
| `/notifications` | 지난 알림. 기본 대화의 이름 옆 종 단추와 갈 곳 없는 푸시가 연다([`docs/features/chat/notifications/README.md`](../../docs/features/chat/notifications/README.md)) |
| `/admin` | 관리자 영역의 첫 화면(요약). 전체의 최근 7일 실패와 이번 달 사용량 카드 둘. 카드마다 따로 읽는다([`docs/features/admin/admin-area/README.md`](../../docs/features/admin/admin-area/README.md)). 평가 전용 사용자는 두 카드의 합계에서 빠지고 사용량 카드에 「평가」 한 줄로 따로 보인다 |
| `/admin/quality` | 품질의 "막힌 곳" 탭. 맨 위에 도는 중인 평가의 묶음, 문항, 차례를 5초마다 읽어 보이고, 끝나면 그 평가로 가는 결과 줄로 바뀐다. 그 아래에 고른 기간(7, 14, 30, 90일)에 계속 막히는 문항을 맨 위에 보이고, 합계(통과율, 시간, 비용, 토큰), 막힌 까닭, 모델 표를 잇는다. 세는 일과 까닭 나누기는 서버가 하고 화면은 말만 붙인다([`docs/features/admin/admin-eval-service/design.md`](../../docs/features/admin/admin-eval-service/design.md)) |
| `/admin/quality/runs` | 품질의 "실행 기록" 탭. 위 칸은 평가 기록이다. 시각, 고른 묶음, 모델 단계, 결과, 걸린 시간을 한 줄로 보이고, 누르면 평가 하나의 화면으로 간다. "지금 돌리기" 는 묶음과 모델 단계를 고르는 작은 창이고, 도는 평가가 있으면 막힌다. 아래 칸은 시나리오다. 목록에서 시나리오 하나를 골라 "시나리오 시작" 으로 돌리고, 실행을 최근 순으로 보인다. 펼치면 단계마다 상태와 까닭, 기대와 관측 요약을 보이고 남긴 대화로 잇는다. 제품 실패("실패")와 서버 재시작으로 끊긴 실행("끊김"), 판정이나 실행기 오류("실행 오류")를 나눠 보인다([`docs/features/admin/scenario-checks/README.md`](../../docs/features/admin/scenario-checks/README.md)). 평가 사용자가 없거나 덜 준비됐으면 "평가 사용자 준비" 칸을 보인다([`docs/features/admin/agent-quality/design.md`](../../docs/features/admin/agent-quality/design.md)) |
| `/admin/quality/runs/{publicId}` | 평가 하나. 문항마다 까닭, 멈춘 차례와 하던 일, 지난번 결과와의 차이를 보이고, 펼치면 차례와 모델마다 쓴 양을 보인다. 채점 모델은 따로 나눈다. 도는 동안 5초마다 다시 읽는다. 남긴 대화(`/admin/quality/conversations/{publicId}`, 읽기 전용)와 실행 트리(`/admin/quality/executions/{id}`)로 잇는다. 차례를 저장하기 전의 옛 평가는 기록이 없다고 적는다 |
| `/admin/quality/questions` | 품질의 "문항" 탭. 묶음을 고르면 문항과 마지막 결과를 보인다. 문항을 누르면 문항 하나의 화면으로 간다 |
| `/admin/quality/questions/{bundle}/{question}` | 문항 하나. 마지막 결과(또는 `?run=` 으로 고른 평가의 결과)의 차례와 비용, 문항의 글과 기대, 최근 90일 결과 |
| `/admin/quality/deploy-checks` | 품질의 "배포 뒤 확인" 탭. 시각, 계기, 결과, 걸린 시간을 한 줄로, 펼치면 기능별 결과와 까닭을 보인다. 실패 기능은 남겨 둔 평가 대화의 실행 트리(`/admin/quality/deploy-checks/executions/{id}`)로 잇는다. "확인 시작", "다시 확인", 확인에 쓰는 모델 |
| `/admin/quality/operations` | 품질의 "운영 지표" 탭. 맡긴 일이 한 번에 끝난 비율, 공통 요령을 먼저 읽은 비율, 서버가 막은 플러그인 도구, 서버가 막은 화면 도구 |
| `/admin/people` | 사용자 관리. 사람마다 오늘 쓴 금액과 하루 한도, 한도 변경([`docs/features/admin/usage-daily-quota/README.md`](../../docs/features/admin/usage-daily-quota/README.md)) |
| `/admin/agents` | 모든 사람의 에이전트와 운영 profile 등록 |
| `/admin/agents/{code}` | 에이전트 하나의 관리. 일반 상세의 절에 「모델」, 「관리」 절이 더해진다 |
| `/admin/models` | 전체 모델 설정과 모델 숨김. 개인 구독 범주에는 목록에 없는 모델을 이름으로 추가하는 칸이 있다([`docs/features/admin/claude-model-list/README.md`](../../docs/features/admin/claude-model-list/README.md)) |
| `/admin/tools` | 모든 에이전트의 화면에 보일 도구와 도구마다 켜진 에이전트 수 |
| `/admin/instructions` | 공통 지침의 절 목록. 절마다 넣는 실행, 상태(기본값, 고침, 기본값이 바뀜), 마지막으로 고친 사람과 때, 글자 수. "전체 미리보기" 창이 실행 종류별 전체 글과 글자 수를 보인다. 읽지 못한 줄이 있으면 목록 대신 그 안내([`docs/features/admin/shared-instructions/README.md`](../../docs/features/admin/shared-instructions/README.md)) |
| `/admin/instructions/{key}` | 공통 지침 절 하나. 경고, 편집 영역과 글자 수, 저장과 기본값으로 되돌리기, 충돌 때 쓰던 글과의 비교, 기본값이 바뀐 절의 비교와 두 단추, 이력의 줄 단위 비교와 되돌리기, 짝 품질 묶음의 평가 시작 |
| `/admin/usage` | 금액, 모델, 토큰이 보이는 사용량 |
| `/admin/executions/{id}` | 실제 모델과 토큰, 금액, 시각 구간, 오류 코드, 도구 원본, 실은 문맥 항목의 참조가 보이는 실행 하나. 참조의 뜻은 [`docs/features/memory/memory/flow.md`](../../docs/features/memory/memory/flow.md) 의 "로그와 저장" 이 갖는다 |
| `/admin/connections` | 자동 반영이 실패했거나 24시간 넘게 남은 바인딩의 "다시 확인"([`docs/features/connectors/connector/flow.md`](../../docs/features/connectors/connector/flow.md)) |
| `/admin/browsers` | 모든 사용자 브라우저의 사용자 이름, 상태, 마지막 사용 시각, 오류 코드와 끄기, 지우기 |
| `/admin/secrets` | 서버 비밀값. 웹 푸시 VAPID 키의 입력됨 여부, 공개 키, 마지막으로 바꾼 사람과 시각, 새로 만들기와 지우기. 값이 있을 때 바꾸거나 지우면 기기 해제 확인 창을 거친다. KEK 가 없으면 단추를 끄고 안내한다. 단추 연결의 OAuth 앱 줄과 서명 비밀 줄도 둔다. 원문은 그리지 않는다([`docs/features/platform/secret-store/README.md`](../../docs/features/platform/secret-store/README.md), [`docs/features/connectors/connector-oauth/design.md`](../../docs/features/connectors/connector-oauth/design.md)) |
| `/admin/workspaces` | 실행 공간마다 주인, 용량, 항목 수와 일부만 셌는지. 주인은 사용자 이름이거나 「에이전트 · <이름>」 이고 이름이 없으면 「알 수 없음」 이다. 일부만 센 공간에 「일부만 셈」 배지. 루트가 없으면 「파일 공간을 쓸 수 없어요」, 공간이 없으면 「아직 실행 공간이 없어요」, 실패는 「불러오지 못했어요」 와 다시 읽기. 관리자 영역이지만 오류 코드와 파일 이름은 그리지 않는다 |

`/admin` 아래는 `ADMIN` 만 연다.

## 화면 틀

네 곳(대화, 할 일, 보관함, 연결)의 메뉴와 설정을 여는 이름 단추가 화면 위에 떠 있다. 메뉴는 휴대폰(`md` 미만)에서 화면 아래, 넓은 화면에서 위쪽 가운데이고 이름 단추는 두 폭 모두 오른쪽 위다([화면 테마 스펙](../../docs/features/platform/ui-redesign/spec.md) 의 REQ7, REQ8. 곳과 순서는 [`docs/features/chat/single-chat-ui/spec.md`](../../docs/features/chat/single-chat-ui/spec.md) 의 REQ3, DECISION4, DECISION34, [`docs/features/chat/todo-screen/spec.md`](../../docs/features/chat/todo-screen/spec.md) 의 REQ1, DECISION3, [`docs/features/agent/task-catalog/spec.md`](../../docs/features/agent/task-catalog/spec.md) 의 REQ26, DECISION38 이 정했다). 옛 `/use-cases` 는 다른 모르는 주소와 같은 찾을 수 없는 화면이다.
대화는 화면 전체를 쓰고 그 안에서 메시지 영역만 스크롤한다. 입력창은 메시지가 없는 대화에서도 늘 아래(휴대폰은 메뉴 바로 위)에 떠 있다.
메뉴와 입력창은 레이아웃 흐름 밖에 떠서 본문을 밀어내지 않는다. 가리는 만큼은 본문이 안쪽 여백으로 비운다.

- 메뉴의 자리는 `globals.css` 의 `--menu-top`(넓은 화면)과 `--menu-bottom`(휴대폰)이다. 새 화면이 자기 스크롤 상자를 두면 이 값을 여백에 더한다.
- 입력창의 높이는 글의 줄 수와 사진, 안내에 따라 바뀐다. `chat/use-composer-inset.ts` 가 재서 대화 열의 `--composer-inset` 에 두고 메시지 목록이 그만큼 아래를 비운다.
- 메뉴와 입력창, 비서 이름표, 이름 단추, 창(`Dialog`, `AlertDialog`, `Sheet`)은 유리 클래스(`.glass`)로 그린다. 한 화면의 유리 수의 상한은 [기술 설계](../../docs/features/platform/ui-redesign/design.md) 의 "흐림의 상한과 측정" 이 갖는다.

```
넓은 화면
┌─ 대화 ──────────────────────────────────┬─ 옆 패널 ─┐
│ (얼굴)     (대화│할 일│보관함│연결)  (이름) │ 작업 과정, │
│ 비서 이름          ↑ 떠 있는 메뉴          │ 결과물    │
│ 검색하고 있어요 날씨                       │           │
│                                         │           │
│          메시지                          │ (열었을 때)│
│       (＋ 입력창               ■ / ↑)     │           │
└─────────────────────────────────────────┴───────────┘

휴대폰
┌────────────────────────────┐
│        (얼굴)          (이) │  ← 기본 대화는 위 막대가 없다. 대화가 맨 위까지 올라가고
│       비서 이름             │     위쪽만 옅게 흐린 위에 비서 묶음과 이름 단추가 떠 있다
│     확인할 일 1건           │
│ 메시지                      │
│ (＋ 입력창            ■ / ↑) │  ← 떠 있는 입력창. 메시지가 뒤로 지나간다
│ (대화│할 일•│보관함│연결)     │  ← 떠 있는 메뉴. 골라진 곳은 알약 바탕, • 은 할 일 점
└────────────────────────────┘
```

네 곳과 순서는 `components/shell/places.tsx` 의 배열 하나가 갖고, 메뉴도 두 폭이 같은 부품 하나(`PlaceNav`)다.
"할 일" 곳은 사용자의 열린 할 일이 하나라도 있으면 아이콘 옆에 점을 붙이고 이름에도 "볼 것이 있어요" 를 알린다. 화면 틀의 `TodoDotProvider`(`components/shell/todo-dot.tsx`)가 `GET /api/follow-ups` 와 할 일 변경 사건(`ATTENTION_CHANGED_EVENT`), 기본 대화와 "할 일" 화면이 읽은 목록으로 정한다. 넓이는 CSS 로만 나눈다. 메뉴의 이름은 "주요 화면" 이다.
골라진 곳만 옅은 주색(`primary-soft`) 알약 바탕에 본문 글자색이다. 두 폭 모두 링크 전체가 알약이다. 아이콘과 이름을 함께 두고 높이는 44px 이상이다([따뜻한 동반자](../../docs/features/chat/warm-companion/README.md) 스펙 REQ11).

| 곳 | 주소 | 골라진 것으로 보는 주소 |
| --- | --- | --- |
| 대화 | `/` | `/`, `/chat/` 아래의 기본 대화. 대화 화면이 목적을 알리기 전에는 「대화」 로 본다 |
| 할 일 | `/todo` | `/tasks` 와 그 아래, `/settings/work-log` |
| 보관함 | `/files` | `/files` 와 `/memory` 아래. 본문 위의 탭(`components/shell/archive-tabs.tsx`)으로 파일과 기억을 오간다 |
| 연결 | `/connections` | `/connections` 와 `/agents` 아래 |

설정과 실행 상세, 알림 화면에서는 고른 곳이 없다. 설정에서는 이름 단추가 골라진다. 이름 단추(`components/shell/settings-button.tsx`)는 휴대폰에서 사람 아이콘만, 넓은 화면에서 이름을 보인다.

판정은 `components/shell/place-of.ts` 가 한다. 기본 대화에서 「대화」 를 다시 누르면 옮기지 않고 메시지를 맨 아래로 내린다(spec DECISION20). `/` 로 옮기면 서버가 같은 대화로 다시 넘겨 화면을 새로 읽기 때문이다.

| 너비 | 네 곳 | 작업 과정 패널 |
| --- | --- | --- |
| `lg` 이상 | 위쪽 가운데 | 대화 오른쪽에 붙는다. 머리는 메뉴 자리만큼 내려 메뉴가 가리지 않는다 |
| `md` 이상 `lg` 미만 | 위쪽 가운데 | 대화 위에 겹친다 |
| `md` 미만 | 화면 아래 | 화면 전체를 덮는다. 덮는 동안 메뉴를 숨긴다 |

위 표는 일반 화면의 것이다.

**메뉴를 숨기는 곳.** 작업 과정이나 결과물 패널의 시트가 휴대폰 화면을 덮는 동안, 카드 자리의 원격 화면(넘기기, 브라우저 카드, 로그인 카드)이 1024px 미만에서 전체 화면으로 덮는 동안 숨긴다(spec DECISION19 개정). 주소로 숨기는 곳은 없다. 시트는 `globals.css` 의 `body:has([data-slot="sheet-content"])` 규칙이, 원격 화면은 그 상자의 `data-card-screen` 표시와 `body:has([data-card-screen])` 규칙이 갖는다. 대화 옆 할 일 패널은 없다([할 일 화면 규칙](../../docs/features/chat/todo-screen/README.md#정한-규칙)).

**키보드가 올라온 동안.** 글 칸에 초점이 있고 보이는 화면(`visualViewport`)이 창보다 120px 넘게 줄었으면 body 를 보이는 화면의 높이와 위치에 고정한다. 아이폰 Safari 는 키보드가 올라와도 창이 줄지 않아, 이렇게 해야 메뉴가 키보드 바로 위에, 입력창이 그 위에 온다. 창이 함께 주는 안드로이드 Chrome 은 조건이 맞지 않아 `interactive-widget=resizes-content` 로 같은 배치가 된다. 판정과 값은 `use-keyboard-viewport.ts`, 고정은 `globals.css` 의 `html[data-keyboard="open"]` 규칙이 갖는다.

**좁은 화면 위 막대는 서랍 단추와 "새 대화" 가 없다.** 제목은 화면이 정한 이름이고 없으면 앱 이름이다. 막대는 56px 한 줄이다. 기본 대화에서 위 막대 대신 떠 있는 비서 묶음은 [화면에서 잘 보이는 비서](../../docs/features/chat/assistant-presence/README.md) 의 "지금 동작" 이, 지은 이름을 제목에 쓰는 규칙은 [따뜻한 동반자](../../docs/features/chat/warm-companion/README.md) 가 갖는다. 대화 머리 줄은 휴대폰에서 숨긴다. 위 막대의 자리는 화면 틀이 갖고 대화 화면이 그 자리에 그린다(`chat-chrome.tsx`).

**항목마다 아이콘을 글자 앞이나 위에 둔다.** 아이콘은 `lucide-react` 에서 고르고 낭독기에서는 숨긴다. 이름은 글자가 읽는다.

| 항목 | 아이콘 |
| --- | --- |
| 대화 | `MessageSquare`. 설정 틀의 「대화로」 와 같다 |
| 연결 | `Plug`. 플러그인 아이콘이 없는 서비스의 카드도 같다 |
| 보관함 | `Archive` |
| 할 일 | `ListTodo` |

사이드바, 서랍, 대화 목록, 대화 검색, 새 대화 단축키, 이름을 누르면 펼쳐지는 메뉴는 없다.

### 관리자 입구

설정 「계정」 묶음의 「관리자 화면」 은 `ADMIN` 에게만 보이는 줄이고 `/admin` 으로 간다.
**일반 화면에서 관리자 영역으로 가는 입구는 이것 하나다.** 다른 자리에 관리 화면 링크를 따로 두지 않는다.

**역할을 읽지 못했으면 입구를 말없이 빼지 않는다.**
레이아웃이 `/api/v1/me` 를 읽지 못하면 역할을 알 수 없다. 그때 `MEMBER` 로 치면 관리자의 입구가 까닭 없이 사라진다.
화면 틀이 브라우저에서 `/api/me` 를 한 번 다시 읽고, 그래도 못 읽으면 「계정」 묶음에 「계정 정보를 읽지 못했어요」 와 「다시 읽기」 단추를 보인다.
읽지 못한 동안 「관리자 화면」 과 관리자 전용 표시는 그리지 않는다. 로그아웃할 길은 남는다.

### 설정 틀

`/settings` 와 그 아래, 로그인한 `/privacy` 는 설정 틀을 쓴다. `/settings/work-log` 는 "할 일" 곳의 화면이라 설정 틀 밖이다. 설정 틀은 떠 있는 메뉴 뒤에서 화면 전체를 쓰고, 넓은 화면은 머리가, 휴대폰은 목록과 본문이 메뉴 자리를 비운다.
어느 경로가 드는지와 묶음 목록은 `web/src/components/shell/settings-area.ts` 가 갖는다. 묶음 목록 맨 아래의 「계정」 묶음(이름, `ADMIN` 만 「관리자 화면」, 「로그아웃」)은 주소가 없는 줄이라 `settings-account.tsx` 가 목록 안에서 바로 동작하게 그린다.

- 머리에 「설정」 과 「대화로」 를 둔다. 「대화로」 는 휴대폰에서 이름 단추 왼쪽, 넓은 화면에서 제목 옆이다. 「대화로」 는 관리자 틀의 「사용 화면으로 돌아가기」 와 같이 늘 `/` 로 간다. 대화가 하나라 마지막 대화를 기억할 까닭이 없다.
- `/settings` 는 두 폭 모두 묶음 목록만 보이고 고른 줄이 없다. 그 아래 주소(`/settings/notifications`)는 자기 줄이 골라지고, 넓은 화면은 왼쪽에 묶음 목록, 오른쪽에 본문을 둔다. 실행 하나의 화면은 설정 틀 밖에서 보인다.
- 좁은 화면은 다른 주소에서 본문만 보이고 머리 왼쪽의 뒤로 가기가 목록으로 돌아간다. 넓이는 CSS 로만 나눈다. 목록만 보일 때는 화면 바탕의 물결이 보이고 묶음마다 카드 면에 둔다. 넓은 화면의 왼쪽 목록은 낮은 면(`muted`)이다.
- 대화 목록과 알림 구독은 끄지 않는다. 「대화로」 로 돌아갈 때 다시 읽지 않는다.
- 설정 화면의 카드 면과 단추 크기는 `web/src/components/settings/settings-style.ts` 하나가 갖는다. 단추는 넓은 화면(768px 이상)에서 팩의 높이보다 0.5rem 낮고, 그보다 좁으면 팩의 높이다.
- 묶음 목록이 왼쪽에 더 있어 "연결", "할 일" 곳의 화면과는 제목의 왼쪽 끝이 다르다. 본문 폭은 같다.

### 화면 머리 틀과 세 안내

메뉴와 그 안에서 여는 화면은 `components/ui/page-frame.tsx` 의 `PageFrame` 하나로 감싼다. 대상 화면과 문구는 [`docs/features/chat/app-shell/design.md`](../../docs/features/chat/app-shell/design.md) 의 「같은 머리 틀」 이 갖는다.

- **화면이 폭 클래스와 `h1` 을 따로 갖지 않는다.** `PageFrame` 이 바깥 폭, 뒤로 가기(상세 화면), 제목과 한 줄 설명, 오른쪽 주 단추, 본문 자리를 그린다. 폭을 고르는 prop 은 없다. 화면마다 폭을 고르면 화면을 옮길 때 내용이 좌우로 튄다.
- 목록 화면의 제목과 설명은 `lib/page-head.ts` 가 갖고 page 와 `loading.tsx` 가 같은 값을 읽는다.
- `loading.tsx` 는 `PageFrame` 을 `busy` 로 그린다. 머리는 실제 글자이고 본문에 뼈대를 둔다. 이름을 아직 모르는 상세 화면만 제목 자리에 뼈대를 둔다.
- 에이전트 상세의 절 부품은 폭을 갖지 않는다. `AgentDetailBody` 가 일반 화면은 `PageFrame` 으로, 관리자 영역은 그 영역의 폭으로 감싼다.

화면의 목록이 비었을 때, 불러오지 못했을 때, 읽는 중일 때는 아래 부품을 쓴다.

| 상태 | 부품 |
| --- | --- |
| 빈 목록 | `components/ui/empty-state.tsx` 의 `EmptyState` |
| 불러오기 실패 | `components/ui/page-state.tsx` 의 `LoadFailure`. 한 줄과 「다시 읽기」 다. 브라우저가 읽는 화면은 다시 읽는 함수를 `onRetry` 로 넘기고, 서버가 읽는 화면은 넘기지 않아 문서를 새로 연다 |
| 읽는 중 | 같은 파일의 `ListSkeleton` |

화면 안쪽의 작은 목록(에이전트 상세의 절, 기억의 필터 결과, 작업 폴더 탐색기)은 대상이 아니다.

### 관리자 영역의 틀

`/admin` 아래의 화면은 메뉴를 그리지 않고 자기 틀을 쓴다. 대화 목록도 읽지 않는다.

```
넓은 화면
┌──────────────────────────────────────────────────────┐
│ [관리자]                    ← 사용 화면으로 돌아가기   │
├───────────┬──────────────────────────────────────────┤
│ 메뉴       │ 탭 (비서, 사용자와 자원)                   │
│ (세로 목록) │   고른 메뉴의 화면                        │
│           │                                          │
└───────────┴──────────────────────────────────────────┘

좁은 화면
┌────────────────────────────┐
│ ☰ [관리자]   ← 사용 화면으로 │  ← ☰ 가 같은 메뉴를 왼쪽 서랍으로 연다
├────────────────────────────┤
│ 탭 (비서, 사용자와 자원)      │
│ 고른 메뉴의 화면             │
└────────────────────────────┘
```

메뉴는 "요약", "품질", "비용", "비서", "사용자와 자원" 다섯 줄이다. "품질" 과 "비서", "사용자와 자원" 은 본문 맨 위에 탭이 있고, 탭마다 자기 주소를 그대로 연다. 탭은 화면 전환 밖에 그려 옮겨도 움직이지 않고, 좁은 폭에서는 줄을 바꾼다. 줄과 탭의 순서는 [`docs/features/platform/users/flow.md`](../../docs/features/platform/users/flow.md) "관리자 영역" 의 표와 같고, 목록은 `components/shell/admin-shell.tsx` 가 갖는다.
「요약」 줄은 `/admin` 과 주소가 같을 때만 골라진다. 좁은 화면의 서랍은 줄을 고르거나 바깥을 누르거나 `Esc` 로 닫힌다. 닫히면 초점이 여는 단추로 돌아온다.

머리의 「관리자」 는 배지다. 색과 부품은 일반 화면과 같은 토큰을 쓴다.
관리자 메뉴도 줄마다 아이콘을 둔다. 요약 `LayoutDashboard`, 품질 `ShieldCheck`, 비용 `Receipt`, 비서 `Bot`, 사용자와 자원 `Users` 다. 탭에는 아이콘을 두지 않는다.
머리에 특정 그룹을 뜻하는 이름을 적지 않는다.

**「사용 화면으로 돌아가기」 는 기본 대화(`/`)로 간다.**

`MEMBER` 역할 사용자가 `/admin` 아래의 주소를 열면 `/` 로 넘긴다. 역할을 읽지 못했으면 넘기지 않고 읽지 못했다는 안내를 보인다.
화면 목록과 일반 화면에서 옮겨 온 것은 [`docs/features/platform/users/flow.md`](../../docs/features/platform/users/flow.md) 의 "관리자 영역" 절이 갖는다.

**입력창은 대화가 바뀔 때만 새로 만든다.**
입력창이 올린 사진을 갖고 있고, 없어질 때 보내지 않은 사진을 서버에서 지운다.
대화 식별자가 생겼다고 새로 만들면 방금 올린 사진이 사라진다.
배치를 옮길 때도 같은 입력창 하나를 그대로 두고 자리만 바꾼다. 시작 화면의 가운데에서 아래로 내려갈 때가 그렇다.

## 서버 액션 요청 거르기

`src/proxy.ts` 는 서버 액션 헤더(`Next-Action`)가 있는 요청에서만 돈다. 값이 Next 가 만드는 ID 모양(42자 소문자 16진수)이 아닌 POST 를 400 으로 돌려보내 Next 의 에러 로그와 운영 알림을 막는다. Next 버전을 올리면 그 파일에 적은 Next 소스에서 ID 모양이 그대로인지 확인한다.

## 색과 간격은 테마 토큰이 소유한다

색과 간격을 인라인 스타일로 적지 않고 토큰과 Tailwind 클래스로 쓴다.
규칙의 까닭과 예외는 [rule-56](../../docs/code-rules/rule-56.md)이 갖는다.

| 자리 | 갖는 것 |
| --- | --- |
| `src/themes/packs/` | 테마 팩 파일. 팩마다 두 밝기의 색과 그림자, 유리, 글자 크기, 모서리, 기본 단추와 입력칸의 높이 |
| `src/themes/generated/` | 생성기가 팩 파일에서 만든 CSS 변수와 팩 목록. 커밋하지 않는다 |

레이아웃이 내 정보의 팩과 쿠키를 읽어 `<html>` 에 `data-theme-pack` 과 `data-transparency` 를 붙이고, 사용자가 고르면 `AppearanceProvider` 가 바로 바꾼다. 팩은 `/api/appearance/` 의 라우트가 계정에 저장한 뒤 쿠키에도 쓰고, 투명도는 쿠키에만 쓴다. 쿠키가 계정과 다르면 화면이 뜬 뒤 한 번 맞춘다. 밝기는 `dark` 클래스가 정한다. 속성은 레이아웃과 `AppearanceProvider`, "화면 모양" 의 미리보기만 쓴다. 다른 화면 코드는 팩의 이름과 속성을 쓰지 않는다.
개발 서버를 띄운 채 팩을 고쳤으면 `pnpm theme-packs` 로 다시 만든다. 근거는 [ADR-20261224 / theme-packs](adr/ADR-20261224-theme-packs.md) 가 갖는다.

토큰 이름은 shadcn 의 이름 체계를 쓴다. 근거는 [ADR-023](adr/ADR-023-화면-컴포넌트는-shadcn-ui-를-저장소에-복사해-쓴다.md) 이 갖는다.
주색을 쓰는 곳, 상태의 색과 아이콘, 글자의 대비처럼 모든 팩이 지키는 규칙은 [화면 테마 기능의 "정한 규칙"](../../docs/features/platform/ui-redesign/README.md#정한-규칙) 이 갖는다.

### 움직임

- 길이와 곡선은 `web/src/app/globals.css` 의 토큰을 쓰고 부품에 값을 직접 적지 않는다.
- 줄인 움직임 설정도 `globals.css` 한곳에서 따른다. 부품은 끝없이 도는 표시와 뼈대의 깜빡임만 끈다.
- 모션 라이브러리는 더하지 않는다. 지금 필요한 등장, 흐려짐, 펼침은 CSS 로 된다.
- 화면 전환은 Next 의 실험 기능이라 `NEXT_PUBLIC_VIEW_TRANSITION` 으로 끌 수 있게 둔다. 답이 오는 중에 입력창이 다시 만들어지지 않게 대화 화면은 전환에서 뺀다.

## 우리 화면의 정체성

가족이 쓰는 개인형 비서다. 대화가 중심이고 관리 도구처럼 보이지 않게 한다.
색은 사용자가 고른 테마 팩이 정하고 기본은 물유리다. 어느 팩이든 토큰을 쓰는 자리는 같다.
값은 팩 파일이 갖는다.

| 토큰 | 쓰는 곳 |
| --- | --- |
| `primary` | 주 단추(한 화면에서 지금 누를 단추 하나)와 사람이 보낸 말풍선. 그 위 글자는 `primary-foreground` 다. 답과 마크다운의 소제목, 굵은 글, 목록 표시의 글자색으로도 쓴다 |
| `link`, `link-underline` | 대화와 마크다운의 링크 글자와 밑줄. `LINK_CLASS` 로만 쓴다. 주색 면인 내 말풍선의 링크는 말풍선의 글자색에 밑줄을 긋는다 |
| `primary-strong` | 주 단추를 눌렀을 때와 마우스를 올렸을 때 |
| `primary-soft`, `primary-soft-foreground` | 지금 고른 것의 바탕과 글자(본문 글자색). 메뉴에서 골라진 곳의 알약 |
| `avatar-main`, `avatar-soft`, `avatar-deep` | 전문 에이전트 캐릭터의 주색, 옅은 색, 짙은 색. `avatar-tint-*` class 가 그 에이전트의 이름표 색(`agent-*`, `agent-*-soft`)에서 정하고 모든 아바타 팩이 함께 읽는다. 기본 비서에는 없어 팩이 본래 색을 쓴다. 팩의 본래 색은 `src/avatars/packs/<이름>/figure.css` 가 갖는다. 캐릭터만 쓰므로 `@theme` 에 두지 않는다([설계](../../docs/features/chat/assistant-avatars/design.md)) |
| `ring` | 초점 테두리 |
| `signal`, `pill` | 일하는 중을 알리는 청록 점과 작업 과정 알약 |
| `success`, `warning`, `info`, `destructive` 와 각 `-soft` | 상태를 알리는 배지와 알림 상자. 안내(`info`)는 중립 갈색이다 |
| `card` | 한 층 위의 표면. 카드, 비서 말풍선. 옅게 깔면 대화의 부탁 상자다. 떠 있는 메뉴와 입력창, 창은 유리(`.glass`)다 |
| `accent` | 마우스를 올린 자리, 고른 줄, 강조 줄, 비활성 단추, 뼈대 |
| `muted` | 상태를 알리지 않는 낮은 표면. 라이트에서 바탕과 거의 같아 상태 표시에는 쓰지 않는다 |
| `foreground-soft` | 옅은 바탕(옅은 주색, 알약, 고른 줄) 위의 설명과 시각. 보조 글자(`muted-foreground`)는 그 위에서 대비가 모자란다 |

**상태는 색과 아이콘을 함께 쓴다.** 비서 캐릭터의 상태도 어느 아바타 팩이든 색이 아닌 모양과 소품으로 나눈다. 대화와 마크다운의 링크는 링크 색에 늘 밑줄이다.
강조 색과 공통 부품, 움직임 토큰의 규칙은 [rule-56](../../docs/code-rules/rule-56.md)이 갖는다.

글꼴은 Pretendard 다. 한국어 화면에서 인상의 절반을 글꼴이 정한다.

**글꼴 파일을 우리가 들고 배포한다.** 외부 CDN 에서 받지 않는다.
가족만 쓰는 화면이라 화면을 열 때마다 외부에 요청이 나가는 것을 원하지 않는다.
망이 끊긴 집에서도 같은 화면이 나와야 한다.

## 화면 밖에서 오는 글은 마크다운으로 읽는다

에이전트의 답은 마크다운으로 그려 표와 목록과 코드 블록이 제 모양으로 보이게 한다.
외부 본문의 렌더링 경계는 [rule-55](../../docs/code-rules/rule-55.md)가 갖는다.

## 화면 문구와 제품 용어

사용자에게 보이는 한국어 문구는 아래를 따른다.
화면 글자, 버튼, 빈 상태, 확인 창, 오류 안내(`src/components/error-message.ts` 와 `src/app/api/**` 가 돌려주는 문구), `aria-label`, `title`, 페이지 `metadata` 가 모두 해당한다.
코드 주석과 docs 는 저장소 규칙(평서체)을 따르므로 여기 해당하지 않는다.

- **해요체로 쓴다.** 「아직 대화가 없어요.」, 「대화 이름을 바꾸지 못했어요.」. 한 문구 안에서 다른 문체와 섞지 않는다
- 비서가 사용자에게 하는 말은 높임을 쓴다. 「무엇을 도와드릴까요?」
- 사용자가 할 일은 사용자가 주어로 읽히게 쓴다. 「잠시 뒤 다시 보내 주세요.」. 「다시 보낸다」 는 비서가 스스로 하는 일로 읽힌다
- 일반 사용자에게 보이는 오류는 할 일만 알린다.
Hermes, profile, API key 같은 내부 원인은 로그와 관리 화면에 남긴다
- 모델 이름, 토큰 수, 금액, 오류 코드, 에이전트 코드 같은 내부 값은 관리자 영역(`/admin` 아래)에서만 그린다.
그릴지는 `useAdminView()` 로 읽는다.
역할이 `ADMIN` 이어도 일반 화면에서는 거짓이다
- 관리 동작과 관리자 전용 표시는 [`docs/features/platform/users/flow.md`](../../docs/features/platform/users/flow.md) 의 "관리자 영역" 절을 따른다
- 관리자 영역인지에 따라 다르게 그리는 예는 `execution-detail.tsx` 다
- 버튼과 제목은 명사구나 짧은 동사구로 쓰고 질문형 제목을 쓰지 않는다.
확인 창 제목은 예외다. 「에이전트를 삭제할까요?」 처럼 묻는다

화면에서 쓰는 말이다.
docs 와 코드 식별자는 원래 이름을 그대로 쓴다.

| 안에서 부르는 이름 | 화면에서 쓰는 말 |
| --- | --- |
| Memory | 기억. 제안된 것은 「검토할 기억」, 받아들인 것은 「알고 있는 것」, 범위 표시는 「나에 대해」, 남긴 쪽은 「직접 남김」 과 「<에이전트 이름>이 남김」 |
| `DOCUMENT` | 문서. collection 은 「영역」, 판은 「N번째 판」 |
| 연결 화면(`/connections`) | 외부 서비스 연결. 화면 제목에 쓴다. 메뉴의 곳 이름은 「연결」 이다([기본 대화 하나 스펙](../../docs/features/chat/single-chat-ui/spec.md) DECISION4). 문장 속 링크처럼 좁은 자리에서는 「서비스 연결」 로 줄인다. 관리자 메뉴는 「플러그인」 그대로다 |
| 들이기, import | 가져오기. 절 제목은 「기존 기록 가져오기」. `NEW` 는 「새로 가져와요」, `DUPLICATE` 는 「이미 가져왔어요」, `CONFLICT` 는 「같은 이름이 있어요」, `REJECTED` 는 「가져올 수 없어요」 |
| 실행 트리 | 작업 과정 |
| 하위 에이전트 | 도우미 |
| 설정 지문 | 설정별 사용량. 비교는 「설정 차이」, 값은 「설정 구분값」 |
| provider | 모델 제공사. 표시 규칙은 [`docs/features/admin/model-usage/flow.md`](../../docs/features/admin/model-usage/flow.md) 가 갖는다 |
| Hermes API 주소 | 에이전트 연결 주소 |
| credential 범위 | AI 계정 사용 범위 |
| Hermes profile | profile (관리자 영역에서만) |
| 사용자 브라우저(`user_browser`) | 내 브라우저. 관리자 영역에서는 「브라우저」. 상태는 「꺼져 있어요」, 「켜는 중이에요」, 「켜져 있어요」, 「끄는 중이에요」, 「켜지 못했어요」 |

## 밝기 모드

설정의 "화면 모양" 에 있는 "화면 밝기" 에서 밝게, 어둡게, 기기 설정 셋 중에서 고른다. 고른 값은 그 브라우저에 남는다.
아무것도 고르지 않았으면 시스템 설정을 따른다.

첫 화면이 밝게 그려졌다가 어둡게 바뀌는 일이 없어야 한다.
`next-themes` 가 그리기 전에 저장된 값을 읽어 `html` 에 붙인다.

<!-- 문서 양식: code-architecture -->
