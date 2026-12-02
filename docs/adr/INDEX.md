# ADR 목록

ADR 은 그 결정을 지키는 코드가 있는 모듈의 `docs/adr/` 에 둔다.
이 파일은 여러 모듈에 걸친 결정의 목록과, 모든 ADR 의 둘 곳과 작성 규칙을 갖는다.

| 모듈 | 목록 |
| --- | --- |
| backend | [`backend/docs/adr/INDEX.md`](../../backend/docs/adr/INDEX.md) |
| web | [`web/docs/adr/INDEX.md`](../../web/docs/adr/INDEX.md) |
| hermes | [`hermes/docs/adr/INDEX.md`](../../hermes/docs/adr/INDEX.md) |

## 둘 곳

층은 그 결정을 지키는 코드가 있는 쪽이다. `backend`, `frontend`, `hermes` 가운데 하나 이상을 적거나 `공통` 이라 적는다.

| 층 | 둘 곳 |
| --- | --- |
| `backend` 하나 | `backend/docs/adr/` |
| `frontend` 하나 | `web/docs/adr/` |
| `hermes` 하나 | `hermes/docs/adr/` |
| 둘 이상이거나 `공통` | 이 디렉터리. 아래 목록의 층 칸에 적는다 |

모듈 목록에는 층 칸을 두지 않는다. 디렉터리가 층이다.

결정 전체가 대체되거나 퇴역하면 status 를 `superseded` 나 `retired` 로 바꾸고, 같은 디렉터리의 `archive/` 로 옮겨 목록의 「보관」 표에 둔다.
일부만 대체된 ADR 은 옮기지 않는다.
코드 주석이 옮길 ADR 을 지금의 근거로 가리키면, 그 주석을 대체한 ADR 로 먼저 바꾼다.

파일을 옮겨도 파일 이름과 식별자는 바꾸지 않는다. 코드와 마이그레이션은 ADR 을 식별자로만 가리키므로 고칠 것이 없다.
ADR 끼리의 링크와 문서의 링크는 옮기는 커밋에서 함께 고친다.

## 작성과 정렬 규칙

새 ADR 은 `ADR-<YYYYMMDD>-<슬러그>.md` 로 만든다. 날짜는 결정한 날이며 `Date` 와 같다.
제목 머리는 `## ADR-YYYYMMDD / <슬러그>: <제목>` 이다. 슬러그는 내용을 나타내는 짧은 소문자 영문과 숫자, 하이픈으로 쓴다.
같은 날의 ADR 은 서로 다른 슬러그로 구분한다. 기존 `ADR-001` 부터의 파일명과 식별자는 유지하고, 제목 머리는 `## ADR-NNN: <제목>` 이다.

목록은 기존 숫자 ADR 을 번호 오름차순으로 먼저 두고, 새 ADR 은 날짜 오름차순으로 그 뒤에 둔다.
같은 날짜는 슬러그의 사전 순서로 정렬한다. 「보관」 표도 같은 순서다.
새 ADR 의 식별자 칸과 문서 안의 참조는 `[ADR-YYYYMMDD / 슬러그](ADR-YYYYMMDD-슬러그.md)` 로 쓴다.
날짜만으로 가리키지 않고 파일로 링크하여 같은 날의 결정을 구분한다. 기존 ADR 의 참조 표기는 유지한다.

`test/repo/adr-index.test.ts` 가 파일과 목록, status 와 상태 칸, 둘 곳, 정렬, 제목 머리가 맞는지 확인한다.

## 결정 목록

| 식별자 | 제목 | 층 | 상태 |
| --- | --- | --- | --- |
| [ADR-001](ADR-001-hermes를-런타임으로-두고-core를-고치지-않는다.md) | Hermes 를 런타임으로 두고 core 를 고치지 않는다 | 공통 | Accepted |
| [ADR-017](ADR-017-무엇을-할지는-hermes-가-정하고-control-plane-은-경계만-갖는다.md) | 무엇을 할지는 Hermes 가 정하고 Control Plane 은 경계만 갖는다 | 공통 | Accepted. 결과를 모델이 다시 묻는다는 부분은 ADR-040 이, 요청자를 MCP 토큰이 정한다는 부분은 ADR-032 가 대체한다. 사용자가 `@` 로 고른 맡김의 예외([ADR-20261112 / mention-delegation](archive/ADR-20261112-mention-delegation.md))는 [비서 중심 대화 스펙](../features/chat/assistant-hub/spec.md) 의 REQ6 이 없앴다. 대화 turn 의 맡김을 기다리지 않는다는 부분은 [ADR-20261121 / delegate-wait](../../backend/docs/adr/ADR-20261121-delegate-wait.md) 가 대체한다 |
| [ADR-022](ADR-022-다시-생성과-수정은-같은-session-에-판으로-쌓는다.md) | 다시 생성과 수정은 같은 session 에 판으로 쌓는다 | backend, frontend | Accepted. 수정은 ADR-024 가 대체 |
| [ADR-024](ADR-024-메시지-수정을-없애고-중지한-뒤-다시-보낸다.md) | 메시지 수정을 없애고 중지한 뒤 다시 보낸다 | backend, frontend | Accepted. ADR-022 의 수정을 대체 |
| [ADR-025](ADR-025-대화는-주소에-공개-식별자를-쓰고-번호는-안에만-둔다.md) | 대화는 주소에 공개 식별자를 쓰고 번호는 안에만 둔다 | backend, frontend | Accepted |
| [ADR-026](ADR-026-에이전트가-물을-것은-답-끝의-태그로-두고-화면이-카드로-그린다.md) | 에이전트가 물을 것은 답 끝의 태그로 두고 화면이 카드로 그린다 | backend, frontend | Accepted |
| [ADR-027](ADR-027-에이전트가-만든-html-은-대화별-폴더에-두고-스크립트-없이-보인다.md) | 에이전트가 만든 HTML 은 대화별 폴더에 두고 스크립트 없이 보인다 | backend, frontend | Accepted |
| [ADR-038](ADR-038-도구의-명령-원문은-관리자에게만-보내고-사용자에게는-사람-말로-보인다.md) | 도구의 명령 원문은 관리자에게만 보내고 사용자에게는 사람 말로 보인다 | backend, frontend | Accepted. 원문 저장과 관리자 원문 보기는 ADR-047 이 대체한다 |
| [ADR-041](ADR-041-hermes-에-설치하는-plugin-과-profile-틀은-이-저장소가-소유한다.md) | Hermes 에 설치하는 plugin 과 profile 틀은 이 저장소가 소유한다 | 공통 | Accepted |
| [ADR-042](ADR-042-코드-품질-규칙은-도구-설정이-갖고-기존-위반은-기준-파일에-둔다.md) | 코드 품질 규칙은 도구 설정이 갖고 기존 위반은 기준 파일에 둔다 | 공통 | Accepted. ADR-005 가 미룬 Checkstyle 을 넣는다. 설명 소유권은 [ADR-20261016 / code-rules](ADR-20261016-code-rules.md)가 보완한다 |
| [ADR-048](ADR-048-응답-중에-보낸-메시지는-control-plane-이-쌓아-두고-다음-turn-으로-합쳐-보낸다.md) | 응답 중에 보낸 메시지는 Control Plane 이 쌓아 두고 다음 turn 으로 합쳐 보낸다 | backend, frontend | Accepted. ADR-040 의 다음 turn 을 여는 자리를 함께 쓴다 |
| [ADR-057](ADR-057-문서는-사람이-화면에서-직접-쓰고-고친다.md) | 문서는 사람이 화면에서 직접 쓰고 고친다 | backend, frontend | Accepted. ADR-012 의 승인 원칙을 문서에 적용한다. 문서마다의 민감 구분은 [ADR-20261103 / memory-sensitivity-removal](ADR-20261103-memory-sensitivity-removal.md) 이 대체한다. |
| [ADR-059](ADR-059-꺼진-사용자는-control-plane-이-요청마다-막고-웹이-세션을-끊는다.md) | 꺼진 사용자는 Control Plane 이 요청마다 막고 웹이 세션을 끊는다 | backend, frontend | Accepted |
| [ADR-060](ADR-060-reasoning-effort-의-지원은-확인한-것만-보이고-모르면-미확인으로-둔다.md) | reasoning effort 의 지원은 Hermes 가 알린 것만 확인으로 보이고 모르면 미확인으로 둔다 | backend, frontend | Accepted. ADR-030 의 「받지 않는 effort 는 Hermes 가 맞춘다」 는 그대로 두고 지원 표시와 `none` 선택을 더한다 |
| [ADR-063](ADR-063-관리자-전용-표시와-동작은-관리자-영역에만-두고-일반-경로의-응답은-서버가-역할에-따라-줄인다.md) | 관리자 전용 표시와 동작은 관리자 영역에만 두고 일반 경로의 응답은 서버가 역할에 따라 줄인다 | backend, frontend | Accepted. ADR-038 의 「서버가 응답에서 뺀다」 를 금액과 모델과 토큰으로 넓힌다. 단계 목록의 모델과 강도는 [ADR-20261119 / tier-model-names](ADR-20261119-tier-model-names.md) 가 대체한다 |
| [ADR-065](ADR-065-외부로-나가는-도구는-상시-허락을-닫는-선언을-둔다.md) | 외부로 나가는 도구는 상시 허락을 닫는 선언을 둔다 | backend, hermes | Accepted. ADR-050 의 상시 허락에 도구별 선언을 더한다. `outbound` 가 참인 도구는 [ADR-20261012 / conversation-grant](ADR-20261012-conversation-grant.md) 의 대화 허락도 선언할 수 없다 |
| [ADR-069](ADR-069-사용자-전체-실행-한도는-turn-자리와-실행-줄을-사용자-잠금-하나에서-센다.md) | 사용자 전체 실행 한도는 turn 자리와 실행 줄을 사용자 잠금 하나에서 센다 | backend, frontend | Accepted |
| [ADR-070](ADR-070-알림은-control-plane-의-notification-표가-원장이고-웹은-사용자-단위-SSE-로-받는다.md) | 알림은 Control Plane 의 `notification` 표가 원장이고 웹은 사용자 단위 SSE 로 받는다 | backend, frontend | Accepted |
| [ADR-072](ADR-072-먼저-알리기의-기본값은-알리지-않음이고-control-plane-기록에서-정한-신호만-화면-안에-올린다.md) | 먼저 알리기의 기본값은 알리지 않음이고 Control Plane 기록에서 정한 신호만 화면 안에 올린다 | backend, frontend | Accepted. 매일 루프 판정을 후보 기록에 더하는 부분은 [ADR-20261008 / daily-loop](archive/ADR-20261008-daily-loop.md) 이 정했고, 그 ADR 은 대체됐다 신호를 보이던 "지금 볼 것" 화면은 [기본 대화 하나 스펙](../features/chat/single-chat-ui/spec.md) 의 REQ4 가 기본 대화로 합쳤다. |
| [ADR-073](ADR-073-할-일은-에이전트가-제안하고-사람이-받아들인-것만-챙긴다.md) | 할 일은 에이전트가 제안하고 사람이 받아들인 것만 챙긴다 | backend, frontend, hermes | Accepted. 결정 1 은 [ADR-20261120 / agent-service-writes](../../backend/docs/adr/ADR-20261120-agent-service-writes.md) 가 사용자가 직접 시킨 할 일로 좁혔다 |
| [ADR-075](ADR-075-결과-전달은-묶음과-시도로-남기고-사용자가-저장된-결과만-다시-전달한다.md) | 결과 전달은 묶음과 시도로 남기고 사용자가 저장된 결과만 다시 전달한다 | backend, frontend | Accepted. ADR-040 의 「turn 이 실패해도 같은 결과로 다시 깨우지 않는다」 는 그대로 두고 사용자가 요청하는 복구를 더한다 |
| [ADR-080](ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md) | 먼저 살펴보기는 점검 대화의 turn 하나로 돌고 읽기 경계를 Control Plane 이 강제한다 | backend, frontend | Accepted. ADR-040 의 「부모는 맡긴 뒤 기다리지 않는다」 에 살펴보기 트리의 예외를 둔다. 맡길 곳을 커넥터 에이전트로 한정한 부분은 ADR-083 이 대체한다. 매일 깨우기에 맞춘 개정은 ADR-085 가 한다. 브라우저 예외는 [ADR-20261201 / browser-write-approval](../../backend/docs/adr/ADR-20261201-browser-write-approval.md) 이 카드 없는 누르기와 탭 열기·닫기로 넓힌다(아직 구현하지 않았다) |
| [ADR-082](ADR-082-먼저-살펴보기의-쓰기-도구는-관리자가-에이전트마다-켜고-커넥터-쓰기는-승인-카드로-보낸다.md) | 먼저 살펴보기의 쓰기 도구는 관리자가 에이전트마다 켜고, 커넥터 쓰기는 승인 카드로 보낸다 | backend, frontend | Accepted. 켠 에이전트에 한해 ADR-080 의 읽기 경계를 넓힌다. 맡길 곳을 커넥터 에이전트로 한정한 부분은 ADR-083 이 대체한다. 매일 깨우기에 맞춘 개정은 ADR-085 가 한다 |
| [ADR-083](ADR-083-커넥터는-사용자가-한-번-연결하고-자기-에이전트에-여럿-붙여-그-에이전트가-도구를-직접-부른다.md) | 커넥터는 사용자가 한 번 연결하고 자기 에이전트에 여럿 붙여 그 에이전트가 도구를 직접 부른다 | 공통 | Accepted. 새 연결에 대해 ADR-039, ADR-044, ADR-045 를, 커넥터 에이전트 부분에 대해 ADR-029, ADR-049, ADR-080, ADR-082 를 대체한다. 2026-10-15 사용자 결정으로 운영 연결 6개가 모두 `vault_stored` 이고 `connectorManaged` 에이전트가 없음을 확인한 뒤 옛 에이전트와 vault import 호환을 폐기했다. 처음 붙이기와 스킬 변경의 재시작 대기는 [ADR-20261007 / connector-live-reload](ADR-20261007-connector-live-reload.md) 가 대체한다. `single_binding` 을 선언한 커넥터의 연결이 에이전트 하나에만 붙는다는 예외는 [ADR-20261008 / connector-binding-guards](ADR-20261008-connector-binding-guards.md) 가 둔다 |
| [ADR-085](ADR-085-매일-깨우기는-예약-작업을-다시-쓰고-다섯-칸-보고를-지금-화면에-올린다.md) | 매일 깨우기는 예약 작업을 다시 쓰고 다섯 칸 보고를 지금 화면에 올린다 | backend, frontend | Accepted. ADR-074, 076, 078, 079, 080, 081, 082 의 매일 깨우기와 보고 계약을 개정한다. 보고를 "지금 볼 것" 화면에 올리는 부분은 [ADR-20261130 / room-results](ADR-20261130-room-results.md) 가 대체한다. |
| [ADR-086](ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md) | 셸과 파일 도구는 사용자별 docker 실행 공간에서만 돈다 | backend, frontend, hermes | Accepted. 운영 정책에 등록한 profile 에만 적용한다. 정책 밖 profile 의 local 허용은 [ADR-20261120 / no-local-shell](ADR-20261120-no-local-shell.md) 이 대체한다. ADR-082 의 남는 위험을 사용자 실행 공간 안으로 줄인다. ADR-029 의 「파일 접근을 격리하지 않는다」 전제는 실행 공간이 적용된 profile 에서 바뀐다. 사진 첨부를 실행 공간에 붙이는 방식은 ADR-091 이 정한다 |
| [ADR-089](ADR-089-커넥터는-식별자-인자를-선언하고-승인-카드는-그-값을-길이로-가리지-않는다.md) | 커넥터는 식별자 인자를 선언하고 승인 카드는 그 값을 길이로 가리지 않는다 | backend, frontend, hermes | Accepted. ADR-065 의 「가려진 인자」 에 커넥터 선언으로만 받는 예외를 더한다 |
| [ADR-091](ADR-091-사진-첨부는-사용자별로-저장하고-실행-공간에는-그-사용자만-붙인다.md) | 사진 첨부는 사용자별로 저장하고 실행 공간에는 그 사용자만 붙인다 | backend, hermes | Accepted. ADR-020 의 저장 경로와 ADR-086 의 전체 첨부 mount 를 바꾼다. 문서 첨부에도 같은 규칙을 쓴다(커리어 근거 설계, 아직 구현하지 않았다) |
| [ADR-092](ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-어휘와-정수-세부만-에이전트까지-전한다.md) | 승인한 실행의 실패는 커넥터가 선언한 오류 코드와 복구 어휘와 정수 세부만 에이전트까지 전한다 | backend, hermes | Accepted. ADR-043 의 공통 오류 어휘 옆에 커넥터가 선언한 코드와 복구 계약을 더하고 ADR-050 의 실패 결과 저장을 바꾼다 |
| [ADR-20261007 / connector-live-reload](ADR-20261007-connector-live-reload.md) | 커넥터를 붙이면 공유 gateway 의 MCP 설정 맞추기로 반영하고 Control Plane 이 두 주기 뒤 스스로 확인한다 | backend, hermes | Accepted. ADR-083 의 「붙이면 재시작 뒤 관리자 반영 완료로 READY」 를 첫 붙이기와 스킬 변경에서 대체한다. 값 교체와 다시 붙이기의 재시작 대기는 [ADR-20261120 / connector-auto-apply](ADR-20261120-connector-auto-apply.md) 가 대체한다 |
| [ADR-20261007 / connector-owner-attachments](ADR-20261007-connector-owner-attachments.md) | 사용자 첨부를 읽는 커넥터는 바인딩 주인의 첨부 디렉터리를 설치가 정한 env 로만 받는다 | backend, hermes | Accepted. ADR-091 의 사용자별 첨부 경계를 커넥터 MCP 서버까지 넓힌다. 확인하지 못했을 때의 붙이기 오류 코드는 [ADR-20261008 / connector-binding-guards](ADR-20261008-connector-binding-guards.md) 가 바꾼다 |
| [ADR-20261007 / memory-remember](ADR-20261007-memory-remember.md) | 사용자가 대화에서 직접 말한 사실은 에이전트가 바로 기억하고 그 밖은 제안으로 남긴다 | backend, frontend, hermes | Accepted. ADR-012 의 「사람이 받아들여야 저장된다」 와 「에이전트가 스스로 쓰는 경로를 두지 않는다」 를 개정한다. 바로 저장 조건의 근거 대조와 민감도, 오래된 대화 판정은 [ADR-20261008 / memory-remember-guard](ADR-20261008-memory-remember-guard.md) 이 개정한다. 색인에 제목만 실린다는 부분은 [ADR-20261008 / memory-facts](ADR-20261008-memory-facts.md) 이 개정한다. 조건이 어긋난 고치기를 확인으로 돌려준다는 부분은 2026-11-23 에 고치기 제안으로 바꿨다(본문에 적음). 낮추기만 하는 「제안만」 인자는 [ADR-20261201 / memory-propose-only](ADR-20261201-memory-propose-only.md) 가 더한다 |
| [ADR-20261007 / naver-blog-connector](ADR-20261007-naver-blog-connector.md) | 네이버 블로그 커넥터는 사용자의 Chrome 에 CDP 로 붙고, 임시저장은 승인한 뒤 백그라운드 작업으로 돈다 | backend, hermes | Accepted. ADR-083 의 바인딩으로 블로그 전용 profile 을 대신한다. 연결 칸의 CDP 주소와 CDP 주소마다의 잠금은 [ADR-20261007 / user-browser](ADR-20261007-user-browser.md) 가 바꾼다. 읽기 도구와 문체를 두는 곳은 [ADR-20261009 / naver-blog-primitives](../../hermes/docs/adr/ADR-20261009-naver-blog-primitives.md) 가 바꾼다 |
| [ADR-20261007 / numbering-scheme](ADR-20261007-numbering-scheme.md) | Flyway 는 UTC 시각 버전을 쓰고 ADR 은 결정 날짜와 슬러그로 구분한다 | 공통 | Accepted. ADR 제목 머리와 파일을 옮기지 않는다는 부분은 [ADR-20261009 / adr-per-module](ADR-20261009-adr-per-module.md) 이 개정한다 |
| [ADR-20261007 / user-browser](ADR-20261007-user-browser.md) | 사용자마다 브라우저 하나를 Control Plane 이 관리하고, 커넥터는 바인딩이 준 중계 주소로만 닿는다 | backend, frontend, hermes | Accepted. [ADR-20261007 / naver-blog-connector](ADR-20261007-naver-blog-connector.md) 의 CDP 주소 연결 칸을 바꾼다. 접근 표식을 만드는 방법은 [ADR-20261008 / browser-gateway-token](../../backend/docs/adr/ADR-20261008-browser-gateway-token.md) 이 바꾼다 |
| [ADR-20261008 / agent-memory-grants-admin](ADR-20261008-agent-memory-grants-admin.md) | 관리자가 에이전트의 Memory collection 을 한 번에 바꾸고, 바꾼 것은 누가 언제를 표에 남긴다 | backend, frontend | Accepted. ADR-053 의 「다음」 에 적은 관리 경로를 정한다. 기록을 지우지 않는다는 부분은 지운 에이전트를 정리할 때에 한해 [ADR-20261009 / agent-purge](../../backend/docs/adr/ADR-20261009-agent-purge.md) 가 대체한다. 민감 허용과 `SENSITIVE_CHANGED` 기록은 [ADR-20261103 / memory-sensitivity-removal](ADR-20261103-memory-sensitivity-removal.md) 이 대체한다. |
| [ADR-20261008 / connector-binding-guards](ADR-20261008-connector-binding-guards.md) | 커넥터는 연결 하나를 에이전트 하나에만 붙이라고, 실행 공간이 있는 profile 에만 붙이라고 선언할 수 있다 | 공통 | Accepted. ADR-083 의 「연결은 여러 에이전트에 붙는다」 에 커넥터가 고르는 예외를 둔다 |
| [ADR-20261008 / connector-card](ADR-20261008-connector-card.md) | 커넥터 아이콘은 plugin 안의 파일을 카탈로그에 실어 같은 출처의 이미지로만 그리고, 링크는 https 만 받는다 | 공통 | Accepted. ADR-043 의 `connector.json` 에 화면용 선택 칸을 더한다 |
| [ADR-20261008 / cron-to-task](ADR-20261008-cron-to-task.md) | Hermes cron 자동화는 예약 작업으로 옮기고, 결과는 assistant 안에서만 받는다 | backend, frontend | Accepted. ADR-076 의 예약 작업에 모델 단계와 「보고할 것 없음」 완료를 더한다 |
| [ADR-20261008 / default-toolsets](ADR-20261008-default-toolsets.md) | 기본 에이전트는 web 과 셸, 파일, 코드 실행을 켜고 시작하되 셸 계열은 실행 공간이 있을 때만 켠다 | 공통 | Accepted. ADR-086 의 도구 저장에 local 로 돌리지 않는 쓰기를 더한다. 「사람의 저장은 local 로 켠다」 전제는 [ADR-20261120 / no-local-shell](ADR-20261120-no-local-shell.md) 이 대체한다. 선언한 플러그인의 전문 에이전트 예외는 [ADR-20261201 / specialist-sandbox](ADR-20261201-specialist-sandbox.md) 가 둔다 |
| [ADR-20261008 / memory-facts](ADR-20261008-memory-facts.md) | 짧은 개인 기억은 본문까지 "개인 사실 구역"에 싣고, 답마다 참고한 기억을 사용자에게 보인다 | backend, frontend | Accepted. [ADR-20261007 / memory-remember](ADR-20261007-memory-remember.md) 의 "색인에 제목이 실린다" 를 개정하고 ADR-015 에 예외를 둔다. 옛 값과 새 값이 함께 실리는 문제는 [ADR-20261015 / memory-link](archive/ADR-20261015-memory-link.md) 가 푼다. 민감 허용과 민감도 `NORMAL` 조건은 [ADR-20261103 / memory-sensitivity-removal](ADR-20261103-memory-sensitivity-removal.md) 이 없앤다. |
| [ADR-20261008 / memory-remember-guard](ADR-20261008-memory-remember-guard.md) | 바로 저장은 모델이 다듬은 본문도 받고, 부정이 뒤집힌 글과 민감해 보이는 글과 오래된 대화만 제안으로 내린다 | backend, frontend | Accepted. [ADR-20261007 / memory-remember](ADR-20261007-memory-remember.md) 의 바로 저장 조건 2 와 5 를 개정한다. 민감도를 모델이 준 값 그대로 저장한다는 부분은 [ADR-20261103 / memory-sensitivity-removal](ADR-20261103-memory-sensitivity-removal.md) 이 대체한다. `sensitive` 는 제안으로 내리는 데만 쓴다. |
| [ADR-20261008 / read-data-flow](ADR-20261008-read-data-flow.md) | 커넥터 READ 결과는 가는 곳마다 따로 판정하고, 판정하지 못하는 길은 감수로 적는다 | 공통 | Accepted. ADR-083 과 ADR-086 의 「감당할 것」 을 흐름마다 나눠 적는다 |
| [ADR-20261008 / tool-catalog-visibility](ADR-20261008-tool-catalog-visibility.md) | 관리자는 그룹의 도구 선택 목록을 정하고 숨김은 활성 상태를 바꾸지 않는다 | backend, frontend | Accepted. ADR-029의 도구 조회와 저장에 그룹별 숨김을 더한다 |
| [ADR-20261009 / adr-per-module](ADR-20261009-adr-per-module.md) | ADR 은 지키는 코드의 모듈에 두고, 여러 모듈에 걸친 것과 작성 규칙만 루트에 둔다 | 공통 | Accepted. [ADR-20261007 / numbering-scheme](ADR-20261007-numbering-scheme.md) 의 ADR 제목 머리와 파일을 옮기지 않는다는 부분을 개정한다 |
| [ADR-20261009 / connector-install-drift](ADR-20261009-connector-install-drift.md) | 서버 정의의 `tools` 어긋남은 그 커넥터만 막고, Control Plane 이 어긋난 바인딩을 찾아 다시 설치한다 | 공통 | Accepted. ADR-083 의 바인딩 판정과 [ADR-20261007 / connector-live-reload](ADR-20261007-connector-live-reload.md) 의 반영 예정 확인을 보완한다 |
| [ADR-20261009 / docs-per-module](ADR-20261009-docs-per-module.md) | 문서는 모듈마다 정해진 파일 몇 개로 두고, 코드가 가진 값은 옮겨 적지 않는다 | 공통 | Accepted. [ADR-20261009 / adr-per-module](ADR-20261009-adr-per-module.md) 의 자리 규칙을 문서 전체로 넓힌다. 모듈 prd 와 flow 를 두는 부분은 [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md) 가 대체한다 |
| [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md) | 문서는 기능마다 한 파일로 두고 모듈 docs 에는 모듈 안의 규칙만 남긴다 | 공통 | Accepted. [ADR-20261009 / docs-per-module](ADR-20261009-docs-per-module.md) 의 모듈 prd 와 flow 를 두는 부분을 대체한다. 기능 폴더(스펙, 설계, 계획) 예외는 [ADR-20261102 / feature-loop](ADR-20261102-feature-loop.md) 가 더한다 |
| [ADR-20261009 / skill-package](ADR-20261009-skill-package.md) | 스킬은 zip 묶음으로도 올리고, 스크립트는 실행 공간이 있는 에이전트에만 받는다 | 공통 | Accepted. ADR-034 의 스크립트 기각을 대체한다. 「정책 밖 셸은 local 로 돈다」 전제는 [ADR-20261120 / no-local-shell](ADR-20261120-no-local-shell.md) 이 대체한다 |
| [ADR-20261009 / workspace-explorer](ADR-20261009-workspace-explorer.md) | 실행 공간 파일은 Control Plane 이 읽기 전용으로 붙여 주인에게만 보이고, 지우기는 운영의 권한 도우미에 맡긴다 | backend, frontend | Accepted. ADR-086 의 사용자별 `/workspace` 를 사람이 보는 길이다. HTML 미리보기는 ADR-027 의 격리를 쓴다 |

| [ADR-20261010 / financial-execution-guard](ADR-20261010-financial-execution-guard.md) | 금융 실행 내용은 승인 이력에 묶어 불변으로 저장한다 | backend, hermes | Accepted. "적용 범위" 의 닫힌 경로는 [ADR-20261013 / financial-order-opening](ADR-20261013-financial-order-opening.md) 이 일반 주문에 한해 연다. |
| [ADR-20261011 / content-snapshot-job](ADR-20261011-content-snapshot-job.md) | 승인한 원고는 불변 참조와 예약 job으로 한 번만 저장한다 | backend, hermes | Accepted |
| [ADR-20261012 / conversation-grant](ADR-20261012-conversation-grant.md) | 승인 카드에서 도구를 그 대화에서만 계속 허용할 수 있고, 커넥터가 도구마다 연다고 선언한 것만 받는다 | backend, frontend, hermes | Accepted. ADR-050 의 상시 허락 옆에 대화 범위의 허락을 더한다. `conversation_grant` 를 선언한 도구만 열고 ADR-065 의 `outbound` 도구는 선언해도 닫는다. 저장 자리는 [ADR-20261102 / table-reduce-r2](../../backend/docs/adr/archive/ADR-20261102-table-reduce-r2.md) 가 승인 줄의 `grant_*` 칸으로 고친다 |
| [ADR-20261012 / financial-unsent-proof](ADR-20261012-financial-unsent-proof.md) | 소비하지 않은 금융 ticket 은 미전송의 증거로 보고 결과 불명 대신 실패로 끝낸다 | backend, hermes | Accepted. [ADR-20261010 / financial-execution-guard](ADR-20261010-financial-execution-guard.md) 의 claim 위에 선다. 2026-11-01 개정 절이 claim 없이 온 성공 응답을 `UNKNOWN` 으로 바꾼다 |
| [ADR-20261013 / financial-order-opening](ADR-20261013-financial-order-opening.md) | 토스 일반 주문의 생성과 취소를 준비 도구 하나로 열고, 계좌는 한 사용자에게만 묶는다 | backend, frontend, hermes | Accepted. [ADR-20261010 / financial-execution-guard](ADR-20261010-financial-execution-guard.md) 와 [ADR-20261012 / financial-unsent-proof](ADR-20261012-financial-unsent-proof.md) 위에 선다. ADR-049 의 「`FINANCIAL` 은 wrapper 뒤에 연다」 와 [ADR-20261010 / financial-execution-guard](ADR-20261010-financial-execution-guard.md) 의 「경로를 열지 않는다」 를 일반 주문의 생성과 취소에 한해 개정한다. 2026-11-03 개정 절이 같은 의도 차단의 상태를 모델에게 밝히고, 기한이 지난 승인 대기는 막지 않게 한다 |
| [ADR-20261013 / unknown-retry-key](ADR-20261013-unknown-retry-key.md) | 결과를 모르는 승인 실행은 커넥터가 선언한 오류 코드와 재시도 식별자 하나만 에이전트까지 전한다 | backend, hermes | Accepted. ADR-092 의 「`outcome_unknown` 은 객체 항목을 쓸 수 없다」 를 개정한다. ADR-050 의 자동 재전송 금지는 그대로다 |
| [ADR-20261015 / memory-maintenance](ADR-20261015-memory-maintenance.md) | 기억 정비는 신호를 쌓아 규칙으로 처리하고, 처음 4주는 제안만 기록한 뒤 정밀도를 보고 자동으로 바꾼다 | backend, frontend | Accepted. 아직 구현하지 않았다. [ADR-20261007 / decision-feedback](../../backend/docs/adr/ADR-20261007-decision-feedback.md) 에 「참고한 기억」 단추 사건을 더한다 |
| [ADR-20261016 / code-rules](ADR-20261016-code-rules.md) | 규칙의 까닭과 예외는 번호 문서가, 실행 조건은 검사 코드가 갖는다 | 공통 | Accepted. ADR-042의 설명 소유권과 [ADR-20261009 / docs-per-module](ADR-20261009-docs-per-module.md)의 문서 배치 예외를 보완한다 |
| [ADR-20261020 / blog-photo-eval](ADR-20261020-blog-photo-eval.md) | 블로그 사진 이해는 운영 왕복으로 평가하고 규칙으로 판정한다 | backend, hermes | Accepted. 본문 없는 단계 사건에 `referenced` 와 `inspected` 를 더한다 |
| [ADR-20261026 / plugin-naming](ADR-20261026-plugin-naming.md) | 「커넥터」 는 화면과 문서에서 「플러그인」 이고, 코드 식별자는 `connector` 를 그대로 쓴다 | backend, frontend, hermes | Accepted. 아직 구현하지 않았다. [ADR-20261026 / remote-mcp-plugin](../../hermes/docs/adr/ADR-20261026-remote-mcp-plugin.md) 의 옮기는 순서 셋째 단계에서 바꾼다 |
| [ADR-20261101 / artifact-vault](ADR-20261101-artifact-vault.md) | 사용자가 보관한 결과물은 chat_artifact 의 보관 사본 행에 암호화해 두고 대화와 따로 남긴다 | backend, frontend | Accepted. PR 1(HTML·CSS 선택 보관)만 구현했다. 이미지 묶음과 자동 보관은 아직이다 |
| [ADR-20261101 / model-setting](ADR-20261101-model-setting.md) | 그룹에 모델 설정 하나를 두어 모든 에이전트가 따르고, 사용자는 ChatGPT 의 Thinking 슬라이더 칸으로만 고른다 | backend, frontend | Accepted. 구현을 마쳤다. ADR-054 의 에이전트 기본 모델과 ADR-030 의 대화 직접 선택을 대체했다. 고르는 모양(슬라이더)은 [ADR-20261119 / tier-model-names](ADR-20261119-tier-model-names.md) 가 대체한다. 단계표 하나는 [ADR-20261201 / personal-subscription](ADR-20261201-personal-subscription.md) 이 범주마다 단계표로 바꾼다(아직 구현하지 않았다) |
| [ADR-20261101 / proactive-suggestion](ADR-20261101-proactive-suggestion.md) | 먼저 살펴보기는 기억 위의 읽기 전용 깨우기와 제안 카드로 줄이고, 저장은 새 테이블 없이 할 일의 제안 상태와 기존 반응 기록으로 한다 | backend, frontend | Accepted. 옮기는 순서를 모두 구현했다. [ADR-20261007 / value-evaluation](archive/ADR-20261007-value-evaluation.md), [ADR-20261008 / daily-loop](archive/ADR-20261008-daily-loop.md) 와 backend 의 autonomy-policy 를 대체했다. 옛 테이블 삭제(7 단계)와 발견·문제 후보 테이블 삭제도 끝났다. 기억 후보의 민감도 조건은 [ADR-20261103 / memory-sensitivity-removal](ADR-20261103-memory-sensitivity-removal.md) 이 없앤다. |
| [ADR-20261102 / feature-loop](ADR-20261102-feature-loop.md) | 기능 스펙은 기능 파일 옆 `docs/features/<id>/spec.md` 에 두고, PR 의 독립 리뷰는 verify 로 한다 | 공통 | Accepted. [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md) 의 하위 디렉터리 금지에 기능 폴더 예외(스펙, 설계, 계획)를 더한다. 독립 verify 는 기능 루프 PR 과 위험 라벨 PR 만 받는다. 새 스펙과 설계의 ID 는 REQ1, DECISION1 이다(2026-11-03 개정). PR 은 처음부터 Ready 로 연다(2026-11-30 개정). 독립 verify 를 받는 PR 은 verify 를 통과한 뒤에 연다(2026-12-02 개정) |
| [ADR-20261103 / memory-sensitivity-removal](ADR-20261103-memory-sensitivity-removal.md) | 기억의 민감 구분을 없애고, 같은 글이 같은 값이어야 하는 칸은 주인 key 의 HMAC 으로 둔다 | backend, frontend | Accepted. ADR-052 의 민감도, ADR-053 의 민감 허용 조건, [ADR-20261008 / agent-memory-grants-admin](ADR-20261008-agent-memory-grants-admin.md) 의 민감 허용을 대체하고 ADR-055 의 남은 옛 key 읽기를 거둔다. 옛 칸 여섯 개는 배포를 확인한 뒤 지웠다 |
| [ADR-20261105 / event-watch](ADR-20261105-event-watch.md) | 사건 감지는 Control Plane 이 실행 밖에서 플러그인의 목록을 식별자와 받은 시각, 라벨만 받아 보고, 새 항목이 있을 때만 읽기 경계의 살펴보기를 연다 | backend, frontend, hermes | Accepted. ADR-080 의 읽기 경계와 ADR-085 의 깨우기 제한 위에 계기 `EVENT` 를 더한다 |
| [ADR-20261110 / agent-introduction](ADR-20261110-agent-introduction.md) | 에이전트의 한 줄 소개를 사람이 쓰는 칸으로 다시 두고, 할 수 있는 일은 읽을 때 모은다 | backend, frontend | Accepted. ADR-036 의 소개를 없앤 부분을 대체한다 |
| [ADR-20261110 / naver-shopping-connector](ADR-20261110-naver-shopping-connector.md) | 네이버 쇼핑은 내 브라우저로 화면의 상태 JSON 을 읽고, 쇼핑 도구는 사람이 연 대화에서만 부른다 | backend, hermes | Accepted. [ADR-20261007 / user-browser](ADR-20261007-user-browser.md) 의 브라우저와 중계를 쓰고, ADR-080 의 살펴보기 읽기 경계 옆에 도구 단위의 `attended_only` 경계를 더한다. 요청당 검색 횟수는 네이버 쇼핑 스펙 DECISION34 가 대체한다 |
| [ADR-20261110 / test-layout](ADR-20261110-test-layout.md) | 테스트는 주인 모듈 안에 두고, 여러 모듈에 걸친 것만 루트 `test/` 에 남긴다 | 공통 | Accepted |
| [ADR-20261111 / connector-handoff](ADR-20261111-connector-handoff.md) | 플러그인이 사람에게 화면을 넘기면 fos-ctx 가 결과의 칸을 알리고, 대화의 카드와 「다 했어요」 로 이어 간다 | backend, hermes, web | Accepted. ADR-026 의 묻는 카드처럼 기다리지 않고, ADR-070 의 `notification` 에 종류 하나를 더한다. 카드가 새 창을 여는 부분은 [ADR-20261112 / handoff-drawer](../../web/docs/adr/ADR-20261112-handoff-drawer.md) 가 대체한다 |
| [ADR-20261113 / purchase-checkout](ADR-20261113-purchase-checkout.md) | 구매는 사용자 상한 안에서 매번 승인한 주문서까지만 채우고, 금융 승인 틀에 위험도 `PURCHASE` 로 얹는다 | backend, frontend, hermes | Accepted. [ADR-20261010 / financial-execution-guard](ADR-20261010-financial-execution-guard.md) 의 틀에 주문서 종류를 더하고, [ADR-20261110 / naver-shopping-connector](ADR-20261110-naver-shopping-connector.md) 의 「읽기 도구는 누르지 않는다」 에 옵션 드롭다운 열기 예외를 둔다. 구매 상한은 [ADR-20261121 / purchase-approval](ADR-20261121-purchase-approval.md) 이 대체한다 |
| [ADR-20261116 / browser-lock](ADR-20261116-browser-lock.md) | 「내 브라우저」 는 에이전트와 사람 가운데 하나가 쥐고, 사람이 쥔 동안 중계가 에이전트를 거절해 넘기기로 끝낸다 | backend, frontend, hermes | Accepted. [ADR-20261007 / user-browser](ADR-20261007-user-browser.md) 의 중계 위에 잠금을 더하고, [ADR-20261111 / connector-handoff](ADR-20261111-connector-handoff.md) 의 넘기기 어휘에 `human_browser` 와 탭 없는 넘기기를 더한다 |
| [ADR-20261116 / run-steer](ADR-20261116-run-steer.md) | 답이 도는 중 입력창 글은 대기 줄에 먼저 두고 루트 실행에 steer 하며, 넣지 못한 글은 말풍선을 붙인 채 대기 줄로 되돌린다 | backend, frontend | Accepted. 운영 활성화는 [대화의 「응답 중 대기열」](../features/chat/chat/README.md#응답-중-대기열) 결정으로 대체됐다. 설정을 다시 켰을 때 이 ADR 을 따른다 |
| [ADR-20261117 / native-delegation-wake](ADR-20261117-native-delegation-wake.md) | Hermes 내장 위임의 끝은 profile 플러그인 hook 이 Control Plane 에 알리고, Control Plane 이 맡긴 에이전트의 결과와 같은 자동 turn 으로 전한다 | backend, frontend, hermes | Accepted. ADR-040 의 깨우기를 내장 위임으로 넓힌다 |
| [ADR-20261119 / file-space-put](ADR-20261119-file-space-put.md) | 에이전트가 「내 파일」 에 넣는 파일은 Control Plane 이 실행 공간과 대화 폴더에서 읽어 보관함에 넣는다 | backend, frontend | Accepted. [ADR-20261101 / artifact-vault](ADR-20261101-artifact-vault.md) 의 대상과 파일 하나 상한을 넓힌다 |
| [ADR-20261119 / generated-image](ADR-20261119-generated-image.md) | 비서가 만든 그림은 fos-ctx 가 Control Plane 에 올리고 대화의 결과물로 묶는다 | backend, frontend, hermes | Accepted. ADR-027 의 답에 묶는 결과물에 그림을 더한다 |
| [ADR-20261119 / image-gen-defaults](ADR-20261119-image-gen-defaults.md) | 기본 비서의 「그림 만들기」 는 Control Plane 이 켜고 이미지 서비스를 함께 넣으며 사람이 없는 실행에서는 막는다 | backend, hermes | Accepted. [ADR-20261008 / default-toolsets](ADR-20261008-default-toolsets.md) 의 기본 도구에 `image_gen` 을 더한다 |
| [ADR-20261119 / tier-model-names](ADR-20261119-tier-model-names.md) | 모델 단계를 고르는 곳에는 모든 사용자에게 그 단계의 모델과 강도를 보이고, 고르는 모양은 세로 목록으로 한다 | backend, frontend | Accepted. ADR-063 의 단계 목록 값과 [ADR-20261101 / model-setting](ADR-20261101-model-setting.md) 의 슬라이더 모양을 대체한다 |
| [ADR-20261120 / connector-auto-apply](ADR-20261120-connector-auto-apply.md) | 재시작 대기는 그 서버만 껐다 켜거나 gateway 재기동을 알아채 스스로 반영하고, 재시작은 운영 정기 작업이 한다 | backend, frontend, hermes | Accepted. [ADR-20261007 / connector-live-reload](ADR-20261007-connector-live-reload.md) 의 값 교체 재시작 대기와 ADR-083 의 「반영」 행에서 값 교체, 다시 붙이기, 관리자 반영 완료를 대체한다 |
| [ADR-20261120 / connector-oauth](ADR-20261120-connector-oauth.md) | 플러그인 OAuth 는 대시보드 plugin 이 아는 제공자만 쓰고, 만료 토큰은 Control Plane 의 토큰 통로로 받는다 | backend, hermes | Accepted. [ADR-043](../../backend/docs/adr/ADR-043-커넥터는-plugin-의-connector-json-으로-선언하고-control-plane-은-범용-흐름만-갖는다.md) 의 일부를 바꾼다. refresh token 의 자리는 [ADR-20261202 / connector-secrets](ADR-20261202-connector-secrets.md) 가 대체한다(아직 구현하지 않았다) |
| [ADR-20261120 / generated-image-draft](ADR-20261120-generated-image-draft.md) | 만든 그림은 사진 첨부 사본으로 블로그 원고에 넣는다 | backend, hermes | Accepted. [ADR-20261119 / generated-image](ADR-20261119-generated-image.md) 의 그림 행을 원고의 사진 판정에 잇되 원고의 두 지문은 바꾸지 않는다 |
| [ADR-20261120 / image-source](ADR-20261120-image-source.md) | 그림을 고칠 바탕 사진은 모델이 가리키고 fos-ctx 가 Control Plane 에서 받아 넘긴다 | backend, hermes | Accepted. [ADR-20261119 / generated-image](ADR-20261119-generated-image.md) 의 hook 에 받기를 더하고 ADR-091 의 사진 권한은 넓히지 않는다 |
| [ADR-20261120 / link-image-source](ADR-20261120-link-image-source.md) | 사용자가 보낸 링크의 사진은 Control Plane 이 대화에 있는지 확인하고 허용 목록 없이 공개 주소에서만 받는다 | backend, hermes | Accepted. [ADR-20261120 / image-source](ADR-20261120-image-source.md) 의 받기 길에 `link:` 가리킴을 더한다. 비서가 찾은 주소를 받지 않는 부분은 [ADR-20261121 / found-link-image-source](ADR-20261121-found-link-image-source.md) 가 대체했다 |
| [ADR-20261120 / no-local-shell](ADR-20261120-no-local-shell.md) | 셸 계열 도구는 local 로 켜지 않고, 정책 밖 profile 의 셸은 끈다 | backend, hermes | Accepted. ADR-086 의 「정책에 없는 profile 은 local 로 둔다」 를 대체한다 |
| [ADR-20261120 / server-secret](ADR-20261120-server-secret.md) | 서버 비밀값은 KEK 로 감싸 데이터베이스에 두고 관리자 화면에서 바꾼다 | backend, frontend, hermes | Accepted. [ADR-20261008 / data-encryption](../../backend/docs/adr/ADR-20261008-data-encryption.md) 의 KEK 교체 대상에 `server_secret` 을 더한다 |
| [ADR-20261120 / web-push](ADR-20261120-web-push.md) | 알림을 그대로 웹 푸시로 보내고 기기는 사용자 줄의 JSON 칸에 두며 암호화는 JDK 로 한다 | backend, frontend | Accepted. ADR-070 의 알림 원장에 바깥 채널을 더하고 ADR-072 의 열린 질문 셋에 답한다 |
| [ADR-20261121 / acp-runtime](ADR-20261121-acp-runtime.md) | 실행 port 를 런타임에 묶이지 않게 두고 두 번째 런타임은 ACP 구현 하나로 붙인다 | backend, frontend | Accepted. ADR-001 옆에 다른 런타임을 붙이는 경계를 정한다. ADR-086 과 [ADR-20261120 / no-local-shell](ADR-20261120-no-local-shell.md) 은 Hermes profile 에 그대로 적용하고, 다른 런타임의 명령 실행 권한 요청은 거절한다. 2026-11-30 에 비교 대상 런타임(OpenClaw, ZeroClaw)을 붙이지 않기로 바꿔 실행 port 경계와 제품에 묶이지 않는 ACP 구현만 남겼다 |
| [ADR-20261121 / found-link-image-source](ADR-20261121-found-link-image-source.md) | 비서가 찾은 주소의 사진은 fos-ctx 가 결과에서 뽑아 알린 주소일 때만 받는다 | backend, hermes | Accepted. [ADR-20261120 / link-image-source](ADR-20261120-link-image-source.md) 의 「비서가 찾은 주소는 받지 않는다」 를 대체한다 |
| [ADR-20261121 / purchase-approval](ADR-20261121-purchase-approval.md) | 구매는 매번 승인받고 결제 직전에 승인 금액을 확인한다 | backend, frontend, hermes | Accepted. [ADR-20261113 / purchase-checkout](ADR-20261113-purchase-checkout.md) 의 상한 관련 결정을 대체한다 |
| [ADR-20261128 / agent-browser](ADR-20261128-agent-browser.md) | 에이전트는 Control Plane 내장 도구로 요청자의 「내 브라우저」 를 쓰고, 바꾸는 동작은 먼저 살펴보기에서도 승인 카드로만 한다 | backend, frontend | Accepted. ADR-080 의 읽기 경계와 ADR-082 의 쓰기 설정에 브라우저 예외를 둔다. [ADR-20261007 / user-browser](ADR-20261007-user-browser.md) 가 미룬 범용 브라우저 길을 정한다. 「탭이나 화면을 바꾸는 동작은 늘 승인 카드」 는 [ADR-20261201 / browser-write-approval](../../backend/docs/adr/ADR-20261201-browser-write-approval.md) 이 쓰기 단계로 좁힌다(아직 구현하지 않았다) |
| [ADR-20261129 / plugin-safety-boundary](ADR-20261129-plugin-safety-boundary.md) | 사이트 화면 탐색은 범용 「내 브라우저」 조작이 맡고, 플러그인 코드는 틀리면 안 되는 안전 경계만 맡는다 | backend, hermes | Accepted |
| [ADR-20261130 / morning-briefing](ADR-20261130-morning-briefing.md) | 아침 브리핑은 기본으로 켜고 기본 대화에서 도는 살펴보기 계기 하나로 둔다 | backend, frontend | Accepted. 구현했다([`proactive.md`](../features/proactive/proactive/README.md) 의 「아침 브리핑」). ADR-072 의 알리지 않음과 ADR-085 의 매일 깨우기 기본 꺼짐에 브리핑 예외를 둔다. 플러그인의 꼭 넣을 줄은 [ADR-20261130 / plugin-routines](ADR-20261130-plugin-routines.md) 가 예외로 둔다 |
| [ADR-20261130 / plugin-routines](ADR-20261130-plugin-routines.md) | 플러그인이 정기 작업과 브리핑 줄 도구를 선언하면 Control Plane 이 서비스를 모른 채 작업을 만들고 그 줄을 브리핑에 꼭 넣는다 | backend, hermes | Accepted. 아직 구현하지 않았다 |
| [ADR-20261130 / room-results](ADR-20261130-room-results.md) | 사람이 없을 때 생긴 결과와 확인할 일은 기본 대화 하나에 모은다 | backend, frontend | Accepted. ADR-078 을 대체한다. 예약 작업의 자리와 옮긴 줄, 알림 줄, 할 일 카드와 옆 패널의 두 절, 대화를 하나로 좁히는 일을 구현했다. ADR-085 의 보고 카드는 기본 대화의 옮긴 줄이 대신한다 |
| [ADR-20261201 / feature-areas](ADR-20261201-feature-areas.md) | 기능 문서는 영역 폴더 아래 기능 폴더 하나에 두고 README 맨 위에 진행 상태를 적는다 | 공통 | Accepted. [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md) 의 기능 파일 자리와 [ADR-20261102 / feature-loop](ADR-20261102-feature-loop.md) 의 기능 폴더 자리를 대체한다 |
| [ADR-20261201 / financial-no-limits](ADR-20261201-financial-no-limits.md) | 금융 주문의 금액 상한을 없애고 주문마다 승인받는다 | backend, frontend, hermes | Accepted |
| [ADR-20261201 / memory-propose-only](ADR-20261201-memory-propose-only.md) | 기억 도구의 「제안만」 은 바로 저장을 낮추기만 하고, 맡긴 일의 기억 기록은 결과를 받은 비서 답에 보인다 | backend, frontend, hermes | Accepted. 아직 구현하지 않았다([블로그 문체 설계](../features/connectors/naver-blog-connector/design.md)). [ADR-20261007 / memory-remember](ADR-20261007-memory-remember.md) 에 낮추기만 하는 인자를 더한다 |
| [ADR-20261201 / message-pages](ADR-20261201-message-pages.md) | 대화 기록은 메시지 번호 커서로 30개씩 나눠 받고, 다시 생성한 답의 앞 버전은 함께 주되 세지 않는다 | backend, frontend | Accepted. 아직 구현하지 않았다 |
| [ADR-20261201 / personal-subscription](ADR-20261201-personal-subscription.md) | 모델은 범주마다 단계표를 두고, 개인 구독 범주는 사용자 자기 토큰으로 그 사용자의 비공개 profile 에서만 돈다 | backend, frontend, hermes | Accepted. 아직 구현하지 않았다. ADR-002 의 AI 계정 함께 쓰기에 개인 구독 예외를 두고, [ADR-20261101 / model-setting](ADR-20261101-model-setting.md) 의 단계표 하나를 범주마다 단계표로 바꾼다 |
| [ADR-20261201 / publish-images](ADR-20261201-publish-images.md) | main 에 들어온 commit 의 backend, web, 배포 묶음 이미지를 출처 증명과 함께 GHCR 에 게시한다 | 공통 | Accepted |
| [ADR-20261201 / saved-login](ADR-20261201-saved-login.md) | 사이트 로그인 정보는 주인의 데이터 key 로 감싸 보관하고, 꺼낼 때마다 값 없이 기록한다 | backend, frontend | Accepted. 보관, 목록, 기록을 구현했다. 저장을 부르는 카드 로그인과 꺼내는 다시 로그인은 아직 구현하지 않았다 |
| [ADR-20261201 / service-timezone](ADR-20261201-service-timezone.md) | 서비스의 모든 시각을 설정 값 하나(Asia/Seoul)로 해석하고 작업마다 시간대를 저장하지 않는다 | backend, frontend | Accepted. 아직 구현하지 않았다. ADR-085 와 [ADR-20261105 / event-watch](ADR-20261105-event-watch.md) 의 시간대 고르기, [ADR-20261016 / task-schedule-columns](../../backend/docs/adr/ADR-20261016-task-schedule-columns.md) 의 작업별 시간대를 대체한다 |
| [ADR-20261201 / specialist-sandbox](ADR-20261201-specialist-sandbox.md) | 셸 실행 공간을 선언한 플러그인의 전문 에이전트는 정책이 받을 때 셸·파일·코드 실행을 켜고 만든다 | backend, frontend, hermes | Accepted. [ADR-20261008 / default-toolsets](ADR-20261008-default-toolsets.md) 의 「사용자가 만드는 에이전트는 쓰지 않는다」 에 예외를 둔다. 아직 구현하지 않았다 |
| [ADR-20261202 / attachment-inspect-tool](ADR-20261202-attachment-inspect-tool.md) | 지난 사진의 원본은 지금 실행에 묶인 plugin 도구가 이미지 결과로 다시 읽는다 | backend, hermes | Accepted. [ADR-20261010 / attachment-inspect](archive/ADR-20261010-attachment-inspect.md) 의 오래 남길 결정을 옮겼다 |
| [ADR-20261202 / ci-job-selection](ADR-20261202-ci-job-selection.md) | PR CI 는 바뀐 경로로 돌릴 job 을 고르고, 필수 검사는 이름을 그대로 둔 채 판정 job 이 건너뛴 까닭까지 본다 | 공통 | Accepted. [ADR-20261012 / ci-path-filter](archive/ADR-20261012-ci-path-filter.md) 의 오래 남길 결정을 옮겼다 |
| [ADR-20261202 / connector-secrets](ADR-20261202-connector-secrets.md) | 사용자 연결 값은 주인의 데이터 key 로 데이터베이스에 두고, 주인의 실행 중 도구 호출에만 내준다 | backend, frontend, hermes | Accepted. 아직 구현하지 않았다. [ADR-20261103 / connector-vault-key](../../hermes/docs/adr/ADR-20261103-connector-vault-key.md) 와 [ADR-20261120 / connector-oauth](ADR-20261120-connector-oauth.md) 의 refresh token 자리를 대체한다 |
| [ADR-20261202 / memory-supersede](ADR-20261202-memory-supersede.md) | 옛 기억은 지우지 않고 대체 표시 하나로 주입과 검색에서 빼며, 저장할 때 LLM 이 이웃 기억을 덮어쓰지 않는다 | backend, frontend | Accepted. [ADR-20261015 / memory-link](archive/ADR-20261015-memory-link.md) 의 오래 남길 결정을 옮겼다 |
| [ADR-20261202 / repo-and-runtime-boundary](ADR-20261202-repo-and-runtime-boundary.md) | 저장소 하나에 backend 와 web 을 두고, Control Plane 은 Java 로 만들어 Hermes 를 HTTP 로만 쓴다 | 공통 | Accepted. [ADR-005](archive/ADR-005-기존-개인-저장소의-스택을-그대로-쓴다.md) 의 오래 남길 결정을 옮겼다 |

## 보관

결정 전체가 대체되거나 퇴역한 ADR 이다. 파일은 `archive/` 에 있다.

| 식별자 | 제목 | 층 | 상태 |
| --- | --- | --- | --- |
| [ADR-005](archive/ADR-005-기존-개인-저장소의-스택을-그대로-쓴다.md) | 기존 개인 저장소의 스택을 그대로 쓴다 | 공통 | Superseded ([ADR-20261202 / repo-and-runtime-boundary](ADR-20261202-repo-and-runtime-boundary.md)) |
| [ADR-058](archive/ADR-058-기존-개인-지식-저장소는-주인이-검토한-묶음을-화면에서-올려-들여온다.md) | 기존 개인 지식 저장소는 주인이 검토한 묶음을 화면에서 올려 들여온다 | backend, frontend | Retired. 목적지 대조 미완료. 사용자 결정으로 원본·아카이브 퇴역, 도구 제거, 기존 출처 보존 |
| [ADR-078](archive/ADR-078-예약-작업의-결과는-실행마다-새-대화가-기본이고-목록은-작업으로-묶는다.md) | 예약 작업의 결과는 실행마다 새 대화가 기본이고 목록은 작업으로 묶는다 | backend, frontend | Superseded ([ADR-20261130 / room-results](ADR-20261130-room-results.md)) |
| [ADR-20261007 / value-evaluation](archive/ADR-20261007-value-evaluation.md) | 가치 판단은 축별 근거와 재평가 입력을 남기고 행동 정책과 분리한다 | backend, hermes | Superseded ([ADR-20261101 / proactive-suggestion](ADR-20261101-proactive-suggestion.md)) |
| [ADR-20261008 / check-finding-reaction](archive/ADR-20261008-check-finding-reaction.md) | 살펴보기 발견의 반응은 판단 피드백 사건으로 받고, 「관심 없음」 은 digest 기간 안에서만 같은 주제를 내린다 | backend, frontend | Superseded ([ADR-20261101 / proactive-suggestion](ADR-20261101-proactive-suggestion.md)) |
| [ADR-20261008 / daily-loop](archive/ADR-20261008-daily-loop.md) | 매일 깨우기가 끝나면 동의한 사용자의 살펴보기 한 번에 가치 평가와 행동 정책을 한 번만 잇는다 | backend, frontend | Superseded ([ADR-20261101 / proactive-suggestion](ADR-20261101-proactive-suggestion.md)) |
| [ADR-20261009 / tool-request-flow](archive/ADR-20261009-tool-request-flow.md) | 도구 사용 요청은 따로 저장하고 관리자는 반영을 확인한 뒤 승인한다 | backend, frontend | Retired. 사용자 결정으로 기능과 `agent_toolset_request` 를 지웠다([ADR-20261102 / table-reduce-r2](../../backend/docs/adr/archive/ADR-20261102-table-reduce-r2.md) 의 D5) |
| [ADR-20261010 / attachment-inspect](archive/ADR-20261010-attachment-inspect.md) | 현재 실행이 같은 대화의 원본 사진을 native 도구 결과로 다시 읽는다 | backend, hermes | Superseded ([ADR-20261202 / attachment-inspect-tool](ADR-20261202-attachment-inspect-tool.md)) |
| [ADR-20261012 / ci-path-filter](archive/ADR-20261012-ci-path-filter.md) | PR CI 는 바뀐 파일이 입력인 job 만 돌리고, 필수 검사는 건너뛴 까닭까지 판정한다 | 공통 | Superseded ([ADR-20261202 / ci-job-selection](ADR-20261202-ci-job-selection.md)) |
| [ADR-20261015 / financial-user-limits](archive/ADR-20261015-financial-user-limits.md) | 주문 상한은 운영 최대치 안에서 계좌 주인이 정하고, 에이전트는 올리기를 승인 카드로만 요청한다 | backend, frontend, hermes | Superseded ([ADR-20261201 / financial-no-limits](ADR-20261201-financial-no-limits.md)) |
| [ADR-20261015 / memory-link](archive/ADR-20261015-memory-link.md) | 기억 사이의 연결은 링크 테이블에 두고, 옛 값은 지우지 않고 "대체함" 링크로 주입에서 뺀다 | backend, frontend | Superseded ([ADR-20261202 / memory-supersede](ADR-20261202-memory-supersede.md)) |
| [ADR-20261112 / mention-delegation](archive/ADR-20261112-mention-delegation.md) | 사용자가 `@` 로 고른 에이전트에게는 Control Plane 이 바로 맡기고, 그 주고받음을 대화 에이전트의 다음 turn 에 싣는다 | backend, frontend | Superseded ([비서 중심 대화 스펙](../features/chat/assistant-hub/spec.md) 의 REQ6) |
