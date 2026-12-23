import { spawnSync } from "node:child_process";
import {
  existsSync,
  lstatSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  renameSync,
  rmdirSync,
  unlinkSync,
  writeFileSync,
} from "node:fs";
import { basename, dirname, join } from "node:path";
import { publicDenylistPath } from "../checks/check-public-safe.ts";

const siteName = /^[a-z0-9][a-z0-9-]{0,63}$/;
const referenceName = /^[a-z0-9][a-z0-9-]*\.md$/;
const privateAddress =
  /\b(?:localhost|[\w-]+\.(?:internal|local|lan|private|corp))\b|\b(?:10\.\d{1,3}|127\.\d{1,3}|192\.168|169\.254|172\.(?:1[6-9]|2\d|3[01]))(?:\.\d{1,3}){2}\b|\[(?:::1|f[cd][\da-f]{2}:[\da-f:]+|fe80:[\da-f:]+)\]/i;
const account =
  /\b(?:ssh|scp|sftp)\s+[^\s]*@|\b[a-z][a-z\d+.-]*:\/\/[^\s/@]+@|\b(?:user(?:name)?|account|login[_ -]?id)\s*[:=]\s*["']?[\w.@-]+|(?:계정|로그인\s*ID)\s*[:=]\s*["']?[\w.@-]+/i;
const email = /[\w.%+-]+@[\w-]+(?:\.[\w-]+)+/;
const phone =
  /(?<!\d)(?:\+82[- .]?(?:\(0\))?[- .]?|0)(?:1[016789]|2|[3-6]\d|70)[- .]?\d{3,4}[- .]?\d{4}(?!\d)|(?<!\d)\+\d{1,3}[- .](?:\(?\d{1,4}\)?[- .]){1,3}\d{3,4}(?!\d)/;
const secret =
  /-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----|\bBearer\s+[\w.+/=-]+|\b(?:github_pat_|gh[pousr]_|sk[-_](?:live_|test_|proj-)?|xox[baprs]-|AIza|AKIA|ASIA)[\w-]{12,}|\beyJ[\w-]+\.[\w-]+\.[\w-]+|\b(?:[\w-]*(?:token|secret|password|passwd|api[_-]?key))\s*[:=]\s*["'`]?[^\s"'`<>]+/i;

function denylistOptions(env: NodeJS.ProcessEnv): string[] {
  // 목록이 없으면 값 검사가 빠진 채 공개 사본을 쓰게 되므로 멈춘다.
  try {
    return readFileSync(publicDenylistPath(env), "utf8")
      .split(/\r?\n/)
      .filter((line) => line.trim() && !line.startsWith("#"))
      .flatMap((pattern) => ["-e", pattern]);
  } catch {
    throw new Error(
      "공개 정보 검사 목록을 읽을 수 없다. PUBLIC_REPO_DENYLIST 를 확인한다.",
    );
  }
}

function sensitiveKind(
  text: string,
  env: NodeJS.ProcessEnv,
  denylist: string[],
) {
  const host = URL.parse(env.FOS_PLAYBOOK_BASE_URL ?? "")?.hostname;
  const token = env.FOS_PLAYBOOK_TOKEN?.trim();
  if ((host && text.toLowerCase().includes(host)) || privateAddress.test(text))
    return "운영 주소";
  if (account.test(text)) return "계정";
  if (email.test(text)) return "메일";
  if (phone.test(text)) return "전화번호";
  if ((token && text.includes(token)) || secret.test(text))
    return "토큰 또는 비밀값";
  if (denylist.length) {
    const { status } = spawnSync("grep", ["-E", ...denylist], {
      input: text,
      stdio: ["pipe", "ignore", "ignore"],
    });
    if (status === 0) return "비공개 운영 정보";
    if (status !== 1) throw new Error("공개 정보 검사를 실행할 수 없다.");
  }
}

function readCopies(root: string) {
  const copies = new Map<string, Buffer>();
  const unexpected = new Error(
    "이력 사본 폴더에 예상한 형식의 일반 파일과 폴더만 둘 수 있다.",
  );
  const rootStat = lstatSync(root, { throwIfNoEntry: false });
  if (!rootStat) return copies;
  if (!rootStat.isDirectory()) throw unexpected;
  for (const site of readdirSync(root, { withFileTypes: true })) {
    if (!site.isDirectory() || !siteName.test(site.name)) throw unexpected;
    const siteDir = join(root, site.name);
    for (const entry of readdirSync(siteDir, { withFileTypes: true })) {
      if (entry.isFile() && entry.name === "PLAYBOOK.md") {
        copies.set(
          `${site.name}/${entry.name}`,
          readFileSync(join(siteDir, entry.name)),
        );
      } else if (entry.isDirectory() && entry.name === "references") {
        const references = join(siteDir, entry.name);
        for (const ref of readdirSync(references, { withFileTypes: true })) {
          if (!ref.isFile() || !referenceName.test(ref.name)) throw unexpected;
          copies.set(
            `${site.name}/references/${ref.name}`,
            readFileSync(join(references, ref.name)),
          );
        }
      } else throw unexpected;
    }
  }
  return copies;
}

function writeCopy(file: string, content: string) {
  const parent = dirname(file);
  mkdirSync(parent, { recursive: true });
  const stage = mkdtempSync(join(parent, ".copy-"));
  const stagedFile = join(stage, "file");
  try {
    writeFileSync(stagedFile, content);
    renameSync(stagedFile, file);
  } finally {
    if (existsSync(stagedFile)) unlinkSync(stagedFile);
    rmdirSync(stage);
  }
}

export function syncPlaybookHistory(
  root: string,
  contents: Map<string, string>,
  check: boolean,
  env: NodeJS.ProcessEnv,
) {
  const denylist = denylistOptions(env);
  const copies = readCopies(root);
  const paths = [...new Set([...contents.keys(), ...copies.keys()])].sort();
  const differences = [];
  for (const path of paths) {
    const content = contents.get(path);
    const copy = copies.get(path);
    const sensitivePath = sensitiveKind(path, env, denylist);
    if (sensitivePath)
      throw new Error(`이력 사본 파일 이름 검사 실패 (${sensitivePath})`);
    if (content !== undefined) {
      const kind = sensitiveKind(content, env, denylist);
      if (kind) throw new Error(`${path} (${kind})`);
    }
    if (content === undefined)
      differences.push({ path, kind: "삭제", content });
    else if (!copy) differences.push({ path, kind: "추가", content });
    else if (!copy.equals(Buffer.from(content)))
      differences.push({ path, kind: "수정", content });
  }
  if (!differences.length) return "이력 사본과 DB 원문이 같다.";
  const summary = differences
    .map(({ path, kind }) => `${kind} ${path}`)
    .join("\n");
  if (check) throw new Error(summary);

  for (const { path, content } of differences) {
    if (content !== undefined) writeCopy(join(root, path), content);
  }
  for (const { path, content } of differences) {
    if (content !== undefined) continue;
    const file = join(root, path);
    unlinkSync(file);
    for (
      let parent = dirname(file);
      parent !== root && readdirSync(parent).length === 0;
      parent = dirname(parent)
    ) {
      rmdirSync(parent);
    }
  }
  return summary;
}

export async function withHistoryExportLock<T>(
  root: string,
  action: () => Promise<T>,
) {
  const lock = join(dirname(root), `.${basename(root)}.lock`);
  try {
    mkdirSync(lock);
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "EEXIST")
      throw new Error(
        `다른 내보내기가 잠금을 쓰고 있다. 실행 중인 명령이 없으면 저장소 루트의 ${basename(lock)} 폴더를 지운다.`,
      );
    throw error;
  }
  try {
    return await action();
  } finally {
    rmdirSync(lock);
  }
}
