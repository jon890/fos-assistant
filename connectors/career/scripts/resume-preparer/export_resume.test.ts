import { afterEach, describe, expect, test } from "bun:test";
import {
  CHROME_PDF_FLAGS,
  DEFAULT_DESIGN_CSS,
  DOCUMENT_TEMPLATE,
  PAGE_TEMPLATE,
  PAGE_BREAK_MARKER,
  countHtmlPages,
  describePageOverflow,
  extractCss,
  pageTextLength,
  readPdfPageCount,
  documentTitle,
  inlineOrganizationLogos,
  renderHtml,
  renderMarkdownPages,
  splitHtmlPages,
  resolveChromeBin,
} from "./export_resume.ts";
import { checkResumeHtml } from "./check_resume_html.ts";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  realpathSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { SUBPROCESS_TEST_TIMEOUT_MS } from "../lib/test-timeouts.ts";

const designCss = `
@page { size: A4; margin: 14mm; }
@media print { * { print-color-adjust: exact; } .resume-page { break-after: page; } }
`;
const designMarkdown = `\`\`\`css${designCss}\`\`\``;

const resume = `# 홍길동

[email](mailto:user@example.com) · [GitHub](https://github.com/user)

## 프로필

백엔드와 AI 플랫폼 개발자입니다.

## 주요 프로젝트

- 반복 가능한 품질 평가 환경을 만들었습니다.

## 경력

### 회사 A · 백엔드 개발

2025.01 - 현재

- 제품 백엔드를 운영했습니다.

## 기술

- Java, Spring Boot, OpenSearch
`;

describe("resume exporter", () => {
  test("기본 분할로 만든 HTML이 evaluator 계약을 만족한다", () => {
    const directory = mkdtempSync(join(tmpdir(), "resume-export-"));
    try {
      const path = join(directory, "resume.html");
      writeFileSync(path, renderHtml(resume, designMarkdown, "design.md"));
      expect(checkResumeHtml(path).passed).toBe(true);
    } finally {
      rmSync(directory, { recursive: true, force: true });
    }
  });

  test("PDF에 로컬 경로와 인쇄 시각을 노출하지 않는다", () => {
    expect(CHROME_PDF_FLAGS).toContain("--no-pdf-header-footer");
  });

  test("생성된 PDF의 실제 페이지 트리에서 페이지 수를 읽는다", () => {
    const directory = mkdtempSync(join(tmpdir(), "resume-pdf-pages-"));
    try {
      const path = join(directory, "resume.pdf");
      writeFileSync(path, "%PDF-1.4\n<</Type /Pages\n/Count 2\n>>", "latin1");
      expect(readPdfPageCount(path)).toBe(2);
    } finally {
      rmSync(directory, { recursive: true, force: true });
    }
  });

  test("쪽마다 단독 HTML로 나누고 스타일과 쪽 역할을 그대로 둔다", () => {
    const html = renderHtml(resume, designMarkdown, "design.md");
    const pages = splitHtmlPages(html);

    expect(pages).toHaveLength(countHtmlPages(html));
    for (const page of pages) {
      expect(countHtmlPages(page)).toBe(1);
      expect(page).toContain("<style>");
      expect(page).toContain("</html>");
    }
    expect(pages[0]).toContain("resume-page--first");
    expect(pages[0]).not.toContain('id="career"');
    expect(pages[1]).toContain('id="career"');
  });

  test("쪽 본문 글자 수는 태그와 공백을 빼고 센다", () => {
    expect(pageTextLength("<main><p>백엔드 개발</p></main>")).toBe(5);
  });

  test("넘친 쪽과 쪽별 글자 수를 오류 문구에 담는다", () => {
    const lines = describePageOverflow([
      { page: 1, pdfPages: 1, textLength: 1120 },
      { page: 2, pdfPages: 2, textLength: 1840 },
    ]);

    expect(lines[0]).toBe(
      "2쪽이 PDF 2쪽으로 넘쳤습니다. 이 쪽의 내용을 줄이거나 구분을 추가하세요.",
    );
    expect(lines.at(-1)).toBe("쪽별 본문 글자 수: 1쪽 1120자, 2쪽 1840자");
  });

  test("쪽마다 한 쪽에 들어가면 쪽 사이 규칙을 확인하라고 알린다", () => {
    const lines = describePageOverflow([
      { page: 1, pdfPages: 1, textLength: 900 },
    ]);

    expect(lines[0]).toContain("모두 한 쪽에 들어갑니다");
  });

  test("쪽 수를 확인하지 못한 쪽을 따로 알린다", () => {
    const lines = describePageOverflow([
      { page: 3, pdfPages: undefined, textLength: 900 },
    ]);

    expect(lines[0]).toContain("쪽 수를 확인하지 못한 쪽: 3쪽");
  });

  test("CLI는 쪽 수가 어긋나면 어느 쪽이 넘쳤는지 낸다", () => {
    const directory = mkdtempSync(join(tmpdir(), "resume-overflow-"));
    try {
      const overflowing = resume.replace(
        "- 제품 백엔드를 운영했습니다.",
        Array.from(
          { length: 80 },
          (_, index) =>
            `- 제품 백엔드를 운영하며 처리한 ${index + 1}번째 과제입니다.`,
        ).join("\n"),
      );
      const resumePath = join(directory, "evidence", "resume-draft.md");
      mkdirSync(join(directory, "evidence"), { recursive: true });
      writeFileSync(resumePath, overflowing);

      const result = Bun.spawnSync({
        cmd: [
          process.execPath,
          join(import.meta.dir, "export_resume.ts"),
          "--application-dir",
          directory,
        ],
        stdout: "pipe",
        stderr: "pipe",
      });

      expect(result.exitCode).toBe(1);
      const stderr = result.stderr.toString();
      expect(stderr).toContain("일치하지 않습니다");
      expect(stderr).toMatch(/\d+쪽이 PDF \d+쪽으로 넘쳤습니다/);
      expect(stderr).toContain("쪽별 본문 글자 수:");
    } finally {
      rmSync(directory, { recursive: true, force: true });
    }
  }, 120000);

  test("Chrome 후보 가운데 있는 파일이 없으면 빈 문자열을 돌려준다", () => {
    expect(resolveChromeBin(["/없는/경로/chrome"])).toBe("");
    expect(resolveChromeBin(["/없는/경로/chrome", process.execPath])).toBe(
      process.execPath,
    );
  });

  test("CLI는 --html-only 면 PDF 없이 HTML 만 만들고 0 으로 끝난다", () => {
    const directory = mkdtempSync(join(tmpdir(), "resume-html-only-"));
    try {
      mkdirSync(join(directory, "evidence"), { recursive: true });
      writeFileSync(join(directory, "evidence", "resume-draft.md"), resume);
      // 앞 실행이 남긴 PDF 다. 지금 HTML 과 다른 내용이라 남으면 안 된다.
      writeFileSync(join(directory, "resume.pdf"), "이전 PDF");
      const result = Bun.spawnSync({
        cmd: [
          process.execPath,
          join(import.meta.dir, "export_resume.ts"),
          "--application-dir",
          directory,
          "--html-only",
        ],
        stdout: "pipe",
        stderr: "pipe",
      });
      expect({
        exitCode: result.exitCode,
        stderr: result.stderr.toString(),
      }).toEqual({ exitCode: 0, stderr: "" });
      expect(result.stdout.toString()).toContain("PDF 도구 없음");
      expect(result.stdout.toString()).toContain("이전 PDF 삭제");
      expect(existsSync(join(directory, "review", "resume.html"))).toBe(true);
      expect(existsSync(join(directory, "resume.pdf"))).toBe(false);
    } finally {
      rmSync(directory, { recursive: true, force: true });
    }
  }, 60000);

  test(
    "기본값은 경력 섹션부터 두 번째 페이지에 배치한다",
    () => {
      const [firstPage, secondPage] = renderMarkdownPages(resume);
      expect(firstPage).not.toContain('id="career"');
      expect(secondPage).toContain('id="career"');
      expect(secondPage).toContain('class="period"');
    },
    SUBPROCESS_TEST_TIMEOUT_MS,
  );

  test("공고별 디자인이 없으면 스킬 CSS를 기본값으로 사용한다", () => {
    const directory = mkdtempSync(join(tmpdir(), "resume-design-default-"));
    try {
      const path = join(directory, "resume.html");
      writeFileSync(path, renderHtml(resume, DEFAULT_DESIGN_CSS));

      expect(checkResumeHtml(path).passed).toBe(true);
    } finally {
      rmSync(directory, { recursive: true, force: true });
    }
  });

  test("CSS 원문을 디자인 입력으로 사용할 수 있다", () => {
    const directory = mkdtempSync(join(tmpdir(), "resume-design-local-"));
    try {
      const path = join(directory, "resume.html");
      writeFileSync(path, renderHtml(resume, designCss, "design.css"));
      expect(checkResumeHtml(path).passed).toBe(true);
    } finally {
      rmSync(directory, { recursive: true, force: true });
    }
  });

  test("빈 디자인 입력은 거부한다", () => {
    expect(() => extractCss("")).toThrow("design CSS가 비어 있습니다.");
  });

  test("css 코드 블록이 없는 Markdown 디자인은 거부한다", () => {
    expect(() => extractCss("# 디자인\n\n본문 설명", "design.md")).toThrow(
      "Markdown 디자인 파일에는 css 코드 블록이 필요합니다.",
    );
  });

  test(
    "CLI는 css 코드 블록이 없는 Markdown 디자인을 오류로 종료한다",
    () => {
      const directory = mkdtempSync(join(tmpdir(), "resume-design-cli-"));
      try {
        const resumePath = join(directory, "evidence", "resume-draft.md");
        const designPath = join(directory, "design.md");
        const htmlPath = join(directory, "review", "resume.html");
        mkdirSync(join(directory, "evidence"), { recursive: true });
        writeFileSync(resumePath, resume);
        writeFileSync(designPath, "# 디자인\n\n본문 설명");

        const result = Bun.spawnSync({
          cmd: [
            process.execPath,
            join(import.meta.dir, "export_resume.ts"),
            "--application-dir",
            directory,
            "--design",
            designPath,
            "--html",
            htmlPath,
            "--chrome-bin",
            "/not-used",
          ],
          stdout: "pipe",
          stderr: "pipe",
        });

        expect(result.exitCode).toBe(2);
        expect(result.stderr.toString()).toContain(
          "Markdown 디자인 파일에는 css 코드 블록이 필요합니다.",
        );
      } finally {
        rmSync(directory, { recursive: true, force: true });
      }
    },
    SUBPROCESS_TEST_TIMEOUT_MS,
  );

  test("명시적 구분은 경력 항목 사이에서 페이지를 나누고 연속 표지를 만든다", () => {
    const markedResume = resume.replace(
      "## 기술",
      `${PAGE_BREAK_MARKER}\n\n### 회사 B · 백엔드 개발\n\n2022.01 - 2024.12\n\n- API를 운영했습니다.\n\n기술: Java, Spring Boot\n\n## 기술`,
    );
    const [firstPage, secondPage] = renderMarkdownPages(markedResume);

    expect(firstPage).toContain('id="career"');
    expect(firstPage).toContain("회사 A");
    expect(secondPage).toContain('class="section-continuation"');
    expect(secondPage).toContain('data-continuation-label="경력 · 계속"');
    expect(secondPage).toContain("회사 B");
    expect(secondPage).toContain('class="stack"');
    expect(firstPage + secondPage).not.toContain(PAGE_BREAK_MARKER);
  });

  test("여러 페이지 구분을 사용하면 실제 개수에 맞는 표지를 만든다", () => {
    const markedResume = resume
      .replace("## 경력", `${PAGE_BREAK_MARKER}\n\n## 경력`)
      .replace("## 기술", `${PAGE_BREAK_MARKER}\n\n## 기술`);
    const html = renderHtml(markedResume, designMarkdown);

    expect(renderMarkdownPages(markedResume)).toHaveLength(3);
    expect(countHtmlPages(html)).toBe(3);
    expect(html).toContain('data-page="01 / 03"');
    expect(html).toContain('data-page="02 / 03"');
    expect(html).toContain('data-page="03 / 03"');
    expect(html).not.toContain(
      'data-continuation-label="주요 프로젝트 · 계속"',
    );
    expect(html).not.toContain('data-continuation-label="경력 · 계속"');
  });

  test("내용 없는 페이지를 만드는 구분 표시는 거부한다", () => {
    expect(() =>
      renderMarkdownPages(`${PAGE_BREAK_MARKER}\n${resume}`),
    ).toThrow();
    expect(() =>
      renderMarkdownPages(`${resume}\n${PAGE_BREAK_MARKER}`),
    ).toThrow();
  });

  test("4단계 제목을 회사 아래 프로젝트 제목으로 렌더링한다", () => {
    const markdown = `# 김테스트

## 주요 프로젝트

### 회사

#### 프로젝트 이름

- 한 일
`;
    const [page] = renderMarkdownPages(markdown);
    expect(page).toContain("<h3>회사</h3>");
    expect(page).toContain("<h4>프로젝트 이름</h4>");
  });

  test("들여쓴 목록을 중첩 목록으로 렌더링한다", () => {
    const markdown = `# 김테스트

## 주요 프로젝트

- 상위 항목
  - 하위 항목
- 다음 상위 항목
`;
    const [page] = renderMarkdownPages(markdown);
    expect(page).toContain(
      "<li>상위 항목</li>\n<ul>\n<li>하위 항목</li>\n</ul>",
    );
    expect(page.match(/<ul>/g)).toHaveLength(2);
    expect(page.match(/<\/ul>/g)).toHaveLength(2);
  });

  test("문서 제목을 첫 번째 제목에서 가져온다", () => {
    expect(documentTitle("# 김테스트 경력기술서\n\n본문")).toBe(
      "김테스트 경력기술서",
    );
    expect(documentTitle("본문만 있는 문서")).toBe("이력서");
    expect(
      renderHtml("# 김테스트 경력기술서\n\n## 프로필\n\n내용\n", designCss),
    ).toContain("<title>김테스트 경력기술서</title>");
  });
});

// 지어낸 1×1 투명 PNG 다. 실제 로고 이미지를 테스트에 쓰지 않는다.
const ONE_PIXEL_PNG = Buffer.from(
  "89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c4890000000b49444154789c6360000200000500017a5eab3f0000000049454e44ae426082",
  "hex",
);

const temporaryDirectories: string[] = [];

function temporaryDirectory(prefix: string): string {
  const directory = realpathSync(mkdtempSync(join(tmpdir(), prefix)));
  temporaryDirectories.push(directory);
  return directory;
}

afterEach(() => {
  for (const directory of temporaryDirectories.splice(0))
    rmSync(directory, { recursive: true, force: true });
});

describe("로고 디렉터리", () => {
  test("주어진 디렉터리의 index.json 으로 h3 제목에 로고를 붙인다", () => {
    const logoDir = temporaryDirectory("resume-logos-");
    writeFileSync(join(logoDir, "example.png"), ONE_PIXEL_PNG);
    writeFileSync(
      join(logoDir, "index.json"),
      JSON.stringify({ map: { 예시회사: "example.png" } }),
    );

    const html = inlineOrganizationLogos("<h3>예시회사 백엔드</h3>", logoDir);
    expect(html).toContain(
      `data:image/png;base64,${ONE_PIXEL_PNG.toString("base64")}`,
    );
    expect(html).toContain("예시회사 백엔드</h3>");
  });

  test("index.json 이 없는 디렉터리면 입력을 그대로 돌려준다", () => {
    const logoDir = temporaryDirectory("resume-logos-empty-");
    writeFileSync(join(logoDir, "example.png"), ONE_PIXEL_PNG);
    const input = "<h3>예시회사 백엔드</h3>";
    expect(inlineOrganizationLogos(input, logoDir)).toBe(input);
  });

  test("renderHtml 은 로고 디렉터리를 줄 때만 로고를 붙인다", () => {
    const logoDir = temporaryDirectory("resume-logos-render-");
    writeFileSync(join(logoDir, "example.png"), ONE_PIXEL_PNG);
    writeFileSync(
      join(logoDir, "index.json"),
      JSON.stringify({ map: { "회사 A": "example.png" } }),
    );

    expect(renderHtml(resume, designCss, "", "", logoDir)).toContain(
      "data:image/png;base64,",
    );
    expect(renderHtml(resume, designCss)).not.toContain(
      "data:image/png;base64,",
    );
  });
});

async function runProcess(command: string[], cwd: string) {
  const proc = Bun.spawn(command, {
    cwd,
    env: { PATH: process.env.PATH ?? "", HOME: cwd },
    stdout: "pipe",
    stderr: "pipe",
  });
  const [stdout, stderr, exitCode] = await Promise.all([
    new Response(proc.stdout).text(),
    new Response(proc.stderr).text(),
    proc.exited,
  ]);
  return { stdout, stderr, exitCode };
}

describe("템플릿 번들", () => {
  test("export_resume.ts 는 파일 위치에 기대어 템플릿을 읽지 않는다", () => {
    const source = readFileSync(
      join(import.meta.dir, "export_resume.ts"),
      "utf8",
    );
    expect(source).not.toContain("import.meta.dir");
    expect(source).not.toMatch(/readFileSync\(\s*join\(/);
    expect(source).not.toContain("TEMPLATE_DIR");
  });

  test("텍스트 import 한 템플릿은 템플릿 파일과 같다", () => {
    const templates = join(import.meta.dir, "templates");
    expect(DEFAULT_DESIGN_CSS).toBe(
      readFileSync(join(templates, "resume.css"), "utf8"),
    );
    expect(DOCUMENT_TEMPLATE).toBe(
      readFileSync(join(templates, "resume.html"), "utf8"),
    );
    expect(PAGE_TEMPLATE).toBe(
      readFileSync(join(templates, "resume-page.html"), "utf8"),
    );
  });

  test(
    "번들한 뒤 다른 위치에서 실행해도 같은 템플릿과 CSS 를 쓴다",
    async () => {
      const templates = join(import.meta.dir, "templates");
      const expected = {
        document: readFileSync(join(templates, "resume.html"), "utf8").length,
        page: readFileSync(join(templates, "resume-page.html"), "utf8").length,
        css: readFileSync(join(templates, "resume.css"), "utf8").length,
      };
      const buildDirectory = temporaryDirectory("resume-bundle-");
      const entry = join(buildDirectory, "entry.ts");
      const bundle = join(buildDirectory, "bundle.js");
      writeFileSync(
        entry,
        [
          `import { DEFAULT_DESIGN_CSS, DOCUMENT_TEMPLATE, PAGE_TEMPLATE } from ${JSON.stringify(join(import.meta.dir, "export_resume.ts"))};`,
          "console.log(JSON.stringify({ document: DOCUMENT_TEMPLATE.length, page: PAGE_TEMPLATE.length, css: DEFAULT_DESIGN_CSS.length }));",
        ].join("\n"),
      );
      // 같은 프로세스의 Bun.build 는 다른 테스트와 모듈 해석을 공유하므로 별도 프로세스에서 빌드한다.
      const built = await runProcess(
        [
          process.execPath,
          "build",
          entry,
          "--target",
          "bun",
          "--outfile",
          bundle,
        ],
        buildDirectory,
      );
      expect({ exitCode: built.exitCode, stderr: built.stderr }).toMatchObject({
        exitCode: 0,
      });

      const result = await runProcess(
        [process.execPath, "--no-env-file", bundle],
        temporaryDirectory("resume-run-"),
      );
      expect({ exitCode: result.exitCode, stderr: result.stderr }).toEqual({
        exitCode: 0,
        stderr: "",
      });
      expect(JSON.parse(result.stdout)).toEqual(expected);
    },
    SUBPROCESS_TEST_TIMEOUT_MS,
  );
});
