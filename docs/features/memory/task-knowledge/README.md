# 작업 지식

상태: 구현됨

covers: `docs/features/memory/task-knowledge/spec.md`

비서가 일하며 알아낸 사이트 요령과 해 본 절차를 사용자에 대한 기억과 따로 쌓아, 같은 일을 두 번째부터 다시 찾지 않게 하는 기능이다. 사이트의 화면 위치와 절차는 모두가 함께 쓰는 공용 playbook 하나에만 둔다. 사람마다 다른 것은 늘 쓰는 옵션과 하지 말라고 한 것뿐이고, 공용 절에 덧대는 overlay 로 둔다. 한 사용자가 찾은 길은 공용 제안이 되고, 관리자가 받아들이기 전에는 찾은 사람만 쓴다. 도구가 막혀도 비서가 다른 길로 끝내 맡긴 일이 한 번에 끝나게 한다. 요구와 결정은 [스펙](spec.md) 이, 구조와 PR 나눔은 [설계](design.md) 가 갖는다. 네이버 쇼핑, 올리브영, 쿠팡, 무신사, 29CM, 네이버 블로그 등의 공용 playbook 을 DB에서 읽고 구매 결과를 측정한다. 무신사와 29CM에서는 검색과 상품 비교, 옵션 선택, 주문서 넘기기와 주문 확인 요령을 참고한다. 네이버 블로그 playbook 은 글쓰기 화면의 생김새와 차례, 로그인과 예상 밖 화면, 편집기에서 막혔을 때의 안내를 갖는다. 사이트와 상관없는 작업 사실은 주제 요령으로 남긴다. 남기고 다시 쓰는 규칙은 [흐름](flow.md#개인-요령-남기고-다시-쓰기) 이 갖는다.

공용 절과 overlay 읽기, 정리 후보, 공용 파일 편집, 공용 제안 검토, 사이트별 읽기, 한 번에 끝났는지 재기의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

화면을 다루는 공통 요령도 같은 공용 편집기에서 관리한다. 비서가 브라우저를 쓰기 전에 읽는 순서와 품질 집계는 [브라우저 공통 요령](../../browser/browser-playbook/README.md)에 있다.

처음 볼 곳은 이렇다.

- 읽기와 쓰기 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/taskknowledge/application/McpTaskKnowledgeRead.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/taskknowledge/application/McpTaskKnowledgeWriteTool.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/taskknowledge/application/McpTaskKnowledgeResultTool.java`
- 공용 playbook 과 제안: `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/ServicePlaybooks.java`, `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/TaskProposalReviews.java`
- overlay 와 검토 전 제안을 공용 절에 붙이기: `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/PersonalLayers.java`
- 기억 화면의 작업 지식: `web/src/components/memory/task-knowledge-list.tsx`
- 관리자 화면: `web/src/app/admin/task-knowledge/page.tsx`
- 구매 일 판정: `backend/quality/src/main/java/com/bifos/assistant/quality/taskoutcome/application/TaskOutcomeJob.java`

## 공용 playbook 추가와 수정

**비서 → 작업 지식**에서 기존 파일을 열어 원문을 고치거나 이전 버전으로 되돌린다. 새 사이트는 공용 제안의 **새 사이트**에서 본문과 참고 파일을 함께 저장한다. 제안이 없으면 관리자가 아래 `--create` 명령으로 직접 등록한다. 새 시드 마이그레이션을 만들지 않는다. 더 쓰지 않는 사이트는 같은 화면에서 지운다. 지우는 단위와 막는 경우는 [공용 파일 편집](flow.md#공용-파일-편집)에 있다.

실측한 요령을 반영할 때는 다음 순서를 따른다.

1. worker 는 개인 정보와 계정 값을 뺀 Markdown 원문을 저장소 밖 세션 임시 폴더에 남긴다. 기존 파일은 수정할 절을 포함한 **파일 전체**를 준비한다. 새 사이트는 [사이트 파일 구조](design.md#사이트-파일-구조pr2-pr3-pr4b)에 맞춘다.
2. 코디네이터는 `--show`로 기존 사이트의 현재 원문과 버전을, `--proposals`로 열린 제안을 확인한다. 조회 결과는 비공개로 다룬다.
3. 수정, 새 사이트 직접 등록, 새 사이트 제안 수락, 삭제 중 해당 명령을 실행해 전송할 요청의 해시를 구한다. 보드 승인 카드에 대상, 원문 전체의 미리보기와 해시를 올린다. 기존 파일은 현재 버전과 원문에서 달라지는 부분을, 제안은 번호와 버전을 함께 보인다. 제안의 카드에는 `--proposals` 가 낸 표시도 적는다. 화면에서 확인하지 않은 내용이 들어 있을 수 있는지(`includesHeard`), 제안 뒤 대상 절이 바뀌었는지(`sectionChanged`), 전에 버린 제안인지(`rejectedBefore`)다. 삭제의 카드에는 지울 사이트와 까닭, 파일마다의 버전을 올린다.
4. 사용자가 승인하면 같은 명령에 `--apply <승인한 해시>`를 붙인다. 주소와 관리자 인증 값은 환경 변수로만 받는다. 설정은 `fos-home-infra`가 관리한다. 충돌하면 최신 원문과 다시 대조하고 새로 승인받는다.
5. DB 반영을 확인한 뒤 아래 `--export`로 모든 공용 원문을 `playbook/`에 내보낸다. 원문 차이를 검토하고 사본을 PR로 올린다. 관리자 화면에서 직접 고치거나 되돌린 경우에도 이 순서로 사본을 갱신한다.

조회할 때는 다음 명령을 쓴다.

```text
node scripts/dev/save-playbook.ts --show --site <사이트 key>
node scripts/dev/save-playbook.ts --proposals --site <사이트 key>
```

Git 이력에 사본을 남기거나 차이만 확인할 때는 다음 명령을 쓴다. 둘 다 기존 관리자 API로 현재 원문을 읽는다.

```text
node scripts/dev/save-playbook.ts --export
node scripts/dev/save-playbook.ts --check
```

`--export`는 추가, 수정, 삭제를 반영한다. `--check`는 차이가 있는 파일과 변경 종류를 보여 주고 종료 코드 1을 반환한다. 두 곳이 어긋나면 DB 원문을 따르고 사본을 다시 내보낸다. 공개할 수 없는 정보가 발견되면 파일과 정보 종류만 알리고 사본을 쓰기 전에 멈춘다. 공개 정보 검사 목록을 읽을 수 없을 때도 멈춘다. 패턴으로 찾기 어려운 운영 정보와 개인정보는 PR을 올리기 전에 코디네이터가 차이를 읽어 확인한다.

아래 명령은 `--apply`를 붙이기 전까지 요청을 보내지 않는다. 직접 등록은 [등록 도메인에서 만든 사이트 key](design.md#사이트-key-정하기)를 쓴다.

```text
node scripts/dev/save-playbook.ts --create --site <사이트 key> --dir <임시 폴더>
node scripts/dev/save-playbook.ts --site <사이트 key> --path <파일 상대 경로> --file <임시 원문> --revision <파일 버전>
node scripts/dev/save-playbook.ts --proposal <새 사이트 제안 번호> --dir <임시 폴더> --revision <제안 버전>
node scripts/dev/save-playbook.ts --delete --site <사이트 key> --file <--show 출력을 저장한 임시 파일>
```

지운 사이트는 화면에서 되살릴 수 없으므로 다음 순서로 지우고 되살린다.

1. 지우기 전에 `--export` 로 현재 원문을 `playbook/` 에 내보내고 사본을 PR 로 올린다. 이 사본이 되살릴 원문이다.
2. 사이트를 지운 뒤 `--export` 를 다시 돌려 그 사이트의 사본도 지운다. 앞의 사본은 Git 이력에 남는다.
3. 되살릴 때는 Git 이력에서 `playbook/<사이트 key>/` 의 파일 다섯 개를 지우기 전 커밋에서 꺼내 임시 폴더에 같은 구조로 둔다.
4. `--create --site <사이트 key> --dir <임시 폴더>` 로 해시를 구해 승인받고, `--apply <승인한 해시>` 를 붙여 다시 등록한다. 등록은 지금 형식 규칙을 검사하므로 옛 원문이 걸리면 고쳐서 다시 승인받는다.
5. `--export` 로 사본을 다시 맞춘다. 버전 번호는 지운 버전 다음부터 이어지고, 화면의 앞 이력은 이어지지 않는다.

절 key 가 `-choice` 로 끝나면 [마지막 선택](../../connectors/purchase-flow/design.md#구현-크기와-배포-순서) 방식으로 접수한 질문의 실행 트리(그 질문의 비서 실행과 맡긴 하위 작업 모두)에만 준다. 같은 이름에서 `-choice` 를 뗀 절이 있으면 그 절을 대신한다(예: `browser-checkout-choice` 가 `browser-checkout` 을 대신한다). 이전 방식으로 받은 실행에는 `-choice` 절을 주지 않는다. 그래서 신규 접수 전환 전에도 새 안내를 미리 저장해 둘 수 있다. 공통 요령(`browser`)에도 같은 규칙을 쓴다. 판정은 `PlaybookRoutes.forIntake` 가 한다. overlay 는 `-choice` 를 뗀 절 key 로 남아 어느 쪽을 받아도 같은 줄이 붙는다. 화면 요령을 고친 뒤 절 key 를 바꾸면 그 절에 붙은 overlay 가 붙을 곳을 잃으므로, 이름을 바꾸기 전에 확인한다.

저장한 뒤에는 관리자 화면에서 원문과 버전을 확인하고 [검증 전략](design.md#검증-전략)에 따라 해당 품질 묶음을 돌린다.

## 남은 운영 확인

- 대화 안 로그인이 배포되면 올리브영과 쿠팡의 실제 결제 내역 화면을 확인한다(스펙 REQ7). 네이버 쇼핑 구매의 배포 뒤 2주 집계 결과를 기준선과 대조한다(스펙 REQ12).
