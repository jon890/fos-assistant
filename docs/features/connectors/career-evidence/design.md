# 커리어 근거 문서 기술 설계

스펙은 [`spec.md`](spec.md) 다. 이 설계는 스펙의 요구를 어느 모듈이 어떻게 맡는지, 바꿀 파일과 ADR, PR 나눔을 정한다.
사용자 원칙(2026-12-01)에 따라 근거의 뜻과 쓰는 법은 커리어 플러그인이 갖고, Control Plane 과 대시보드 plugin 은 서비스 이름을 모르는 공통 장치만 더한다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 새 에이전트 스킬 `career-evidence` 가 받기, 목록, 새 버전, 지우기, 링크 다시 받기를 시킨다. 근거는 `<작업 폴더>/evidence/` 아래 원본, 읽을 사본, 목록 파일로 둔다. 세부 구성은 스킬이 정한다. 기본 비서는 `agent_delegate` 로 커리어 에이전트에 맡긴다. 붙여 넣은 원문은 모델을 거치지 않고 Control Plane 이 이번 turn 의 사용자 메시지를 문서 첨부로 저장해 경로를 넘긴다(「인터페이스와 데이터」 의 「근거를 맡기는 길」) |
| REQ2 | 근거 위치는 실행기 `workspace paths` 가 늘 `<작업 폴더>/evidence` 로 낸다. `CAREER_EVIDENCE_DIR` 과 git 최신 검사(`package check-sources`)를 지운다 |
| REQ3 | 스킬과 판정 기준 문서에서 특정 사용자의 저장소, 폴더, 회사 이름 전제를 지운다. 예시는 가상의 일반 예시로 바꾼다. `agent-skills.ts` 의 금지 표현 검사에 그 낱말을 더한다 |
| REQ4 | `career-evidence` 스킬이 같은 문서인지를 모델 판단으로 정하고 사용자에게 묻는다. 대신하면 이전 버전을 `evidence/` 안 지난 버전 자리로 옮기고 목록에서 뺀다. 링크 근거는 `application-package-writer` 와 `resume-preparer` 가 시작할 때 다시 받고, 실패하면 마지막으로 받은 날을 알린다 |
| REQ5 | 시작 단계의 내용과 「청한 일에 필요한 정보」 표(스펙 DECISION28)는 `career-evidence` 스킬에 둔다. 다른 커리어 스킬은 시작할 때 그 표를 보고 빠진 것만 묻게 한다. 역할 선호는 기억 「커리어: 역할 선호」 에, 보고 싶은 회사는 실행기 `position configure-companies` 로 공고 추천의 회사 선호에 쓴다. 기억 쓰기는 지금의 기억 도구와 승인 규칙(ADR-012)을 쓴다(「시작 단계의 답이 추천에 반영되는 길」) |
| REQ6 | MCP 서버가 연결한 token 으로 `GET /user` 를 불러 `<login>/<login>` 을 프로필 저장소로 쓴다. 운영 값 `CAREER_GITHUB_PROFILE_REPO` 와 `operator_env` 를 지운다. 저장소가 없거나 권한 밖이면 지금의 `CAREER_GITHUB_FORBIDDEN` 으로 끝내고 도구 설명이 안내를 시킨다 |
| REQ7 | 공고 수집 필터(`live-postings/policy/role.ts`, `keywords.ts`)를 「기술 직무면 통과, 알려진 비기술 직무와 계약직·인턴만 제외」 로 바꾼다. 적합 판단은 `position-recommender` 스킬이 이번 요청의 기준과 「커리어: 역할 선호」 기억을 작업용 역할 선호 문서로 준비한 뒤 한다. 기억 자체는 시작 조건으로 쓰지 않고, 꼭 필요한 조건이 빠졌으면 질문 카드로 답을 받아 같은 일을 이어 간다. 명시 조건으로 공개 공고 몇 개를 조사하는 일회성 조회는 `position-recommender` 스킬에서 웹 검색으로 진행하며 개인 맞춤 분석 정책과 실행기를 사용하지 않는다. 판정 기준 문서의 「AI 업무가 없는 백엔드는 제외」 를 지우고, 그 조건은 기존 사용자의 동의를 받아 역할 선호 기억으로 옮긴다(스펙 DECISION30) |
| REQ8 | 대화 첨부를 문서 네 형식으로 넓힌다. Control Plane 의 `AttachmentStore`, `AttachmentService`, 화면의 첨부 메뉴와 입력창이 바뀐다. 사진 전용 처리(사본, 원본 조회, 이미지 파트)는 사진에만 적용한다(「대화 문서 첨부」) |
| REQ9 | 대시보드 plugin 이 붙인 플러그인의 설치본을 실행 공간에 읽기 전용으로 붙이고 `CLAUDE_PLUGIN_ROOT` 를 그 자리로 준다(새 ADR [ADR-20261201 / plugin-sandbox-mount](../../../../hermes/docs/adr/ADR-20261201-plugin-sandbox-mount.md)). 커리어 스킬이 요구하는 env 는 `CLAUDE_PLUGIN_ROOT` 하나로 줄인다. 작업 폴더는 사용자별 `/workspace` 아래 기본 자리를 쓴다 |
| REQ10 | 근거는 사용자별 `/workspace` 아래에 있으므로 지금의 「에이전트 작업 폴더」 화면이 그대로 보이고 지운다. 새 코드는 없다. 지운 파일이 목록에 남으면 스킬이 다음에 목록을 읽을 때 파일과 맞춘다 |
| REQ11 | 대시보드 plugin 의 정책 env 허용 목록은 PR1 부터 PR4 까지 그대로 둔다. 플러그인이 준 `CLAUDE_PLUGIN_ROOT` 가 정책 값보다 앞선다. 운영이 옛 설정을 걷은 뒤 마지막 PR 이 허용 목록에서 옛 이름을 뺀다. 스킬은 `CAREER_EVIDENCE_DIR` 을 읽지 않으므로 옛 근거를 쓰지 않는다 |
| REQ12 | `assistant.json` 에 `start_use_case`(사용 사례 `id` 하나)를 더한다. 연결 완료 안내가 그 사례의 제목으로 단추를 그리고, 누르면 사용 사례 탭의 「시작하기」 와 같은 길로 그 `prompt` 를 기본 대화에 보낸다. 바인딩이 준비되고 스킬이 빠지지 않았을 때만 누를 수 있다 |
| REQ13 | `agent_skills.sandbox_env` 에 env 를 요구하는 스킬이 있는 플러그인을 셸이 필요한 플러그인으로 본다(새 manifest 칸 없음). `SpecialistAgentCreator.create` 가 붙이기 전에 셸·파일·코드 실행을 실행 공간 필수로 켜 보고, 409 면 셸 없이 만든다. 연결 완료 안내가 그 바인딩의 빠진 스킬로 경고나 제한을 보인다(새 ADR [ADR-20261201 / specialist-sandbox](../../../adr/ADR-20261201-specialist-sandbox.md)) |

## 책임과 경계

| 모듈 | 맡는 것 | 맡지 않는 것 |
| --- | --- | --- |
| 커리어 플러그인(`connectors/career/`) | 근거의 구성, 받기와 새 버전, 링크 다시 받기, 시작 단계, 직무 적합 판단(스킬), 문서의 읽을 사본 만들기(실행기), GitHub 프로필 저장소 정하기(MCP 서버), 공고 수집 필터, `assistant.json` 의 새 칸 값 | 파일 올리기, 사용자 격리, 실행 공간 마운트 |
| 대시보드 plugin(`hermes/plugins/dashboard-profile-api/`) | 붙인 플러그인 설치본의 읽기 전용 마운트와 `CLAUDE_PLUGIN_ROOT`, 새 manifest 칸 `start_use_case` 의 검사, `agent_skills[].sandbox_env` 와 시작 사례의 카탈로그 전달 | 커리어라는 이름, 근거의 뜻 |
| Control Plane(`backend/`) | 문서 첨부 저장과 권한, 실행 입력의 첨부 안내, 맡길 때 사용자 메시지 원문을 문서 첨부로 넘기기, 전문 에이전트를 셸과 함께 만들기 | 근거 파일, 근거 목록, 직무 판단 |
| 화면(`web/`) | 문서 고르기와 칩 표시, 실행 공간 없는 에이전트의 안내, 연결 완료 안내의 시작 단추와 셸 안내 | 서비스별 문구 |

근거 파일의 주인은 사용자별 실행 공간 `/workspace` 다. 같은 사용자의 모든 에이전트가 같은 `/workspace` 를 쓴다(`sandbox.py` 의 `_sandbox_workspace` 가 주인 키 `u<사용자 번호>` 로 정한다). 그래서 기본 비서가 쓴 파일과 첨부를 커리어 에이전트가 같은 경로로 읽는다.
Control Plane 데이터베이스와 「내 파일」 에는 근거를 두지 않는다(스펙 DECISION6). 새 테이블과 컬럼은 없다.

의존 방향은 지금과 같다. 커리어 플러그인은 Control Plane 을 부르지 않고, Control Plane 과 대시보드 plugin 은 manifest 칸으로만 플러그인을 안다([ADR-20261204 / connector-generic-connection](../../../../backend/docs/adr/ADR-20261204-connector-generic-connection.md), rule-65).

## 인터페이스와 데이터

### 근거 폴더와 스킬

| 자리 | 무엇 | 원본 |
| --- | --- | --- |
| `<작업 폴더>/evidence/` | 근거 루트. 작업 폴더는 `CAREER_WORKSPACE_ROOT`, 없으면 `/workspace/career` 다 | `scripts/plugin-local/workspace.ts` |
| 그 아래 원본, 읽을 사본, 목록, 지난 버전 | 이름과 형식은 스킬이 정한다(스펙 DECISION8). 목록은 문서 이름, 받은 날, 출처(붙여 넣음, 링크 주소, 첨부 파일 이름)를 갖는다 | `agent-skills/career-evidence/SKILL.md` |

- 새 스킬 `career-evidence` 가 받기, 목록 보이기, 새 버전 묻기, 지우기, 링크 다시 받기, 시작 단계를 갖는다. 다른 스킬(`application-package-writer`, `resume-preparer`, `position-recommender`, `interview-practice`)은 시작할 때 이 스킬의 「필요한 정보」 표를 `skill_view` 로 읽고, 빠진 것만 묻는다.
- 실행기에 `evidence extract --input <파일> --out <파일>` 을 더한다. PDF 와 DOCX 를 Markdown 사본으로 바꾼다. 실행 공간 이미지에 변환 도구가 있는지에 기대지 않으려는 것이다. 변환 라이브러리는 `scripts/` 패키지 의존성으로 번들에 넣는다. 별도 worker 파일 없이 한 파일로 번들되는 라이브러리를 고르고, 묶음 검사(`local-bundle.test.ts`)가 저장소 밖에서 PDF 와 DOCX 변환이 도는지 본다. MD 와 TXT 는 복사만 한다.
- 링크 근거는 모델이 셸에서 받아 사본을 새로 쓴다. 공개 저장소는 공개 주소로 받는다. 비밀값과 비공개 저장소는 다루지 않는다(스펙 범위 밖).
- 지운다: `package check-sources` 명령, `check_evidence_sources.ts`, `references/evidence-source-freshness.md` 의 git 검사 절, `CAREER_EVIDENCE_DIR` 을 읽는 코드와 테스트. 그 참고 문서는 「링크 근거 다시 받기」 로 바꾼다.

### 근거를 맡기는 길

기본 비서가 근거를 받으면 `agent_delegate` 로 커리어 에이전트에 맡긴다(스펙 DECISION27). 붙여 넣은 원문은 모델이 옮겨 적지 않는다. 사용자 메시지 상한과 `task` 상한(`McpToolService.TASK_MAX_CHARS`)이 모두 8,000자라 맡기는 지시를 더하면 넘치고, 셸이나 파일 도구가 없는 비서는 파일로 넘기지 못하며, 글자 수가 같아도 모델이 낱말을 바꾼 것을 가려낼 수 없기 때문이다.

- `agent_delegate` 에 선택 인자 `with_user_message`(boolean)를 더한다. 참이면 Control Plane 이 현재 요청자의 소유인 루트 대화에서 사용자 메시지를 찾고, 위임 대상이 요청자 소유의 `PRIVATE` 에이전트인지 기존 문서 첨부 권한으로 확인한다. 지금의 위임 대상 사용 권한과 별도로 적용한다. 그룹 공개 에이전트와 다른 사용자의 에이전트는 거절하며, 새 첨부의 저장과 기존 첨부의 재사용, 경로 전달은 모두 권한 확인 뒤에만 한다. 인자가 생략되거나 거짓이면 기존 위임 권한을 따른다.
- 확인을 통과하면 루트 실행이 받은 사용자 메시지(`chat_message.content`)를 UTF-8 로 인코딩한 원문 그대로 TXT 문서 첨부로 저장한다. 첨부 행은 그 메시지에 묶고 올린 사용자는 메시지의 주인이며, 올린 이름은 「보낸 글.txt」 다. 저장 경로, 보관 기간, 사용자별 마운트는 문서 첨부와 같다(「대화 문서 첨부」).
- 맡은 실행의 입력 앞에 그 파일의 실행 공간 경로를 「사용자가 보낸 글의 원문 파일」 로 적는다. 맡은 에이전트는 셸에서 그 파일을 복사해 원본으로 둔다. 원문이 모델의 출력을 한 번도 지나지 않는다.
- 루트 실행에 사용자 메시지가 없으면(먼저 살펴보기, 예약 작업) 그 인자를 `invalid_input` 으로 거절한다. 같은 실행에서 다시 부르면 권한을 확인한 뒤 같은 첨부를 쓴다.
- 이 인자는 서비스 이름을 모르는 일반 장치다. 「맡길 수 있는 에이전트」 구역 머리(`DelegationTargetsInstructions`)와 `agent_delegate` 도구 설명에 「사용자가 붙여 넣은 글을 근거나 원문으로 넘길 때는 요약하지 말고 `with_user_message` 를 켠다」 를 적는다.
- 대화에 올린 첨부는 실행 입력의 첨부 참조에 적힌 경로를 `task` 에 적어 넘긴다. 첨부 폴더는 그 사용자의 모든 실행 공간에 같은 경로로 붙는다.
- 화면에서는 그 메시지에 「보낸 글.txt」 문서 칩이 생긴다. 무엇을 원문으로 넘겼는지 사용자가 확인하는 자리다.

### 시작 단계의 답이 추천에 반영되는 길

| 답 | 쓰는 곳 | 다음 추천이 읽는 곳 |
| --- | --- | --- |
| 지금의 직업과 회사 | 사용자 프로필의 직업과 회사 칸(`user_profile_update`). 들은 turn 에서 바로 쓰고 초안과 기억에 넣지 않는다. 회사를 옮겼으면 옛 회사를 "커리어: 현재 경력" 에 이력으로 남긴다 | 모든 커리어 스킬이 지시문의 `# 이 사람의 프로필` 구역에서 읽는다 |
| 찾는 직무 | 기억 「커리어: 역할 선호」(`memory_remember`, 사용자 승인) | `position-recommender` 가 시작할 때 `memory_search`, `memory_read` 로 읽는다(지금 동작) |
| 보고 싶은 회사 | 실행기 `position configure-companies`(작업 폴더의 `state/career.sqlite` 회사 선호) | 공고 추천 실행기가 회사 선호를 읽어 후보 순서에 쓴다(지금 동작) |
| 특정 공고 | 저장하지 않는다. 그 자리에서 살펴보기나 지원 준비를 제안한다(스펙 DECISION29) | 없음 |
| 기존 사용자의 「AI 업무가 없는 백엔드는 제외」 | 판정 기준 문서에서 지우고, 근거를 옮길 때 역할 선호에 넣을지 보여 동의하면 기억에 쓴다(스펙 DECISION30) | 역할 선호와 같다 |

개정(2026-12-08): 지금의 직업과 회사는 프로필이 원본이다. 규칙은 [사용자 프로필 설계](../../memory/user-profile/design.md) 의 "커리어(PR2)" 가 갖는다. 면접 연습은 "커리어: 현재 경력" 이 없어도 프로필에 직업과 회사가 있으면 묻지 않는다. 맡긴 실행은 프로필을 바꾸지 못해 결과에 빈 칸을 적는다.

기억과 회사 선호의 두 쓰기는 사용자가 동의한 뒤에만 한다. `career-evidence` 스킬의 시작 단계가 이 순서를 시키고, 회사 선호를 쓰는 명령은 `career-connector` 스킬이 이미 적은 것을 쓴다.

### 대화 문서 첨부

| 무엇 | 사진 | 문서 |
| --- | --- | --- |
| 받는 형식 | `image/jpeg`, `png`, `gif`, `webp` | `application/pdf`, DOCX(`application/vnd.openxmlformats-officedocument.wordprocessingml.document`), `text/markdown`, `text/plain`. PPTX, XLSX, CSV 는 [대화 첨부 스펙](../../chat/attachment/spec.md) 이 더했다 |
| 형식 판정 | 지금처럼 `content_type` | 올린 이름의 확장자(`pdf`, `docx`, `md`, `txt`)로 정하고 본문 머리로 확인한다. PDF 는 `%PDF-`, MD 와 TXT 는 NUL 없는 UTF-8 이다. DOCX 는 ZIP 머리에 더해 중앙 디렉터리의 항목 이름에 `[Content_Types].xml` 과 `word/document.xml` 이 있어야 한다. 항목 목록만 읽고 압축은 풀지 않으며 항목 수에 상한을 둔다. 일반 ZIP 은 거절한다. 브라우저가 MD 를 `text/plain` 이나 빈 형식으로 보내도 받기 위해서다. 어긋나면 `VALIDATION_FAILED` |
| 저장 | `{root}/users/{키}/{대화}/{첨부}.{확장자}` | 같다. 확장자는 판정한 형식에서 만든다 |
| 한 번의 장수, 크기, 보관 기간 | `assistant.attachment` 의 `max-files`, `max-bytes`, `retention-days` | 같은 값과 같은 카운트(스펙 DECISION15) |
| 받는 에이전트 | 요청자가 주인인 `PRIVATE`(ADR-091) | 같다 |
| 줄인 사본, 원본 조회, 이미지 파트 | 있다 | 없다. `inspectable` 과 `AttachmentImages` 는 사진만 본다 |
| 실행 입력 | 「[이 대화의 사진 참조]」 구역 | 「[이 대화의 문서 참조]」 구역. 몇 번째 문서인지, 파일 경로, 올린 이름, 형식을 적고 「셸이나 파일 도구로 읽는다」 를 붙인다. 보관이 끝난 문서는 「보관 종료」 로 적는다 |
| 화면 | 미리보기 사진 | 파일 이름과 형식의 칩. 내려받기만 하고 대화 안에서 펼치지 않는다 |
| 내려받기 응답 | 지금 그대로 | `Content-Disposition: attachment` 와 `X-Content-Type-Options: nosniff` |

- `chat_attachment` 의 칸은 그대로 쓴다. `content_type` 값의 종류만 늘어 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 「chat_attachment」 설명을 고친다.
- 순번은 사진과 문서를 따로 센다. 「N번째 사진」 의 번호가 문서 때문에 바뀌지 않게 하려는 것이다.
- 실행 공간 없는 에이전트의 안내(REQ8): 화면은 대화 에이전트의 켜진 도구에 `SHELL_OR_FILE_TOOLSETS`(`terminal`, `file`, `code_execution`) 가운데 하나라도 있는지로 정한다. 실행 공간 밖 셸은 켤 수 없으므로([ADR-20261120 / no-local-shell](../../../adr/ADR-20261120-no-local-shell.md)) 켜져 있으면 실행 공간이 있다. 없으면 문서를 고르기 전에 읽을 수 없다는 안내를 보이고 고르기를 막는다. 사진은 지금 그대로다.

### 플러그인 설치본 마운트

대시보드 plugin 이 profile 의 `terminal:` 을 만들 때(`_sandbox_terminal`) 그 profile 에 붙은 플러그인 가운데 `agent_skills.sandbox_env` 에 `CLAUDE_PLUGIN_ROOT` 를 선언한 것의 설치본을 붙인다.

| 칸 | 뜻 |
| --- | --- |
| 정책 `connector_root`(새 선택 키) | Docker 호스트에서 본 플러그인 묶음 루트의 절대 경로 |
| 대시보드 env `FOS_ASSISTANT_CONNECTOR_AGENT_ROOT`(새) | 같은 디렉터리를 Hermes 에서 본 절대 경로. 플러그인 목록(`FOS_ASSISTANT_CONNECTOR_ROOTS`)의 `root` 가 이 아래일 때만 붙인다 |
| 마운트 | `<connector_root>/<상대 경로>:<Hermes 쪽 root>:ro`. 스킬 마운트처럼 Hermes 와 같은 경로에 붙인다 |
| env | `docker_env.CLAUDE_PLUGIN_ROOT` 를 그 경로로 둔다. 정책 `profiles[*].env` 의 같은 이름보다 앞선다 |

- `connector_root` 와 마운트 대상이 `workspace_root`, 첨부 루트, 출력 루트, 스킬 루트, `/workspace`, `/root` 와 겹치면 정책을 읽지 못한 것으로 본다. 연결 보관 파일 디렉터리와 그 key 파일이 Hermes 쪽 플러그인 루트 아래에 있으면 마운트하지 않는다. 비밀이 실행 공간에 보이기 때문이다. 키가 없으면 지금처럼 붙이지 않는다.
- 운영의 공통·profile 별 마운트가 `connector_root` 와 겹치는 것은 막지 않는다. `skill_root` 와 다른 점이다. 설치본은 사용자별 자료가 없는 읽기 전용 묶음이고, 전환 동안 남는 옛 커리어 마운트가 묶음 아래를 가리킬 수 있어 겹침으로 정책 전체를 거절하면 모든 셸이 멈춘다(REQ11).
- 한 profile 에 `CLAUDE_PLUGIN_ROOT` 를 선언한 플러그인이 둘 이상 붙으면 마운트하지 않고 정책 `profiles[*].env` 에서 온 같은 이름도 최종 `docker_env` 에서 뺀다. 선언한 플러그인이 하나이고 `connector_root` 가 설정되어 있으면 검사에 성공한 설치본의 경로만 넣는다. Hermes 쪽 경로 설정이 없거나 설치본을 열지 못하거나 링크 등 경로 검사에 실패하면 마운트하지 않고 정책 값도 최종 `docker_env` 에서 뺀다. 이때 스킬 설치는 `sandbox_env_missing` 으로 건너뛴다. 충돌이 없고 `connector_root` 를 아직 설정하지 않은 운영 profile 은 정책 값을 그대로 쓴다.
- 붙이기와 떼기가 셸 설정이 docker 인 profile 의 `terminal:` 을 다시 쓴다. 컨테이너 키의 지문이 바뀌어 새 컨테이너가 뜨고, `/workspace` 는 호스트 디렉터리라 남는다.
- `_sandbox_terminal` 은 실행 공간 주인 값이 있어야 돈다. 붙이기 요청에는 이미 있고 떼기 요청(`HttpHermesConnectorClient` 의 떼기 본문)에는 없으므로 Control Plane 이 떼기 본문에도 `sandbox_owner` 를 넣는다. 대시보드는 주인 값 없는 떼기를 받으면 `terminal:` 을 다시 쓰지 않는다. 남은 마운트는 읽기 전용 설치본이라 해가 없고 다음 도구 저장이나 붙이기에서 빠진다. 배포는 대시보드 plugin 이 먼저다(rule-66).
- 첨부 경로를 확인하지 못하면 새 설치본 마운트가 필요한 붙이기는 409로 거절한다. 일반 플러그인의 붙이기와 떼기는 기존 셸 설정을 유지한 채 진행한다.
- 스킬 설치 판정(`_shell_reasons`)은 지금처럼 셸 설정의 `docker_env` 만 본다. 순서는 「`terminal:` 다시 쓰기, 스킬 판정」 이다.
- 비밀값은 넣지 않는다. 설치본은 추적 파일과 빌드한 `dist/` 뿐이고 연결 값은 보관 파일에 있다.
- 마운트 원본이 배포 산출물만 가리키게 하는 검사는 셋이다.
  - 대시보드 plugin 이 마운트를 만들 때마다 Hermes 쪽 플러그인 root 를 첨부 디렉터리처럼 링크를 따르지 않고 조각마다 열어(`O_NOFOLLOW`) 실제 경로가 Hermes 쪽 묶음 루트 바로 아래의 그 플러그인 디렉터리인지 보고, 그 아래 트리에 링크가 하나라도 있으면 붙이지 않는다. 묶음 루트 자체나 그 위는 붙이지 않고 플러그인 디렉터리 하나만 붙인다.
  - 묶음 빌더(`connectors/package.ts`)가 플러그인 디렉터리에 넣는 것을 추적 파일과 `dist/` 로 한정하고, 묶음 검사(`scripts/ci/check-connector-package.ts`)가 `.env`, 보관 파일, key 파일, 링크가 없음을 본다.
  - Docker 호스트 쪽 `connector_root` 가 Hermes 쪽 묶음 루트와 같은 디렉터리라는 것은 `skill_root` 와 같은 운영 계약이다. 대시보드는 호스트 경로를 열 수 없어 검사하지 못한다. `fos-home-infra` 의 배포 확인 항목에 「두 경로가 같은 묶음 이미지 내용인지」 를 더한다.

### 전문 에이전트의 셸

- 새 manifest 칸을 두지 않는다. `agent_skills.sandbox_env` 에 env 를 요구하는 스킬이 하나라도 있으면 셸이 필요한 플러그인으로 본다. 카탈로그가 이미 `agent_skills[].sandbox_env` 를 내므로(`_catalog_agent_skills`) Control Plane 의 카탈로그 해석(`ConnectorCatalogDecoder`)이 그 값을 읽어 `ConnectorManifest` 에 둔다. 기존 칸 `sandbox_required`(실행 공간 정책이 적용되는 profile 에만 붙이기)와는 뜻이 달라 쓰지 않는다.
- `SpecialistAgentCreator.create` 의 순서는 「만들기, 성격 틀, 셸 켜기, 붙이기, 떼기」 다. 셸 켜기는 `AgentDefaultToolsets` 와 같은 쓰기(`require_sandbox: true`)로 `terminal`, `file`, `code_execution` 을 켠다. 409 면 켜지 않고 이어 간다. 그 밖의 실패도 셸 없이 이어 간다.
- 처음 연결의 자동 만들기, "다시 만들기", 만들기 제안의 "만들기", 대화의 붙이기(`ConnectorAttachRequester`)가 모두 `create` 를 지나므로 같은 규칙이다(스펙 DECISION40). 이미 있는 에이전트의 도구는 건드리지 않는다. `create` 는 셸을 실제로 켰는지 돌려주고, 대화의 붙이기는 켰을 때만 도구 결과의 `notice` 로 켠 도구를 알린다.
- 새 응답 칸을 두지 않는다. 화면은 저장된 상태에서 안내를 정한다. 단추 연결로 돌아왔거나 화면을 다시 열어 자동 만들기 결과가 없어도 같은 안내가 보이게 하려는 것이다.
- 셸 경고는 전문 에이전트의 실제 도구 상태로 정한다. 그 에이전트의 켜진 도구에 `terminal` 이 있으면 셸 확인 창과 같은 경고를 보인다. 셸이 켜져도 env 가 모자라 스킬이 빠질 수 있으므로(`sandbox_env_missing`) 빠진 스킬로 셸 여부를 짐작하지 않는다.
- 기능 제한은 바인딩의 빠진 스킬(`skippedSkills`)로 안내한다. 셸이 꺼졌으면 「이 에이전트에는 셸이 없어 일부 기능을 쓸 수 없어요」, 셸은 켜졌는데 스킬이 빠졌으면 지금의 `skippedSkillMessages` 문구를 보인다.
- 바인딩의 `skippedSkills` 와 셸이 필요한 플러그인인지(`needsShell`)는 연결 응답에 더한다. 전문 에이전트의 도구 상태는 연결 응답에 넣지 않고 화면이 이미 있는 에이전트 도구 조회(`GET /api/v1/agents/{code}/tools`)로 한 번 읽는다. 연결 화면은 반영을 기다리며 연결을 다시 읽으므로, 연결 응답에 넣으면 그때마다 바인딩 수만큼 Hermes 를 부른다.

### 시작 단추

- `assistant.json` 최상위 `start_use_case` 는 같은 파일 `use_cases` 의 `id` 하나다. 없는 `id` 면 그 칸만 버리고 경고 로그를 남긴다.
- 카탈로그와 Control Plane 의 연결 요약(`ConnectorSummary`)이 그 사례의 `title` 과 `prompt` 를 넘긴다.
- 연결 완료 안내(`connector-connected-notice.tsx`)가 그 제목으로 단추를 그린다. 붙은 바인딩의 안내가 「바로 쓸 수 있어요」 이고 실행 공간 까닭으로 빠진 스킬이 없을 때만 누를 수 있다(스펙 DECISION38). 스킬 없는 에이전트로 시작 단계를 열지 않게 하려는 것이다. 누르면 사용 사례 탭과 같이 `sessionStorage` 의 사용 사례 글 자리에 넣고 기본 대화로 간다.
- 커리어 `assistant.json` 에 시작 단계 사례 하나를 `use_cases` 에 두고 그 `id` 를 고른다. 이 저장소의 플러그인은 사례를 하나 이상 둔다는 규칙도 이로써 맞는다.

### GitHub 프로필 저장소

- `GithubProfileRepo` 가 `repo` 설정 대신 token 의 `GET /user` 로 `login` 을 읽어 `<login>/<login>` 을 쓴다. 한 도구 호출에서 한 번 읽는다.
- `operator_env`, `.mcp.json` 의 `CAREER_GITHUB_PROFILE_REPO`, 오류 `CAREER_CONFIG` 를 지운다. `connector.md` 의 오류 코드 표와 `assistant-config.test.ts` 를 같이 고친다.
- 404 와 403 은 지금의 `CAREER_GITHUB_FORBIDDEN` 이다. 도구 설명에 「저장소를 만들지 않고, 사용자에게 GitHub 에서 저장소를 만들거나 권한을 확인하라고 안내한다」 를 둔다.

## 실패와 일관성

| 경우 | 처리 |
| --- | --- |
| 운영 정책에 옛 커리어 env 와 마운트가 남았다 | 허용 목록을 줄이지 않으므로 정책이 그대로 읽힌다. 플러그인이 준 `CLAUDE_PLUGIN_ROOT` 가 앞서 새 설치본을 쓴다. 스킬은 `CAREER_EVIDENCE_DIR` 을 보지 않는다 |
| 운영이 옛 설정을 걷었다 | 마지막 PR 이 허용 목록에서 옛 이름을 뺀다. 순서를 거꾸로 하면 정책 전체가 거절되어 모든 셸이 멈추므로, 그 PR 은 운영 정리를 확인한 뒤 연다(스펙 DECISION17) |
| 운영이 `connector_root` 를 PR3 배포 전에 넣었거나, 키를 둔 채 PR3 을 되돌렸다 | 지금의 대시보드는 모르는 최상위 키가 있으면 정책 전체를 거절해 모든 셸이 멈춘다. 그래서 키는 PR3 배포를 확인한 뒤 넣고, PR3 을 되돌릴 때는 키를 먼저 뺀다 |
| `connector_root` 가 없다 | 새 설치본 마운트는 사용하지 않는다. 충돌이 없으면 기존 정책 env 로 스킬을 설치할 수 있다. 필요한 값도 없으면 스킬이 `sandbox_env_missing` 으로 빠진다 |
| `connector_root` 가 있고 설치본을 붙일 수 없다 | 새 마운트와 최종 `docker_env` 의 `CLAUDE_PLUGIN_ROOT` 를 빼고 스킬을 `sandbox_env_missing` 으로 건너뛴다 |
| 목록 밖 profile 의 셸을 정책이 받지 않는다(`isolate_unlisted` 꺼짐) | 전문 에이전트가 셸 없이 만들어지고 스킬이 빠져 셸이 없다는 안내가 보인다. 시작 단추는 누를 수 없다 |
| 셸 켜기가 실패한 뒤 붙이기도 실패했다 | 지금처럼 새 에이전트를 거둔다. 셸 설정도 profile 과 함께 지워진다 |
| 맡기면서 원문 첨부를 저장하지 못했다 | 위임을 시작하지 않고 실패를 돌려준다. 모델이 원문을 대신 옮겨 적게 두지 않는다 |
| 위임 대상에 원문 첨부를 받을 권한이 없다 | 위임을 시작하지 않고 거절한다. 원문 첨부를 만들거나 재사용하지 않으며 경로도 전달하지 않는다 |
| 문서 업로드가 형식 확인에 실패한다 | 행과 파일을 남기지 않는다. 지금의 업로드 트랜잭션 규칙 그대로다 |
| 링크를 다시 받지 못했다 | 스킬이 알리고 사용자가 계속하라고 하면 마지막 사본으로 진행했다고 답에 적는다 |
| 근거가 없는데 지원 준비를 청했다 | 옛 근거를 찾지 않고 시작 단계로 안내한다(스펙 DECISION33) |

배포 순서는 「PR 나눔」 의 순서다. 각 PR 은 앞 PR 없이 배포돼도 지금 동작을 깨지 않는다.
대시보드 plugin 의 새 키와 manifest 칸은 없으면 지금처럼 동작하고, Control Plane 은 모르는 manifest 칸이 없어도 된다(rule-66).

## 검증 전략

| 요구 | 경계와 환경 |
| --- | --- |
| REQ1, REQ2, REQ4, REQ5 | 실행기 단위 테스트(`evidence extract`, `workspace paths`), `agent-skills.test.ts` 의 스킬 검사. Control Plane 통합 테스트로 `with_user_message` 가 8,000자 메시지를 원문 그대로 저장하고 셸 없는 기본 비서도 자기 비공개 에이전트에 경로를 넘기는지 본다. 그룹 공개 에이전트와 다른 사용자의 에이전트로 위임하면 새 첨부·실행이 생기지 않고, 이미 만든 첨부가 있어도 경로가 전달되지 않는지 본다. PR1 배포 뒤 품질 묶음 `career-evidence` 로 공개 링크 근거 받기, 근거 없음, 새 버전, 시작 단계 뒤 역할 선호와 회사 선호가 다음 공고 추천에 쓰이는지 본다. 문서 업로드와 상한에 닿는 원문 전달 문항은 PR2 배포 뒤 확인한다(스펙 DECISION22) |
| REQ3 | `agent-skills.ts` 의 금지 표현 검사. 묶음의 두 평가 사용자가 서로 다른 근거로 다른 답을 받는 문항 |
| REQ6 | MCP 서버 테스트의 GitHub 대역(`/user`, 404, 403) |
| REQ7 | `role-regression.test.ts` 에 기술 PM, QA, 연구직, 제목만으로 모르는 공고, 영업·마케팅, 계약직·인턴 표본을 더한다 |
| REQ8 | Control Plane 통합 테스트(형식 판정, 일반 ZIP 을 `.docx` 로 올린 거절, 남의 대화, 장수와 크기, 입력 구역), 브라우저 테스트(문서 칩, 실행 공간 없는 안내) |
| REQ9, REQ11 | 대시보드 plugin 테스트(`connector_root` 검사, 마운트와 env, 플러그인 둘 이상 또는 링크가 든 설치본의 경로 검사 실패 때 정책 값이 남아 있어도 마운트와 최종 env 가 빠지고 스킬이 `sandbox_env_missing` 으로 건너뛰어지는지, `connector_root` 가 없는 운영 profile 의 정책 값 호환, 옛 마운트가 남은 경우, 주인 값 없는 떼기). 묶음 검사의 금지 파일 확인. 배포 뒤 두 번째 사용자의 실제 연결 한 번 |
| REQ10 | 지금의 작업 폴더 테스트로 충분하다. 배포 뒤 묶음 실행에서 근거 파일이 그 사용자 폴더에만 생기는지 본다 |
| REQ12 | 화면 단위 테스트(준비 전 비활성, 누르면 사용 사례 글 자리에 넣음), 대시보드 plugin 의 manifest 검사 |
| REQ13 | `SpecialistAgentCreator` 테스트(409 일 때 셸 없이 만들기, 세 경로가 같은 결과), 화면 테스트(셸이 켜졌는데 `sandbox_env_missing` 인 경우, 셸이 꺼진 경우, 단추 연결로 돌아온 경우) |

사람 계정이 필요한 확인은 GitHub 연결(REQ6)과 두 번째 사용자의 연결부터 시작 단추까지(REQ9, REQ12, REQ13)다. 묶음으로는 연결과 화면 단추를 지나지 못한다.

## 다른 기능의 규칙 변경

| 문서 | 고칠 것 | PR |
| --- | --- | --- |
| [`attachment.md`](../../chat/attachment/README.md) | 「대화 문서 첨부」 절, 받는 형식, 입력 구역, 화면, 맡길 때 저장하는 원문 첨부 | PR2 |
| [`connector.md`](../connector/flow.md) | "커리어 플러그인 이전 설계" 의 근거와 운영 값, 오류 코드 표의 `CAREER_CONFIG`, "연결 뒤 전문 에이전트에 붙이기" 의 셸 안내와 시작 단추 | PR1, PR4, PR5 |
| [`agent-team.md`](../../agent/agent-team/README.md) | 「전문 에이전트 만들기」 의 셸 켜기와 빠진 스킬 안내, 「비서에서 뗀 서비스 맡기기」 의 `with_user_message` | PR2, PR4 |
| [`connectors/README.md`](../../../../connectors/README.md) | `start_use_case` 칸, `agent_skills.sandbox_env` 가 전문 에이전트의 셸을 정한다는 문장, `sandbox_env` 의 `CLAUDE_PLUGIN_ROOT` 를 대시보드가 준다는 문장 | PR3, PR4 |
| [`hermes/README.md`](../../../../hermes/README.md) | 「셸 실행 공간」 표의 `connector_root`, 대시보드 env 표의 `FOS_ASSISTANT_CONNECTOR_AGENT_ROOT` | PR3 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | 「chat_attachment」 의 `content_type` 값 | PR2 |
| [ADR-20261120 / plugin-agent-skills](../../../../hermes/docs/adr/ADR-20261120-plugin-agent-skills.md) | 「실행기는 운영이 붙인다」 부분을 새 ADR 이 대체한다는 줄 | 이 PR |
| [ADR-20261008 / default-toolsets](../../../adr/ADR-20261008-default-toolsets.md) | 「사용자가 만드는 에이전트는 이 설정을 쓰지 않는다」 에 선언한 플러그인의 전문 에이전트 예외를 새 ADR 로 둔다는 개정 줄 | 이 PR |
| [ADR-091](../../../adr/ADR-091-사진-첨부는-사용자별로-저장하고-실행-공간에는-그-사용자만-붙인다.md) | 같은 저장과 권한 규칙을 문서 첨부에도 쓴다는 개정 줄 | 이 PR |
| `backend/core/src/main/resources/quality/bundles/career-evidence.json` | 새 묶음과 문서 첨부와 원문 전달 문항 | PR1, PR2 |

LinkedIn·원티드 반영은 [profile-browser-sync 설계](../../browser/profile-browser-sync/design.md) 가 갖는다. 이 설계는 그 도구를 바꾸지 않는다. 원고 파일 자리(`wanted.md`)도 그대로다.

## PR 나눔

스펙의 세 묶음을 크기와 모듈에 맞춰 여섯으로 나눈다. PR1 이 먼저이고, PR2 부터 PR5 는 순서와 상관없다. PR6 은 운영 정리 뒤다.

| PR | 범위 | 요구 |
| --- | --- | --- |
| PR1 | 커리어 근거 방식. `career-evidence` 스킬, 실행기 `workspace` 와 `evidence extract`, git 검사 제거, `sandbox_env` 를 `CLAUDE_PLUGIN_ROOT` 로 줄이기, 판정 기준 정리, 품질 묶음 | REQ1~REQ5, REQ10, REQ11 |
| PR2 | 대화 문서 첨부(backend, web)와 `agent_delegate` 의 `with_user_message` | REQ1 의 원문 넘기기, REQ8 |
| PR3 | 플러그인 설치본 마운트(대시보드 plugin) | REQ9 |
| PR4 | `start_use_case` 칸, 카탈로그의 `agent_skills` 해석과 전문 에이전트 셸, 시작 단추와 셸 안내(hermes, backend, web) | REQ12, REQ13 |
| PR5 | GitHub 프로필 저장소와 공고 직무 필터(커리어 플러그인) | REQ6, REQ7 |
| PR6 | 정책 env 허용 목록에서 옛 커리어 이름 빼기 | REQ11 |

지금 사용자는 PR1 배포 뒤 업무 기록을 공개 링크로 가져온다. 자료가 비공개면 운영이 사본을 그 사용자의 작업 폴더에 한 번 옮긴다(스펙 DECISION26). 대화의 문서 첨부와 붙여 넣은 글의 원문 전달은 PR2 배포 뒤에 열린다. 두 번째 사용자의 사용(REQ9)은 PR3 과 PR4 가 모두 배포된 뒤 된다.
운영 선행 조건은 두 가지다. PR3 배포를 확인한 뒤 `connector_root` 와 `FOS_ASSISTANT_CONNECTOR_AGENT_ROOT` 를 넣고, 두 번째 사용자의 전문 에이전트가 셸을 받으려면 `isolate_unlisted` 가 켜져 있어야 한다. 값은 `fos-home-infra` 가 갖는다.

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 플러그인 설치본을 대시보드 plugin 이 붙인다 | architecture | [ADR-20261201 / plugin-sandbox-mount](../../../../hermes/docs/adr/ADR-20261201-plugin-sandbox-mount.md). [ADR-20261120 / plugin-agent-skills](../../../../hermes/docs/adr/ADR-20261120-plugin-agent-skills.md) 의 한 부분을 대체한다 | `hermes/README.md` 「셸 실행 공간」, `sandbox.py` |
| 선언한 플러그인의 전문 에이전트를 셸과 함께 만든다 | architecture | [ADR-20261201 / specialist-sandbox](../../../adr/ADR-20261201-specialist-sandbox.md). 관리자 등급 도구를 사람의 고르기 없이 켜는 예외다 | `agent-team.md` 「전문 에이전트 만들기」 |
| 문서 첨부 | domain-policy | 필요 없음. ADR-091 의 저장과 권한 규칙을 그대로 쓰고 형식만 넓힌다. 개정 줄만 단다 | `attachment.md` |
| 시작 단추 | architecture | 필요 없음. 기존 `use_cases` 와 사용 사례 탭의 길을 쓴다 | `connectors/README.md` |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 설치본을 붙이는 자리 | 정책의 새 선택 키 `connector_root` 와 Hermes 쪽 env 로 경로를 바꿔 같은 경로에 붙인다 | 작성자 | 스킬 마운트(`skill_root`)와 같은 꼴이라 경로 검사와 운영 방식을 그대로 쓴다. 정책에 플러그인마다 마운트를 적는 안은 사람마다 운영 작업이 생겨 스펙 DECISION24 와 어긋난다 |
| DECISION2 | `CLAUDE_PLUGIN_ROOT` 가 둘 이상일 때 | 주지 않고 그 스킬을 빼낸다 | 작성자 | 지금은 커리어 하나뿐이다. 플러그인마다 다른 이름을 두면 스킬 본문과 허용 목록을 함께 바꿔야 해 필요해질 때 정한다 |
| DECISION3 | 문서의 읽을 사본을 만드는 곳 | 커리어 실행기의 `evidence extract` | 작성자 | 실행 공간 이미지에 변환 도구가 있는지 확인할 수 없다. Control Plane 이 변환하면 서비스 밖 기능이 backend 에 쌓인다 |
| DECISION4 | 문서 형식 판정 | 확장자로 정하고 본문 머리로 확인한다 | 작성자 | 브라우저가 MD 의 형식을 일정하게 보내지 않는다. 확장자만 믿으면 다른 파일이 들어온다 |
| DECISION5 | 붙여 넣은 원문을 넘기는 법 | `agent_delegate` 의 `with_user_message` 로 Control Plane 이 사용자 메시지를 문서 첨부로 저장해 경로를 넘긴다 | 작성자 | 원문이 모델의 출력을 지나지 않는다. 문서 첨부의 저장과 마운트를 그대로 써 새 테이블이 없다. `task` 에 옮겨 적는 안은 상한과 낱말 바뀜을 막지 못해 버렸다 |
| DECISION6 | 문서의 순번 | 사진과 따로 센다 | 작성자 | 「N번째 사진」 을 가리키는 지금 답과 사용자의 말이 바뀌지 않게 한다 |
| DECISION7 | 시작 단추의 선언 | 기존 `use_cases` 의 `id` 하나를 `start_use_case` 로 고른다 | 작성자 | 「시작하기」 의 글과 보내는 길이 이미 있다. 새 글 칸을 만들지 않는다 |
| DECISION8 | 셸 켜기가 409 가 아닌 이유로 실패할 때 | 셸 없이 만들고 빠진 스킬 안내로 알린다 | 작성자 | 연결과 붙이기를 셸 때문에 실패시키지 않는다. 관리자가 도구 화면에서 다시 켤 수 있다 |
| DECISION9 | PR 나눔 | 여섯 PR | 작성자 | PR 크기 상한과 모듈 경계. 스펙의 세 묶음 순서(PR1 먼저, 나머지는 순서 무관)는 지킨다 |
| DECISION10 | 셸이 필요한 플러그인의 판정 | 새 칸 없이 `agent_skills.sandbox_env` 로 정한다 | 작성자 | 실행기 스킬이 있다는 선언이 곧 셸이 필요하다는 뜻이다. 기존 `sandbox_required` 와 이름이 겹치는 새 칸을 만들지 않는다 |
| DECISION11 | 셸 안내의 근거 | 셸 경고는 전문 에이전트의 켜진 도구, 기능 제한은 바인딩의 빠진 스킬 | 작성자 | 단추 연결의 돌아오기와 다시 연 화면에도 같은 안내가 보인다. 셸이 켜져도 env 부족으로 스킬이 빠질 수 있다 |
| DECISION12 | 운영 마운트와 `connector_root` 의 겹침 | 막지 않는다 | 작성자 | 전환 동안 옛 커리어 마운트가 남아도 정책 전체가 거절되지 않게 한다(REQ11) |
| DECISION13 | `CLAUDE_PLUGIN_ROOT` 충돌이나 설치본 검사 실패 때 정책 값 | 최종 셸 설정에서 뺀다. 마운트 설정을 아직 넣지 않았고 충돌이 없으면 정책 값을 유지한다 | 작성자 | 남기면 설치 판정이 이름만 보고 통과해 다른 설치본을 쓴다 |
| DECISION14 | DOCX 판정 | ZIP 머리와 중앙 디렉터리의 필수 항목 이름 | 작성자 | 일반 ZIP 을 거절하면서 압축을 풀지 않아 큰 압축 파일의 위험이 없다 |
