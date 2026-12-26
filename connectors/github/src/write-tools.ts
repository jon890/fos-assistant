import { z } from "zod";
import {
  CLOCK_SKEW_MS,
  LABEL_COLOR,
  LABEL_DESCRIPTION_MAX_CHARS,
  LABEL_NAME_MAX_CHARS,
  PAGE_SIZE,
  TITLE_MAX_CHARS,
  TITLE_QUERY_MAX_CHARS,
  WRITE_BODY_MAX_CHARS,
} from "./constants.ts";
import { GithubError, type GithubErrorCode } from "./errors.ts";
import type { GithubCall, GithubData } from "./github-client.ts";
import {
  labelsArg,
  link,
  normalizeTitle,
  numberArg,
  repoArg,
  short,
  textArg,
  wholeNumber,
} from "./inputs.ts";
import {
  isPullRequest,
  labelNames,
  login,
  readIssue,
  recentComments,
  resolveLabels,
} from "./issues.ts";
import type { RegisterTool } from "../../core/connector/define.ts";

/** 잠시 뒤에 다시 해도 같은 답이 나오는 실패다. 후보 호출이 모두 실패했을 때 이 코드가 하나라도 있으면 그 코드로 끝낸다. */
const DEFINITE: ReadonlySet<GithubErrorCode> = new Set([
  "GITHUB_NOT_CONNECTED",
  "GITHUB_UNAUTHORIZED",
  "GITHUB_REPO_NOT_ACCESSIBLE",
  "GITHUB_PERMISSION_MISSING",
  "GITHUB_RATE_LIMITED",
]);

const sameTitle = (items: GithubData[], title: string) =>
  items.find(
    (item) =>
      !isPullRequest(item) &&
      item?.state !== "closed" &&
      typeof item?.title === "string" &&
      normalizeTitle(item.title) === title,
  );

/** 이 사용자가 만든 최근 열린 이슈다. 방금 만든 이슈도 바로 나온다. */
async function myOpenIssues(call: GithubCall, repo: string, creator: string) {
  const data = (
    await call.api("GET", `/repos/${repo}/issues`, {
      repo,
      query: {
        state: "open",
        creator,
        sort: "created",
        direction: "desc",
        per_page: PAGE_SIZE,
      },
    })
  ).data;
  return Array.isArray(data) ? data : [];
}

/** 누가 만들었든 제목에 같은 글이 있는 열린 이슈다. 검색 색인이 늦어 방금 만든 이슈는 빠질 수 있다. */
async function searchByTitle(call: GithubCall, repo: string, title: string) {
  const words = Array.from(title.replace(/["\\]/g, " ").trim())
    .slice(0, TITLE_QUERY_MAX_CHARS)
    .join("");
  const data = (
    await call.api("GET", "/search/issues", {
      repo,
      unprocessableMeansRepo: true,
      query: {
        q: `"${words}" repo:${repo} is:issue is:open in:title`,
        per_page: PAGE_SIZE,
      },
    })
  ).data;
  return Array.isArray(data?.items) ? data.items : [];
}

/**
 * 같은 제목의 열린 이슈를 두 호출로 찾는다(design.md 의 "같은 제목 찾기"). 하나만 실패하면 받은 쪽으로 판정한다.
 * 둘 다 실패하면 등록하지 않는다. 다시 연결이나 설치처럼 사용자가 할 일이 있는 실패면 그 코드로, 아니면 `GITHUB_UNAVAILABLE` 로 끝낸다.
 */
async function findSameTitle(
  call: GithubCall,
  repo: string,
  creator: string,
  title: string,
) {
  const results = await Promise.allSettled([
    myOpenIssues(call, repo, creator),
    searchByTitle(call, repo, title),
  ]);
  const failures = results.filter((result) => result.status === "rejected");
  if (failures.length === results.length) {
    const definite = failures
      .map((failure) => failure.reason)
      .find(
        (reason) => reason instanceof GithubError && DEFINITE.has(reason.code),
      );
    throw (
      definite ??
      new GithubError("GITHUB_UNAVAILABLE", {
        stage: "duplicate_check",
        reason: "both_failed",
      })
    );
  }
  return sameTitle(
    results.flatMap((result) =>
      result.status === "fulfilled" ? result.value : [],
    ),
    normalizeTitle(title),
  );
}

const ISSUE_STATES = new Set(["open", "closed"]);
const CLOSE_REASONS = new Set(["completed", "not_planned"]);

/** GitHub 은 본문의 줄 끝을 바꿔 저장할 수 있어 줄 끝을 맞춰 견주고 찾는다. */
const plain = (text: string | null | undefined) =>
  (text ?? "").replaceAll("\r\n", "\n");
/** GitHub 은 본문 앞뒤의 공백을 빼고 저장할 수 있다. */
const sameBody = (actual: string | null | undefined, sent: string) =>
  plain(actual).trim() === plain(sent).trim();

const issueResult = (issue: GithubData) => ({
  number: issue?.number,
  title: short(issue?.title),
  url: link(issue?.html_url),
  labels: labelNames(issue),
});

export function registerWriteTools(register: RegisterTool<GithubCall>) {
  register(
    "create_github_issue",
    {
      repo: z.string().default(""),
      title: z.string().default(""),
      body: z.string().default(""),
      labels: z.array(z.string()).default([]),
    },
    async ({ repo, title, body, labels }, call) => {
      const target = repoArg(repo);
      const heading = textArg(title, TITLE_MAX_CHARS);
      const content = textArg(body, WRITE_BODY_MAX_CHARS, false);
      const wanted = await resolveLabels(call, target, labelsArg(labels));
      const creator = await login(call);
      const existing = await findSameTitle(call, target, creator, heading);
      if (existing)
        // 같은 제목의 이슈가 있는 것은 오류가 아니라 정상 결과다. 오류로 주면 모델이 다른 길로 다시 시도한다.
        return {
          created: false,
          existing: {
            number: existing.number,
            title: short(existing.title),
            url: link(existing.html_url),
            author: short(existing.user?.login, 100),
            created_at: short(existing.created_at, 40),
          },
        };
      let posted: GithubData | undefined;
      try {
        posted = (
          await call.api("POST", `/repos/${target}/issues`, {
            repo: target,
            body: { title: heading, body: content, labels: wanted },
          })
        ).data;
      } catch (error) {
        if (!(error instanceof GithubError) || !error.outcomeUnknown)
          throw error;
        // 답을 받지 못했다. 다시 보내지 않고 방금 만든 같은 제목의 이슈를 찾는다. 등록 전 조회에서 같은 제목이 없음을 확인했으므로 만든 시각은 비교하지 않는다.
        const mine = await myOpenIssues(call, target, creator).catch(() => []);
        const made = sameTitle(mine, normalizeTitle(heading));
        if (!made)
          throw new GithubError("GITHUB_WRITE_UNKNOWN", {
            stage: "create",
            ...error.diagnostic,
          });
        return { created: true, verified: true, issue: issueResult(made) };
      }
      const created = wholeNumber(posted?.number, 0);
      if (!posted || created < 1)
        throw new GithubError("GITHUB_WRITE_UNKNOWN", {
          stage: "create",
          reason: "no_number",
        });
      let read: GithubData;
      try {
        read = await readIssue(call, target, created);
      } catch {
        return { created: true, verified: false, issue: issueResult(posted) };
      }
      const actual = new Set(
        labelNames(read).map((name) => name.toLowerCase()),
      );
      return {
        created: true,
        verified: true,
        issue: issueResult(read),
        // 저장소에 쓸 권한이 없으면 GitHub 이 라벨을 조용히 버린다.
        ...(wanted.every((name) => actual.has(name.toLowerCase()))
          ? {}
          : { labels_dropped: true }),
      };
    },
  );

  register(
    "update_github_issue",
    {
      repo: z.string().default(""),
      number: z.number().int().default(0),
      title: z.string().optional(),
      old_text: z.string().optional(),
      new_text: z.string().optional(),
      append_text: z.string().optional(),
      state: z.string().optional(),
      state_reason: z.string().optional(),
    },
    async (args, call) => {
      const { title, old_text, new_text, append_text, state, state_reason } =
        args;
      const target = repoArg(args.repo);
      const issueNumber = numberArg(args.number);
      if (title !== undefined) textArg(title, TITLE_MAX_CHARS);
      if (append_text !== undefined) textArg(append_text, WRITE_BODY_MAX_CHARS);
      if (
        [title, old_text, append_text, state].every(
          (value) => value === undefined,
        ) ||
        old_text === "" ||
        (old_text === undefined) !== (new_text === undefined) ||
        (state !== undefined && !ISSUE_STATES.has(state)) ||
        (state_reason !== undefined &&
          (state !== "closed" || !CLOSE_REASONS.has(state_reason)))
      )
        throw new GithubError("GITHUB_INVALID_INPUT");
      const before = await readIssue(call, target, issueNumber);
      // GitHub 은 PR 번호도 이 경로로 닫고 고친다. 이 도구는 이슈만 바꾼다.
      if (isPullRequest(before)) throw new GithubError("GITHUB_INVALID_INPUT");

      const view = (issue: GithubData) => ({
        ...issueResult(issue),
        state: short(issue.state, 20),
        state_reason: short(issue.state_reason, 40) || null,
        previous_state: short(before.state, 20),
      });
      let body: string | undefined;
      if (old_text !== undefined || append_text !== undefined) {
        body = plain(before.body);
        if (old_text !== undefined) {
          const old = plain(old_text);
          const at = body.indexOf(old);
          // 모델이 읽은 뒤 본문이 바뀌었거나, 잘려서 못 본 뒤쪽에 같은 글이 또 있다. 아무것도 바꾸지 않는다.
          if (at < 0 || at !== body.lastIndexOf(old))
            return {
              ...view(before),
              updated: false,
              reason: at < 0 ? "old_text_not_found" : "old_text_repeated",
            };
          body =
            body.slice(0, at) + plain(new_text) + body.slice(at + old.length);
        }
        if (append_text !== undefined)
          body = body.trim()
            ? `${body.trimEnd()}\n\n${append_text}`
            : append_text;
        textArg(body, WRITE_BODY_MAX_CHARS, false);
      }
      const applied = (issue: GithubData) =>
        (title === undefined || issue.title === title.trim()) &&
        (body === undefined || sameBody(issue.body, body)) &&
        (state === undefined || issue.state === state) &&
        (state_reason === undefined || issue.state_reason === state_reason);
      if (applied(before))
        return {
          ...view(before),
          updated: false,
          reason: "already",
          verified: true,
        };
      let posted: GithubData | undefined;
      try {
        posted = (
          await call.api("PATCH", `/repos/${target}/issues/${issueNumber}`, {
            repo: target,
            body: {
              ...(title === undefined ? {} : { title }),
              ...(body === undefined ? {} : { body }),
              ...(state === undefined ? {} : { state }),
              ...(state_reason === undefined ? {} : { state_reason }),
            },
          })
        ).data;
      } catch (error) {
        if (!(error instanceof GithubError) || !error.outcomeUnknown)
          throw error;
        // 답을 받지 못했다. 다시 보내지 않고 이슈를 읽어 바뀌었는지 본다.
        const read = await readIssue(call, target, issueNumber).catch(
          () => undefined,
        );
        if (!read || !applied(read))
          throw new GithubError("GITHUB_WRITE_UNKNOWN", {
            stage: "update",
            ...error.diagnostic,
          });
        return { ...view(read), updated: true, verified: true };
      }
      const read = await readIssue(call, target, issueNumber).catch(
        () => undefined,
      );
      const after = read ?? posted ?? before;
      // GitHub 이 받아 놓고 바꾸지 않을 수 있어 고치기 전 값과 견준다.
      const updated =
        after.title !== before.title ||
        plain(after.body) !== plain(before.body) ||
        after.state !== before.state ||
        (after.state_reason ?? null) !== (before.state_reason ?? null);
      return {
        ...view(after),
        updated,
        ...(updated ? {} : { reason: "not_applied" }),
        verified: read !== undefined && applied(read),
      };
    },
  );

  register(
    "create_github_label",
    {
      repo: z.string().default(""),
      name: z.string().default(""),
      color: z.string().optional(),
      description: z.string().default(""),
    },
    async ({ repo, name, color, description }, call) => {
      const target = repoArg(repo);
      const label = textArg(name, LABEL_NAME_MAX_CHARS).trim();
      const about = textArg(description, LABEL_DESCRIPTION_MAX_CHARS, false);
      const tint = color?.trim().replace(/^#/, "");
      if (tint !== undefined && !LABEL_COLOR.test(tint))
        throw new GithubError("GITHUB_INVALID_INPUT");
      const find = async () => {
        try {
          return (await resolveLabels(call, target, [label]))[0];
        } catch (error) {
          if (
            error instanceof GithubError &&
            error.code === "GITHUB_UNKNOWN_LABEL"
          )
            return undefined;
          throw error;
        }
      };
      const existing = await find();
      if (existing) return { created: false, name: existing };
      try {
        const made = (
          await call.api("POST", `/repos/${target}/labels`, {
            repo: target,
            body: {
              name: label,
              ...(tint ? { color: tint } : {}),
              ...(about.trim() ? { description: about } : {}),
            },
          })
        ).data;
        return { created: true, name: short(made?.name ?? label) };
      } catch (error) {
        if (!(error instanceof GithubError) || !error.outcomeUnknown)
          throw error;
        // 답을 받지 못했다. 만들기 전에 없던 라벨이 있으면 이번에 만든 것이다.
        const made = await find().catch(() => undefined);
        if (!made)
          throw new GithubError("GITHUB_WRITE_UNKNOWN", {
            stage: "label",
            ...error.diagnostic,
          });
        return { created: true, name: made };
      }
    },
  );

  register(
    "add_github_issue_comment",
    {
      repo: z.string().default(""),
      number: z.number().int().default(0),
      body: z.string().default(""),
    },
    async ({ repo, number, body }, call) => {
      const target = repoArg(repo);
      const issueNumber = numberArg(number);
      const content = textArg(body, WRITE_BODY_MAX_CHARS);
      let posted: GithubData | undefined;
      const startedAt = Date.now();
      try {
        posted = (
          await call.api(
            "POST",
            `/repos/${target}/issues/${issueNumber}/comments`,
            { repo: target, body: { body: content } },
          )
        ).data;
      } catch (error) {
        if (!(error instanceof GithubError) || !error.outcomeUnknown)
          throw error;
        // 답을 받지 못했다. 그 이슈의 최근 댓글에서 이 사용자가 방금 쓴 같은 본문을 찾는다.
        // 이번 요청보다 앞서 쓰인 같은 본문의 댓글은 이번에 쓴 것이 아니므로 만든 시각으로 뺀다.
        const made = await (async () => {
          const author = await login(call);
          const issue = await readIssue(call, target, issueNumber);
          const comments = await recentComments(
            call,
            target,
            issueNumber,
            wholeNumber(issue.comments, 0),
          );
          return comments
            .reverse()
            .find(
              (comment) =>
                comment?.user?.login === author &&
                comment?.body === content &&
                Date.parse(comment?.created_at ?? "") >=
                  startedAt - CLOCK_SKEW_MS,
            );
        })().catch(() => undefined);
        if (!made)
          throw new GithubError("GITHUB_WRITE_UNKNOWN", {
            stage: "comment",
            ...error.diagnostic,
          });
        return { url: link(made.html_url), verified: true };
      }
      const commentId = wholeNumber(posted?.id, 0);
      if (!posted || commentId < 1)
        throw new GithubError("GITHUB_WRITE_UNKNOWN", {
          stage: "comment",
          reason: "no_id",
        });
      const verified = await call
        .api("GET", `/repos/${target}/issues/comments/${commentId}`, {
          repo: target,
        })
        .then(
          (response) => response.data?.id === commentId,
          () => false,
        );
      return { url: link(posted.html_url), verified };
    },
  );

  register(
    "update_github_issue_labels",
    {
      repo: z.string().default(""),
      number: z.number().int().default(0),
      add_labels: z.array(z.string()).default([]),
      remove_labels: z.array(z.string()).default([]),
    },
    async ({ repo, number, add_labels, remove_labels }, call) => {
      const target = repoArg(repo);
      const issueNumber = numberArg(number);
      const adding = labelsArg(add_labels);
      const removing = labelsArg(remove_labels);
      const lower = (names: string[]) =>
        new Set(names.map((name) => name.toLowerCase()));
      if (
        (!adding.length && !removing.length) ||
        adding.some((name) => lower(removing).has(name.toLowerCase()))
      )
        throw new GithubError("GITHUB_INVALID_INPUT");
      // 쓰기 전에 두 목록을 모두 저장소 라벨과 대조한다. 없는 이름이 있으면 아무것도 쓰지 않는다.
      const [add, remove] = [
        await resolveLabels(call, target, adding),
        await resolveLabels(call, target, removing),
      ];
      const before = lower(
        labelNames(await readIssue(call, target, issueNumber)),
      );
      const path = `/repos/${target}/issues/${issueNumber}/labels`;
      const writes = [
        ...(add.some((name) => !before.has(name.toLowerCase()))
          ? [
              () =>
                call.api("POST", path, { repo: target, body: { labels: add } }),
            ]
          : []),
        // 붙어 있지 않은 라벨의 떼기는 GitHub 이 404 로 답하므로 보내지 않는다.
        ...remove
          .filter((name) => before.has(name.toLowerCase()))
          .map(
            (name) => () =>
              call.api("DELETE", `${path}/${encodeURIComponent(name)}`, {
                repo: target,
              }),
          ),
      ];
      let written = 0;
      let failure: unknown;
      for (const write of writes) {
        try {
          await write();
          written += 1;
        } catch (error) {
          failure = error;
          break;
        }
      }
      const unknown =
        failure instanceof GithubError && failure.outcomeUnknown === true;
      // 아무것도 쓰지 못한 분명한 실패는 그대로 알린다.
      if (failure && written === 0 && !unknown) throw failure;
      // 여러 호출이라 일부만 바뀔 수 있다. 되돌리지 않고 다시 읽은 실제 라벨을 답한다.
      let after: GithubData;
      try {
        after = await readIssue(call, target, issueNumber);
      } catch (error) {
        if (failure)
          throw new GithubError("GITHUB_WRITE_UNKNOWN", { stage: "labels" });
        throw error;
      }
      const now = lower(labelNames(after));
      const complete =
        add.every((name) => now.has(name.toLowerCase())) &&
        remove.every((name) => !now.has(name.toLowerCase()));
      if (!complete && unknown && written === 0)
        throw new GithubError("GITHUB_WRITE_UNKNOWN", { stage: "labels" });
      return {
        number: issueNumber,
        url: link(after.html_url),
        labels: labelNames(after),
        complete,
      };
    },
  );
}
