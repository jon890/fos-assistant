import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";

const { values } = parseArgs({ options: { image: { type: "string" } } });
if (!values.image) throw new Error("--image에 빌드한 서버 이미지를 지정한다.");
const image = values.image;
const workspace = mkdtempSync(join(tmpdir(), "fos-login-icon-image-"));
const classEntry = "com/bifos/assistant/browser/login/domain/SiteIconPng.class";
const driverName = "com.bifos.assistant.browser.login.LoginIconImageProbe";
const driver = fileURLToPath(
  new URL(
    "../../backend/core/src/testFixtures/java/com/bifos/assistant/browser/login/LoginIconImageProbe.java",
    import.meta.url,
  ),
);

let container: string | undefined;
try {
  container = execFileSync("docker", ["create", "--network", "none", image], {
    encoding: "utf8",
  }).trim();
  execFileSync("docker", [
    "cp",
    `${container}:/app/app.jar`,
    join(workspace, "app.jar"),
  ]);
  const entries = execFileSync("jar", ["tf", "app.jar"], {
    cwd: workspace,
    encoding: "utf8",
  });
  const coreJars = entries
    .split("\n")
    .filter((entry) => /^BOOT-INF\/lib\/core(?:-[^/]+)?\.jar$/.test(entry));
  const [coreJar] = coreJars;
  if (!coreJar || coreJars.length !== 1)
    throw new Error("서버 실행 JAR의 core 라이브러리를 찾을 수 없다.");
  execFileSync("jar", ["xf", "app.jar", coreJar], { cwd: workspace });
  execFileSync("jar", ["xf", coreJar, classEntry], { cwd: workspace });
  execFileSync("javac", ["-cp", ".", "-d", ".", driver], {
    cwd: workspace,
    stdio: "inherit",
  });
  const fixture = execFileSync("tar", ["-cf", "-", "-C", workspace, "com"], {
    env: { ...process.env, COPYFILE_DISABLE: "1" },
  });
  execFileSync(
    "docker",
    [
      "run",
      "--rm",
      "-i",
      "--network",
      "none",
      "--read-only",
      "--tmpfs",
      "/probe:rw,exec,mode=1777,size=1m",
      "--entrypoint",
      "sh",
      image,
      "-ec",
      `tar -xf - -C /probe && exec java -Djava.awt.headless=true -cp /probe ${driverName}`,
    ],
    { input: fixture, stdio: ["pipe", "inherit", "inherit"] },
  );
} finally {
  try {
    if (container) execFileSync("docker", ["rm", container]);
  } finally {
    rmSync(workspace, { recursive: true, force: true });
  }
}
