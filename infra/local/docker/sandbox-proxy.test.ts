import assert from "node:assert/strict";
import {
  mkdirSync,
  mkdtempSync,
  realpathSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { IncomingMessage, createServer, request } from "node:http";
import { Socket } from "node:net";
import { test } from "node:test";
import {
  readUpgradeBody,
  sandboxCreate,
  scopedSandboxListUrl,
} from "./sandbox-proxy.ts";

test("Docker CLI 의 exec 시작처럼 본문이 붙은 HTTP 전환 요청에서 본문을 읽고 head 를 터널 바이트로 남긴다", async (t) => {
  const seen = new Promise<{ body: string; pending: number }>(
    (resolve, reject) => {
      const server = createServer();
      t.after(() => server.close());
      server.on("upgrade", (incoming, socket, head) => {
        readUpgradeBody(
          incoming,
          head,
          Number(incoming.headers["content-length"]),
        )
          .then(({ body, pending }) => {
            socket.destroy();
            resolve({ body: body.toString(), pending: pending.length });
          })
          .catch(reject);
      });
      server.listen(0, () => {
        const address = server.address();
        if (!address || typeof address === "string")
          return reject(new Error("포트가 없다"));
        const sent = request({
          port: address.port,
          method: "POST",
          path: "/v1.45/exec/" + "a".repeat(64) + "/start",
          headers: {
            connection: "Upgrade",
            upgrade: "tcp",
            "content-type": "application/json",
          },
        });
        sent.on("error", () => {});
        sent.end('{"Detach":false,"Tty":false}');
      });
    },
  );

  assert.deepEqual(await seen, {
    body: '{"Detach":false,"Tty":false}',
    pending: 0,
  });
});

test("본문이 없는 upgrade 요청은 head 전체를 터널 바이트로 보낸다", async () => {
  const result = await readUpgradeBody(
    new IncomingMessage(new Socket()),
    Buffer.from("PING"),
    0,
  );

  assert.equal(result.body.length, 0);
  assert.equal(result.pending.toString(), "PING");
});

test("Docker CLI가 보낸 라벨 조건에 현재 슬롯 라벨을 추가해 컨테이너 목록을 좁힌다", () => {
  const path = "/v1.45/containers/json";
  const filters = {
    label: { "hermes-agent=1": true },
    status: { exited: true },
  };
  const query = new URLSearchParams({
    all: "1",
    filters: JSON.stringify(filters),
  });
  const scoped = new URL(
    scopedSandboxListUrl(`${path}?${query}`, "slot-sandbox")!,
    "http://docker",
  );
  assert.equal(scoped.pathname, path);
  assert.equal(scoped.searchParams.get("all"), "1");
  assert.deepEqual(JSON.parse(scoped.searchParams.get("filters")!), {
    ...filters,
    label: { ...filters.label, "fos-local-sandbox-slot=slot-sandbox": true },
  });
});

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

test("Hermes 가 추가한 스킬과 캐시 폴더는 같은 프로필에 한해 호스트 경로로 바꿔 읽기 전용으로 붙인다", (t) => {
  const root = mkdtempSync(join(realpathSync(tmpdir()), "sandbox-skills-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const skills = join(root, "hermes-home/profiles/test/skills");
  mkdirSync(skills, { recursive: true });
  const images = join(root, "hermes-home/profiles/test/image_cache");
  mkdirSync(images, { recursive: true });
  const policy = { root, image: "sandbox:test", network: "slot-sandbox" };
  const request = (profile: string, bind: string) => ({
    Image: policy.image,
    Labels: { "hermes-agent": "1", "fos-sandbox-profile": profile },
    HostConfig: { NetworkMode: policy.network, Binds: [bind] },
  });
  const fromHermes = "/opt/data/profiles/test/skills:/root/.hermes/skills:ro";
  const result = sandboxCreate(request("test", fromHermes), policy);
  assert.deepEqual((result?.HostConfig as { Binds: string[] }).Binds, [
    `${skills}:/root/.hermes/skills:ro`,
  ]);
  assert.equal(sandboxCreate(request("other", fromHermes), policy), undefined);
  const legacyCache =
    "/opt/data/profiles/test/image_cache:/root/.hermes/cache/images:ro";
  const cacheResult = sandboxCreate(request("test", legacyCache), policy);
  assert.deepEqual((cacheResult?.HostConfig as { Binds: string[] }).Binds, [
    `${images}:/root/.hermes/cache/images:ro`,
  ]);
  assert.equal(sandboxCreate(request("other", legacyCache), policy), undefined);
  assert.equal(
    sandboxCreate(request("test", legacyCache.replace(":ro", ":rw")), policy),
    undefined,
  );
  assert.equal(
    sandboxCreate(
      request("test", "/opt/data/profiles/test:/root/.hermes:ro"),
      policy,
    ),
    undefined,
  );
});

test("게시된 같은 프로필의 스킬 버전만 external_skills에 읽기 전용으로 붙인다", (t) => {
  const root = mkdtempSync(
    join(realpathSync(tmpdir()), "sandbox-external-skills-"),
  );
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const version = "v1700000000000-abcd";
  const source = join(root, "skills/test", version);
  const hermesSource = `/data/skills/test/${version}`;
  mkdirSync(source, { recursive: true });
  writeFileSync(join(source, ".published"), "");
  mkdirSync(join(root, "skills/test/unpublished"), { recursive: true });
  const policy = { root, image: "sandbox:test", network: "slot-sandbox" };
  const create = (
    profile: string,
    bind = `${hermesSource}:/root/.hermes/external_skills/0:ro`,
  ) =>
    sandboxCreate(
      {
        Image: policy.image,
        Labels: { "hermes-agent": "1", "fos-sandbox-profile": profile },
        HostConfig: { NetworkMode: policy.network, Binds: [bind] },
      },
      policy,
    );

  const allowed = create("test");
  assert.deepEqual((allowed?.HostConfig as { Binds: string[] }).Binds, [
    `${source}:/root/.hermes/external_skills/0:ro`,
  ]);
  assert.equal(create("other"), undefined);
  assert.equal(
    create(
      "test",
      `/data/skills/other/${version}:/root/.hermes/external_skills/0:ro`,
    ),
    undefined,
  );
  assert.equal(
    create("test", `${hermesSource}:/root/.hermes/external_skills/0:rw`),
    undefined,
  );
  assert.equal(
    create("test", `${hermesSource}:/root/.hermes/external_skills/current:ro`),
    undefined,
  );
  assert.equal(
    create(
      "test",
      "/data/skills/test/unpublished:/root/.hermes/external_skills/0:ro",
    ),
    undefined,
  );
});
