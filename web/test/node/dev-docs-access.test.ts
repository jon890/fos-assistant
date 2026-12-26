// 「개발 문서」 의 두 page 가 관리자인지 확인한 뒤에만 문서 폴더를 읽는지 본다(docs/features/platform/ui-redesign/spec.md 의 REQ11).
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";

const webRequire = createRequire(
  new URL("../../package.json", import.meta.url),
);

const PAGES = [
  { file: "app/dev-docs/page.tsx", props: {} },
  {
    file: "app/dev-docs/[...path]/page.tsx",
    props: { params: Promise.resolve({ path: ["docs", "prd.md"] }) },
  },
];

type Visitor = {
  email: string | null;
  /** 읽지 못했으면 `null` 이다 */
  role: "ADMIN" | "MEMBER" | null;
};

/** 실제 모듈 하나를 준 의존성으로 실행한다. 모르는 부품은 빈 부품으로 바꾼다. */
async function load(
  file: string,
  dependencies: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const source = await readFile(
    new URL(`../../src/${file}`, import.meta.url),
    "utf8",
  );
  const compiled = ts.transpileModule(source, {
    fileName: file,
    compilerOptions: {
      module: ts.ModuleKind.CommonJS,
      target: ts.ScriptTarget.ES2022,
      jsx: ts.JsxEmit.ReactJSX,
    },
  }).outputText;
  const module = { exports: {} as Record<string, unknown> };
  vm.runInNewContext(compiled, {
    module,
    exports: module.exports,
    require: (name: string) => {
      if (name in dependencies) return dependencies[name];
      if (name.startsWith("@/components/"))
        return new Proxy(
          {},
          { get: (_, key) => Object.assign(() => null, { part: key }) },
        );
      return webRequire(name);
    },
  });
  return module.exports;
}

/** page 를 한 번 연다. 넘긴 주소, 문서 폴더를 읽은 횟수, 그린 부품의 이름을 돌려준다. */
async function open(page: (typeof PAGES)[number], visitor: Visitor) {
  let reads = 0;
  const navigation = {
    redirect: (to: string) => {
      throw new Error(`redirect:${to}`);
    },
    notFound: () => {
      throw new Error("notFound");
    },
  };
  const access = await load("lib/dev-docs/access.ts", {
    "next/navigation": navigation,
    "@/auth": {
      auth: async () =>
        visitor.email ? { user: { email: visitor.email } } : null,
    },
    "@/lib/me": {
      readMe: async () => (visitor.role ? { role: visitor.role } : null),
    },
  });
  const read = async (value: unknown) => {
    reads += 1;
    return value;
  };
  const module = await load(page.file, {
    "next/navigation": navigation,
    "@/lib/dev-docs/access": access,
    "@/lib/page-head": { PAGE_HEADS: { devDocs: { title: "개발 문서" } } },
    "@/lib/dev-docs/catalog": {
      getCatalog: () => read({ groups: [], paths: new Set(["docs/prd.md"]) }),
    },
    "@/lib/dev-docs/read": {
      normalizeRepoPath: (path: string[]) => path.join("/"),
      readDoc: () => read({ path: "docs/prd.md", markdown: "문서 내용" }),
      readRoadmap: () => read("문서 내용"),
    },
    "@/lib/dev-docs/source": {
      sourceCommit: () => null,
      githubFileUrl: () => "https://example.com",
    },
  });
  const Page = module.default as (
    props: object,
  ) => Promise<{ type: { part?: string } }>;
  try {
    const element = await Page(page.props);
    return { to: null, reads, part: element.type.part };
  } catch (error) {
    return { to: (error as Error).message, reads, part: undefined };
  }
}

for (const page of PAGES) {
  test(`${page.file} 은 로그인하지 않았으면 문서를 읽지 않고 로그인 화면으로 넘긴다`, async () => {
    assert.deepEqual(await open(page, { email: null, role: null }), {
      to: "redirect:/signin",
      reads: 0,
      part: undefined,
    });
  });

  test(`${page.file} 은 관리자가 아니면 문서를 읽지 않고 대화로 넘긴다`, async () => {
    assert.deepEqual(
      await open(page, { email: "a@example.com", role: "MEMBER" }),
      { to: "redirect:/", reads: 0, part: undefined },
    );
  });

  test(`${page.file} 은 역할을 읽지 못했으면 문서를 읽지 않고 안내를 그린다`, async () => {
    assert.deepEqual(await open(page, { email: "a@example.com", role: null }), {
      to: null,
      reads: 0,
      part: "DevDocsUnknownRole",
    });
  });

  test(`${page.file} 은 관리자에게 문서를 읽어 그린다`, async () => {
    assert.deepEqual(
      await open(page, { email: "a@example.com", role: "ADMIN" }),
      { to: null, reads: 2, part: "DevDocsShell" },
    );
  });
}
