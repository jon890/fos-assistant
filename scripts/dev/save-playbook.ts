#!/usr/bin/env node
// 보드에서 검토할 요청의 해시를 먼저 낸다. 승인 여부는 코디네이터가 확인한다.
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { parseArgs } from "node:util";

const usage = `node scripts/dev/save-playbook.ts --show --site <사이트 key>
node scripts/dev/save-playbook.ts --proposals --site <사이트 key>
node scripts/dev/save-playbook.ts --create --site <사이트 key> --dir <원문 폴더>
node scripts/dev/save-playbook.ts --site <사이트 key> --path <파일 상대 경로> --file <원문> --revision <파일 버전>
node scripts/dev/save-playbook.ts --proposal <새 사이트 제안 번호> --dir <원문 폴더> --revision <제안 버전>
조회는 관리자 API에서 읽어 JSON으로 출력한다. 쓰기는 기본으로 전송 없이 해시만 출력한다. 보드 승인 뒤 --apply <승인한 해시>를 붙인다.
전송에 필요한 환경 변수는 FOS_PLAYBOOK_BASE_URL(Control Plane 주소), FOS_PLAYBOOK_TOKEN(관리자 토큰)이다.`;

const files = [
  "PLAYBOOK.md",
  "references/access.md",
  "references/flow.md",
  "references/blocks.md",
  "references/handoff.md",
];
const api = "/api/v1/admin/task-knowledge";

function markdown(file: string) {
  let text: string;
  try {
    text = new TextDecoder("utf-8", { fatal: true }).decode(readFileSync(file));
  } catch {
    throw new Error("UTF-8 원문을 읽을 수 없다.");
  }
  if (!text.trim() || text.length > 65536)
    throw new Error("파일이 비었거나 글자 수 한도를 넘었다.");
  return text;
}

function options(args: string[]) {
  try {
    return parseArgs({
      args,
      options: {
        site: { type: "string" },
        show: { type: "boolean" },
        proposals: { type: "boolean" },
        create: { type: "boolean" },
        path: { type: "string" },
        file: { type: "string" },
        revision: { type: "string" },
        proposal: { type: "string" },
        dir: { type: "string" },
        apply: { type: "string" },
        help: { type: "boolean" },
      },
    }).values;
  } catch {
    throw new Error(usage);
  }
}

function validSite(site?: string): site is string {
  return !!site && /^[a-z0-9][a-z0-9-]{0,63}$/.test(site);
}

function readFiles(dir: string) {
  return Object.fromEntries(
    files.map((name) => [name, markdown(join(dir, name))]),
  );
}

function filePath(site: string, path: string) {
  return `${api}/playbooks/${site}?${new URLSearchParams({ path })}`;
}

function request(values: ReturnType<typeof options>) {
  const { site, path, file, proposal, dir, revision } = values;
  if (values.create) {
    if (
      !validSite(site) ||
      site === "browser" ||
      !dir ||
      path !== undefined ||
      file !== undefined ||
      proposal !== undefined ||
      revision !== undefined
    )
      throw new Error(usage);
    return {
      method: "POST",
      path: `${api}/playbooks/${site}`,
      body: { files: readFiles(dir) },
    };
  }
  if (
    !revision ||
    !/^[1-9]\d*$/.test(revision) ||
    Number(revision) > 2147483647
  )
    throw new Error(usage);
  if (proposal !== undefined || dir !== undefined) {
    if (
      !proposal ||
      !/^[1-9]\d*$/.test(proposal) ||
      !dir ||
      site !== undefined ||
      path !== undefined ||
      file !== undefined
    )
      throw new Error(usage);
    return {
      method: "POST",
      path: `${api}/proposals/${proposal}/accept`,
      body: {
        expectedProposalRevision: Number(revision),
        files: readFiles(dir),
      },
    };
  }
  if (
    !validSite(site) ||
    !path ||
    !files.includes(path) ||
    !file ||
    (site === "browser" && path !== "PLAYBOOK.md")
  )
    throw new Error(usage);
  return {
    method: "PATCH",
    path: filePath(site, path),
    body: { expectedRevision: Number(revision), content: markdown(file) },
  };
}

async function callAdmin(
  change: { method: string; path: string; body?: unknown },
  env: NodeJS.ProcessEnv,
  send: typeof fetch,
) {
  const base = URL.parse(env.FOS_PLAYBOOK_BASE_URL ?? "");
  const token = env.FOS_PLAYBOOK_TOKEN?.trim();
  if (
    !base ||
    !["https:", "http:"].includes(base.protocol) ||
    base.username ||
    base.password ||
    base.search ||
    base.hash ||
    !token
  )
    throw new Error("Control Plane 주소와 관리자 인증 설정을 확인한다.");

  let response: Response;
  try {
    response = await send(base.href.replace(/\/+$/, "") + change.path, {
      method: change.method,
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify(change.body),
      signal: AbortSignal.timeout(30000),
      redirect: "error",
    });
  } catch {
    throw new Error(
      "응답을 받지 못했다. 다시 보내기 전에 관리자 화면에서 반영 여부를 확인한다.",
    );
  }
  if (response.status === 409)
    throw new Error(
      "등록 또는 버전 충돌(409). 최신 파일과 제안을 다시 확인한다.",
    );
  if (response.status !== (change.method === "POST" ? 204 : 200))
    throw new Error(`관리자 API 응답을 확인한다(HTTP ${response.status}).`);
  return response;
}

async function readCurrent(
  values: ReturnType<typeof options>,
  env: NodeJS.ProcessEnv,
  send: typeof fetch,
) {
  const { site, proposals } = values;
  if (!validSite(site) || Object.keys(values).length !== 2)
    throw new Error(usage);
  async function get(path: string) {
    const response = await callAdmin({ method: "GET", path }, env, send);
    return response.json().catch(() => null);
  }
  const invalid = new Error("조회 결과의 사이트, 경로와 버전을 확인한다.");
  if (proposals) {
    const entries = await get(
      `${api}/proposals?${new URLSearchParams({ site })}`,
    );
    if (
      !Array.isArray(entries) ||
      entries.some(
        (entry) =>
          entry?.site !== site ||
          !Number.isSafeInteger(entry.id) ||
          !Number.isSafeInteger(entry.revision) ||
          typeof entry.content !== "string",
      )
    )
      throw invalid;
    return JSON.stringify(
      entries.map(
        ({ id, revision, site, kind, filePath, section, content }) => ({
          id,
          revision,
          site,
          kind,
          filePath,
          section,
          content,
        }),
      ),
      null,
      2,
    );
  }
  const current = [];
  for (const path of site === "browser" ? ["PLAYBOOK.md"] : files) {
    const entry = await get(filePath(site, path));
    if (
      entry?.path !== path ||
      !Number.isSafeInteger(entry.revision) ||
      entry.revision < 1 ||
      typeof entry.content !== "string"
    )
      throw invalid;
    current.push({ path, revision: entry.revision, content: entry.content });
  }
  return JSON.stringify({ site, files: current }, null, 2);
}

export async function savePlaybook(
  args: string[],
  env: NodeJS.ProcessEnv = process.env,
  send: typeof fetch = fetch,
) {
  const values = options(args);
  if (values.help) return usage;
  if (values.show || values.proposals) return readCurrent(values, env, send);
  const change = request(values);
  const digest = createHash("sha256")
    .update(JSON.stringify(change))
    .digest("hex");
  if (values.apply === undefined) return digest;
  if (values.apply !== digest)
    throw new Error("승인한 요청과 다르다. 대상, 버전과 원문을 다시 확인한다.");

  const response = await callAdmin(change, env, send);
  if (change.method === "PATCH") {
    const saved = await response.json().catch(() => null);
    if (
      saved?.path !== values.path ||
      saved.content !== change.body.content ||
      saved.revision !== Number(values.revision) + 1
    )
      throw new Error(
        "저장 결과가 요청과 다르다. 관리자 화면에서 반영 여부를 확인한다.",
      );
  }
  return "공용 파일을 저장했다. 관리자 화면에서 버전과 원문을 확인한다.";
}

if (import.meta.main) {
  savePlaybook(process.argv.slice(2)).then(console.log, (error: Error) => {
    console.error(error.message);
    process.exitCode = 1;
  });
}
