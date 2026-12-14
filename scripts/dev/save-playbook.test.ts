import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test, type TestContext } from "node:test";

import { savePlaybook } from "./save-playbook.ts";

const env = {
  FOS_PLAYBOOK_BASE_URL: "https://example.invalid/",
  FOS_PLAYBOOK_TOKEN: "test-only",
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

test("새 사이트 제안에는 빠진 파일이 없어야 하며 제안 버전과 필수 원문을 한 번에 보낸다", async (t) => {
  const { dir } = fixture(t);
  const args = ["--proposal", "42", "--revision", "2", "--dir", dir];
  await assert.rejects(savePlaybook(args), /읽을 수 없다/);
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
