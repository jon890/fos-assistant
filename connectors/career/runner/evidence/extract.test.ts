import {
  afterEach,
  beforeEach,
  describe,
  expect,
  mock,
  spyOn,
  test,
} from "bun:test";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import {
  detectFormat,
  EvidenceExtractError,
  runEvidenceCommand,
} from "./extract.ts";
import {
  makeBrokenZip64,
  makeDocx,
  makePdf,
  makePlainZip,
  paragraph,
  SAMPLE_DOCX_BLOCKS,
  SAMPLE_PDF_LINES,
  table,
} from "./test-documents.ts";

let directory: string;
let errors: string[];
let logs: string[];

beforeEach(() => {
  directory = mkdtempSync(join(tmpdir(), "evidence-extract-"));
  errors = [];
  logs = [];
  spyOn(console, "error").mockImplementation(
    (...args: unknown[]) => void errors.push(args.join(" ")),
  );
  spyOn(console, "log").mockImplementation(
    (...args: unknown[]) => void logs.push(args.join(" ")),
  );
});

afterEach(() => {
  mock.restore();
  rmSync(directory, { recursive: true, force: true });
});

function write(name: string, bytes: Uint8Array | string): string {
  const file = join(directory, name);
  writeFileSync(file, bytes);
  return file;
}

async function extract(input: string): Promise<{ code: number; out: string }> {
  const out = join(directory, "readable", "out.md");
  return {
    code: await runEvidenceCommand(["extract", "--input", input, "--out", out]),
    out,
  };
}

describe("evidence extract", () => {
  test("PDF 는 쪽마다 글을 Markdown 사본으로 쓰고 결과 JSON 을 낸다", async () => {
    const { code, out } = await extract(
      write("career.pdf", makePdf(SAMPLE_PDF_LINES)),
    );
    expect(code).toBe(0);
    const markdown = readFileSync(out, "utf8");
    expect(markdown).toContain("## 쪽 1");
    for (const line of SAMPLE_PDF_LINES) expect(markdown).toContain(line);
    expect(JSON.parse(logs.join("\n"))).toMatchObject({
      schemaVersion: 1,
      action: "extract",
      ok: true,
      format: "pdf",
    });
  });

  test("DOCX 는 제목, 문단, 목록, 표를 Markdown 으로 옮긴다", async () => {
    const { code, out } = await extract(
      write("career.docx", makeDocx(SAMPLE_DOCX_BLOCKS)),
    );
    expect(code).toBe(0);
    const markdown = readFileSync(out, "utf8");
    expect(markdown).toContain("# 경력기술서");
    expect(markdown).toContain("## 가상물류 주식회사");
    expect(markdown).toContain("주문 처리 API 의 지연을 줄였다.");
    expect(markdown).toContain("- 캐시 도입");
    expect(markdown).toContain(
      "| 기간 | 역할 |\n| --- | --- |\n| 2021-2023 | 백엔드 개발 |",
    );
  });

  test("DOCX 의 숫자처럼 보이는 글 조각을 바꾸지 않는다", async () => {
    // 기간과 번호가 근거 사본에서 달라지면 이력서와 주장 감사가 틀린 값을 쓴다.
    const { code, out } = await extract(
      write(
        "numbers.docx",
        makeDocx([
          paragraph("2021.10"),
          paragraph("007"),
          paragraph("1e3"),
          paragraph("1.50"),
        ]),
      ),
    );
    expect(code).toBe(0);
    expect(readFileSync(out, "utf8")).toBe("2021.10\n\n007\n\n1e3\n\n1.50\n");
  });

  test("DOCX 콘텐츠 컨트롤 안의 문단, 표, 칸과 문단 안 컨트롤의 글도 사본에 넣는다", async () => {
    // 서식 파일로 만든 이력서는 본문을 콘텐츠 컨트롤로 감싼다. 빠뜨리면 제목만 남은 사본이 성공으로 끝난다.
    const control = (inner: string) =>
      `<w:sdt><w:sdtPr><w:alias w:val="경력"/></w:sdtPr><w:sdtContent>${inner}</w:sdtContent></w:sdt>`;
    const blocks = [
      paragraph("경력기술서", "Title"),
      control(paragraph("컨트롤 안 문단") + table([["기간", "역할"]])),
      `<w:tbl>${control("<w:tr><w:tc><w:p><w:r><w:t>줄 컨트롤</w:t></w:r></w:p></w:tc></w:tr>")}<w:tr>${control("<w:tc><w:p><w:r><w:t>칸 컨트롤</w:t></w:r></w:p></w:tc>")}</w:tr></w:tbl>`,
      `<w:p><w:r><w:t xml:space="preserve">앞 </w:t></w:r>${control("<w:r><w:t>문단 안 컨트롤</w:t></w:r>")}</w:p>`,
      `<w:customXml>${paragraph("사용자 XML 안 문단")}</w:customXml>`,
    ];
    const { code, out } = await extract(
      write("controls.docx", makeDocx(blocks)),
    );
    expect(code).toBe(0);
    const markdown = readFileSync(out, "utf8");
    for (const text of [
      "# 경력기술서",
      "컨트롤 안 문단",
      "| 기간 | 역할 |",
      "| 줄 컨트롤 |",
      "| 칸 컨트롤 |",
      "앞 문단 안 컨트롤",
      "사용자 XML 안 문단",
    ])
      expect(markdown, text).toContain(text);
  });

  test("DOCX 표 칸 안의 중첩 표 글을 그 칸에 펼쳐 넣는다", async () => {
    // 경력 표의 칸 안에 프로젝트 표를 두는 이력서가 있다. 빼면 그 칸이 비고 변환은 성공으로 끝난다.
    const nested = table([
      ["주문 API", "캐시 도입"],
      ["배송 알림", "중복 제거"],
    ]);
    const outer = `<w:tbl><w:tr><w:tc>${paragraph("회사")}</w:tc><w:tc>${paragraph("프로젝트")}</w:tc></w:tr><w:tr><w:tc>${paragraph("한빛가상물류")}</w:tc><w:tc>${paragraph("주요 일")}${nested}</w:tc></w:tr></w:tbl>`;
    const { code, out } = await extract(
      write("nested.docx", makeDocx([outer])),
    );
    expect(code).toBe(0);
    expect(readFileSync(out, "utf8")).toContain(
      "| 한빛가상물류 | 주요 일 주문 API / 캐시 도입; 배송 알림 / 중복 제거 |",
    );
  });

  test("MD 와 TXT 는 그대로 복사한다", async () => {
    const text = "# 경력\n\n원문 그대로 둔다. 「따옴표」 와 줄바꿈\n";
    for (const name of ["career.md", "career.txt"]) {
      const { code, out } = await extract(write(name, text));
      expect(code).toBe(0);
      expect(readFileSync(out, "utf8")).toBe(text);
    }
  });

  test(".docx 이름의 일반 ZIP 은 EVIDENCE_UNSUPPORTED 로 1 이고 사본을 쓰지 않는다", async () => {
    const { code, out } = await extract(write("career.docx", makePlainZip()));
    expect(code).toBe(1);
    expect(errors[0]).toStartWith("EVIDENCE_UNSUPPORTED: ");
    expect(() => readFileSync(out)).toThrow();
  });

  test("ZIP64 표시만 있고 추가 필드가 없는 깨진 DOCX 도 멈추지 않고 EVIDENCE_UNSUPPORTED 로 1 이다", () => {
    // 압축 풀기가 끝나지 않으면 같은 프로세스의 테스트 제한 시간이 끊지 못한다. 하위 프로세스로 돌려 10초 뒤 끊고, 테스트 제한 시간은 그보다 길게 둔다.
    const input = write("broken.docx", makeBrokenZip64());
    const out = join(directory, "readable", "out.md");
    const script = `const { runEvidenceCommand } = await import(${JSON.stringify(import.meta.resolve("./extract.ts"))});
process.exitCode = await runEvidenceCommand(["extract", "--input", ${JSON.stringify(input)}, "--out", ${JSON.stringify(out)}]);`;
    const result = Bun.spawnSync([process.execPath, "-e", script], {
      timeout: 10_000,
      stderr: "pipe",
    });
    expect(result.exitedDueToTimeout ?? false).toBe(false);
    expect(result.exitCode).toBe(1);
    expect(result.stderr.toString()).toStartWith("EVIDENCE_UNSUPPORTED: ");
    expect(() => readFileSync(out)).toThrow();
  }, 20_000);

  test("글 없는 PDF 와 글 없는 DOCX 는 EVIDENCE_NO_TEXT 로 1 이다", async () => {
    expect((await extract(write("scan.pdf", makePdf([])))).code).toBe(1);
    expect(
      (await extract(write("empty.docx", makeDocx([paragraph("  ")])))).code,
    ).toBe(1);
    expect(errors.every((line) => line.startsWith("EVIDENCE_NO_TEXT: "))).toBe(
      true,
    );
  });

  test("모르는 확장자와 머리가 다른 파일은 받지 않는다", () => {
    const pdfBytes = makePdf(["x"]);
    const expectCode = (name: string, bytes: Uint8Array) => {
      try {
        detectFormat(name, bytes);
        throw new Error("거절하지 않았다");
      } catch (error) {
        expect(error, name).toBeInstanceOf(EvidenceExtractError);
        expect((error as EvidenceExtractError).code).toBe(
          "EVIDENCE_UNSUPPORTED",
        );
      }
    };
    expectCode("career.hwp", pdfBytes);
    expectCode("career", pdfBytes);
    expectCode("career.pdf", new TextEncoder().encode("hello"));
    expectCode("career.docx", pdfBytes);
    expectCode("career.txt", new Uint8Array([0x61, 0x00, 0x62]));
    expectCode("career.md", new Uint8Array([0xff, 0xfe, 0x41]));
    expect(detectFormat("Career.PDF", pdfBytes)).toBe("pdf");
  });

  test("하위 명령이나 --input, --out 이 빠지면 사용법을 쓰고 2 로 끝낸다", async () => {
    for (const args of [
      [],
      ["extract"],
      ["extract", "--input", "a.pdf"],
      ["extract", "--out", "a.md"],
      ["convert", "--input", "a", "--out", "b"],
      ["extract", "--input", "--out", "b.md"],
    ])
      expect(await runEvidenceCommand(args), args.join(" ")).toBe(2);
    expect(errors.join("\n")).toContain("사용법: evidence extract");
  });

  test("없는 입력 파일은 1 이다", async () => {
    expect((await extract(join(directory, "missing.pdf"))).code).toBe(1);
  });
});
