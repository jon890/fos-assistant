# Phase 02. career-evidence 스킬과 다른 커리어 스킬, 선언

**Execution profile**: standard

## 목표

새 스킬 `career-evidence` 가 근거 받기, 목록, 새 버전, 지우기, 링크 다시 받기, 시작 단계를 갖고, 다른 커리어 스킬은 git 검사 대신 그 스킬의 근거와 「청한 일에 필요한 정보」 표를 쓴다. 모든 스킬의 `sandbox_env` 는 `CLAUDE_PLUGIN_ROOT` 하나다.

**범위 외**: 실행기 코드(phase 01), 품질 묶음(phase 03), 판정 기준의 RULE-ROLE-FILTER 와 공고 수집 필터(PR5).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ4, REQ5, REQ10, REQ11

**근거 문서**: `docs/features/connectors/career-evidence/spec.md`, `docs/features/connectors/career-evidence/design.md` 의 「근거 폴더와 스킬」, 「시작 단계의 답이 추천에 반영되는 길」

- 스킬은 `connectors/career/plugin/agent-skills/<이름>/SKILL.md` 와 `references/` 만 복사된다. 다른 스킬의 문서는 `skill_view` 로 읽게 적는다.
- `connectors/career/plugin/scripts/agent-skills.test.ts` 가 스킬 문구의 규칙(실행 환경 문장, 스킬 파일 안 고치기, 실행기 실패 시 대신하지 않기, 맥락 문서 제목, 실행기 명령의 실재)을 본다. 새 스킬도 같은 문장을 갖는다.
- 붙여 넣은 글을 Control Plane 이 원문 파일로 넘기는 길(`with_user_message`)은 PR2 다. 이 스킬은 「사용자가 보낸 글의 원문 파일」 경로가 오면 셸로 복사하고, 이 에이전트 대화에 직접 붙여 넣은 글은 고치지 않고 그대로 파일로 쓴다.

## 의도 메모

- 링크 근거를 다시 받는 절차는 `career-evidence` 스킬 한 곳에 둔다. 설계는 `application-package-writer/references/evidence-source-freshness.md` 를 「링크 근거 다시 받기」 로 바꾼다고 했으나, 두 스킬이 같은 절차를 가지면 어긋나므로 그 파일은 지우고 `skill_view` 로 읽게 한다.
- 근거가 없으면 옛 근거 자리를 찾지 않고 시작 단계로 안내한다(스펙 DECISION33).
- 기존 사용자의 직무 조건을 역할 선호로 옮기는 제안(스펙 DECISION30)은 사용자 이름이나 조건 글을 스킬에 적지 않는다. 「지금 공고 추천이 적용하는 직무 기준을 보여 주고 역할 선호에 넣을지 묻는다」 로 쓴다.

## 작업 항목

### 1. `connectors/career/plugin/agent-skills/career-evidence/SKILL.md` (신규)

앞머리 `name: career-evidence`, description 앞 50자 안에 「경력 근거」 와 「커리어 시작」 요청 문구. 절은 아래 순서다.
- 실행 환경: 다른 실행기 스킬과 같은 문장(셸 없으면 끝냄, `<CAREER_LOCAL>`, 「플러그인 폴더의 다른 파일에서 절차를 찾지 않는다.」, 「스킬 파일은 고치지 않는다.」, 실행기 실패 시 대신하지 않음). `<CAREER_LOCAL> workspace paths --json` 의 `evidenceDir` 이 근거 폴더다.
- 근거 폴더: `originals/`(받은 그대로), `readable/`(읽을 Markdown 사본), `previous/`(대신한 이전 버전), 목록 `index.md`(이름, 원본, 읽을 사본, 받은 날, 출처, 마지막으로 받은 날). 그 밖의 정리는 모델이 정한다.
- 받기: 붙여 넣은 글(원문 파일 경로가 오면 `cp`, 아니면 고치지 않고 `write_file`), 공개 웹 문서(`curl -fsSL`), 공개 GitHub 저장소(`codeload.github.com` tarball 을 `curl` 로 받아 푼다), 대화 첨부 파일 경로. PDF·DOCX 는 `<CAREER_LOCAL> evidence extract --input <원본> --out <readable/...md>`. 비공개 저장소와 비밀값은 받지 않는다. 받은 뒤 목록을 답에 보인다.
- 목록 보이기와 파일 맞추기: 목록을 읽을 때 없는 파일의 줄은 빼고 알린다(REQ10).
- 새 버전: 같은 문서인지 모델이 판단해 대신할지 묻는다. 대신하면 이전 버전을 `previous/` 로 옮기고 목록에서 뺀다. 아니면 둘 다 둔다(REQ4).
- 지우기: 사용자가 청하면 원본, 사본, 목록 줄을 지운다.
- 링크 근거 다시 받기: 다른 스킬이 시작할 때 부른다. 실패하면 실패와 마지막으로 받은 날을 알리고, 사용자가 계속하라고 하면 마지막 사본으로 진행했다고 답에 적게 한다.
- 청한 일에 필요한 정보(표): 지원 준비·이력서 → 근거 하나 이상, 공고 추천 → 「커리어: 역할 선호」, 면접 연습 → 「커리어: 현재 경력」, 「커리어: 지원 상태」. 빠진 것만 묻고, 필요한 정보가 있는 일은 막지 않는다.
- 시작 단계: 찾는 직무, 보고 싶은 공고와 회사, 경력 근거를 묻는다. 맥락 문서 초안(「커리어: 현재 경력」, 「커리어: 역할 선호」)을 보여 동의한 것만 `memory_remember`. 회사는 `career-connector` 스킬의 `position configure-companies` 로, 특정 공고는 저장하지 않고 바로 살펴보기나 지원 준비를 제안한다. 근거를 처음 옮기는 사용자에게는 지금 공고 추천의 직무 기준을 역할 선호에 넣을지 묻는다. 맥락 문서 읽기는 `memory_search`, `memory_read` 와 「같은 제목의 기억이 둘 이상이면」, 「제목이 정확히 같은 기억만 맥락 문서다.」 문장을 쓴다.
- 하지 않는 일: 옛 근거 자리나 다른 사용자의 폴더를 찾지 않음, 근거 없이 경력을 추측하지 않음.

### 2. 다른 스킬 고치기

- `application-package-writer/SKILL.md`: 「근거 원본 최신화 확인」 을 「근거 확인」 으로 바꾼다. `skill_view` 로 `career-evidence` 를 읽고, `evidenceDir/index.md` 가 비었으면 실행기를 부르지 않고 `career-evidence` 스킬의 「시작 단계」 로 안내하고 끝낸다. 링크 근거는 「링크 근거 다시 받기」 를 따른다. 맥락 문서 셋은 있으면 읽고 없으면 막지 않는다. `package check-sources` 와 `references/evidence-source-freshness.md` 링크를 지운다. 「프로젝트 근거 위치」 를 「근거 폴더」 로 바꾼다.
- `application-package-writer/references/evidence-source-freshness.md`: 삭제.
- `application-package-writer/references/fit-judgment.md`: 근거 수집 1순위를 「근거 목록(`evidenceDir/index.md`)과 읽을 사본」 으로 바꾸고, 남길지 묻는 자리도 `career-evidence` 스킬로 받는다고 적는다.
- `resume-preparer/SKILL.md`: 맥락 문서 필수를 근거 필수로 바꾸고(지원 준비와 같은 규칙), `package check-sources` 줄을 「링크 근거 다시 받기」 로 바꾼다.
- `position-recommender/SKILL.md`: 필수는 「커리어: 역할 선호」 하나다. 「커리어: 지원 상태」 는 있으면 `context/application-state.md` 에 쓰고 없으면 쓰지 않는다. 없을 때 안내는 `career-evidence` 스킬의 「시작 단계」. `evidenceDir` 은 근거 목록으로 읽는다.
- `interview-practice/SKILL.md`: 빠진 맥락 문서의 안내를 `career-evidence` 스킬의 「시작 단계」 로 바꾼다.
- 위 네 스킬의 시작 절에 「`career-evidence` 스킬의 「청한 일에 필요한 정보」 를 `skill_view` 로 보고 빠진 것만 묻는다」 를 둔다.
- `agent-skills/README.md`: `career-evidence` 가 근거와 시작 단계를 갖는다는 줄.

### 3. `connectors/career/plugin/assistant.json`

`agent_skills.sandbox_env` 의 모든 스킬 값을 `["CLAUDE_PLUGIN_ROOT"]` 로 하고 `career-evidence` 를 더한다. `description` 에 근거 관리를 한 구절 더한다.

### 4. `connectors/career/plugin/scripts/agent-skills.ts`

`AGENT_SKILLS` 에 `career-evidence` 를 더한다. 특정 사용자 전제를 막는 `USER_SPECIFIC_PATTERNS`(`fos-study`, `CAREER_EVIDENCE_DIR`, `check-sources`)를 두고 `agentSkillProblems` 가 함께 본다.

### 5. `connectors/career/plugin/scripts/agent-skills.test.ts`

- 「실행기를 부르는 스킬은 ... env 를 sandbox_env 로 요구한다」 를 「`sandbox_env` 는 `CLAUDE_PLUGIN_ROOT` 하나다」 로 바꾼다.
- 「근거 원본 검사를 부르는 스킬은 ...」 테스트를 지우고, 금지 패턴 검사가 `fos-study` 와 `CAREER_EVIDENCE_DIR` 를 잡는 테스트를 더한다.
- 맥락 문서 제목 표에 `career-evidence` 를 더한다.
- 「맥락 문서가 없으면 ...」 테스트를 네 스킬은 `career-evidence` 스킬의 「시작 단계」, 나머지는 지금 안내로 나눈다.
- `career-evidence` 가 적은 `evidence extract`, `workspace paths` 명령이 번들 사용법에 있는지, 「청한 일에 필요한 정보」 와 「링크 근거 다시 받기」 절이 있는지, 네 스킬이 그 표를 `skill_view` 로 읽는지 본다.
- 지원 준비 스킬의 하위 명령 목록 기대에서 `package check-sources` 를 뺀다.

### 6. 문서

- `docs/features/connectors/career-evidence/README.md`: 상태를 「일부 구현」 으로, 「요구」 를 지금 동작(근거 폴더, `evidence extract`, 시작 단계, git 검사 없음)으로 고치고 covers 를 새 파일로 바꾼다. `node scripts/docs/move-features.ts` 로 목록을 다시 만든다.
- `docs/features/connectors/connector/README.md` 「커리어 플러그인 이전 설계」: 근거는 `career-evidence` 스킬이 작업 폴더 `evidence/` 에 두고, 스킬의 셸 env 는 `CLAUDE_PLUGIN_ROOT` 하나라는 문장.
- `hermes/docs/adr/ADR-138-...md`: `CAREER_EVIDENCE_DIR` 조항을 대체하는 줄(근거는 `<작업 폴더>/evidence`, 설계 `docs/features/connectors/career-evidence/design.md`).

## 검증

```bash
cd connectors/career/plugin && bun run build && bun test scripts/agent-skills.test.ts scripts/assistant-config.test.ts && bun run scripts/agent-skills.ts && bunx tsc --noEmit
node --test test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/career/plugin/agent-skills/career-evidence/SKILL.md` | 신규 |
| `connectors/career/plugin/agent-skills/application-package-writer/SKILL.md` | 수정 |
| `connectors/career/plugin/agent-skills/application-package-writer/references/evidence-source-freshness.md` | 삭제 |
| `connectors/career/plugin/agent-skills/application-package-writer/references/fit-judgment.md` | 수정 |
| `connectors/career/plugin/agent-skills/resume-preparer/SKILL.md` | 수정 |
| `connectors/career/plugin/agent-skills/position-recommender/SKILL.md` | 수정 |
| `connectors/career/plugin/agent-skills/interview-practice/SKILL.md` | 수정 |
| `connectors/career/plugin/agent-skills/README.md` | 수정 |
| `connectors/career/plugin/assistant.json` | 수정 |
| `connectors/career/plugin/scripts/agent-skills.ts` | 수정 |
| `connectors/career/plugin/scripts/agent-skills.test.ts` | 수정 |
| `docs/features/connectors/career-evidence/README.md` | 수정 |
| `docs/features/connectors/README.md` | 수정 |
| `docs/features/connectors/connector/README.md` | 수정 |
| `hermes/docs/adr/ADR-138-plugin-로컬-실행기는-scripts-원본을-번들해-부르고-작업본-위치는-설정으로-받는다.md` | 수정 |
