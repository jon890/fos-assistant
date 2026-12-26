#!/usr/bin/env node
// 화면을 바꾼 PR 에서 돌릴 브라우저 spec 을 고른다. ci.yml 의 changes job 이 의존 설치 없이 부르므로 Node 내장 모듈만 쓴다.
//
//   node scripts/ci/select/browser-select.ts    PR merge 커밋에서 돈다. 고른 결과를 GITHUB_OUTPUT 과 실행 요약에 쓴다
//
// 짝 목록을 따로 두지 않는다. 바뀐 파일과 spec 이 함께 쓰는 화면 문구, API 주소, data-* 이름으로 고른다.
// 함께 쓰는 것이 없으면 그 파일을 import 하는 쪽으로 올라가며 찾고, 끝까지 없으면 그 화면의 주소를 여는 spec 을 쓴다.
// 상한과 까닭은 docs/adr/ADR-20261202-ci-job-selection.md 의 "화면 PR 의 관련 브라우저 테스트" 가 갖는다.
import { execFileSync } from "node:child_process";
import { appendFileSync, realpathSync } from "node:fs";
import { posix } from "node:path";
import { pathToFileURL } from "node:url";
import { specSeconds } from "../../../web/test/browser/shard-files.ts";

/** 저장소 root 기준 경로와 내용. */
export type Files = ReadonlyMap<string, string>;
export type Selection = {
  /** 돌릴 spec. 관련이 큰 것부터다. */
  specs: string[];
  /** 관련 있지만 상한을 넘어 돌리지 않는 spec. */
  dropped: string[];
  /** 관련 spec 을 하나도 찾지 못한 화면 파일. */
  missed: string[];
  /** 고른 spec 의 예상 초. */
  seconds: number;
};

/** 고른 spec 의 예상 시간 합의 상한. 준비까지 더해 가장 긴 필수 검사인 백엔드 단위 검사(약 10분)와 비슷하게 끝나는 값이다. 실측은 예상보다 길 수 있다. */
export const LIMIT_SECONDS = 480;
/** 이보다 많은 spec 에 나오는 글은 어느 화면인지 알려 주지 못해 쓰지 않는다. */
const COMMON = 25;
/** import 하는 쪽으로 올라가는 최대 단계. */
const DEPTH = 6;
const TESTS = "web/test/browser/";
const SCREEN = /^web\/(?:src|packages)\//;
const CODE = /\.(?:tsx?|css)$/;
const UNIT_TEST = /\.test\.tsx?$/;
const IMPORT = /(?:\bfrom\s*|\bimport\s*\(?\s*)["']([^"']+)["']/g;
const NAMED_IMPORT =
  /import\s*(?:type\s*)?\{([^}]*)\}\s*from\s*["']\.\/([^"']+)["']/g;

function resolveImport(
  files: Files,
  from: string,
  target: string,
): string | undefined {
  const bases = target.startsWith("@/")
    ? [
        `web/src/${target.slice(2)}`,
        `web/packages/shared/src/${target.slice(2)}`,
      ]
    : target.startsWith(".")
      ? [posix.join(posix.dirname(from), target)]
      : ["admin", "shared"].flatMap((name) => {
          const at = target.indexOf(`/${name}`);
          return target.startsWith("@") && at > 0
            ? [`web/packages/${name}/src${target.slice(at + name.length + 1)}`]
            : [];
        });
  for (const base of bases)
    for (const end of ["", ".ts", ".tsx", "/index.ts", "/index.tsx"])
      if (files.has(base + end)) return base + end;
  return undefined;
}

/**
 * 팩 폴더는 커밋하지 않는 `generated/` 의 목록을 거쳐서만 화면에 들어간다.
 * 그 목록을 가져오는 파일을 옆 `packs/` 의 모든 파일을 가져오는 쪽으로 본다.
 */
function packsOf(files: Files, from: string, target: string): string[] {
  const path = target.startsWith("@/")
    ? `web/src/${target.slice(2)}`
    : posix.join(posix.dirname(from), target);
  const at = path.indexOf("/generated/");
  if (at < 0) return [];
  const packs = `${path.slice(0, at)}/packs/`;
  return [...files.keys()].filter((file) => file.startsWith(packs));
}

/** 글에서 화면을 알아볼 수 있는 조각을 뽑는다. 화면 문구, API 주소, data-* 이름, 붙임표로 이은 식별자다. */
export function clues(text: string): Set<string> {
  const found = new Set<string>();
  const code = text
    .replace(/^\s*(?:\/\/|\*|\/\*).*$/gm, "")
    .replace(/^import[\s\S]*?["'];?$/gm, "");
  const literal =
    /"([^"\n]*)"|'([^'\n]*)'|`([^`]*)`|>([^<>{}]*[가-힣][^<>{}]*)</g;
  for (const [, ...groups] of code.matchAll(literal)) {
    const value = groups.find((group) => group !== undefined) ?? "";
    for (const chunk of value.split(/\$\{[^}]*\}/)) {
      const piece = chunk.trim().replace(/\s+/g, " ");
      if (/[가-힣]/.test(piece) ? piece.length >= 3 : isIdentifier(piece))
        found.add(piece);
    }
  }
  for (const [name] of code.matchAll(/\bdata-[a-z-]+/g)) found.add(name);
  return found;
}

/** 스타일 클래스는 어느 화면에나 있어 뺀다. */
const STYLE =
  /^(?:absolute|animate|aria|bg|border|bottom|col|duration|ease|flex|focus|font|gap|grid|group|hover|inline|items|justify|leading|left|line|max|min|object|opacity|origin|outline|overflow|pointer|right|ring|rounded|row|select|self|shadow|shrink|size|space|sr|text|top|touch|tracking|transition|translate|underline|use|whitespace|z|[hmpw][btlrxy]?)-/;
/** HTTP 헤더 이름과 값은 화면과 상관없는 spec 에도 나온다. */
const HTTP =
  /^(?:accept|access-control|cache|content|cross-origin|if|keep|last|max|must|no|referrer|same|set|strict|transfer|user|www|x)-[a-z0-9-]+$/;
function isIdentifier(piece: string): boolean {
  return (
    piece.length >= 6 &&
    /^(?:\/api\/\S+|[a-z]+(?:-[a-z0-9]+)+)$/.test(piece) &&
    !STYLE.test(piece) &&
    !HTTP.test(piece)
  );
}

type Entry = { kind: string; url: string };
/** app 폴더의 파일이 맡는 주소. `[id]` 는 `*` 로 쓴다. */
export function entryOf(file: string): Entry | undefined {
  const match =
    /^web\/src\/app\/(.*\/)?(page|layout|template|loading|error|not-found|route)\.tsx?$/.exec(
      file,
    );
  if (!match) return undefined;
  const parts = (match[1] ?? "")
    .split("/")
    .filter((part) => part && !part.startsWith("("))
    .map((part) =>
      part.startsWith("[...") ? "**" : part.startsWith("[") ? "*" : part,
    );
  return { kind: match[2], url: `/${parts.join("/")}` };
}

const segments = (url: string) => url.split(/[?#]/)[0].split("/").slice(1);
/** 한쪽이라도 `*` 인 마디는 맞는 것으로 본다. prefix 면 앞부분만 맞아도 된다. */
function sameUrl(entry: string, opened: string, prefix: boolean): boolean {
  if (entry === "/" && prefix) return true;
  const left = segments(entry);
  const right = segments(opened);
  if (left.at(-1) === "**") {
    left.pop();
    prefix = true;
  }
  if (prefix ? right.length < left.length : right.length !== left.length)
    return false;
  return left.every(
    (part, at) => part === "*" || right[at].includes("*") || part === right[at],
  );
}

/** 보간식 `${...}` 의 안쪽을 비운다. 안에 공백, 따옴표, 다른 템플릿이 있어도 주소가 끊기지 않는다. */
function emptyHoles(text: string): string {
  let out = "";
  let at = 0;
  for (;;) {
    const start = text.indexOf("${", at);
    if (start < 0) return out + text.slice(at);
    let depth = 1;
    let end = start + 2;
    for (; end < text.length && depth > 0; end += 1) {
      if (text[end] === "{") depth += 1;
      else if (text[end] === "}") depth -= 1;
    }
    // 닫히지 않으면 보간식이 아니다. 그대로 둔다.
    if (depth > 0) return out + text.slice(at);
    out += `${text.slice(at, start)}\${}`;
    at = end;
  }
}

const urlsIn = (text: string, pattern: RegExp) =>
  [...emptyHoles(text).matchAll(pattern)].map((match) =>
    match[1].replace(/\$\{[^}]*\}/g, "*"),
  );

/** 끝에 붙인 조회 조건(`/steps${query}`, `/steps*`)은 주소가 아니다. */
const withoutQuery = (url: string) => url.replace(/([^/])\*$/, "$1");
/** 글에 나오는 API 주소. spec 이 가로채는 `**` 로 시작하는 주소도 읽는다. */
const apiUrls = (text: string) =>
  new Set(urlsIn(text, /["'`](?:\*\*)?(\/api\/[^"'`\s]*)/g).map(withoutQuery));

/** spec 의 글. 가져온 도우미는 이름을 쓴 함수의 본문만 붙인다. 도우미 파일을 통째로 붙이면 모든 spec 이 같아진다. */
function specTexts(files: Files): Map<string, string> {
  const texts = new Map<string, string>();
  for (const [file, text] of files) {
    if (!file.startsWith(TESTS) || !file.endsWith(".spec.ts")) continue;
    let whole = text;
    for (const [, names, source] of text.matchAll(NAMED_IMPORT)) {
      const helper = files.get(TESTS + source) ?? "";
      for (const name of names.split(",")) {
        const id = name.trim().split(/\s+/).at(0);
        if (!id || !/^\w+$/.test(id)) continue;
        const start = helper.search(
          new RegExp(`^export (?:async )?(?:function|const) ${id}\\b`, "m"),
        );
        if (start < 0) continue;
        const end = helper.indexOf("\n}", start);
        whole += `\n${helper.slice(start, end < 0 ? undefined : end)}`;
      }
    }
    texts.set(file, whole);
  }
  return texts;
}

/** Control Plane 의 바뀐 컨트롤러가 여는 경로. 마디의 변수는 `*` 다. */
export function controllerPaths(java: string): string[] {
  const mapping =
    /@(Request|Get|Post|Put|Patch|Delete)Mapping\b(?:\(([^)]*)\))?/g;
  let prefix = "";
  const paths: string[] = [];
  // 괄호 없는 `@GetMapping` 은 클래스의 경로 그대로다.
  for (const [, kind, body = ""] of java.matchAll(mapping)) {
    const values = [...body.matchAll(/"(\/[^"]*)"/g)].map((match) => match[1]);
    if (kind === "Request") prefix = values[0] ?? "";
    else
      paths.push(
        ...(values.length ? values : [""]).map((value) => prefix + value),
      );
  }
  return paths.map((path) => path.replace(/\{[^}]*\}/g, "*"));
}

/** 파일마다 그것을 import 하거나 그 API 주소를 부르는 파일. */
function importersOf(files: Files): Map<string, Set<string>> {
  const importers = new Map<string, Set<string>>();
  const link = (target: string, from: string) =>
    (
      importers.get(target) ?? importers.set(target, new Set()).get(target)!
    ).add(from);
  const apiRoutes: { file: string; url: string }[] = [];
  for (const file of files.keys()) {
    const entry = entryOf(file);
    if (entry?.kind === "route") apiRoutes.push({ file, url: entry.url });
  }
  for (const [file, text] of files) {
    for (const [, target] of text.matchAll(IMPORT)) {
      const resolved = resolveImport(files, file, target);
      if (resolved) link(resolved, file);
      for (const pack of resolved ? [] : packsOf(files, file, target))
        link(pack, file);
    }
  }
  // 화면은 API 라우트를 import 하지 않고 주소로 부른다. 주소를 부르는 파일을 import 하는 쪽처럼 본다.
  const calls = [...files].flatMap(([file, text]) =>
    SCREEN.test(file)
      ? urlsIn(text, /["'`](\/api\/[^"'`\s]*)/g).map((url) => ({
          file,
          url: withoutQuery(url),
        }))
      : [],
  );
  for (const route of apiRoutes) {
    const parts = route.url.split("/");
    // 주소를 조각으로 이어 만들면(`${base}/running`) 부르는 곳이 보이지 않는다. 앞부분을 부르는 파일로 넓힌다.
    // 정확히 맞는 주소는 늘 보고, 넓힐 때는 `/api/chat` 처럼 너무 짧은 주소까지 가지 않는다.
    const shortest = Math.min(4, parts.length);
    for (let length = parts.length; length >= shortest; length -= 1) {
      const url = parts.slice(0, length).join("/");
      const callers = calls.filter(
        (call) => call.file !== route.file && sameUrl(url, call.url, false),
      );
      for (const { file } of callers) link(route.file, file);
      if (callers.length > 0) break;
    }
  }
  return importers;
}

/** files 는 PR 을 합친 뒤의 화면과 spec, changed 는 바뀐 경로다. javas 는 바뀐 컨트롤러의 내용, before 는 바꾸기 전의 화면이다. */
export function selectSpecs(
  files: Files,
  changed: readonly string[],
  javas: readonly string[] = [],
  limit = LIMIT_SECONDS,
  before: Files = new Map(),
): Selection {
  const texts = specTexts(files);
  const importers = importersOf(files);
  const holders = new Map<string, string[]>();
  const specsWith = (clue: string) => {
    let found = holders.get(clue);
    if (!found) {
      found = [...texts]
        .filter(([, text]) => text.includes(clue))
        .map(([file]) => file);
      holders.set(clue, found);
    }
    return found;
  };
  const opened = new Map(
    [...texts].map(([file, text]) => [
      file,
      urlsIn(text, /\bgoto\(\s*["'`](\/[^"'`]*)/g),
    ]),
  );
  const intercepted = new Map(
    [...texts].map(([file, text]) => [file, [...apiUrls(text)]]),
  );
  /** 이 API 주소를 부르거나 가로채는 spec. */
  const specsCalling = (url: string) => {
    const key = `api ${url}`;
    let found = holders.get(key);
    if (!found) {
      found = [...intercepted]
        .filter(([, urls]) => urls.some((item) => sameUrl(url, item, false)))
        .map(([file]) => file);
      holders.set(key, found);
    }
    return found;
  };
  const scores = new Map<string, number>();
  const add = (spec: string, score: number) =>
    scores.set(spec, (scores.get(spec) ?? 0) + score);

  /** 이 파일과 관련된 spec 에 점수를 준다. 하나도 없으면 false 다. */
  const relate = (
    start: string,
    sources = files,
    users = importers,
  ): boolean => {
    let layer = [start];
    const seen = new Set(layer);
    const entries: Entry[] = [];
    let related = false;
    for (let depth = 0; depth < DEPTH && layer.length > 0; depth += 1) {
      let found = false;
      // API 라우트는 자기 글로 찾아도 멈추지 않고 부르는 화면까지 본다. 화면을 보여 주는 글이 거의 없다.
      let stop = false;
      for (const file of layer) {
        if (file.startsWith(TESTS)) {
          if (texts.has(file)) {
            add(file, 1);
            found = stop = true;
          }
          continue;
        }
        const entry = entryOf(file);
        if (entry) entries.push(entry);
        const text = sources.get(file) ?? "";
        const urls = entry?.kind === "route" ? [entry.url] : apiUrls(text);
        for (const specs of [
          ...[...clues(text)].map(specsWith),
          ...[...urls].map(specsCalling),
        ]) {
          if (specs.length === 0 || specs.length > COMMON) continue;
          found = true;
          if (entry?.kind !== "route") stop = true;
          // 드문 글일수록, 바뀐 파일에 가까울수록 크게 본다.
          for (const spec of specs)
            add(spec, 1 / specs.length / (depth + 1) / layer.length);
        }
      }
      related ||= found;
      if (stop) return true;
      const next = new Set<string>();
      for (const file of layer)
        for (const importer of users.get(file) ?? [])
          if (!seen.has(importer)) {
            seen.add(importer);
            next.add(importer);
          }
      layer = [...next];
    }
    if (related) return true;
    let found = false;
    for (const entry of entries)
      for (const [spec, urls] of opened) {
        if (entry.kind === "route") continue;
        const prefix = entry.kind !== "page";
        if (!urls.some((url) => sameUrl(entry.url, url, prefix))) continue;
        add(spec, 0.001);
        found = true;
      }
    return found;
  };

  const missed: string[] = [];
  const isScreen = (file: string) => SCREEN.test(file) && !UNIT_TEST.test(file);
  // 지운 화면 파일은 지우기 전의 화면에서 관련을 찾는다. 돌릴 spec 은 지금 것이다.
  const removed = changed.filter(
    (file) => isScreen(file) && !files.has(file) && before.has(file),
  );
  if (removed.length > 0) {
    const old = new Map(
      [...before].filter(([file]) => !file.startsWith(TESTS)),
    );
    const users = importersOf(old);
    for (const file of removed) {
      // 아무도 쓰지 않던 파일은 지워도 화면이 달라지지 않는다.
      // app 폴더와 src 바로 아래(manifest, instrumentation)는 Next.js 가 직접 읽는다.
      const used =
        users.has(file) || /^web\/src\/(?:app\/.+|[^/]+)$/.test(file);
      if (!relate(file, old, users) && used) missed.push(file);
    }
  }
  const edited: string[] = [];
  for (const file of changed) {
    if (!files.has(file)) continue;
    if (texts.has(file)) edited.push(file);
    else if (file.startsWith(TESTS)) relate(file);
    else if (isScreen(file) && !relate(file)) missed.push(file);
  }
  // API 라우트를 거치지 않고 Control Plane 을 직접 부르는 화면 파일도 본다.
  // 화면이 부르지 않는 경로의 컨트롤러는 화면 API 가 아니므로 못 고른 것으로 세지 않는다.
  for (const java of javas) {
    const paths = controllerPaths(java);
    const callers = [...files].filter(
      ([file, text]) =>
        isScreen(file) &&
        urlsIn(text, /["'`](\/(?:api\/v1|internal)\/[^"'`\s]*)/g).some((url) =>
          paths.some((path) =>
            sameUrl(path, withoutQuery(url).replace(/\{[^}]*\}/g, "*"), false),
          ),
        ),
    );
    // 부르는 화면이 여럿이면 하나라도 고르면 된다. 하나도 못 고르면 그 화면들을 낸다.
    const related = callers.filter(([file]) => relate(file));
    if (related.length === 0)
      for (const [file] of callers)
        if (!missed.includes(file)) missed.push(file);
  }

  const ranked = [...scores]
    .filter(([spec]) => !edited.includes(spec))
    .sort(
      ([leftSpec, left], [rightSpec, right]) =>
        right - left || leftSpec.localeCompare(rightSpec),
    )
    .map(([spec]) => spec);
  const specs: string[] = [];
  const dropped: string[] = [];
  let seconds = 0;
  for (const spec of [...edited, ...ranked]) {
    const cost = specSeconds(posix.basename(spec), files.get(spec) ?? "");
    // PR 이 고친 spec 도 상한 안에서만 돈다. 가장 관련 있는 하나는 상한보다 길어도 돌린다.
    if (specs.length > 0 && seconds + cost > limit) dropped.push(spec);
    else {
      specs.push(spec);
      seconds += cost;
    }
  }
  return { specs, dropped, missed, seconds: Math.round(seconds) };
}

/** 커밋 하나의 화면과 브라우저 테스트 파일을 한 번에 읽는다. */
export function readFiles(rev: string, cwd = process.cwd()): Files {
  const options = { cwd, maxBuffer: 1024 * 1024 * 1024 };
  const names = execFileSync(
    "git",
    [
      "ls-tree",
      "-r",
      "-z",
      "--name-only",
      rev,
      "--",
      "web/src",
      "web/packages",
      TESTS,
    ],
    { ...options, encoding: "utf8" },
  )
    .split("\0")
    .filter((name) => CODE.test(name) && !UNIT_TEST.test(name));
  const files = new Map<string, string>();
  if (names.length === 0) return files;
  const output = execFileSync("git", ["cat-file", "--batch"], {
    ...options,
    input: names.map((name) => `${rev}:${name}\n`).join(""),
  });
  let at = 0;
  for (const name of names) {
    const end = output.indexOf(10, at);
    const size = Number(output.subarray(at, end).toString().split(" ")[2]);
    files.set(name, output.subarray(end + 1, end + 1 + size).toString());
    at = end + size + 2;
  }
  return files;
}

/** 화면 코드도 spec 도 아닌 web 파일(설정, 생성 스크립트, 브라우저 테스트 실행기). 관련 spec 을 고를 수 없어 전체 검사를 권한다. */
function isSetup(file: string): boolean {
  if (!file.startsWith("web/") || file.endsWith(".md")) return false;
  if (UNIT_TEST.test(file) || file.endsWith(".spec.ts")) return false;
  if (file.startsWith("web/test/")) return file.startsWith(TESTS);
  return !(SCREEN.test(file) && CODE.test(file));
}
/** 셸 인자와 job 출력으로 넘기므로 정해진 글자만 받는다. */
const SPEC_NAME = /^web\/test\/browser\/[\w./-]+\.spec\.ts$/;
const FULL = "PR 에 「검사:전체」 라벨을 붙이면 모든 브라우저 테스트를 돌린다.";

/** 실행 요약에 쓰는 글이다. */
export function report(
  { specs, dropped, missed, seconds }: Selection,
  unselectable: readonly string[] = [],
): string {
  const list = (title: string, files: readonly string[]) =>
    files.length === 0
      ? []
      : [title, "", ...files.map((file) => `- \`${file}\``), ""];
  return [
    "## 관련 브라우저 테스트",
    "",
    ...list(`돌리는 spec ${specs.length}개, 예상 ${seconds}초.`, specs),
    ...list(
      `상한 ${LIMIT_SECONDS}초를 넘어 돌리지 않는 관련 spec ${dropped.length}개. ${FULL}`,
      dropped,
    ),
    ...list(
      `관련 spec 을 찾지 못한 화면 파일. 이 검사는 실패한다. ${FULL}`,
      missed,
    ),
    ...list(
      `관련 spec 을 고를 수 없는 변경(웹 설정, 생성 스크립트, 테스트 실행기). ${FULL}`,
      unselectable,
    ),
  ].join("\n");
}

function main(): void {
  const git = (...args: string[]) =>
    execFileSync("git", args, {
      encoding: "utf8",
      maxBuffer: 64 * 1024 * 1024,
    });
  // changes job 은 PR merge 커밋을 받는다. 첫 부모가 base 다. ci-paths.mjs 가 부모 수를 먼저 확인한다.
  const changed = git(
    "diff",
    "--name-only",
    "--no-renames",
    "-z",
    "HEAD^1",
    "HEAD",
  )
    .split("\0")
    .filter(Boolean);
  const files = readFiles("HEAD");
  // 경로를 바꾸거나 컨트롤러를 지웠으면 옛 경로를 부르는 화면도 본다.
  const javas = changed
    .filter((file) => file.endsWith("Controller.java"))
    .flatMap((file) =>
      ["HEAD^1", "HEAD"]
        .filter((rev) => git("ls-tree", "--name-only", rev, "--", file) !== "")
        .map((rev) => git("show", `${rev}:${file}`)),
    );
  const selection = selectSpecs(
    files,
    changed,
    javas,
    LIMIT_SECONDS,
    readFiles("HEAD^1"),
  );
  const odd = selection.specs.filter((spec) => !SPEC_NAME.test(spec));
  if (odd.length > 0)
    throw new Error(`spec 이름이 잘못됐다: ${odd.join(", ")}`);
  const unselectable = changed.filter(isSetup);
  const { specs, dropped, missed } = selection;
  const lines = [
    `run=${specs.length > 0 || missed.length > 0}`,
    // Playwright 는 인자를 전체 경로에 맞는 정규식으로 읽는다. 앞의 `/` 가 이름 끝만 같은 다른 spec 을 막는다.
    `specs=${specs.map((spec) => spec.replace(/^web/, "").replaceAll(".", "\\.")).join(" ")}`,
    `missed=${missed.map((file) => encodeURI(file)).join(" ")}`,
  ];
  if (process.env.GITHUB_OUTPUT)
    appendFileSync(process.env.GITHUB_OUTPUT, `${lines.join("\n")}\n`);
  const summary = report(selection, unselectable);
  if (specs.length + missed.length + unselectable.length > 0) {
    if (process.env.GITHUB_STEP_SUMMARY)
      appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${summary}\n`);
    console.log(summary);
  }
  if (dropped.length > 0)
    console.log(
      `::warning title=관련 브라우저 테스트::관련 spec ${specs.length + dropped.length}개 가운데 ${specs.length}개만 돌린다. ${FULL}`,
    );
  if (unselectable.length > 0)
    console.log(
      `::warning title=관련 브라우저 테스트::웹 설정이나 테스트 실행기 ${unselectable.length}개는 관련 spec 을 고를 수 없다. ${FULL}`,
    );
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  main();
