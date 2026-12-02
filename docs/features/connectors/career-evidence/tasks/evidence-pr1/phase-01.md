# Phase 01. 실행기의 근거 자리와 문서 변환

**Execution profile**: standard

## 목표

실행기 `workspace paths` 가 근거 자리를 늘 `<작업 폴더>/evidence` 로 내고, 새 `evidence extract` 가 PDF·DOCX·MD·TXT 를 Markdown 사본으로 만든다. git 최신 검사 `package check-sources` 는 지운다.

**범위 외**: 스킬 문서와 `assistant.json`(phase 02), 품질 묶음(phase 03).

## 컨텍스트

**요구사항**: REQ1, REQ2

**근거 문서**: `docs/features/connectors/career-evidence/spec.md`, `docs/features/connectors/career-evidence/design.md` 의 「근거 폴더와 스킬」

- 실행기 진입점은 `connectors/career/scripts/plugin-local/main.ts` 이고 실행기 이름 목록은 `executors.ts` 다. `plugin/scripts/build.ts` 의 `buildLocalBundle` 이 한 파일 `dist/career-local.js` 로 묶는다.
- 변환 라이브러리는 실행기 패키지(`connectors/career/scripts/package.json`)에 넣는다. PDF 는 worker 파일 없이 한 파일로 묶이는 `unpdf`, DOCX 는 `fflate` 로 ZIP 을 풀고 이미 있는 `fast-xml-parser` 로 `word/document.xml` 을 읽는다. 둘 다 저장소 밖 임시 디렉터리에서 한 파일 번들로 도는 것을 확인했다.

## 의도 메모

- `mammoth` 는 Markdown 출력이 지원 중단이고 의존이 많아 버렸다. DOCX 는 문단, 제목 스타일(`Heading1`~`6`, `Title`), 목록 문단, 표를 Markdown 으로 옮기는 정도면 모델이 읽기에 충분하다.
- 출력은 모델이 읽을 사본이라 서식 보존을 목표로 두지 않는다. 원본은 스킬이 따로 보관한다.
- `--out` 이 이미 있으면 덮어쓴다. 같은 문서를 다시 받는 것은 스킬이 정한다.

## 작업 항목

### 1. `connectors/career/scripts/plugin-local/workspace.ts`

`resolvePluginWorkspace` 가 `CAREER_EVIDENCE_DIR` 을 읽지 않고 `evidenceDir` 을 늘 `path.join(root, "evidence")` 로 낸다. 주석에서 `package check-sources` 를 지운다.

### 2. `connectors/career/scripts/evidence/extract.ts` (신규)

`runEvidenceCommand(args: string[]): Promise<number>` 를 둔다. 받는 꼴은 `extract --input <파일> --out <파일>` 하나다.
- 형식은 입력 파일 확장자(`pdf`, `docx`, `md`, `markdown`, `txt`)로 정하고 본문 머리로 확인한다. PDF 는 `%PDF-`, DOCX 는 ZIP 머리(`PK\x03\x04`)와 `word/document.xml`, MD·TXT 는 NUL 없는 UTF-8 이다. 어긋나거나 모르는 확장자면 `EVIDENCE_UNSUPPORTED` 로 시작하는 한 줄을 stderr 에 쓰고 1 로 끝낸다.
- PDF 는 `unpdf` 의 `getDocumentProxy`, `extractText(..., { mergePages: false })` 로 쪽마다 `## 쪽 N` 아래 글을 둔다. 글이 하나도 없으면(스캔 문서) `EVIDENCE_NO_TEXT` 로 1.
- DOCX 는 `fflate.unzipSync` 로 `word/document.xml` 만 꺼내 `fast-xml-parser` 로 문단(`w:p`)과 표(`w:tbl`)를 순서대로 Markdown 으로 옮긴다.
- MD·TXT 는 그대로 복사한다.
- 성공하면 stdout 에 `{ schemaVersion: 1, action: "extract", ok: true, input, out, format, chars }` JSON 을 쓰고 0. 인자 오류는 사용법을 stderr 에 쓰고 2.
- `--out` 의 부모 폴더가 없으면 만든다.

### 3. `connectors/career/scripts/plugin-local/main.ts`, `executors.ts`

실행기 `evidence` 를 더한다. PDF 라이브러리가 커서 `evidence` 분기에서만 `await import` 로 불러온다. 설명은 「근거 문서(PDF, DOCX, MD, TXT)를 읽을 Markdown 사본으로 바꾼다 (extract --input <파일> --out <파일>)」. `workspace` 설명에서 「프로젝트 근거 위치」 를 「근거 폴더」 로 바꾼다. `package` 설명에서 `check-sources` 를 지운다.

### 4. `package check-sources` 제거

`connectors/career/scripts/application-package/cli.ts` 에서 `check-sources` 분기와 사용법 줄, import 를 지운다. `check_evidence_sources.ts` 와 그 테스트를 지운다.

### 5. `connectors/career/scripts/position-recommender/candidate-context.ts`

공고 추천에 필요한 정보는 「커리어: 역할 선호」 하나다(스펙 DECISION28). `prepareCandidateContext` 가 `position-preferences` 만 필수로 보고, `application-state` 가 없으면(`CANDIDATE_CONTEXT_MISSING`) 빈 본문 `""` 으로 `candidate-context.json` 에 쓴다. 그 밖의 읽기 오류는 지금처럼 던진다.

### 6. 의존성

`connectors/career/scripts/package.json` 에 `unpdf`, `fflate` 를 고정 버전으로 더하고 `bun.lock` 을 갱신한다.

### 7. 테스트

- `connectors/career/scripts/evidence/test-documents.ts`(신규)가 테스트용 PDF, DOCX 를 만들고, 그 함수로 만든 `fixtures/sample-career.pdf`, `sample-career.docx` 를 번들 테스트가 경로로 읽는다.
- `connectors/career/scripts/evidence/extract.test.ts`(신규): 테스트 안에서 만든 한 쪽 PDF(Helvetica 글 두 줄)와 `fflate.zipSync` 로 만든 DOCX(제목 스타일 문단, 일반 문단, 2×2 표)를 변환해 글과 Markdown 제목·표가 나오는지, MD 복사, `.docx` 이름의 일반 ZIP 거절(`EVIDENCE_UNSUPPORTED`), 글 없는 PDF 거절(`EVIDENCE_NO_TEXT`), 모르는 확장자 거절, 인자 빠짐 2 를 본다.
- `workspace.test.ts`: `CAREER_EVIDENCE_DIR` 를 줘도 `evidenceDir` 가 `<root>/evidence` 인지로 바꾼다.
- `application-package/cli.test.ts`: `check-sources` 테스트를 지우고 사용법에 `check-sources` 가 없는지 본다.
- `plugin-local/main.test.ts`: `package` 사용법 목록에서 `check-sources` 를 빼고, `evidence` 가 인자 없이 2 로 끝나는지 더한다.
- `position-recommender/candidate-context.test.ts`: 지원 상태 문서가 없으면 빈 본문으로 쓰고, 역할 선호가 없으면 지금처럼 던지는지 본다.
- `plugin/scripts/local-bundle.test.ts`: `CAREER_EVIDENCE_DIR` 테스트를 「줘도 근거 자리가 바뀌지 않는다」 로, `package check-sources` 테스트를 지우고, 저장소 밖 cwd 에서 번들의 `evidence extract` 가 PDF 와 DOCX 를 바꾸는지 더한다.

## 검증

```bash
cd connectors/career/scripts && bun install --frozen-lockfile && bun test evidence/extract.test.ts plugin-local/workspace.test.ts plugin-local/main.test.ts application-package/cli.test.ts position-recommender/candidate-context.test.ts && bunx tsc --noEmit
cd connectors/career/plugin && bun run build && bun test scripts/local-bundle.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/career/scripts/plugin-local/workspace.ts` | 수정 |
| `connectors/career/scripts/plugin-local/workspace.test.ts` | 수정 |
| `connectors/career/scripts/plugin-local/main.ts` | 수정 |
| `connectors/career/scripts/plugin-local/main.test.ts` | 수정 |
| `connectors/career/scripts/plugin-local/executors.ts` | 수정 |
| `connectors/career/scripts/evidence/extract.ts` | 신규 |
| `connectors/career/scripts/evidence/extract.test.ts` | 신규 |
| `connectors/career/scripts/evidence/test-documents.ts` | 신규 |
| `connectors/career/scripts/evidence/fixtures/sample-career.pdf` | 신규 |
| `connectors/career/scripts/evidence/fixtures/sample-career.docx` | 신규 |
| `connectors/career/scripts/application-package/cli.ts` | 수정 |
| `connectors/career/scripts/application-package/cli.test.ts` | 수정 |
| `connectors/career/scripts/application-package/check_evidence_sources.ts` | 삭제 |
| `connectors/career/scripts/application-package/check_evidence_sources.test.ts` | 삭제 |
| `connectors/career/scripts/position-recommender/candidate-context.ts` | 수정 |
| `connectors/career/scripts/position-recommender/candidate-context.test.ts` | 수정 |
| `connectors/career/scripts/package.json` | 수정 |
| `connectors/career/scripts/bun.lock` | 수정 |
| `connectors/career/plugin/scripts/local-bundle.test.ts` | 수정 |
