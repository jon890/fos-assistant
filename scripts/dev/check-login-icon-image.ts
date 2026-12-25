import { execFileSync } from "node:child_process";
import { mkdtempSync, renameSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";

const { values } = parseArgs({ options: { image: { type: "string" } } });
if (!values.image) throw new Error("--image에 빌드한 서버 이미지를 지정한다.");
const image = values.image;
const workspace = mkdtempSync(join(tmpdir(), "fos-login-icon-image-"));
const classFolder = "com/bifos/assistant/browser/login/domain/";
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
  const library = (name: string) => {
    const found = entries
      .split("\n")
      .filter((entry) =>
        new RegExp(`^BOOT-INF/lib/${name}(?:-[^/]+)?\\.jar$`).test(entry),
      );
    const [jar] = found;
    if (!jar || found.length !== 1)
      throw new Error(`서버 실행 JAR의 ${name} 라이브러리를 찾을 수 없다.`);
    execFileSync("jar", ["xf", "app.jar", jar], { cwd: workspace });
    return jar;
  };
  const coreJar = library("core");
  // SVG 는 서버가 싣는 것과 같은 라이브러리로 그린다.
  renameSync(join(workspace, library("jsvg")), join(workspace, "jsvg.jar"));
  const classEntries = execFileSync("jar", ["tf", coreJar], {
    cwd: workspace,
    encoding: "utf8",
  })
    .split("\n")
    .filter((entry) => entry.startsWith(`${classFolder}SiteIcon`));
  execFileSync("jar", ["xf", coreJar, ...classEntries], { cwd: workspace });
  execFileSync("javac", ["-cp", ".", "-d", ".", driver], {
    cwd: workspace,
    stdio: "inherit",
  });
  const fixture = execFileSync(
    "tar",
    ["-cf", "-", "-C", workspace, "com", "jsvg.jar"],
    {
      env: { ...process.env, COPYFILE_DISABLE: "1" },
    },
  );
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
      "/probe:rw,exec,mode=1777,size=2m",
      "--entrypoint",
      "sh",
      image,
      "-ec",
      `tar -xf - -C /probe && exec java -Djava.awt.headless=true -cp /probe:/probe/jsvg.jar ${driverName}`,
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
