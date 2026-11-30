import manifest from "../assistant.json";
import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { randomUUID } from "node:crypto";
import { rm } from "node:fs/promises";
import { z } from "zod";
import { PROXY_ENVIRONMENT_KEYS } from "./cdp.ts";
import {
  ATTACHMENT_DIR_ENV,
  checkPhotoFiles,
  draftShape,
  type DraftInput,
  validateDraft,
} from "./draft.ts";
import { categoryProblem, listCategories } from "./categories.ts";
import { listDrafts, readDraft } from "./drafts.ts";
import { DRAFT_ID_PATTERN } from "./editor/drafts.ts";
import type { OverwriteInput } from "./editor/overwrite.ts";
import { errorClass, guard, logToolDiagnostic, ToolError } from "./errors.ts";
import {
  acquireLock,
  createState,
  finishStale,
  inputFile,
  JOB_ID_PATTERN,
  jobAlive,
  openJobDir,
  publicState,
  readState,
  releaseLock,
  stateFile,
  writeInput,
} from "./jobs.ts";
import { spawnWorker, workerEnvironment } from "./worker-spawn.ts";
import { cardWouldMask } from "./card-mask.ts";
import {
  CHANGES_MAX,
  overwriteContentShape,
  validateOverwrite,
} from "./overwrite-draft.ts";
import { renderDraft, renderShape, type RenderInput } from "./render.ts";
import { readConnection, sessionStatus, type Env } from "./session.ts";
import { runWorker } from "./worker.ts";
import { connectSnapshotServer } from "./content-snapshot.ts";

const MINIMUM_BUN_VERSION = [1, 3, 14] as const;

/** 프록시가 상속된 Bun 은 시작할 때 연결 대상을 캐시하므로 깨끗한 자식으로 다시 시작한다. */
function hasProxyEnvironment(env: Env) {
  return PROXY_ENVIRONMENT_KEYS.some((key) => Boolean(env[key]));
}

function proxyFreeEnvironment(env: Env): Env {
  const cleaned = { ...env };
  for (const key of PROXY_ENVIRONMENT_KEYS) delete cleaned[key];
  return cleaned;
}

/** 최소 Bun 1.3.14 release 이상인지 SemVer 숫자로 비교한다. */
export function isSupportedBunVersion(version: string) {
  const match =
    /^(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$/.exec(
      version,
    );
  if (!match) return false;
  const parts = [Number(match[1]), Number(match[2]), Number(match[3])];
  for (const [index, minimum] of MINIMUM_BUN_VERSION.entries()) {
    if (parts[index] !== minimum) return parts[index]! > minimum;
  }
  return match[4] === undefined;
}

export type ServerDeps = {
  /** 작업 프로세스로 다시 실행할 묶음 파일. 기본값은 지금 실행 중인 파일이다. */
  workerEntry: string;
  /** 작업 프로세스가 시작을 알리기를 기다리는 시간. */
  startWaitMs: number;
  /** `save_draft` 와 `overwrite_draft` 가 작업을 띄우기 전에 브라우저와 로그인을 확인하는 함수. */
  checkSession: typeof sessionStatus;
};

const DEFAULT_SERVER_DEPS: ServerDeps = {
  workerEntry: process.argv[1] ?? "",
  startWaitMs: 5_000,
  checkSession: sessionStatus,
};

/**
 * 브라우저와 로그인을 확인한 뒤 잠금을 잡고 입력 파일을 써서 분리된 작업 프로세스를 띄운다.
 * 작업 프로세스는 새 세션으로 떠서 대시보드가 이 서버의 프로세스 묶음을 정리해도 남는다.
 * 띄우기 전에 실패하면 잠금과 작업 파일을 지운다.
 */
async function startJob(
  env: Env,
  input: Record<string, unknown>,
  deps: ServerDeps,
) {
  const { blogId } = readConnection(env);
  // 중계가 꺼진 브라우저를 켜는 데 30초까지 걸려 확인 도구의 8초보다 길게 기다린다.
  await deps.checkSession(env, { timeoutMs: 45_000 });
  const dir = await openJobDir(env);
  const jobId = randomUUID();
  await acquireLock(dir, blogId, jobId);
  const path = stateFile(dir, jobId);
  try {
    await createState(dir, {
      job_id: jobId,
      status: "running",
      stage: "queued",
      save_clicked: false,
      started_at: new Date().toISOString(),
      finished_at: null,
      result: null,
      error: null,
      pid: null,
      heartbeat_at: null,
    });
    await writeInput(dir, jobId, input);
    spawnWorker(deps.workerEntry, path, workerEnvironment(env));
  } catch {
    await releaseLock(dir, jobId);
    await rm(path, { force: true });
    await rm(inputFile(dir, jobId), { force: true });
    throw new ToolError("NAVER_BLOG_UNAVAILABLE");
  }
  const deadline = Date.now() + deps.startWaitMs;
  for (;;) {
    const state = await readState(dir, jobId);
    if (
      state?.pid != null &&
      (state.stage !== "queued" || state.status !== "running")
    )
      return { job_id: jobId, status: state.status };
    if (Date.now() >= deadline) throw new ToolError("NAVER_BLOG_START_UNKNOWN");
    await Bun.sleep(Math.min(100, Math.max(1, deadline - Date.now())));
  }
}

/** 초안과 사진을 검사한 뒤 새 글 저장 작업을 띄운다. 입력 파일에는 `kind` 를 두지 않는다. */
async function saveDraft(env: Env, input: DraftInput, deps: ServerDeps) {
  if (validateDraft(input).length)
    throw new ToolError("NAVER_BLOG_INVALID_INPUT");
  if ((await checkPhotoFiles(input, env[ATTACHMENT_DIR_ENV])).length)
    throw new ToolError("NAVER_BLOG_PHOTO_INVALID");
  return startJob(
    env,
    {
      title: input.title,
      category: input.category,
      tags: input.tags,
      body: input.body,
      ...(input.photo_dir === undefined ? {} : { photo_dir: input.photo_dir }),
    },
    deps,
  );
}

/** 고친 글의 모양을 검사한 뒤 `kind: "overwrite"` 입력 파일로 덮어쓰기 작업을 띄운다. */
async function overwriteDraft(
  env: Env,
  input: OverwriteInput,
  deps: ServerDeps,
) {
  const { draft_id, revision, changes, title, category, tags, body } = input;
  if (
    validateOverwrite({ title, category, tags, body }).length ||
    cardWouldMask(changes)
  )
    throw new ToolError("NAVER_BLOG_INVALID_INPUT");
  return startJob(
    env,
    {
      kind: "overwrite",
      draft_id,
      revision,
      changes,
      title,
      category,
      tags,
      body,
    },
    deps,
  );
}

/**
 * 작업 상태를 읽고, 돌고 있으면 1초마다 다시 읽어 끝나거나 `waitSeconds` 가 차면 돌려준다.
 * 돌고 있다는 작업의 프로세스가 사라졌거나 멈췄으면 묵은 작업으로 끝내고 잠금을 푼다.
 * 원고 snapshot job 은 private 조회만 읽으므로 여기서는 없는 작업이다.
 */
async function draftJob(env: Env, jobId: string, waitSeconds: number) {
  const dir = await openJobDir(env);
  const deadline = Date.now() + waitSeconds * 1_000;
  for (;;) {
    let state = await readState(dir, jobId);
    // 원고 snapshot job 은 stamp 값이 깨졌어도 공개 조회로 읽거나 묵은 작업으로 끝내지 않는다.
    if (!state || Object.hasOwn(state, "snapshot_stamp"))
      throw new ToolError("NAVER_BLOG_JOB_NOT_FOUND");
    if (
      state.status === "running" &&
      !jobAlive(state, Date.parse(state.started_at))
    ) {
      state = (await finishStale(dir, state)) ?? state;
      await releaseLock(dir, jobId);
    }
    if (state.status !== "running" || Date.now() >= deadline)
      return publicState(state);
    await Bun.sleep(Math.min(1_000, Math.max(1, deadline - Date.now())));
  }
}

/**
 * 미리보기를 만들되 새 글의 카테고리가 최근에 읽은 블로그 카테고리에 없으면 `problems` 로 알린다.
 * 덮어쓰기(`base`)는 카테고리를 바꾼 경우에만 대조한다. 그대로 두는 기존 글의 이름은 목록에 없어도 막지 않는다.
 */
async function renderChecked(env: Env, input: RenderInput) {
  const rendered = await renderDraft(input, env[ATTACHMENT_DIR_ENV]);
  const problem =
    input.base === undefined || input.base.category !== input.category
      ? await categoryProblem(env, input.category)
      : null;
  if (problem === null) return rendered;
  return {
    problems: [...rendered.problems, problem],
    html: null,
    assets: [] as [],
  };
}

/** 도구를 등록한 서버. 시험은 이 서버를 InMemoryTransport 로 부른다. */
export function createServer(
  env: Env = process.env,
  overrides: Partial<ServerDeps> = {},
) {
  const deps = { ...DEFAULT_SERVER_DEPS, ...overrides };
  const server = new McpServer({ name: "fos-naver-blog", version: "1.0.0" });
  server.registerTool(
    "session_status",
    {
      description: manifest.tools.session_status.description,
      inputSchema: {},
      annotations: { readOnlyHint: true },
    },
    () => guard("session_status", () => sessionStatus(env)),
  );
  server.registerTool(
    "list_drafts",
    {
      description: manifest.tools.list_drafts.description,
      inputSchema: {},
      annotations: { readOnlyHint: true },
    },
    () => guard("list_drafts", () => listDrafts(env)),
  );
  server.registerTool(
    "list_categories",
    {
      description: manifest.tools.list_categories.description,
      inputSchema: {},
      annotations: { readOnlyHint: true },
    },
    () => guard("list_categories", () => listCategories(env)),
  );
  server.registerTool(
    "read_draft",
    {
      description: manifest.tools.read_draft.description,
      inputSchema: {
        draft_id: z
          .string()
          .regex(DRAFT_ID_PATTERN)
          .describe("list_drafts 가 돌려준 draft_id"),
      },
      annotations: { readOnlyHint: false },
    },
    ({ draft_id }) => guard("read_draft", () => readDraft(env, draft_id)),
  );
  server.registerTool(
    "render_draft",
    {
      description: manifest.tools.render_draft.description,
      inputSchema: renderShape,
      annotations: { readOnlyHint: true },
    },
    (input) =>
      guard("render_draft", () => renderChecked(env, input as RenderInput)),
  );
  server.registerTool(
    "save_draft",
    {
      description: manifest.tools.save_draft.description,
      inputSchema: draftShape,
    },
    (input) =>
      guard("save_draft", () => saveDraft(env, input as DraftInput, deps)),
  );
  server.registerTool(
    "overwrite_draft",
    {
      description: manifest.tools.overwrite_draft.description,
      inputSchema: {
        draft_id: z
          .string()
          .regex(DRAFT_ID_PATTERN)
          .describe("read_draft 로 읽은 글의 draft_id"),
        revision: z
          .string()
          .regex(/^[0-9a-f]{16}$/)
          .describe("render_draft 가 돌려준 base_revision"),
        changes: z
          .string()
          .min(1)
          .max(CHANGES_MAX)
          .describe("render_draft 가 돌려준 changes 그대로"),
        ...overwriteContentShape,
      },
    },
    (input) =>
      guard("overwrite_draft", () =>
        overwriteDraft(env, input as OverwriteInput, deps),
      ),
  );
  server.registerTool(
    "draft_job",
    {
      description: manifest.tools.draft_job.description,
      inputSchema: {
        job_id: z
          .string()
          .regex(JOB_ID_PATTERN)
          .describe("save_draft 나 overwrite_draft 가 돌려준 작업 번호"),
        wait_seconds: z
          .number()
          .int()
          .min(0)
          .max(50)
          .default(45)
          .describe("끝나기를 기다릴 최대 초. 0~50"),
      },
      annotations: { readOnlyHint: true },
    },
    ({ job_id, wait_seconds }) =>
      guard("draft_job", () => draftJob(env, job_id, wait_seconds)),
  );
  return server;
}

/** `--worker <작업 파일>` 인자. 없으면 `null`. */
function workerArgument(argv: string[]) {
  const index = argv.indexOf("--worker");
  return index >= 0 ? (argv[index + 1] ?? null) : null;
}

/**
 * 프록시가 있으면 같은 Bun 과 인자로 다시 시작한 뒤 표준 입출력을 그대로 잇는다.
 * `--worker <작업 파일>` 이면 MCP 서버를 띄우지 않고 임시저장 작업만 돌린다.
 */
export async function runServer() {
  if (hasProxyEnvironment(process.env)) {
    const child = Bun.spawn([process.execPath, ...process.argv.slice(1)], {
      cwd: process.cwd(),
      env: proxyFreeEnvironment(process.env),
      stdin: "inherit",
      stdout: "inherit",
      stderr: "inherit",
    });
    const forwardSigterm = () => child.kill("SIGTERM");
    const forwardSigint = () => child.kill("SIGINT");
    process.once("SIGTERM", forwardSigterm);
    process.once("SIGINT", forwardSigint);
    try {
      process.exitCode = await child.exited;
    } finally {
      process.off("SIGTERM", forwardSigterm);
      process.off("SIGINT", forwardSigint);
    }
    return;
  }
  if (await connectSnapshotServer(process.argv, process.env)) return;
  const jobFile = workerArgument(process.argv);
  if (jobFile !== null) {
    await runWorker(jobFile);
    // 닫히지 않은 연결이 남아도 작업 프로세스는 여기서 끝난다.
    process.exit(0);
  }
  await createServer().connect(new StdioServerTransport());
}

if (import.meta.main) {
  if (!isSupportedBunVersion(Bun.version)) {
    process.stderr.write(
      `NAVER_BLOG_MCP_UNSUPPORTED_BUN_VERSION: expected Bun 1.3.14 or later, got ${Bun.version}\n`,
    );
    process.exitCode = 1;
  } else {
    try {
      await runServer();
    } catch (error) {
      // 고정 코드 줄 뒤에 예외 종류만 진단 줄로 더한다. 예외 메시지와 환경 값은 쓰지 않는다.
      process.stderr.write("NAVER_BLOG_MCP_START_FAILED\n");
      logToolDiagnostic(
        "server",
        { name: errorClass(error), stage: "start" },
        false,
      );
      process.exitCode = 2;
    }
  }
}
