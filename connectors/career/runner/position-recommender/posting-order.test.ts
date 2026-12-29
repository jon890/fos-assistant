import { afterEach, expect, test } from "bun:test";
import { existsSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { basename, join } from "node:path";
import { collectLivePostings, parseArgs } from "./collect_live_postings.ts";
import { wantedAdapter } from "./live-postings/adapters/wanted.ts";
import type { Posting, SourceAdapter } from "./live-postings/types.ts";
import {
  POSTING_LIST_MAX_LINES,
  removePostingOrder,
  writePostingOrderTemplate,
} from "./posting-order.ts";
import { runDirectoryPaths } from "./run-dir.ts";

const originalFetch = globalThis.fetch;
const directories: string[] = [];
afterEach(() => {
  globalThis.fetch = originalFetch;
  for (const directory of directories.splice(0))
    rmSync(directory, { recursive: true, force: true });
});

function temporaryPaths() {
  const directory = mkdtempSync(join(tmpdir(), "posting-order-"));
  directories.push(directory);
  return runDirectoryPaths(directory);
}

async function collectTo(
  paths: ReturnType<typeof temporaryPaths>,
  adapter: SourceAdapter,
) {
  const code = await collectLivePostings(
    parseArgs(["--output", paths.postingCandidates, "--source", "wanted"]),
    [adapter],
    { getExclusions: async () => [] },
  );
  expect(code).toBe(0);
}

test("낱말로 빼던 제목도 고용 형태와 함께 모델이 읽는 공고 목록에 들어간다", async () => {
  const jobs = [
    { id: 1, position: "HR 플랫폼 백엔드 개발자", employment: "정규직" },
    { id: 2, position: "Smart Contract Engineer", employment: "" },
    { id: 3, position: "백엔드 개발자", employment: "인턴" },
    { id: 4, position: "퍼포먼스 마케터", employment: "정규직" },
  ];
  globalThis.fetch = (async (input: unknown) => {
    const url = new URL(String(input));
    if (url.pathname.includes("/navigation/"))
      return Response.json({
        data: jobs.map(({ id, position }) => ({
          id,
          position,
          company: { name: "가온상점" },
        })),
        links: { next: null },
      });
    const job = jobs.find(({ id }) => url.pathname.endsWith(`/${id}`))!;
    return Response.json({
      job: {
        status: "active",
        position: job.position,
        company: { name: "가온상점" },
        employee_type_tags: job.employment ? [{ title: job.employment }] : [],
        detail: { main_tasks: "서비스를 맡습니다." },
      },
    });
  }) as typeof fetch;
  const paths = temporaryPaths();
  await collectTo(paths, wantedAdapter);
  await writePostingOrderTemplate(paths);

  const lines = readFileSync(paths.postingList, "utf8").trim().split("\n");
  expect(lines.map((line) => line.replace(/^\d+ \| /, "")).sort()).toEqual(
    [
      "가온상점 | HR 플랫폼 백엔드 개발자 | 정규직",
      "가온상점 | Smart Contract Engineer",
      "가온상점 | 백엔드 개발자 | 인턴",
      "가온상점 | 퍼포먼스 마케터 | 정규직",
    ].sort(),
  );
});

test("공고가 한 파일의 줄 수를 넘으면 빼지 않고 다음 파일로 나누고, 다시 쓰면 앞 파일을 지운다", async () => {
  const postings = Array.from(
    { length: POSTING_LIST_MAX_LINES + 1 },
    (_, index): Posting => ({
      source: "wanted",
      discoveryMode: "broad",
      company: "가온상점",
      title: `공고 ${index + 1}`,
      url: `https://example.com/jobs/${index + 1}`,
      linkType: "direct_posting",
      postingStatus: "open",
      activeEvidence: "시험",
      openedAt: "",
      closesAt: "no_deadline",
      daysUntilClose: "no_deadline",
      closeUrgency: "no_deadline",
      category: "",
      summary: "",
      tags: [],
      skills: [],
      dueTime: "",
      mainTasks: "업무",
      requirements: "",
      preferred: "",
    }),
  );
  const paths = temporaryPaths();
  await collectTo(paths, {
    id: "wanted",
    name: "stub",
    collect: async () => postings,
  });
  const { listPaths, listedCount } = await writePostingOrderTemplate(paths);
  expect(listPaths.map((path) => basename(path))).toEqual([
    "posting-list.txt",
    "posting-list-2.txt",
  ]);
  const lines = listPaths.map((path) =>
    readFileSync(path, "utf8").trim().split("\n"),
  );
  expect(lines.map((part) => part.length)).toEqual([POSTING_LIST_MAX_LINES, 1]);
  expect(listedCount).toBe(postings.length);
  expect(new Set(lines.flat().map((line) => line.split(" | ")[0])).size).toBe(
    postings.length,
  );

  await writePostingOrderTemplate(paths, async (candidates) => [
    candidates[0]!.id,
  ]);
  expect(existsSync(listPaths[1]!)).toBe(false);
  removePostingOrder(paths);
  expect(existsSync(paths.postingList)).toBe(false);
});
