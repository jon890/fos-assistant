import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test from "node:test";
import {
  measure,
  measureRepository,
  report,
  total,
} from "./runtime-coupling.ts";

const file = (name: string, module = "core") =>
  `backend/${module}/src/main/java/com/bifos/assistant/${name}.java`;
const port =
  "import com.bifos.assistant.hermes.application.port.HermesRunsClient;";
const dto =
  "import com.bifos.assistant.hermes.application.dto.HermesRunResult;";

test("운영 Java 파일과 application 의 직접 DTO import 를 모듈에 걸쳐 파일마다 한 번 센다", () => {
  const text = {
    [file("connector/application/Service")]: [port, dto].join("\n"),
    [file("connector/application/Service", "admin")]: dto,
    [file("connector/infra/Adapter")]: dto,
    [file("LivePropertiesConfig")]: port,
    [file("hermes/application/Service")]: dto,
    [file("chat/application/Service").replace("/main/", "/test/")]: port,
  };
  const sites = measure(
    [...Object.keys(text), file("connector/application/Service")],
    (path) => text[path],
  );
  assert.deepEqual(sites, {
    "(root)": {
      hermesImportFiles: 1,
      applicationDtoImportFiles: 0,
      runtimeKindComparisons: 0,
    },
    connector: {
      hermesImportFiles: 3,
      applicationDtoImportFiles: 2,
      runtimeKindComparisons: 0,
    },
  });
  assert.deepEqual(total(sites), {
    hermesImportFiles: 4,
    applicationDtoImportFiles: 2,
    runtimeKindComparisons: 0,
  });
});

test("주석, 문자열, 선언만 있는 RuntimeKind 를 빼고 직접 비교만 센다", () => {
  const text = [
    "/*",
    port,
    "if (kind != RuntimeKind.HERMES) {}",
    "*/",
    "// " + dto,
    'String example = "kind == RuntimeKind.HERMES";',
    'String block = """',
    dto,
    "RuntimeKind.ACP == kind",
    '""";',
    "RuntimeKind kind = RuntimeKind.HERMES;",
    "if (RuntimeKind.HERMES != kind || old == RuntimeKind.ACP) {}",
    "return next != RuntimeKind.HERMES;",
  ].join("\n");
  assert.deepEqual(
    total(measure([file("chat/application/Rule")], () => text)),
    {
      hermesImportFiles: 0,
      applicationDtoImportFiles: 0,
      runtimeKindComparisons: 3,
    },
  );
});

test("이스케이프된 따옴표 세 개는 텍스트 블록을 끝내지 않고 실제 코드만 센다", () => {
  const text = [
    'String block = """',
    String.raw`\"""`,
    dto,
    "if (kind == RuntimeKind.ACP) {}",
    '""";',
    "if (kind != RuntimeKind.HERMES) {}",
  ].join("\n");
  assert.deepEqual(
    total(measure([file("chat/application/Rule")], () => text)),
    {
      hermesImportFiles: 0,
      applicationDtoImportFiles: 0,
      runtimeKindComparisons: 1,
    },
  );
});

test("새 업무 패키지와 줄어든 기준선 패키지 모두 비교 표에 남긴다", () => {
  const one = {
    hermesImportFiles: 1,
    applicationDtoImportFiles: 1,
    runtimeKindComparisons: 0,
  };
  const text = report({ chat: one }, { task: one }, "source");
  assert.match(text, /\| 전체 \| 1 \| 1 \| 0 \|/);
  assert.match(text, /\| chat \| 1 \(\+1\) \| 1 \(\+1\) \| 0 \|/);
  assert.match(text, /\| task \| 0 \(-1\) \| 0 \(-1\) \| 0 \|/);
});

test("실제 저장소 조회는 추적된 운영 소스만 여러 모듈에서 모은다", () => {
  const root = mkdtempSync(join(tmpdir(), "runtime-coupling-"));
  try {
    execFileSync("git", ["init", "-q"], { cwd: root });
    const write = (path: string, text: string) => {
      mkdirSync(dirname(join(root, path)), { recursive: true });
      writeFileSync(join(root, path), text);
    };
    const tracked = [
      file("chat/application/A"),
      file("chat/application/A", "new-module"),
    ];
    tracked.forEach((path) => write(path, dto));
    write(file("chat/application/B"), dto);
    write(file("chat/application/Test").replace("/main/", "/test/"), dto);
    execFileSync("git", ["add", "--", ...tracked], { cwd: root });
    assert.deepEqual(total(measureRepository(root)), {
      hermesImportFiles: 2,
      applicationDtoImportFiles: 2,
      runtimeKindComparisons: 0,
    });
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});
