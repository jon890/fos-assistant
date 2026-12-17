import assert from "node:assert/strict";
import {
  mkdirSync,
  mkdtempSync,
  realpathSync,
  rmSync,
  symlinkSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { sandboxCreate } from "./sandbox-proxy.ts";

test("실행 공간은 고른 이미지와 슬롯 망으로만 만들고 주인 폴더와 읽기 전용 첨부만 붙인다", (t) => {
  const root = mkdtempSync(join(realpathSync(tmpdir()), "sandbox-proxy-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const owner = join(root, "workspaces/u1");
  const attachments = `users/${"a".repeat(64)}`;
  const files = join(root, "attachments", attachments);
  mkdirSync(owner, { recursive: true });
  mkdirSync(files, { recursive: true });
  const policy = { root, image: "sandbox:test", network: "slot-sandbox" };
  const host = {
    NetworkMode: policy.network,
    Binds: [
      `${owner}:/workspace`,
      `${files}:/data/attachments/${attachments}:ro`,
    ],
  };
  const input = {
    Image: policy.image,
    Labels: { "hermes-agent": "1", "fos-sandbox-profile": "test" },
    HostConfig: host,
  };
  const created = sandboxCreate(input, policy);
  assert.deepEqual(created?.Labels, {
    ...input.Labels,
    "fos-local-sandbox-slot": policy.network,
  });
  assert.equal(
    sandboxCreate({ ...input, Image: "other:test" }, policy),
    undefined,
  );
  for (const changes of [
    { NetworkMode: "other-slot" },
    { Privileged: true },
    { CapAdd: ["SYS_ADMIN"] },
    { Binds: [`${files}:/data/attachments/${attachments}:rw`] },
    { Binds: ["/elsewhere:/workspace"] },
  ]) {
    assert.equal(
      sandboxCreate({ ...input, HostConfig: { ...host, ...changes } }, policy),
      undefined,
    );
  }

  const link = join(root, "workspaces/u2");
  symlinkSync(owner, link);
  assert.equal(
    sandboxCreate(
      { ...input, HostConfig: { ...host, Binds: [`${link}:/workspace`] } },
      policy,
    ),
    undefined,
  );
});
