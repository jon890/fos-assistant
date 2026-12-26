# ADR 목록

## 무엇을 ADR 로 두는가

ADR 은 되돌리기 어려운 기술 결정의 까닭을 남기는 문서다. 아래 셋을 모두 채우는 결정만 ADR 로 둔다(사용자 결정 2026-12-26).

1. **고를 수 있던 다른 방법이 있었다.** 실제로 쓸 수 있던 다른 기술이나 구조가 있었고, 까닭이 있어 하나를 골랐다.
2. **되돌리기 비싸다.** 되돌리려면 코드, 데이터, 외부 계약을 크게 바꿔야 한다.
3. **코드에 까닭이 없다.** 코드와 설정만 읽어서는 까닭을 알 수 없고, 모르면 비싼 실수를 한다.

하나라도 아니면 아래 자리에 적는다.

| 결정 | 적는 곳 |
| --- | --- |
| 제품과 도메인 규칙. 무엇을 묻고 무엇을 바로 하는지, 한도, 보이는 것, 데이터의 뜻 | 그 기능 README 의 [「정한 규칙」](../features/README.md#정한-규칙) 절. 여러 기능에 걸리면 주인 기능 하나에 두고 나머지는 링크한다 |
| 화면의 색, 배치, 움직임 | [웹 구조 문서](../../web/docs/code-architecture.md) |
| 문서와 파일의 자리, 이름 | [구조 문서](../code-architecture.md#새-파일을-둘-자리)와 그것을 지키는 검사 |
| 개발 절차 | [`AGENTS.md`](../../AGENTS.md) 나 그 절차의 문서 |
| 코드가 이미 보여 주는 것 | 적지 않는다 |

## 결정이 바뀌면

**그 문서를 고친다.** 개정 줄을 쌓지 않고, 앞 결정을 고치는 새 ADR 을 더하지 않는다. 문서에는 지금 지키는 내용만 남고 지난 내용은 Git 이력이 갖는다.

- 결정을 통째로 뒤엎었으면 앞 문서를 지우고, 새 문서의 "고르지 않은 방법" 에 앞 방법과 버린 까닭을 한 줄 적는다.
- 기능을 없애 결정이 끝났으면 문서를 지운다. `archive/` 로 옮기지 않는다.
- 지우기 전에 지금도 지키는 규칙이 있으면 위 표의 자리로 옮긴다. 그 ADR 을 가리키는 문서와 코드 주석도 같은 PR 에서 고친다. 이미 적용된 마이그레이션의 주석은 고치지 않는다.

## 문서 하나의 모양

순서대로 아래를 둔다. ADR 하나에는 따로 바꿀 수 있는 결정 하나만 담는다.

1. **제목**: `## ADR-<식별자>: <무엇을 하기로 했는지 쉬운 한 문장>`
2. **결론**: 굵은 글씨로 한두 문장. 첫 문장이 아래 목록에 그대로 실린다.
3. 「왜」: 짧은 문단 한둘. 실제로 겪은 예를 하나 든다.
4. 「정한 것」: 항목마다 `- **이름표**: 내용` 으로 쓰고 한 항목에 한 가지만 적는다.
5. 「고르지 않은 방법」: `- **방법**: 버린 까닭` 한 문장씩.
6. 「감수하는 점」: 이 결정 때문에 불편하거나 못 하는 것.
7. 맨 끝에 `---` 를 긋고 상태, 날짜, 정한 사람, 관련 스펙과 코드, 다른 ADR 링크를 짧게 둔다. 상태는 `- **status**: ` 뒤에 백틱으로 감싼 `accepted` 다.

3~6번의 절 제목은 `##` 나 `###` 로 쓰고, 한 문서 안에서는 같은 단계로 쓴다.

다른 ADR 을 읽어야 통하는 문장은 뜻을 풀어 쓴다. 코드가 가진 값(칸 이름, 목록, 개수)은 옮겨 적지 않고 링크한다.
`test/repo/adr-index.test.ts` 가 결론과 네 절, 한 줄의 길이, 개정 이력 줄을 검사한다. 값과 조건은 `scripts/docs/adr-docs.ts` 가 갖는다.

아직 이 모양으로 다시 쓰지 않은 문서는 `scripts/docs/adr-old-form.json` 에 있다. 옛 목록의 상태 칸에만 있던 설명도 그 줄이 갖는다.
다시 쓸 때 그 설명을 본문에 합치면 아래 스크립트가 줄을 지운다. 이 파일에 새 문서를 더하지 않는다.

## 둘 곳

그 결정을 지키는 코드가 있는 모듈에 둔다. 여러 모듈의 코드가 함께 지키면 이 디렉터리에 둔다.

| 지키는 코드 | 목록 |
| --- | --- |
| 여러 모듈 | 이 파일의 [결정 목록](#결정-목록) |
| Control Plane | [`backend/docs/adr/`](../../backend/docs/adr/INDEX.md) |
| 화면 | [`web/docs/adr/`](../../web/docs/adr/INDEX.md) |
| Hermes 에 설치하는 plugin 과 profile 틀 | [`hermes/docs/adr/`](../../hermes/docs/adr/INDEX.md) |
| 내 브라우저의 이미지와 서비스 | [`browser-image/docs/adr/`](../../browser-image/docs/adr/INDEX.md) |
| 여러 플러그인에 걸친 플러그인 구조. 선언 형식, 묶음, 공통 검사 | [`connectors/docs/adr/`](../../connectors/docs/adr/INDEX.md) |
| 플러그인 하나 | 그 플러그인의 `docs/adr/`. [커리어](../../connectors/career/docs/adr/INDEX.md), [Gmail](../../connectors/gmail/docs/adr/INDEX.md), [구글 캘린더](../../connectors/google-calendar/docs/adr/INDEX.md), [토스증권](../../connectors/tossinvest/docs/adr/INDEX.md) |

`docs/` 는 플러그인의 설치 묶음과 브라우저 이미지에 들어가지 않는다. ADR 만 고치면 플러그인 버전이 오르거나 이미지를 다시 만들지 않는다.

ADR 폴더를 새로 만들면 목록 표시 줄을 둔 `INDEX.md` 를 함께 두고, 위 표와 `scripts/docs/adr-docs.ts` 의 `ADR_DIRECTORIES` 에 더한다.

## 이름과 링크

- 파일 이름은 `ADR-<YYYYMMDD>-<슬러그>.md`, 식별자는 `ADR-<YYYYMMDD> / <슬러그>` 다. 날짜는 결정한 날이고, 슬러그는 짧은 소문자 영문과 숫자, 하이픈이다. 날짜를 쓰면 함께 일하는 브랜치끼리 번호가 겹치지 않는다.
- 숫자 ADR(`ADR-001` 부터)은 그 번호를 그대로 쓴다. 새로 만들지 않는다.
- 문서를 옮기거나 다시 써도 파일 이름과 식별자는 바꾸지 않는다. 고칠 수 없는 마이그레이션 주석이 식별자로 가리킨다.
- 문서에서는 `[ADR-YYYYMMDD / 슬러그](파일 경로)` 로 링크한다. 날짜만 적으면 같은 날의 다른 결정과 구분되지 않는다.

## 목록 만들기

아래 목록은 ADR 문서의 제목, 결론, 상태에서 만든다. 손으로 고치지 않는다. ADR 을 더하거나 고치거나 지우면 돌린다.
머지 충돌이 목록이나 `scripts/docs/adr-old-form.json` 에서 나면, 충돌 표시를 그대로 두고 돌리면 풀린다.

```bash
# cwd: 저장소 root
node scripts/docs/adr-index.ts
```

<!-- adr-list begin: scripts/docs/adr-index.ts 가 만든다. 고치지 말고 ADR 을 고친 뒤 그 스크립트를 돌린다. -->

## 결정 목록

결론이 `-` 인 문서는 아직 [새 모양](#문서-하나의-모양)으로 다시 쓰지 않았다. 다른 ADR 이 고친 부분은 `scripts/docs/adr-old-form.json` 의 설명을 본다.

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-001](ADR-001-hermes를-런타임으로-두고-core를-고치지-않는다.md) | Hermes 는 고치지 않고 실행 엔진으로만 쓴다 | 에이전트 실행은 Hermes Agent 에 맡기고 그 코드(core)는 한 줄도 고치지 않는다. | Accepted |
| [ADR-025](ADR-025-대화는-주소에-공개-식별자를-쓰고-번호는-안에만-둔다.md) | 대화 주소에는 맞힐 수 없는 식별자를 쓰고, 번호는 서버 안에서만 쓴다 | 대화마다 UUID `public_id` 를 두고, 화면 주소와 API 는 이 식별자로만 대화를 가리킨다. | Accepted |
| [ADR-026](ADR-026-에이전트가-물을-것은-답-끝의-태그로-두고-화면이-카드로-그린다.md) | 에이전트의 질문은 답 끝의 태그로 받고, 화면이 선택 카드로 그린다 | 에이전트가 사용자에게 물을 것이 있으면 답 끝에 `<ask>` 블록을 쓴다. | Accepted |
| [ADR-027](ADR-027-에이전트가-만든-html-은-대화별-폴더에-두고-스크립트-없이-보인다.md) | 에이전트가 만든 HTML 은 대화별 폴더에 두고 스크립트 없이 보인다 | 대화마다 결과물 폴더를 하나 두고, 이번 답에서 바뀐 HTML 을 Control Plane 이 찾아 답에 묶는다. | Accepted |
| [ADR-038](ADR-038-도구의-명령-원문은-관리자에게만-보내고-사용자에게는-사람-말로-보인다.md) | 도구가 받은 내용은 관리자에게만 보내고, 사용자에게는 무엇을 하는지 사람 말로 보인다 | `MEMBER` 역할에게 보내는 응답에서는 Control Plane 이 도구 사건의 `detail` 을 비운다. | Accepted |
| [ADR-041](ADR-041-hermes-에-설치하는-plugin-과-profile-틀은-이-저장소가-소유한다.md) | Hermes 에 설치하는 plugin 과 profile 틀은 이 저장소에 둔다 | Control Plane 이 기대는 Hermes 쪽 코드를 이 저장소의 `hermes/` 에 두고, 운영마다 다른 값은 설치할 때 받는다. | Accepted |
| [ADR-042](ADR-042-코드-품질-규칙은-도구-설정이-갖고-기존-위반은-기준-파일에-둔다.md) | 코드 품질 규칙은 도구 설정이 갖고 기존 위반은 기준 파일에 둔다 | 코드 규칙은 사람이 기억하는 문장이 아니라 도구 설정으로 두고 CI 가 검사한다. | Accepted |
| [ADR-048](ADR-048-응답-중에-보낸-메시지는-control-plane-이-쌓아-두고-다음-turn-으로-합쳐-보낸다.md) | 답이 도는 중 보낸 글은 서버가 쌓아 두고, 다음 차례에 하나로 합쳐 보낸다 | 답이 도는 동안 온 글은 대화 줄의 `conversation.pending_messages` 에 저장하고, 답이 끝나면 합쳐서 사용자 메시지 하나로 보낸다. | Accepted |
| [ADR-057](ADR-057-문서는-사람이-화면에서-직접-쓰고-고친다.md) | 문서는 사람이 화면에서 직접 쓰고 고친다 | - | Accepted |
| [ADR-059](ADR-059-꺼진-사용자는-control-plane-이-요청마다-막고-웹이-세션을-끊는다.md) | 관리자가 끈 사용자는 다음 요청부터 서버가 막는다 | Control Plane 은 웹 토큰을 받을 때마다 그 사용자가 꺼졌는지 보고, 꺼졌으면 401 과 `ACCESS_REVOKED` 로 답한다. | Accepted |
| [ADR-069](ADR-069-사용자별-동시-실행-한도는-열린-turn-과-도는-실행을-합쳐-사용자-잠금-하나-안에서-센다.md) | 한 사용자가 동시에 돌리는 실행은, 열린 대화와 도는 실행을 한 잠금 안에서 함께 세어 막는다 | Hermes 에 제출하는 실행을 사용자마다 세고, `assistant.user-execution.max-running` 을 넘으면 기다리지 않고 거절한다. | Accepted |
| [ADR-070](ADR-070-알림은-control-plane-의-notification-테이블이-원장이고-웹은-사용자-단위-sse-로-받는다.md) | 알림은 표에 한 줄로 저장하고, 웹은 사용자 단위 SSE 로 새로 읽으라는 신호만 받는다 | 사용자에게 알릴 일은 원인과 같은 트랜잭션에서 `notification` 표에 남긴다. | Accepted |
| [ADR-075](ADR-075-자동-turn-이-넘기는-결과는-전달-묶음-한-행과-마지막-시도로-남기고-사용자는-저장된-결과만-다시-전달한다.md) | 자동 turn 이 넘긴 결과는 묶음 한 줄로 남기고, 실패하면 사용자가 저장된 결과만 다시 전달한다 | 자동 turn 이 한 번에 넘긴 결과들과 마지막 시도를 `result_delivery` 한 줄에 적는다. | Accepted |
| [ADR-080](ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md) | 먼저 살펴보기는 대화 turn 하나로 돌리고, 도구의 경계는 모델이 아니라 Control Plane 이 호출마다 판정한다 | 사용자가 묻지 않아도 비서가 살피는 실행은 모두 살펴보기 한 줄과 turn 하나로 기록한다. | Accepted |
| [ADR-086](ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md) | 셸과 파일 도구는 사용자별 Docker 실행 공간에서만 돈다 | 에이전트의 셸, 파일, 코드 실행은 Hermes 가 도는 자리가 아니라 따로 띄운 Docker 컨테이너에서만 돈다. | Accepted |
| [ADR-091](ADR-091-사진-첨부는-사용자별로-저장하고-실행-공간에는-그-사용자만-붙인다.md) | 사진과 문서는 사용자별 폴더에 파일로 두고 실행 공간에는 그 사용자의 폴더만 붙인다 | 대화에 올린 사진과 문서는 Control Plane 이 사용자별 폴더에 파일로 저장하고, 에이전트는 그 폴더를 읽기 전용으로 본다. | Accepted |
| [ADR-092](ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md) | 승인한 실행의 실패는 플러그인이 선언한 코드와 복구 방법만 모델에게 전한다 | 바깥 서비스의 오류를 통째로 넘기지 않는다. | Accepted |
| [ADR-20261008 / agent-memory-grants-admin](ADR-20261008-agent-memory-grants-admin.md) | 관리자가 에이전트의 Memory collection 을 한 번에 바꾸고, 누가 언제 무엇을 바꿨는지 테이블에 남긴다 | - | Accepted |
| [ADR-20261008 / memory-facts](ADR-20261008-memory-facts.md) | 짧은 개인 기억은 본문까지 "개인 사실 구역"에 넣고, 답마다 참고한 기억을 사용자에게 보인다 | - | Accepted |
| [ADR-20261008 / read-data-flow](ADR-20261008-read-data-flow.md) | 외부 서비스에서 읽은 글은 가는 곳마다 따로 판정하고, 막지 못하는 곳은 위험으로 적어 둔다 | 서비스를 읽을 권한이 있다고 읽은 글을 보내거나 오래 남길 권한까지 있는 것은 아니다. | Accepted |
| [ADR-20261009 / skill-package](ADR-20261009-skill-package.md) | 스킬은 zip 묶음으로도 올리고, 스크립트가 든 스킬은 실행 공간이 있는 에이전트에만 받는다 | zip 하나로 `SKILL.md`, 참고 파일, `scripts/` 를 함께 올린다. | Accepted |
| [ADR-20261009 / workspace-explorer](ADR-20261009-workspace-explorer.md) | 작업 폴더는 Control Plane 이 읽기만 하고 지우기는 운영의 도우미에 맡긴다 | Control Plane 은 에이전트 작업 폴더를 읽기 전용으로 붙여 로그인한 사용자 자신의 폴더만 보여 준다. | Accepted |
| [ADR-20261010 / financial-execution-guard](ADR-20261010-financial-execution-guard.md) | 사용자가 승인한 금융 주문의 내용은 저장한 뒤 바꾸지 않는다 | 준비할 때 실제로 보낼 내용과 카드에 보일 내용을 함께 저장하고, 승인과 전송은 그 저장한 내용만 쓴다. | Accepted |
| [ADR-20261011 / content-snapshot-job](ADR-20261011-content-snapshot-job.md) | 원고 하나의 임시저장은 미리 정한 작업 번호로 한 번만 시작한다 | 저장할 원고의 내용을 고정하고, 외부에 저장을 시작하기 전에 작업 번호(jobId)를 먼저 예약한다. | Accepted |
| [ADR-20261012 / financial-unsent-proof](ADR-20261012-financial-unsent-proof.md) | 전송 권한을 쓰지 않은 금융 주문은 보내지 않은 것으로 보고 실패로 끝낸다 | 금융 실행이 중간에 끊기면 일회용 전송 권한을 썼는지로 판정한다. | Accepted |
| [ADR-20261013 / financial-order-opening](ADR-20261013-financial-order-opening.md) | 모델은 주문을 준비만 하고, 실제 주문은 사용자가 승인해야 나간다 | 모델에게는 준비 도구 하나만 준다. | Accepted |
| [ADR-20261015 / memory-maintenance](ADR-20261015-memory-maintenance.md) | 기억 정비는 신호를 쌓아 규칙으로 처리하고, 처음 4주는 제안만 기록한 뒤 정밀도를 보고 자동으로 바꾼다 | - | Accepted |
| [ADR-20261101 / artifact-vault](ADR-20261101-artifact-vault.md) | 보관한 파일은 암호화한 사본을 결과물 표의 새 행에 두고 대화와 따로 남긴다 | "내 파일" 에 보관하면 그 순간의 내용을 암호화해 `chat_artifact` 의 별도 행에 복사한다. | Accepted |
| [ADR-20261101 / model-setting](ADR-20261101-model-setting.md) | 모델은 그룹 설정 한 곳에서만 정하고, 모든 에이전트가 그 설정을 따른다 | 관리자가 단계마다 모델과 추론 강도를 정하고, 사용자는 단계만 고른다. | Accepted |
| [ADR-20261101 / proactive-suggestion](ADR-20261101-proactive-suggestion.md) | 비서의 제안은 할 일 줄로, 반응은 반응 기록으로 저장하고, 무엇이 중요한지는 모델에게 맡긴다 | 제안을 위한 새 표를 만들지 않고 `follow_up` 의 `PROPOSED` 줄을 쓴다. | Accepted |
| [ADR-20261103 / memory-sensitivity-removal](ADR-20261103-memory-sensitivity-removal.md) | 기억의 민감 구분을 없애고, 같은 글이 같은 값이어야 하는 칸은 주인 key 의 HMAC 으로 둔다 | - | Accepted |
| [ADR-20261105 / event-watch](ADR-20261105-event-watch.md) | 새 메일이 왔는지는 모델 없이 확인하고, 새로 온 것이 있을 때만 비서를 깨운다 | Control Plane 이 정한 간격마다 플러그인에 목록을 묻고, 식별자와 받은 시각, 라벨만 받는다. | Accepted |
| [ADR-20261113 / purchase-checkout](ADR-20261113-purchase-checkout.md) | 구매는 금융 승인의 틀을 함께 쓰되 위험도를 `PURCHASE` 로 나눈다 | 쇼핑과 예매의 구매는 금융 주문의 준비, 승인, 일회용 권한, 결과 판정을 그대로 쓴다. | Accepted |
| [ADR-20261116 / browser-lock](ADR-20261116-browser-lock.md) | "내 브라우저" 는 에이전트와 사람 가운데 하나만 쓰고, 사람이 쓰는 동안 에이전트의 조작은 거절해 사람에게 화면을 넘긴다 | - | Accepted |
| [ADR-20261116 / run-steer](ADR-20261116-run-steer.md) | 도는 답에 글을 끼워 넣을 때는 먼저 저장하고, 전달되지 않은 글은 대기열로 되돌린다 | 답이 도는 중 보낸 글을 Hermes `steer` 로 도는 실행에 넣되, 글의 원본은 끝까지 Control Plane 이 갖는다. | Accepted |
| [ADR-20261117 / native-delegation-wake](ADR-20261117-native-delegation-wake.md) | Hermes 안에서 맡긴 하위 작업의 끝은 plugin 이 알리고 Control Plane 이 다음 답을 연다 | Hermes 의 `delegate_task` 로 맡긴 하위 작업이 끝나면 `fos-ctx` plugin 이 Control Plane 에 알린다. | Accepted |
| [ADR-20261119 / file-space-put](ADR-20261119-file-space-put.md) | 에이전트는 경로만 넘기고 Control Plane 이 파일을 읽어 "내 파일" 에 넣는다 | 에이전트는 `file_space_put` 에 파일 경로를 적고, Control Plane 이 작업 폴더나 대화 결과물 폴더에서 직접 읽어 요청자의 "내 파일" 에 암호화해 넣는다. | Accepted |
| [ADR-20261119 / generated-image](ADR-20261119-generated-image.md) | 비서가 만든 그림은 fos-ctx 가 Control Plane 에 올려 대화의 결과물로 만든다 | `image_generate` 가 그림을 만들면 `fos-ctx` 의 결과 hook 이 파일을 읽어 Control Plane 에 올린다. | Accepted |
| [ADR-20261120 / generated-image-draft](ADR-20261120-generated-image-draft.md) | 만든 그림은 사진 첨부 사본을 만들어 원고에 넣는다 | 모델이 그림 제목을 주면 Control Plane 이 그 그림을 사진 첨부로 한 벌 복사하고, 원고는 그 첨부 번호를 가리킨다. | Accepted |
| [ADR-20261120 / image-source](ADR-20261120-image-source.md) | 모델은 바탕 사진을 가리키기만 하고 fos-ctx 가 Control Plane 에서 받아 온다 | 모델은 파일 경로 대신 `attachment:<번호>` 나 `generated:<제목>` 같은 가리킴만 적는다. | Accepted |
| [ADR-20261120 / link-image-source](ADR-20261120-link-image-source.md) | 링크의 사진은 대화에 나온 주소인지 확인하고 공개 주소에서만 받는다 | 모델이 `link:<주소>` 를 적으면 Control Plane 이 그 주소가 이 대화에서 나온 것인지 먼저 확인한다. | Accepted |
| [ADR-20261120 / server-secret](ADR-20261120-server-secret.md) | 서버 비밀값은 KEK 로 감싸 데이터베이스에 두고 관리자 화면에서 바꾼다 | 운영 서버의 파일에는 비밀값을 감싸는 key(KEK)를 두고, 서버가 쓰는 비밀값은 그 key 로 암호화해 `server_secret` 테이블에 둔다. | Accepted |
| [ADR-20261120 / web-push](ADR-20261120-web-push.md) | 저장된 알림을 등록한 기기로 그대로 웹 푸시하고, 암호화는 JDK 로 직접 한다 | 알림이 커밋되면 Control Plane 이 같은 제목과 본문을 사용자의 기기로 보낸다. | Accepted |
| [ADR-20261121 / acp-runtime](ADR-20261121-acp-runtime.md) | 실행을 부르는 코드는 어떤 실행 엔진인지 모르게 하고 다른 엔진은 ACP 로 붙인다 | 실행을 맡기는 경계(port)에서 Hermes 라는 이름을 빼고, Hermes 가 아닌 실행 엔진은 Agent Client Protocol(ACP) 구현 하나로 붙인다. | Accepted |
| [ADR-20261121 / found-link-image-source](ADR-20261121-found-link-image-source.md) | 비서가 찾은 사진 주소는 웹 도구의 결과에 실제로 있던 것만 받는다 | `fos-ctx` 가 웹 도구의 결과에서 주소를 뽑아 Control Plane 에 알리고, Control Plane 은 그 해시를 대화에 남긴다. | Accepted |
| [ADR-20261201 / memory-propose-only](ADR-20261201-memory-propose-only.md) | 기억 도구의 `propose_only` 는 바로 저장을 제안으로 낮추기만 하고, 맡긴 일이 남긴 기억 기록은 결과를 받은 비서 답 아래에 보인다 | - | Accepted |
| [ADR-20261201 / message-pages](ADR-20261201-message-pages.md) | 긴 대화는 메시지 번호를 기준으로 30개씩 나눠 받고, 한 묶음은 자르지 않는다 | 어디까지 받았는지는 메시지 번호로 가리킨다. | Accepted |
| [ADR-20261201 / personal-subscription](ADR-20261201-personal-subscription.md) | 개인 구독 모델은 주인의 토큰으로, 주인의 비공개 에이전트에서만 돈다 | 모델을 공용과 개인 구독이라는 범주로 나누고, 관리자가 범주마다 단계표를 정한다. | Accepted |
| [ADR-20261201 / publish-images](ADR-20261201-publish-images.md) | 운영 이미지는 main 의 CI 를 통과한 커밋에서만 만들어 GHCR 에 올린다 | main 커밋의 backend, web, 배포 묶음 이미지를 GitHub Actions 가 만들고, 검사를 통과하면 출처 증명과 태그를 붙인다. | Accepted |
| [ADR-20261201 / saved-login](ADR-20261201-saved-login.md) | 사이트 로그인 정보는 주인의 데이터 key 로 감싸 보관하고, 꺼낼 때마다 값 없이 기록한다 | - | Accepted |
| [ADR-20261201 / service-timezone](ADR-20261201-service-timezone.md) | 모든 시각을 서버 설정 하나의 시간대로 해석하고, 작업마다 시간대를 저장하지 않는다 | 예약 작업, 브리핑, 조용한 시간, 하루의 경계는 모두 `Asia/Seoul` 로 센다. | Accepted |
| [ADR-20261202 / attachment-inspect-tool](ADR-20261202-attachment-inspect-tool.md) | 사진 원본은 지금 실행에 묶인 plugin 도구가 이미지로 다시 보여 준다 | `fos-ctx` 가 등록한 `attachment_inspect` 도구가 대화의 사진 원본을 읽어 모델에게 이미지로 돌려준다. | Accepted |
| [ADR-20261202 / ci-job-selection](ADR-20261202-ci-job-selection.md) | PR CI 는 바뀐 경로로 돌릴 job 을 고르고, 판정 job 하나가 모든 검사의 결과와 건너뛴 까닭을 본다 | - | Accepted |
| [ADR-20261202 / memory-supersede](ADR-20261202-memory-supersede.md) | 옛 기억은 지우지 않고 대체 표시 하나로 주입과 검색에서 빼며, 저장할 때 LLM 이 이웃 기억을 덮어쓰지 않는다 | - | Accepted |
| [ADR-20261202 / repo-and-runtime-boundary](ADR-20261202-repo-and-runtime-boundary.md) | 저장소 하나에 백엔드와 웹을 두고 백엔드는 Java 로 만든다 | 저장소 하나를 `backend/` 와 `web/` 으로 나눠 쓴다. | Accepted |
| [ADR-20261203 / check-run-spot](ADR-20261203-check-run-spot.md) | 살펴보기는 한 번 쓰고 지우는 자리에서 돌고, 결과만 기본 대화에 남긴다 | 살펴보기마다 새 점검 자리(`CHECK_RUN` 대화)를 만들어 실행 하나를 돌린다. | Accepted |
| [ADR-20261203 / personal-knowledge](ADR-20261203-personal-knowledge.md) | 개인 지식 그래프는 기억 문서와 링크로 만들어 모든 에이전트가 받고, 모델이 쓰는 유일한 문서이며, 고치기는 새 문서의 대체로 받는다 | - | Accepted |
| [ADR-20261203 / result-block](ADR-20261203-result-block.md) | 결제 내역처럼 정리된 결과는 답 안의 태그로 받고, 화면이 카드로 그린다 | 세고 더한 결과와 아침 브리핑은 결론 문장 뒤에 `<result>` 블록을 둔다. | Accepted |
| [ADR-20261203 / unattended-tools](ADR-20261203-unattended-tools.md) | 사용자가 없을 때 도는 실행은 바깥 서비스를 보기만 하고, 하려던 일은 할 일로 남긴다 | 대화와 같은 도구를 주되 바깥 서비스를 바꾸지 않는다. | Accepted |
| [ADR-20261203 / work-log](ADR-20261203-work-log.md) | 쓰기와 비밀값 꺼내기는 작업 기록을 먼저 남기고, 남기지 못하면 실행하지 않는다 | 플러그인 쓰기, 화면 조작의 쓰기, 셸 명령, 비밀값 꺼내기는 실행 직전에 `work_log` 에 한 줄을 커밋한다. | Accepted |
| [ADR-20261204 / agent-boundary](ADR-20261204-agent-boundary.md) | 무엇을 할지는 Hermes 가 정하고 Control Plane 은 할 수 있는 범위를 정한다 | 일을 나누고 맡길 에이전트를 고르는 판단은 Hermes 에서 도는 모델이 한다. | Accepted |
| [ADR-20261204 / agent-delegate-tools](ADR-20261204-agent-delegate-tools.md) | 다른 에이전트는 Control Plane 의 MCP 도구로 부르고 한도는 서버가 센다 | 모델은 Control Plane 의 도구로 다른 에이전트에게 일을 맡긴다. | Accepted |
| [ADR-20261204 / api-contracts](ADR-20261204-api-contracts.md) | Control Plane API 는 저장소의 OpenAPI 계약이 원본이고 서버는 API 문서를 내지 않는다 | - | Accepted |
| [ADR-20261204 / memory-auto-save](ADR-20261204-memory-auto-save.md) | 에이전트가 남기고 지우는 기억은 사람 승인 없이 바로 반영한다 | - | Accepted |
| [ADR-20261204 / memory-job-runs](ADR-20261204-memory-job-runs.md) | 하루 기억 정리는 collection 마다 그 collection 만 기억 도구로 다루는 버리는 session 에서 돈다 | - | Accepted |
| [ADR-20261204 / memory-topic-document](ADR-20261204-memory-topic-document.md) | 기억과 개인 지식 문서는 `memory` 테이블 위의 주제 문서 한 꼴로 본다 | - | Accepted |
| [ADR-20261204 / task-knowledge](ADR-20261204-task-knowledge.md) | 작업 지식은 기억 안의 새 collection 과 서비스 공용 범위에 두고 Control Plane 도구로만 읽으며, 개인 작업 지식은 승인 없이 바로 쓴다 | - | Accepted |
| [ADR-20261205 / admin-module-split](ADR-20261205-admin-module-split.md) | 관리자 코드는 서버 모듈과 웹 패키지로 떼어 사용자 기능이 부르지 못하게 한다 | 서버의 관리자 코드는 Gradle 모듈 `admin` 에, 웹의 관리자 화면은 pnpm 패키지 `@fos/admin` 에 둔다. | Accepted |
| [ADR-20261207 / mid-turn-intent](ADR-20261207-mid-turn-intent.md) | 답이 도는 중 보낸 글의 뜻은 모델이 판단하고, 멈추는 일은 서버가 한다 | 글을 받으면 모델을 따로 한 번 불러 새 요청, 방향 바꾸기, 중지 가운데 하나로 판단한다. | Accepted |
| [ADR-20261207 / user-profile-source](ADR-20261207-user-profile-source.md) | 프로필 칸의 사실은 사용자 프로필 하나에서만 실행에 들어간다 | - | Accepted |
| [ADR-20261208 / browser-owner](ADR-20261208-browser-owner.md) | 브라우저는 사람 차지와 차례 줄의 쥔 쪽으로 정한 주인 하나만 조작한다 | - | Accepted |
| [ADR-20261214 / memory-organize-all-areas](ADR-20261214-memory-organize-all-areas.md) | 하루 기억 정리는 사용자마다 한 실행이 기본 비서가 받는 모든 개인 영역을 본다 | - | Accepted |
| [ADR-20261214 / playbook-admin-managed](ADR-20261214-playbook-admin-managed.md) | 공용 playbook 은 DB 를 원본으로 두고 관리자 기능으로만 고친다 | 사이트 요령을 담은 공용 playbook 은 관리자 화면이나 API 로만 만들고 고친다. | Accepted |
| [ADR-20261214 / purchase-last-choice](ADR-20261214-purchase-last-choice.md) | 구매의 마지막 선택을 한 주문의 결제 권한으로 쓴다 | - | Accepted |
| [ADR-20261225 / career-document-kinds](ADR-20261225-career-document-kinds.md) | 커리어 문서의 종류는 Control Plane 이 정한 여섯 가지만 쓰고 기억 줄에 평문으로 적는다 | 경력, 역할 선호, 지원 이력, 이력서, 공부, 면접 준비의 여섯 종류를 Control Plane 코드가 갖는다. | Accepted |
| [ADR-20261226 / admin-eval-service](ADR-20261226-admin-eval-service.md) | 어드민과 평가를 비서와 따로 배포하는 한 서비스로 떼어 낸다 | 어드민 화면과 평가 서버를 비서와 따로 배포하는 한 서비스로 만들고, 평가의 문항과 결과는 비서와 다른 DB 에 둔다. | Accepted |
| [ADR-20261226 / instructions-in-db](ADR-20261226-instructions-in-db.md) | 비서의 지시문은 DB 하나를 원본으로 하고 소스에 두지 않는다 | - | Accepted |

<!-- adr-list end -->
