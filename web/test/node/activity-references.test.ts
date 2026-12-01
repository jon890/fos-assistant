import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { readFile } from "node:fs/promises";
import test from "node:test";
import vm from "node:vm";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import ts from "../../node_modules/typescript/lib/typescript.js";

type SourceReadSummary = {
  completedCount: number;
  urls: string[];
  requestedUrls?: string[];
  unresolvedCount: number;
  observationComplete: boolean;
};

type ActivityReferences = (input: {
  sourceReads?: SourceReadSummary | null;
}) => React.ReactNode;

const FILE = new URL(
  "../../src/components/chat/activity/activity-references.tsx",
  import.meta.url,
);

async function loadActivityReferences(): Promise<ActivityReferences> {
  const source = await readFile(FILE, "utf8");
  const compiled = ts.transpileModule(source, {
    compilerOptions: {
      jsx: ts.JsxEmit.ReactJSX,
      module: ts.ModuleKind.CommonJS,
      target: ts.ScriptTarget.ES2022,
    },
  }).outputText;
  const module = { exports: {} as { ActivityReferences?: ActivityReferences } };
  vm.runInNewContext(compiled, {
    module,
    exports: module.exports,
    require: createRequire(FILE),
  });
  assert.ok(
    module.exports.ActivityReferences,
    "ActivityReferences를 불러오지 못했다",
  );
  return module.exports.ActivityReferences;
}

async function render(input: Parameters<ActivityReferences>[0]) {
  const ActivityReferences = await loadActivityReferences();
  return renderToStaticMarkup(ActivityReferences(input));
}

const NO_URLS = {
  completedCount: 0,
  urls: [],
  unresolvedCount: 0,
  observationComplete: true,
};

test("주소가 없으면 관측 상태와 관계없이 아무것도 그리지 않는다", async () => {
  for (const sourceReads of [
    NO_URLS,
    { ...NO_URLS, observationComplete: false },
    { ...NO_URLS, requestedUrls: [] },
    { ...NO_URLS, completedCount: 3, unresolvedCount: 3 },
    null,
    undefined,
  ]) {
    assert.equal(await render({ sourceReads }), "");
  }
});

test("결과 주소와 요청 주소를 한 목록으로 합치고 같은 주소는 한 번만 둔다", async () => {
  const html = await render({
    sourceReads: {
      ...NO_URLS,
      urls: ["https://example.com/a"],
      requestedUrls: ["https://example.com/b", "https://example.com/a"],
    },
  });
  assert.match(html, /data-testid="activity-source-reads"/);
  assert.equal(html.match(/<a /g)?.length, 2);
  assert.doesNotMatch(
    html,
    /열람 도구 완료|페이지별 성공|activity-memory-uses/,
  );
});
