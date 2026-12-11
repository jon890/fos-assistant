#!/usr/bin/env node
// 크기 JSON을 P3 일반 지적으로 바꾸고 모델 리뷰와 별도로 게시한다.
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { pathToFileURL } from "node:url";

const MARKER = "<!-- pr-size-finding -->";
const code = (value) =>
  `<code>${String(value).replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;").replaceAll("\n", " ").replaceAll("\r", " ")}</code>`;

// 크기 경고(경고 기준 초과, 층 섞임)가 있을 때만 지적을 만든다. 경고는 머지를 막지 않는다.
export function sizeFinding(size) {
  if (!size.warnings?.length) return null;
  const candidates = size.split_candidates
    .filter(
      (candidate) =>
        candidate.counts.production > 0 || candidate.kind === "move",
    )
    .slice(0, 3);
  const boundaries = candidates.length
    ? candidates
        .map(
          (candidate) =>
            `- ${candidate.kind}: ${code(candidate.name)} (운영 코드 ${candidate.counts.production}줄)`,
        )
        .join("\n")
    : "- 자동으로 찾은 경계 후보가 없습니다. 변경 목적에 따라 나눌 곳을 확인하세요.";
  const warnings = size.warnings
    .map((warning) => `- ${warning.message}`)
    .join("\n");
  const deleted =
    size.deleted_lines > 0
      ? `\n파일째 삭제 ${size.deleted_lines}줄(기준 제외)\n`
      : "";
  return `${MARKER}
## 코드 리뷰: PR 크기

| 등급 | 건수 |
| --- | --- |
| 🟡 P3 보통 | 1 |

### 🟡 P3 보통: PR 크기 경고

문제: PR 은 줄 수가 아니라 층(backend 기능 PR 다음 web 연동 PR)으로 나눕니다. 이 PR 은 아래 경고에 걸렸습니다.

${warnings}

수정: 다른 층의 변경을 다음 PR 로 나누거나, 나누지 않는 까닭을 PR 본문에 적으세요. 아래 경계 후보를 참고할 수 있습니다. 후보끼리는 겹칠 수 있으며 독립 PR 확정안은 아닙니다.

${boundaries}
${deleted}`;
}

function gh(args, input) {
  return JSON.parse(
    execFileSync("gh", args, {
      encoding: "utf8",
      input,
      stdio: ["pipe", "pipe", "pipe"],
    }),
  );
}

// 권한이 없거나 리뷰 도중 head가 바뀌면 모델 리뷰의 성공에는 영향을 주지 않는다.
export function publishSizeReview(size, repo, number, head, api = gh) {
  const body = sizeFinding(size);
  try {
    const pr = api([
      "pr",
      "view",
      number,
      "--repo",
      repo,
      "--json",
      "isCrossRepository,headRefOid",
    ]);
    if (pr.isCrossRepository || pr.headRefOid !== head) return false;
    const endpoint = `repos/${repo}/pulls/${number}/reviews`;
    const reviews = api([
      "api",
      "--paginate",
      "--slurp",
      `${endpoint}?per_page=100`,
    ]).flat();
    const previous = reviews.filter(
      (review) =>
        review.user?.login === "github-actions[bot]" &&
        review.body?.includes(MARKER),
    );
    const current =
      body &&
      previous.find(
        (review) => review.commit_id === head && review.body === body,
      );
    // 작은 PR로 줄였을 때도 이전 P3 지적이 현재 지적으로 남지 않게 한다.
    for (const review of previous) {
      if (review === current) continue;
      api([
        "api",
        "graphql",
        "-f",
        `query=mutation($id: ID!) {
        minimizeComment(input: {subjectId: $id, classifier: OUTDATED}) {
          minimizedComment { isMinimized }
        }
      }`,
        "-f",
        `id=${review.node_id}`,
      ]);
    }
    if (!body || current) return false;
    api(
      ["api", endpoint, "--method", "POST", "--input", "-"],
      JSON.stringify({ event: "COMMENT", commit_id: head, body, comments: [] }),
    );
    return true;
  } catch {
    return false;
  }
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  try {
    const [file, repo, number, head] = process.argv.slice(2);
    publishSizeReview(
      JSON.parse(readFileSync(file, "utf8")),
      repo,
      number,
      head,
    );
  } catch {
    // 크기 JSON을 얻지 못해도 기존 리뷰를 실패시키지 않는다.
  }
}
