import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { createServer } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { createInterface } from "node:readline";
import test from "node:test";
import { killGroup } from "../browser/server-group.ts";

// pnpm이 먼저 끝나도 서버가 남는 상황을 재현한다. 손자가 포트를 연 뒤에만 신호를 보낸다.
const listener = `
  const server = require("node:net").createServer();
  server.listen(0, "127.0.0.1", () => console.log(process.pid, server.address().port));
`;

for (const signal of ["SIGINT", "SIGTERM"] as const) {
  for (const groupLeader of [true, false]) {
    test(
      `${groupLeader ? "Playwright 그룹" : "별도 자식 그룹"}에서 ${signal}로 검사를 중단하면 웹 서버의 손자 프로세스가 종료되고 포트를 다시 쓸 수 있다`,
      { timeout: 15000 },
      async (t) => {
        const dir = await mkdtemp(join(tmpdir(), "browser-stop-"));
        t.after(() => rm(dir, { recursive: true, force: true }));
        await writeFile(
          join(dir, "pnpm"),
          `#!/usr/bin/env node
require("node:child_process").spawn(process.execPath, ["-e", ${JSON.stringify(listener)}], {stdio:"inherit"});
`,
          { mode: 0o755 },
        );
        const child = spawn(
          process.execPath,
          [
            join(import.meta.dirname, "../browser/web-server.ts"),
            "0",
            ...(groupLeader ? ["--group-leader"] : []),
          ],
          {
            detached: true,
            env: {
              ...process.env,
              TMPDIR: dir,
              PATH: `${dir}:${process.env.PATH}`,
              BROWSER_WEB_SERVER: "dev",
            },
            stdio: ["ignore", "pipe", "inherit"],
          },
        );
        t.after(() => killGroup(child.pid!, "SIGKILL"));
        const lines = createInterface({ input: child.stdout });
        const [line] = await once(lines, "line", { signal: t.signal });
        const [pid, port] = line.split(" ").map(Number);
        t.after(() => {
          try {
            process.kill(pid, "SIGKILL");
          } catch (error) {
            if ((error as NodeJS.ErrnoException).code !== "ESRCH") throw error;
          }
        });
        const exited = once(child, "exit", { signal: t.signal });
        child.kill(signal);
        await exited;
        await t.waitFor(() => assertStopped(pid));
        // 프로세스 종료를 확인한 직후에도 커널이 포트를 정리하고 있을 수 있다.
        await t.waitFor(
          async () => {
            const probe = createServer();
            probe.listen(port, "127.0.0.1");
            await once(probe, "listening");
            await new Promise<void>((resolve) => probe.close(() => resolve()));
          },
          { timeout: 5000 },
        );
      },
    );
  }
}

// Linux 컨테이너의 PID 1이 종료한 자손을 회수하지 않으면 PID만 남을 수 있다.
async function assertStopped(pid: number) {
  try {
    process.kill(pid, 0);
    if (process.platform === "linux") {
      const stat = await readFile(`/proc/${pid}/stat`, "utf8");
      // 프로세스 이름에도 괄호가 들어갈 수 있어 마지막 닫는 괄호 뒤의 상태를 읽는다.
      if (stat.slice(stat.lastIndexOf(")") + 2).startsWith("Z ")) return;
    }
  } catch (error) {
    const code = (error as NodeJS.ErrnoException).code;
    if (code === "ESRCH") return;
    throw error;
  }
  assert.fail(`서버 프로세스 ${pid}가 아직 실행 중이다.`);
}
