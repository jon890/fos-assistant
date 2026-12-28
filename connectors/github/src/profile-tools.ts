/**
 * 연결한 계정의 프로필 README 를 읽고 고치는 도구와, 저장소의 글 파일 하나를 읽는 도구다(design.md 의 "프로필과 파일 도구").
 * 쓰는 저장소는 인자로 받지 않고 토큰의 계정에서 정한다. 허용 목록도 소유자와 이름이 같은 저장소에만 Git 쓰기를 연다.
 */
import { z } from "zod";
import {
  COMMIT_SHA,
  EXTERNAL_NOTICE,
  FILE_TEXT_MAX_LENGTH,
  PROFILE_CHART,
  PROFILE_FILE_MAX_BYTES,
  PROFILE_README,
  PROFILE_README_MAX_LENGTH,
  REPO,
} from "./constants.ts";
import { GithubError } from "./errors.ts";
import type {
  GithubCall,
  GithubData,
  RequestOptions,
} from "./github-client.ts";
import {
  encodedPath,
  filePathArg,
  link,
  refArg,
  repoArg,
  wholeNumber,
} from "./inputs.ts";
import { login } from "./issues.ts";
import { fitMeasured, measuredLength } from "./pull-tools.ts";
import type { RegisterTool } from "../../core/connector/define.ts";

const invalid = () => new GithubError("GITHUB_INVALID_INPUT");
const unreadable = (reason: string) =>
  new GithubError("GITHUB_UNAVAILABLE", { stage: "api", reason });

/**
 * 저장소 내용을 다루는 요청 하나다. 권한이 없으면 켜야 할 권한을 알리는 코드로 바꾼다.
 * 이슈 도구의 `GITHUB_PERMISSION_MISSING` 은 다른 권한을 켜라고 안내하므로 같이 쓰지 않는다.
 */
async function contents(
  call: GithubCall,
  method: "GET" | "POST" | "PATCH",
  repo: string,
  path: string,
  options: RequestOptions = {},
): Promise<GithubData | undefined> {
  try {
    return (
      await call.api(method, `/repos/${repo}${path}`, { ...options, repo })
    ).data;
  } catch (error) {
    if (!(error instanceof GithubError)) throw error;
    // 닿는 저장소의 쓰기를 404 로 답한 것도 권한이 없는 것이다. 쓰는 경로는 앞에서 읽어 있는 것을 안다.
    const missing =
      error.code === "GITHUB_PERMISSION_MISSING" ||
      (method !== "GET" && error.code === "GITHUB_NOT_FOUND");
    if (!missing && error.code !== "GITHUB_REPO_NOT_ACCESSIBLE") throw error;
    // 프로필 도구는 저장소를 서버가 정하므로, 모델이 어느 저장소인지 안내할 수 있게 이름을 붙인다.
    throw new GithubError(
      missing ? "GITHUB_CONTENTS_PERMISSION_MISSING" : error.code,
      error.diagnostic,
      {
        detail: {
          repo,
          ...(missing
            ? { required_permission: "Contents: Read and write" }
            : {}),
        },
      },
    );
  }
}

/** 응답의 SHA 다. 다음 요청의 경로와 본문에 쓰므로 모양이 다르면 쓰지 않는다. */
function sha(data: GithubData | undefined) {
  const value = data?.sha;
  if (typeof value !== "string" || !COMMIT_SHA.test(value))
    throw unreadable("no_sha");
  return value.toLowerCase();
}

/** GitHub 이 준 base64 본문의 바이트다. 1 MiB 를 넘는 파일처럼 본문을 주지 않았으면 없다. */
function fileBytes(data: GithubData | undefined) {
  return data?.type === "file" &&
    data.encoding === "base64" &&
    typeof data.content === "string"
    ? Buffer.from(data.content, "base64")
    : undefined;
}

/** UTF-8 글이다. 글이 아닌 바이트면 없다. */
function utf8(bytes: Uint8Array) {
  if (bytes.includes(0)) return undefined;
  try {
    return new TextDecoder("utf-8", { fatal: true, ignoreBOM: true }).decode(
      bytes,
    );
  } catch {
    return undefined;
  }
}

type Profile = { repo: string; branch: string; refPath: string; head: string };

/** 토큰의 계정으로 프로필 저장소를 정한다. 저장소가 없으면 만들지 않는다. */
async function profileRepo(call: GithubCall) {
  const account = await login(call);
  const repo = `${account}/${account}`;
  if (!REPO.test(repo)) throw unreadable("login_shape");
  return repo;
}

async function defaultBranch(call: GithubCall, repo: string) {
  const branch = (await contents(call, "GET", repo, ""))?.default_branch;
  const encoded = typeof branch === "string" ? encodedPath(branch) : undefined;
  if (typeof branch !== "string" || !encoded) throw unreadable("no_branch");
  return { branch, refPath: `heads/${encoded}` };
}

async function headOf(call: GithubCall, repo: string, refPath: string) {
  const ref = await contents(call, "GET", repo, `/git/ref/${refPath}`, {
    // 커밋이 하나도 없는 저장소를 GitHub 은 409 로 답한다.
    conflictCode: "GITHUB_NOT_FOUND",
  });
  return sha(ref?.object);
}

/** 그 커밋의 README 다. 없으면 null 이다. 글로 읽지 못하면 없는 것으로 보지 않고 오류로 끝낸다. */
async function readmeAt(call: GithubCall, repo: string, head: string) {
  let data: GithubData | undefined;
  try {
    data = await contents(call, "GET", repo, `/contents/${PROFILE_README}`, {
      query: { ref: head },
    });
  } catch (error) {
    if (error instanceof GithubError && error.code === "GITHUB_NOT_FOUND")
      return null;
    throw error;
  }
  const bytes = fileBytes(data);
  const text = bytes && utf8(bytes);
  if (text === undefined) throw unreadable("readme_not_text");
  return text;
}

/** 전체를 모델에게 줄 수 있는 길이의 README 인가. 읽기와 쓰기에 같이 써서, 올린 뒤 다시 읽지 못하는 README 를 만들지 않는다. */
const readmeFits = (readme: string) =>
  measuredLength(readme) <= PROFILE_README_MAX_LENGTH;

/** 프로필 파일로 올릴 글이다. 공백뿐인 글과 상한을 넘는 글을 거절한다. */
function profileFileArg(value: string) {
  if (!value.trim()) throw invalid();
  if (new TextEncoder().encode(value).length > PROFILE_FILE_MAX_BYTES)
    throw invalid();
  return value;
}

/** 사용량 차트다. SVG 한 문서만 받는다. */
function chartArg(value: string | undefined) {
  if (value === undefined) return undefined;
  const chart = profileFileArg(value);
  if (!/^<svg[\s>]/.test(chart) || !/<\/svg>\s*$/.test(chart)) throw invalid();
  return chart;
}

/**
 * branch 를 시도한 커밋으로 한 번만 옮긴다. 강제로 옮기지 않는다. 응답을 잃으면 다시 보내지 않고 branch 를 읽어, 그 커밋이면 올라간 것으로 본다.
 * 읽지 못하거나 다른 커밋이면 그 위에 다른 커밋이 올라왔을 수도 있어 결과를 모른다고 끝낸다.
 * 거절당했는데 branch 가 그대로면 다른 커밋이 아니라 branch 규칙이 막은 것이라, 다시 읽고 고치라고 하지 않는다.
 */
async function moveBranch(call: GithubCall, profile: Profile, commit: string) {
  const { repo, refPath, head } = profile;
  const current = () => headOf(call, repo, refPath).catch(() => undefined);
  try {
    await contents(call, "PATCH", repo, `/git/refs/${refPath}`, {
      body: { sha: commit, force: false },
      conflictCode: "GITHUB_PROFILE_CHANGED",
    });
  } catch (error) {
    if (!(error instanceof GithubError)) throw error;
    if (error.code === "GITHUB_PROFILE_CHANGED" && (await current()) === head)
      throw new GithubError("GITHUB_BRANCH_PROTECTED", error.diagnostic, {
        detail: { repo },
      });
    if (!error.outcomeUnknown) throw error;
    const found = await current();
    if (found !== commit)
      throw new GithubError("GITHUB_WRITE_UNKNOWN", {
        ...error.diagnostic,
        stage: "profile_recheck",
        reason: found ? "other_commit" : "unreadable",
      });
  }
}

/** 파일들을 커밋 하나로 만들어 올린다. 지금과 같은 내용이면 빈 커밋을 만들지 않고 지금 커밋을 돌려준다. */
async function commitFiles(
  call: GithubCall,
  profile: Profile,
  files: Array<{ path: string; content: string }>,
  message: string,
) {
  const { repo, head } = profile;
  const create = async (kind: "blobs" | "trees" | "commits", body: unknown) =>
    sha(await contents(call, "POST", repo, `/git/${kind}`, { body }));
  const baseTree = sha(
    (await contents(call, "GET", repo, `/git/commits/${head}`))?.tree,
  );
  const entries = [];
  for (const { path, content } of files)
    entries.push({
      path,
      mode: "100644",
      type: "blob",
      sha: await create("blobs", { content, encoding: "utf-8" }),
    });
  const tree = await create("trees", { base_tree: baseTree, tree: entries });
  if (tree === baseTree) return { changed: false, commit: head };
  const commit = await create("commits", { message, tree, parents: [head] });
  await moveBranch(call, profile, commit);
  return { changed: true, commit };
}

/** 파일을 글로 돌려주지 못하는 까닭이다. */
function unreadableReason(data: GithubData | undefined) {
  if (Array.isArray(data)) return "directory";
  if (data?.type !== "file") return "not_a_file";
  return "too_large";
}

export function registerProfileTools(register: RegisterTool<GithubCall>) {
  register("get_github_profile", {}, async (_input, call) => {
    const repo = await profileRepo(call);
    const { branch, refPath } = await defaultBranch(call, repo);
    // 끝 커밋을 먼저 읽고 그 커밋의 README 를 읽어, 낸 head 와 글이 같은 때의 것이 되게 한다.
    const head = await headOf(call, repo, refPath);
    const readme = await readmeAt(call, repo, head);
    // 자르지 않는다. 모델이 앞부분만 보고 고쳐 올리면 뒷부분이 지워지므로, 다 줄 수 없으면 head 도 주지 않는다.
    if (readme !== null && !readmeFits(readme))
      throw new GithubError(
        "GITHUB_PROFILE_TOO_LARGE",
        { stage: "profile", reason: "readme_too_large" },
        { detail: { repo } },
      );
    return {
      repo,
      branch,
      head,
      readme,
      url: `https://github.com/${repo}`,
      notice: EXTERNAL_NOTICE,
    };
  });

  register(
    "update_github_profile",
    {
      readme: z.string().default(""),
      chart: z.string().optional(),
      expectedBranch: z.string().default(""),
      expectedHead: z.string().default(""),
    },
    async ({ readme, chart, expectedBranch, expectedHead }, call) => {
      const text = profileFileArg(readme);
      const svg = chartArg(chart);
      if (!readmeFits(text)) throw new GithubError("GITHUB_PROFILE_TOO_LARGE");
      const reviewed = expectedHead.trim().toLowerCase();
      if (!expectedBranch || !COMMIT_SHA.test(reviewed)) throw invalid();
      const repo = await profileRepo(call);
      const { branch, refPath } = await defaultBranch(call, repo);
      const changed = (reason: string) =>
        new GithubError("GITHUB_PROFILE_CHANGED", { stage: "profile", reason });
      if (branch !== expectedBranch) throw changed("branch_changed");
      const head = await headOf(call, repo, refPath);
      if (head !== reviewed) throw changed("head_moved");
      const files = [{ path: PROFILE_README, content: text }];
      if (svg !== undefined) files.push({ path: PROFILE_CHART, content: svg });
      const result = await commitFiles(
        call,
        { repo, branch, refPath, head },
        files,
        svg === undefined
          ? "docs: 프로필 README 를 갱신한다"
          : "docs: 프로필 README 와 사용량 차트를 갱신한다",
      );
      // 올라간 README 를 다시 읽어 확인한다. 읽지 못해도 이미 올라갔으므로 verified 만 거짓으로 둔다.
      const verified = await readmeAt(call, repo, result.commit).then(
        (uploaded) => uploaded === text,
        () => false,
      );
      return {
        repo,
        branch,
        changed: result.changed,
        commit_sha: result.commit,
        url: `https://github.com/${repo}`,
        verified,
      };
    },
  );

  register(
    "get_github_file",
    {
      repo: z.string().default(""),
      path: z.string().default(""),
      ref: z.string().default(""),
    },
    async ({ repo, path, ref }, call) => {
      const target = repoArg(repo);
      const file = filePathArg(path);
      const wanted = refArg(ref);
      const data = await contents(
        call,
        "GET",
        target,
        `/contents/${file.encoded}`,
        wanted ? { query: { ref: wanted } } : {},
      );
      const bytes = fileBytes(data);
      const text = bytes && utf8(bytes);
      const view = {
        repo: target,
        path: file.path,
        size: bytes?.length ?? wholeNumber(data?.size, 0),
        url: link(data?.html_url),
        notice: EXTERNAL_NOTICE,
      };
      if (text === undefined)
        return {
          ...view,
          text: null,
          truncated: false,
          reason: bytes ? "binary" : unreadableReason(data),
        };
      // 한 글자는 잰 길이로 1 이상이라, 상한보다 많은 글자는 재지 않고 버린다.
      const shown = fitMeasured(
        Array.from(text).slice(0, FILE_TEXT_MAX_LENGTH),
        FILE_TEXT_MAX_LENGTH,
      );
      return { ...view, text: shown, truncated: shown.length < text.length };
    },
  );
}
