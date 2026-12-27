#!/usr/bin/env node
// 저장소의 평가 묶음 파일이 배포 때 평가 DB 로 들어갈 수 있는 모양인지 본다.
// 까닭은 docs/features/admin/admin-eval-service/design.md 의 「개발 PR 의 문항이 들어가는 길」 이 갖는다.
//
//   node scripts/eval/definitions.ts --check [기준 커밋]   기준이 없으면 origin/main 이다
//
// 서버는 rev 로만 새 글을 알아본다. 글을 고치고 rev 를 올리지 않으면 배포해도 옛 글로 돌므로 여기서 막는다.
// 기준 커밋에 이 스크립트가 없으면 rev 를 견주지 않고 모양만 본다. 이 검사가 생기기 전에 머지된 문항은 rev 를 올릴 수 없었다.
// 기준과의 공통 조상 뒤에 바뀐 것만 본다. 뒤처진 브랜치가 고치지 않은 문항으로 실패하지 않는다.
// 칸마다의 형식(판정, 차례 동작)은 서버와 같은 코드를 쓰는 EvalBundlesTest 가 본다.
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync, readFileSync, readdirSync, realpathSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const ROOT = fileURLToPath(new URL("../..", import.meta.url));
export const BUNDLE_DIR = "backend/quality/src/main/resources/quality/bundles";
const SELF = "scripts/eval/definitions.ts";
/** 실패 뒤에 붙인다. main 에서 실패했을 때도 같은 방법으로 풀린다. */
export const HOW_TO_FIX = `고치는 법: ${BUNDLE_DIR}/ 의 위 묶음과 문항마다 "rev" 를 적힌 값으로 올린다. 사라진 문항은 되살린다.
main 에서 실패했으면 그렇게 고친 PR 하나를 머지하면 풀린다. 글은 되돌리지 않아도 된다.`;

type Json = Record<string, unknown>;
type Definition = { rev: number; hash: string };
/** 묶음 하나다. order 는 문항이 도는 순서다. */
export type Bundle = {
  bundle: Definition;
  questions: Map<string, Definition>;
  order: string[];
};
/** 묶음 파일의 이름과 글이다. */
export type Files = Map<string, string>;

/** 칸을 이름순으로 두고 빈칸을 없앤 글이다. 서버의 DefinitionBody 와 같은 글을 낸다. */
export function canonical(value: unknown): string {
  if (Array.isArray(value)) return `[${value.map(canonical).join(",")}]`;
  if (value !== null && typeof value === "object")
    return `{${Object.entries(value)
      .sort(([a], [b]) => (a < b ? -1 : 1))
      .map(([key, child]) => `${JSON.stringify(key)}:${canonical(child)}`)
      .join(",")}}`;
  return JSON.stringify(value);
}

export function hashOf(body: unknown): string {
  return createHash("sha256").update(canonical(body)).digest("hex");
}

function definition(where: string, source: Json): Definition {
  const { rev = 1, ...body } = source;
  if (!Number.isInteger(rev) || (rev as number) < 1)
    throw new Error(`${where}: rev 는 1 이상의 정수다`);
  for (const flag of ["local", "resting"])
    if (flag in body && typeof body[flag] !== "boolean")
      throw new Error(`${where}: ${flag} 는 참 거짓이다`);
  return { rev: rev as number, hash: hashOf(body) };
}

export function readBundle(file: string, text: string): Bundle {
  const {
    questions: list,
    localScenarios: _local,
    ...bundle
  } = JSON.parse(text) as Json;
  if (`${bundle.id}.json` !== file)
    throw new Error(`${file}: id 가 파일 이름과 다르다`);
  if (!Array.isArray(list) || list.length === 0)
    throw new Error(`${file}: 문항이 없다`);
  const questions = new Map<string, Definition>();
  for (const question of list as Json[]) {
    const id = question.id;
    if (typeof id !== "string" || id === "" || questions.has(id))
      throw new Error(`${file}: 문항 id 가 없거나 겹친다: ${String(id)}`);
    questions.set(id, definition(`${file} ${id}`, question));
  }
  return {
    bundle: definition(file, bundle),
    questions,
    order: [...questions.keys()],
  };
}

const same = (a?: Definition, b?: Definition) =>
  a?.rev === b?.rev && a?.hash === b?.hash;

/**
 * 찾은 문제다.
 *
 * @param base 합칠 곳의 지금 파일
 * @param ancestor 공통 조상의 파일. 여기서 바뀌지 않은 것은 이 변경이 고친 것이 아니다
 * @param head 검사할 파일
 */
export function problems(base: Files, ancestor: Files, head: Files): string[] {
  const errors: string[] = [];
  const read = new Map<string, Bundle>();
  for (const [file, text] of head)
    try {
      read.set(file, readBundle(file, text));
    } catch (error) {
      errors.push((error as Error).message);
    }
  for (const [file, text] of base) {
    const before = readBundle(file, text);
    const origin = ancestor.has(file)
      ? readBundle(file, ancestor.get(file)!)
      : undefined;
    const now = read.get(file);
    if (!now) {
      if (origin && !head.has(file))
        errors.push(
          `${file}: 묶음이 사라졌다. 지우지 말고 "resting": true 를 적고 rev 를 올린다`,
        );
      continue;
    }
    const compare = (where: string, was: Definition, is: Definition) => {
      if (is.hash === was.hash ? is.rev < was.rev : is.rev <= was.rev)
        errors.push(
          `${where}: 글을 고치거나 되돌렸으면 rev 를 ${was.rev + 1} 이상으로 올린다(지금 ${is.rev})`,
        );
    };
    if (!same(now.bundle, origin?.bundle))
      compare(`${file} 묶음`, before.bundle, now.bundle);
    for (const [id, was] of before.questions) {
      const is = now.questions.get(id);
      if (!is) {
        if (origin?.questions.has(id))
          errors.push(
            `${file} ${id}: 문항이 사라졌다. 지우지 말고 "resting": true 를 적고 rev 를 올린다`,
          );
      } else if (!same(is, origin?.questions.get(id)))
        compare(`${file} ${id}`, was, is);
    }
    // 새 글이 하나도 없으면 서버가 순서를 다시 매기지 않는다
    const kept = (order: string[], other: Bundle) =>
      order.filter((id) => other.questions.has(id)).join("\n");
    if (
      origin &&
      kept(now.order, origin) !== kept(origin.order, now) &&
      now.bundle.rev <= before.bundle.rev
    )
      errors.push(
        `${file}: 문항의 순서를 바꿨으면 묶음의 rev 를 ${before.bundle.rev + 1} 이상으로 올린다`,
      );
  }
  return errors;
}

const git = (root: string, ...args: string[]) =>
  execFileSync("git", args, {
    cwd: root,
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  });

function filesAt(root: string, revision: string): Files {
  const names = git(
    root,
    "ls-tree",
    "--name-only",
    revision,
    "--",
    `${BUNDLE_DIR}/`,
  )
    .split("\n")
    .filter((name) => name.endsWith(".json"));
  return new Map(
    names.map((name) => [
      name.slice(BUNDLE_DIR.length + 1),
      git(root, "show", `${revision}:${name}`),
    ]),
  );
}

function worktreeFiles(root: string): Files {
  const dir = join(root, BUNDLE_DIR);
  const names = existsSync(dir) ? readdirSync(dir).sort() : [];
  return new Map(
    names
      .filter((name) => name.endsWith(".json"))
      .map((name) => [name, readFileSync(join(dir, name), "utf8")]),
  );
}

/** 기준 커밋이 rev 를 검사하던 때의 것인가. */
function checkedAt(root: string, revision: string): boolean {
  return git(root, "ls-tree", "--name-only", revision, "--", SELF) !== "";
}

export function check(base: string, root = ROOT): string[] {
  if (!checkedAt(root, base))
    return problems(new Map(), new Map(), worktreeFiles(root));
  const ancestor = git(root, "merge-base", base, "HEAD").trim();
  return problems(
    filesAt(root, base),
    filesAt(root, ancestor),
    worktreeFiles(root),
  );
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
) {
  const [mode, base] = process.argv.slice(2);
  if (mode !== "--check") {
    console.error(
      "사용법: node scripts/eval/definitions.ts --check [기준 커밋]",
    );
    process.exit(2);
  }
  const errors = check(base || "origin/main");
  for (const error of errors) console.error(error);
  if (errors.length > 0) {
    console.error(HOW_TO_FIX);
    process.exit(1);
  }
  console.log("평가 문항 검사 통과");
}
