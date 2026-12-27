import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";
import { resolve } from "node:path";
import { pathToFileURL } from "node:url";

// 상주 루프와 사람이 정기 실행의 실패 이슈를 이 라벨로 찾는다. 제목은 분류에 쓰지 않는다.
export const LABEL = "브라우저 실패";

/** 재사용 workflow 안의 job 은 이름이 `browser / browser-desktop-shard-1` 처럼 온다. 부르는 job 의 이름을 뗀다. */
const ownName = (name) => name.split(" / ").at(-1);

export function latestJobs(jobs) {
  const grouped = Map.groupBy(
    jobs.map((job) => ({ ...job, name: ownName(job.name) })),
    (job) => job.name,
  );
  return [...grouped.values()].flatMap((executions) => {
    const attempt = Math.max(...executions.map((job) => job.run_attempt));
    return executions.filter((job) => job.run_attempt === attempt);
  });
}

export function checkShards(jobs, project, total) {
  const expected = Array.from(
    { length: total },
    (_, index) => `browser-${project}-shard-${index + 1}`,
  );
  for (const name of expected) {
    const matching = jobs.filter((job) => job.name === name);
    if (matching.length !== 1 || matching[0].conclusion !== "success") {
      throw new Error(`${name}: 성공한 shard 결과가 없거나 중복됐다`);
    }
  }
}

// 이슈는 공개된다. 경로, 주소, 인증값과 오류에 인용된 데이터는 보내지 않는다.
export function publicError(message) {
  return String(message ?? "오류 내용 없음")
    .replace(/\u001b\[[0-9;]*m/g, "")
    .split("\n")
    .filter((line) => line.trim())
    .slice(0, 2)
    .map((line) =>
      line
        .replace(/https?:\/\/\S+/g, "[주소 생략]")
        .replace(/(?:[A-Za-z]:\\|\/)[^\s)]+/g, "[경로 생략]")
        .replace(
          /(?:Bearer\s+\S+|(?:token|secret|password|key)\s*[:=]\s*\S+)/gi,
          "[인증값 생략]",
        )
        .replace(/(["'`]).*?\1/g, "[인용값 생략]")
        .replace(/[<>]/g, "")
        .slice(0, 240),
    )
    .join("\n");
}

// project 를 주지 않으면 보고서가 적은 폭을 쓴다. 한 job 이 두 폭을 함께 돌린 결과를 읽을 때다.
export function collectFailures(report, project) {
  const failures = [];
  function visit(suite, titles = []) {
    const ancestors = [...titles, suite.title].filter(Boolean);
    for (const spec of suite.specs ?? []) {
      const tests = (spec.tests ?? []).filter((test) =>
        ["unexpected", "flaky"].includes(test.status),
      );
      for (const test of tests) {
        const result = test.results?.find((item) =>
          ["failed", "timedOut", "interrupted"].includes(item.status),
        );
        const file = String(spec.file ?? suite.file).replaceAll("\\", "/");
        // JSON reporter 의 파일은 testDir 기준 상대 경로다. 절대 경로는 게시하지 않는다.
        if (
          file.startsWith("/") ||
          /^[A-Za-z]:/.test(file) ||
          file.includes("..")
        ) {
          throw new Error("브라우저 보고서 파일 경로가 상대 경로가 아니다");
        }
        failures.push({
          file,
          project: project ?? test.projectName,
          title: [...ancestors, spec.title].join(" › "),
          error: publicError(
            result?.error?.message ?? result?.errors?.[0]?.message,
          ),
        });
      }
    }
    for (const child of suite.suites ?? []) visit(child, ancestors);
  }
  for (const suite of report.suites ?? []) visit(suite);
  return failures;
}

// 이슈로 모으는 job 결론. 다음 push 에 밀려 취소된 실행(cancelled)과 skipped, neutral,
// action_required 는 테스트 실패가 아니라서 허용 목록에 없다.
// timeout-minutes 를 넘긴 job 이 API 에서 timed_out 으로 오는지 cancelled 로 오는지는 문서로 확인하지 못했다.
// cancelled 로 오면 멈춘 shard 가 이슈 없이 지나가므로, 그 shard 는 필수 검사(check)가 실패로 막는다.
const ISSUE_CONCLUSIONS = ["failure", "timed_out"];

export async function collectJobFailures(jobs, readReport) {
  const failures = [];
  const shards = jobs.filter((job) =>
    /^browser-(?:(?:mobile|desktop)-shard-\d+|pure)$/.test(job.name),
  );
  for (const job of shards) {
    if (!ISSUE_CONCLUSIONS.includes(job.conclusion)) continue;
    const [, project, shard] =
      job.name.match(/^browser-(mobile|desktop)-shard-(\d+)$/) ?? [];
    // 서버 없는 spec 은 job 하나가 두 폭을 함께 돌린다.
    const setup = {
      file: shard ? `shard-${shard}-setup` : "pure-setup",
      project: project ?? "pure",
    };
    let found = [];
    try {
      const report = await readReport(
        shard
          ? `browser-report-${project}-${shard}.json`
          : "browser-report-pure.json",
      );
      found = collectFailures(report, project);
      if (found.length === 0 && report.errors?.length) {
        found.push({
          ...setup,
          title: "검사 기동 또는 전역 설정 실패",
          error: publicError(report.errors[0].message),
        });
      }
    } catch {
      // 실패한 shard 의 JSON 이 잘렸거나 없어도 다른 shard 의 집계를 막지 않는다.
      found.push({
        ...setup,
        title: "JSON 결과가 없거나 읽을 수 없는 shard 실패",
        error: `job 결과: ${job.conclusion}`,
      });
    }
    if (found.length === 0) {
      found.push({
        ...setup,
        title: "실패한 테스트 기록 없이 shard 실패",
        error: `job 결과: ${job.conclusion}`,
      });
    }
    failures.push(...found);
  }
  return failures;
}

// 처리하는 사람이 이슈에서 바로 읽도록 새 이슈 본문 끝에 붙인다. 재발 댓글에는 붙이지 않는다.
export const HANDLING =
  "PR 에서 난 실패는 그 PR 에서 고친다. 이 이슈는 main 의 정기 실행(매시간)과 수동 실행에서 모인 실패다. 고치거나, 고치지 않는 까닭을 적어 닫는다.";

function markerFor(file, project) {
  const hash = createHash("sha256").update(`${project}:${file}`).digest("hex");
  return `<!-- browser-failure:${hash} -->`;
}

export async function publishFailures(failures, api, context) {
  if (failures.length === 0) return;
  const prefix = `repos/${context.repository}`;
  const labels = await api("GET", `${prefix}/labels?per_page=100`);
  if (!labels.some((label) => label.name === LABEL)) {
    await api("POST", `${prefix}/labels`, {
      name: LABEL,
      color: "D73A4A",
      description:
        "main 의 정기 실행과 수동 실행에서 발견한 브라우저 검사 실패",
    });
  }
  const open = await api(
    "GET",
    `${prefix}/issues?state=open&labels=${encodeURIComponent(LABEL)}&per_page=100`,
  );
  const groups = Map.groupBy(failures, (failure) =>
    markerFor(failure.file, failure.project),
  );
  const occurrence = `<!-- browser-run:${context.runId}:${context.attempt} -->`;
  const link = `${context.serverUrl}/${context.repository}/actions/runs/${context.runId}/attempts/${context.attempt}`;
  for (const [marker, group] of groups) {
    const first = group[0];
    const details = group
      .map(
        (failure) =>
          `- 테스트: ${failure.title}\n\n\`\`\`text\n${failure.error.replaceAll("```", "")}\n\`\`\``,
      )
      .join("\n\n");
    const body = `${marker}\n${occurrence}\n\n- 파일: \`${first.file}\`\n- 폭: \`${first.project}\`\n- 실행: [CI 결과](${link})\n\n${details}`;
    const existing = open.find((issue) => issue.body?.includes(marker));
    if (existing) {
      const comments = await api(
        "GET",
        `${prefix}/issues/${existing.number}/comments?per_page=100`,
      );
      if (
        existing.body.includes(occurrence) ||
        comments.some((comment) => comment.body.includes(occurrence))
      )
        continue;
      const count =
        2 +
        comments.filter((comment) => comment.body.includes("<!-- browser-run:"))
          .length;
      await api("POST", `${prefix}/issues/${existing.number}/comments`, {
        body: `재발 ${count}회\n\n${body}`,
      });
    } else {
      const created = await api("POST", `${prefix}/issues`, {
        // 분류는 라벨이 맡는다. 기존 이슈는 본문 marker 로 찾으므로 옛 제목의 이슈도 이어진다.
        title: `${first.project}: ${first.file}`,
        labels: [LABEL],
        body: `${body}\n\n${HANDLING}`,
      });
      open.push(created);
    }
  }
}

// 한 쪽을 크게 읽으면 작업이 많은 실행에서 GitHub 가 502 를 낸다(작업 140개에서 100개씩 읽을 때 실측).
export function runJobsPath(repository, runId) {
  return `repos/${repository}/actions/runs/${runId}/jobs?filter=latest&per_page=50`;
}

// 502 같은 일시 오류는 GET 만 다시 시도한다. 쓰기 요청을 다시 보내면 이슈나 댓글이 겹칠 수 있다.
const RETRY_DELAYS_MS = [1000, 3000, 9000];

export function githubApi(
  token,
  fetcher = fetch,
  wait = (ms) => new Promise((done) => setTimeout(done, ms)),
) {
  return async function api(method, path, body) {
    let url = `https://api.github.com/${path}`;
    const items = [];
    while (url) {
      const request = () =>
        fetcher(url, {
          method,
          headers: {
            Authorization: `Bearer ${token}`,
            Accept: "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
          },
          ...(body ? { body: JSON.stringify(body) } : {}),
        });
      let response = await request();
      for (const delay of method === "GET" ? RETRY_DELAYS_MS : []) {
        if (response.status < 500) break;
        await wait(delay);
        response = await request();
      }
      if (!response.ok)
        throw new Error(`GitHub API ${method} 요청 실패: ${response.status}`);
      const data = await response.json();
      const page = Array.isArray(data) ? data : data.jobs;
      if (!page) return data;
      items.push(...page);
      url = response.headers.get("link")?.match(/<([^>]+)>; rel="next"/)?.[1];
    }
    return items;
  };
}

/** 실패 이슈는 main 의 전체 검사(정기 실행과 수동 실행)에서만 연다. */
export function requireMainFullCheck(env = process.env) {
  if (
    !["schedule", "workflow_dispatch"].includes(env.GITHUB_EVENT_NAME) ||
    env.GITHUB_REF !== "refs/heads/main"
  )
    throw new Error(
      "main 의 schedule 과 workflow_dispatch 에서만 실패 이슈를 등록한다",
    );
}

async function main() {
  const [command, argument, count] = process.argv.slice(2);
  const context = {
    repository: process.env.GITHUB_REPOSITORY,
    runId: process.env.GITHUB_RUN_ID,
    attempt: process.env.GITHUB_RUN_ATTEMPT,
    serverUrl: process.env.GITHUB_SERVER_URL,
  };
  const api = githubApi(process.env.GH_TOKEN);
  // 실패한 job 만 재실행하면 앞 attempt 에서 성공한 shard 는 다시 돌지 않는다.
  // filter=latest 는 그 shard 를 앞 attempt 의 결과로 돌려주고, latestJobs 는 이름마다 마지막 attempt 만 남긴다.
  const jobs = latestJobs(
    await api("GET", runJobsPath(context.repository, context.runId)),
  );
  if (command === "check") {
    checkShards(jobs, argument, Number(count));
    console.log(`${argument}: 모든 shard 성공`);
    return;
  }
  if (command !== "issues") throw new Error("지원하지 않는 명령");
  requireMainFullCheck();
  const failures = await collectJobFailures(jobs, async (filename) =>
    JSON.parse(await readFile(resolve(argument, filename), "utf8")),
  );
  await publishFailures(failures, api, context);
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(resolve(process.argv[1])).href
) {
  await main();
}
