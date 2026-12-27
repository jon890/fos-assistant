// 브라우저 중계가 모의 가게용 브라우저를 켠 동안에만 붙이는지, 만들기 요청이 Docker 에 닿는 모양으로 본다.
import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { createServer, type Server } from "node:http";
import type { AddressInfo } from "node:net";
import { networkInterfaces, tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";

import { createProxy } from "./docker-proxy.ts";
import { RequestBlock } from "./request-block.ts";

const POLICY = {
  imagePrefix: "browser:",
  network: "망",
  bindRoot: "/profiles",
};
const CREATE = {
  Image: "browser:1",
  HostConfig: { NetworkMode: "망", Binds: ["/profiles/1:/profile"] },
};
const PROGRAM = "/data/chromium.sh";

const listen = (t: TestContext, server: Server, where: object) =>
  new Promise<AddressInfo>((done) => {
    server.listen(where, () => done(server.address() as AddressInfo));
    t.after(() => server.close());
  });

async function openProxy(t: TestContext) {
  const dir = mkdtempSync(join(tmpdir(), "docker-proxy-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const socket = join(dir, "docker.sock");
  const created: { HostConfig: { Mounts?: object[] } }[] = [];
  const docker = createServer(async (incoming, outgoing) => {
    created.push(JSON.parse((await incoming.toArray()).join("")));
    outgoing.writeHead(201).end("{}");
  });
  await listen(t, docker, { path: socket });
  /** 중계 컨테이너가 다시 켜진 것과 같다. 켜 둔 상태는 파일에만 남는다. */
  const start = async () => {
    const block = new RequestBlock(socket, "망", join(dir, "block.json"));
    const file = join(dir, "store-browser");
    const proxy = createProxy(socket, POLICY, "", block, file);
    const { port } = await listen(t, proxy, { port: 0, host: "0.0.0.0" });
    const ask = async (
      method: string,
      path: string,
      body?: object,
      host = "127.0.0.1",
    ) => {
      const answer = await fetch(`http://${host}:${port}${path}`, {
        method,
        body: body && JSON.stringify(body),
      });
      return { status: answer.status, text: await answer.text() };
    };
    /** 만들기 요청을 보내고 Docker 가 받은 붙이기를 돌려준다. */
    const mounts = async () => {
      await ask("POST", "/containers/create", CREATE);
      return created.pop()!.HostConfig.Mounts;
    };
    return { ask, mounts };
  };
  return start;
}

test("모의 가게용 브라우저는 켠 동안에만 붙고 중계가 다시 켜져도 이어진다", async (t) => {
  const start = await openProxy(t);
  const { ask, mounts } = await start();
  assert.equal(await mounts(), undefined);
  const on = await ask("PUT", "/store-browser", { program: PROGRAM });
  assert.deepEqual(JSON.parse(on.text), { program: PROGRAM });
  const added = [
    {
      Type: "bind",
      Source: PROGRAM,
      Target: "/usr/local/bin/chromium",
      ReadOnly: true,
    },
  ];
  assert.deepEqual(await mounts(), added);
  const again = await start();
  assert.deepEqual(await again.mounts(), added);
  const broken = await again.ask("PUT", "/store-browser");
  assert.equal(broken.status, 500);
  assert.deepEqual(await again.mounts(), added);
  const off = await again.ask("DELETE", "/store-browser");
  assert.deepEqual(JSON.parse(off.text), { program: "" });
  assert.equal(await again.mounts(), undefined);
});

const outside = Object.values(networkInterfaces())
  .flatMap((all) => all ?? [])
  .find((one) => one.family === "IPv4" && !one.internal)?.address;

test(
  "망의 다른 컨테이너는 모의 가게용 브라우저를 켜거나 끄지 못한다",
  { skip: outside ? false : "밖에서 부를 주소가 없다" },
  async (t) => {
    const { ask, mounts } = await (await openProxy(t))();
    const body = { program: PROGRAM };
    const { status } = await ask("PUT", "/store-browser", body, outside);
    assert.equal(status, 403);
    assert.equal(await mounts(), undefined);
  },
);
