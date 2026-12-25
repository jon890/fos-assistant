import assert from "node:assert/strict";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { devNull, tmpdir } from "node:os";
import { join } from "node:path";
import { test, type TestContext } from "node:test";

import { savePlaybook } from "./save-playbook.ts";

const env = {
  FOS_PLAYBOOK_BASE_URL: "https://example.invalid/",
  FOS_PLAYBOOK_TOKEN: "test-only",
  PUBLIC_REPO_DENYLIST: devNull,
};
const content = "## 화면 {#flow}\r\n먼저 화면을 읽는다.\r\n";

function fixture(t: TestContext) {
  const dir = mkdtempSync(join(tmpdir(), "playbook-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const file = join(dir, "flow.md");
  writeFileSync(file, content);
  const edit = [
    "--site",
    "example-org",
    "--path",
    "references/flow.md",
    "--file",
    file,
    "--revision",
    "3",
  ];
  return { dir, file, edit };
}

function adminHistory(
  sites: Record<string, Record<string, string>>,
): typeof fetch {
  return async (url, init) => {
    const target = new URL(String(url));
    const endpoint = "/api/v1/admin/task-knowledge/playbooks";
    assert.equal(init?.method, "GET");
    assert.equal(init?.body, undefined);
    if (target.pathname === endpoint) {
      return Response.json(
        Object.entries(sites).map(([site, files]) => ({
          site,
          paths: Object.keys(files),
          title: "테스트",
          common: site === "browser",
          cleanupCandidates: [],
        })),
      );
    }
    const site = target.pathname.slice(endpoint.length + 1);
    const path = target.searchParams.get("path")!;
    return Response.json({
      path,
      revision: 1,
      content: sites[site][path],
      revisions: [],
    });
  };
}

test("모든 공용 원문을 그대로 내보내고 사라진 파일과 사이트를 지운 뒤 다시 실행해도 차이가 없다", async (t) => {
  const { dir } = fixture(t);
  const root = join(dir, "playbook");
  const sites = {
    browser: { "PLAYBOOK.md": "# 공통\n" },
    "example-org": {
      "PLAYBOOK.md": "# 예시\n",
      "references/flow.md": content,
      "references/access.md": "# 접근",
    },
  };
  const api = adminHistory(sites);
  await assert.rejects(
    savePlaybook(["--check"], env, api, root),
    /추가 browser\/PLAYBOOK.md/,
  );
  assert.ok(!existsSync(root));
  await savePlaybook(["--export"], env, api, root);
  assert.equal(
    readFileSync(join(root, "example-org/references/flow.md"), "utf8"),
    content,
  );

  const updated = adminHistory({
    "example-org": {
      "PLAYBOOK.md": "# 바꾼 예시\n",
      "references/flow.md": content,
    },
    "new-site": { "PLAYBOOK.md": "# 새 사이트\n" },
  });
  const changes =
    "삭제 browser/PLAYBOOK.md\n수정 example-org/PLAYBOOK.md\n삭제 example-org/references/access.md\n추가 new-site/PLAYBOOK.md";
  await assert.rejects(savePlaybook(["--check"], env, updated, root), {
    message: changes,
  });
  assert.ok(existsSync(join(root, "browser/PLAYBOOK.md")));
  assert.equal(await savePlaybook(["--export"], env, updated, root), changes);
  assert.ok(!existsSync(join(root, "browser")));
  assert.ok(!existsSync(join(root, "example-org/references/access.md")));
  assert.equal(
    readFileSync(join(root, "example-org/PLAYBOOK.md"), "utf8"),
    "# 바꾼 예시\n",
  );
  assert.equal(
    readFileSync(join(root, "new-site/PLAYBOOK.md"), "utf8"),
    "# 새 사이트\n",
  );
  for (const mode of ["--export", "--check"]) {
    assert.equal(
      await savePlaybook([mode], env, updated, root),
      "사본과 DB 원문이 같다.",
    );
  }
});

test("공개할 수 없는 정보가 있으면 종류와 파일명만 알려 주고 기존 사본에 손대지 않는다", async (t) => {
  const { dir } = fixture(t);
  const root = join(dir, "playbook");
  const denylist = join(dir, "denylist.txt");
  writeFileSync(denylist, "# 예시\nfixture-only-operator\n");
  const settings = { ...env, PUBLIC_REPO_DENYLIST: denylist };
  await savePlaybook(
    ["--export"],
    settings,
    adminHistory({ browser: { "PLAYBOOK.md": "# 공통\n" } }),
    root,
  );
  for (const [kind, value] of [
    [
      "운영 주소",
      `https://${new URL(env.FOS_PLAYBOOK_BASE_URL).hostname}/guide`,
    ],
    ["운영 주소", "node.dev.internal"],
    ["계정", "username: fixture-operator"],
    ["메일", "fixture@example.org"],
    ["전화번호", "010-0000-0000"],
    ["토큰 또는 비밀값", env.FOS_PLAYBOOK_TOKEN],
    ["토큰 또는 비밀값", `ghp_${"x".repeat(36)}`],
    ["토큰 또는 비밀값", `AKIA${"X".repeat(16)}`],
    ["토큰 또는 비밀값", `sk-proj-${"x".repeat(24)}`],
    ["토큰 또는 비밀값", `sk-${"x".repeat(24)}`],
    ["토큰 또는 비밀값", `sk-or-v1-${"0a".repeat(16)}`],
    ["토큰 또는 비밀값", `sk-unknown-${"x".repeat(24)}`],
    ["비공개 운영 정보", "fixture-only-operator"],
  ]) {
    const api = adminHistory({
      browser: { "PLAYBOOK.md": "# 변경\n" },
      "example-org": { "PLAYBOOK.md": `# 예시\n${value}\n` },
    });
    await assert.rejects(savePlaybook(["--export"], settings, api, root), {
      message: `example-org/PLAYBOOK.md (${kind})`,
    });
    assert.equal(
      readFileSync(join(root, "browser/PLAYBOOK.md"), "utf8"),
      "# 공통\n",
    );
    assert.ok(!existsSync(join(root, "example-org")));
  }
});

test("키 접두사와 비슷한 일반 주소와 macOS 폴더 정보 파일 때문에 내보내기가 멈추지 않는다", async (t) => {
  const root = join(fixture(t).dir, "playbook");
  mkdirSync(join(root, "example-org/references"), { recursive: true });
  for (const dir of [".", "example-org", "example-org/references"])
    writeFileSync(join(root, dir, ".DS_Store"), "");
  const text =
    "https://example.com/asia-pacific-store\nhttps://example.com/sk-telecom-membership-page\n";
  const api = adminHistory({ "example-org": { "PLAYBOOK.md": text } });
  assert.equal(
    await savePlaybook(["--export"], env, api, root),
    "추가 example-org/PLAYBOOK.md",
  );
  assert.equal(
    readFileSync(join(root, "example-org/PLAYBOOK.md"), "utf8"),
    text,
  );
});

test("공개 정보 검사 목록을 읽을 수 없으면 사본을 쓰지 않고 멈춘다", async (t) => {
  const { dir } = fixture(t);
  const root = join(dir, "playbook");
  const api = adminHistory({ browser: { "PLAYBOOK.md": "# 공통\n" } });
  for (const settings of [
    { ...env, PUBLIC_REPO_DENYLIST: join(dir, "missing.txt") },
    { ...env, PUBLIC_REPO_DENYLIST: undefined },
  ]) {
    const home = process.env.HOME;
    process.env.HOME = dir;
    try {
      await assert.rejects(
        savePlaybook(["--export"], settings, api, root),
        /검사 목록을 읽을 수 없다/,
      );
    } finally {
      process.env.HOME = home;
    }
    assert.ok(!existsSync(root));
  }
});

test("사본 경로를 벗어나는 API 응답과 로컬 심볼릭 링크를 거절한다", async (t) => {
  const { dir, file } = fixture(t);
  const root = join(dir, "playbook");
  await assert.rejects(
    savePlaybook(
      ["--export"],
      env,
      adminHistory({
        "example-org": { "PLAYBOOK.md": "# 예시", "../file.md": "밖의 파일" },
      }),
      root,
    ),
    /사이트 목록 응답/,
  );
  assert.ok(!existsSync(root));
  mkdirSync(join(root, "example-org"), { recursive: true });
  symlinkSync(file, join(root, "example-org/PLAYBOOK.md"));
  await assert.rejects(
    savePlaybook(
      ["--export"],
      env,
      adminHistory({
        "example-org": { "PLAYBOOK.md": "# 예시" },
      }),
      root,
    ),
    /일반 파일과 폴더만 둘 수 있다: example-org\/PLAYBOOK\.md/,
  );
  assert.equal(readFileSync(file, "utf8"), content);
});

test("내보내기가 진행 중이면 두 번째 명령은 API를 호출하거나 사본에 쓰지 않는다", async (t) => {
  const root = join(fixture(t).dir, "playbook");
  const api = adminHistory({ browser: { "PLAYBOOK.md": "# 공통" } });
  const pending = Promise.withResolvers<void>();
  const first = savePlaybook(
    ["--export"],
    env,
    async (...args) => {
      await pending.promise;
      return api(...args);
    },
    root,
  );
  try {
    await assert.rejects(
      savePlaybook(["--export"], env, async () => assert.fail(), root),
      /잠금/,
    );
    assert.ok(!existsSync(root));
  } finally {
    pending.resolve();
    await first;
  }
  assert.equal(
    readFileSync(join(root, "browser/PLAYBOOK.md"), "utf8"),
    "# 공통",
  );
});

test("승인 전에는 요청하지 않고 승인한 원문 전체와 읽은 파일 버전으로 저장한다", async (t) => {
  const { edit } = fixture(t);
  const hash = await savePlaybook(edit, {}, async () => assert.fail());
  assert.match(hash, /^[a-f0-9]{64}$/);
  const result = await savePlaybook(
    [...edit, "--apply", hash],
    env,
    async (url, init) => {
      assert.equal(
        url,
        "https://example.invalid/api/v1/admin/task-knowledge/playbooks/example-org?path=references%2Fflow.md",
      );
      assert.equal(init?.method, "PATCH");
      assert.equal(init?.redirect, "error");
      assert.equal(
        new Headers(init?.headers).get("Authorization"),
        "Bearer test-only",
      );
      assert.deepEqual(JSON.parse(String(init?.body)), {
        expectedRevision: 3,
        content,
      });
      return Response.json({
        revision: 4,
        path: "references/flow.md",
        content,
      });
    },
  );
  assert.match(result, /저장했다/);
  assert.ok(!result.includes(content));
});

function writeSite(dir: string) {
  mkdirSync(join(dir, "references"));
  const files = {
    "PLAYBOOK.md":
      "---\nsite: example-org\ntitle: 예시\ndomains: [example.org]\n---\n## 처음 {#start}\n시작한다.",
    "references/access.md": "## 접근 {#access}\n첫 화면을 연다.",
    "references/flow.md": content,
    "references/blocks.md": "## 막힘 {#blocks}\n중단한다.",
    "references/handoff.md": "## 넘김 {#handoff}\n도움을 청한다.",
  };
  for (const [name, text] of Object.entries(files))
    writeFileSync(join(dir, name), text);
  return files;
}

test("제안 없이 등록할 때는 승인한 사이트에 전체 파일을 보내고 충돌해도 덮어쓰지 않는다", async (t) => {
  const { dir } = fixture(t);
  const files = writeSite(dir);
  const args = ["--create", "--site", "example-org", "--dir", dir];
  const hash = await savePlaybook(args, {}, async () => assert.fail());
  const apply = [...args, "--apply", hash];
  await savePlaybook(apply, env, async (url, init) => {
    assert.equal(
      url,
      "https://example.invalid/api/v1/admin/task-knowledge/playbooks/example-org",
    );
    assert.equal(init?.method, "POST");
    assert.deepEqual(JSON.parse(String(init?.body)), { files });
    return new Response(null, { status: 204 });
  });
  await assert.rejects(
    savePlaybook(apply, env, async () => new Response(null, { status: 409 })),
    /409/,
  );
  for (const invalid of [
    args.with(2, "browser"),
    [...args, "--revision", "2"],
    [...args, "--proposal", "1"],
    args.slice(1),
  ])
    await assert.rejects(savePlaybook(invalid), /--site/);
  writeFileSync(join(dir, "references/access.md"), "다른 원문");
  await assert.rejects(
    savePlaybook(apply, env, async () => assert.fail()),
    /승인한 요청/,
  );
});

test("사이트 원문과 버전만 조회하고 브라우저 공통 요령은 본문 파일만 읽는다", async (t) => {
  const files = writeSite(fixture(t).dir);
  for (const site of ["example-org", "browser"]) {
    const paths = site === "browser" ? ["PLAYBOOK.md"] : Object.keys(files);
    const result = await savePlaybook(
      ["--show", "--site", site],
      env,
      async (url, init) => {
        const target = new URL(String(url));
        assert.equal(
          target.pathname,
          "/api/v1/admin/task-knowledge/playbooks/" + site,
        );
        assert.equal(init?.method, "GET");
        assert.equal(init?.body, undefined);
        return Response.json({
          path: target.searchParams.get("path"),
          revision: 3,
          content,
          revisions: ["이전 원문"],
        });
      },
    );
    assert.deepEqual(JSON.parse(result), {
      site,
      files: paths.map((path) => ({ path, revision: 3, content })),
    });
  }
});

test("해당 사이트의 열린 제안만 조회하고 다른 사이트 응답과 조회·저장 옵션 혼용을 거절한다", async () => {
  const args = ["--proposals", "--site", "example-org"];
  const proposal = {
    id: 7,
    revision: 2,
    site: "example-org",
    kind: "NEW_PLAYBOOK",
    section: "flow",
    filePath: null,
    includesHeard: true,
    sectionChanged: false,
    rejectedBefore: true,
    content,
  };
  const result = await savePlaybook(args, env, async (url, init) => {
    assert.equal(
      url,
      "https://example.invalid/api/v1/admin/task-knowledge/proposals?site=example-org",
    );
    assert.equal(init?.method, "GET");
    return Response.json([{ ...proposal, rejectedReason: "지난 검토" }]);
  });
  assert.deepEqual(JSON.parse(result), [proposal]);
  await assert.rejects(
    savePlaybook(args, env, async () =>
      Response.json([{ ...proposal, site: "other" }]),
    ),
    /조회 결과/,
  );
  await assert.rejects(
    savePlaybook(args, env, async () =>
      Response.json([{ ...proposal, includesHeard: undefined }]),
    ),
    /조회 결과/,
    "표시가 빠진 응답을 표시 없는 제안으로 보이지 않는다",
  );
  for (const invalid of [
    [...args, "--apply", "anything"],
    [...args, "--show"],
    [...args, "--create"],
    ["--show", "--site", ".."],
  ])
    await assert.rejects(
      savePlaybook(invalid, env, async () => assert.fail()),
      /--site/,
    );
});

test("새 사이트 제안에는 빠진 파일이 없어야 하며 제안 버전과 필수 원문을 한 번에 보낸다", async (t) => {
  const { dir } = fixture(t);
  const args = ["--proposal", "42", "--revision", "2", "--dir", dir];
  await assert.rejects(savePlaybook(args), /읽을 수 없다/);
  const files = writeSite(dir);
  const hash = await savePlaybook(args);
  await savePlaybook([...args, "--apply", hash], env, async (url, init) => {
    assert.equal(
      url,
      "https://example.invalid/api/v1/admin/task-knowledge/proposals/42/accept",
    );
    assert.equal(init?.method, "POST");
    assert.deepEqual(JSON.parse(String(init?.body)), {
      expectedProposalRevision: 2,
      files,
    });
    return new Response(null, { status: 204 });
  });
});

test("대상이나 버전, 원문이 바뀌거나 인증 정보가 없으면 승인한 요청을 보내지 않는다", async (t) => {
  const { edit, file } = fixture(t);
  const hash = await savePlaybook(edit);
  const apply = ["--apply", hash];
  const never = async () => assert.fail();
  await assert.rejects(savePlaybook([...edit, ...apply], {}, never), /인증/);
  for (const changed of [edit.with(1, "other"), edit.with(-1, "4")])
    await assert.rejects(
      savePlaybook([...changed, ...apply], env, never),
      /승인한 요청/,
    );
  writeFileSync(file, content + "새 안내");
  await assert.rejects(
    savePlaybook([...edit, ...apply], env, never),
    /승인한 요청/,
  );
  for (const invalid of [
    edit.with(1, ".."),
    edit.with(3, "other.md"),
    edit.with(-1, "0"),
    [...edit, "--proposal", "1"],
  ])
    await assert.rejects(savePlaybook(invalid), /--site/);
});

test("충돌과 통신 실패 때 재시도하지 않고 주소, 인증 값, 서버 본문을 숨긴다", async (t) => {
  const { edit } = fixture(t);
  const args = [...edit, "--apply", await savePlaybook(edit)];
  let calls = 0;
  for (const status of [409, 403, 200, 0]) {
    await assert.rejects(
      savePlaybook(args, env, async () => {
        calls++;
        if (!status) throw new Error("example.invalid test-only");
        return new Response("비공개 응답", { status });
      }),
      (error: Error) => {
        assert.match(
          error.message,
          status >= 400 ? new RegExp(String(status)) : /반영 여부/,
        );
        assert.doesNotMatch(
          error.message,
          /example\.invalid|test-only|비공개 응답/,
        );
        return true;
      },
    );
  }
  assert.equal(calls, 4);
});

test("삭제는 검토한 조회 결과의 모든 버전을 승인한 해시와 함께 한 번만 보낸다", async (t) => {
  const { dir } = fixture(t);
  const shown = join(dir, "shown.json");
  const paths = [
    "PLAYBOOK.md",
    "references/access.md",
    "references/flow.md",
    "references/blocks.md",
    "references/handoff.md",
  ];
  const show = (site: string, revision: number, count = paths.length) =>
    writeFileSync(
      shown,
      JSON.stringify({
        site,
        files: paths.slice(0, count).map((path) => ({
          path,
          revision,
          content,
        })),
      }),
    );
  const args = ["--delete", "--site", "example-org", "--file", shown];
  const never = async () => assert.fail();

  show("example-org", 2);
  const hash = await savePlaybook(args, env, never);
  let calls = 0;
  const done = await savePlaybook(
    [...args, "--apply", hash],
    env,
    async (url, init) => {
      calls++;
      assert.equal(
        url,
        "https://example.invalid/api/v1/admin/task-knowledge/playbooks/example-org/delete",
      );
      assert.equal(init?.method, "POST");
      assert.deepEqual(JSON.parse(String(init?.body)), {
        expectedRevisions: Object.fromEntries(paths.map((path) => [path, 2])),
      });
      return new Response(null, { status: 204 });
    },
  );
  assert.equal(calls, 1);
  assert.match(done, /지웠다/);

  show("example-org", 3);
  await assert.rejects(
    savePlaybook([...args, "--apply", hash], env, never),
    /승인한 요청/,
    "버전이 바뀌면 다시 승인받는다",
  );
  show("other", 2);
  await assert.rejects(savePlaybook(args, env, never), /사이트, 경로와 버전/);
  show("example-org", 2, 4);
  await assert.rejects(savePlaybook(args, env, never), /사이트, 경로와 버전/);
  for (const invalid of [
    args.with(2, "browser"),
    [...args, "--create", "--dir", dir],
    [...args, "--revision", "2"],
  ])
    await assert.rejects(savePlaybook(invalid, env, never), /--site/);
});
