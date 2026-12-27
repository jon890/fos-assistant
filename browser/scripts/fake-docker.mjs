// 이미지 검사(probe.ts)의 순서와 판정을 Docker 없이 보려고 docker 명령 자리에 두는 대역이다. probe-run.test.ts 만 쓴다.
//
// 부른 명령마다 이름을 붙여 FAKE_DOCKER_DIR/calls 에 순서대로 적고, FAKE_DOCKER_DIR/answers.json 의 답을 낸다.
// 답은 이름마다 배열이다. 같은 이름을 여러 번 부르면 차례로 내고, 다 쓰면 마지막 답을 되풀이한다.
import fs from "node:fs";
import path from "node:path";

const args = process.argv.slice(2);
const folder = process.env.FAKE_DOCKER_DIR;
const last = args.at(-1);
const env = Object.fromEntries(
  args.flatMap((arg, index) => {
    if (args[index - 1] !== "-e" || !/^PROBE_\w+=/.test(arg)) return [];
    const split = arg.indexOf("=");
    return [[arg.slice(0, split), arg.slice(split + 1)]];
  }),
);
const stdin = args.includes("-i") ? fs.readFileSync(0, "utf8") : "";

/** 표준 입력으로 받은 코드가 어느 검사 파일로 끝나는지 찾는다. */
function imageCheck() {
  const tests = new URL("../tests/image/", import.meta.url);
  return fs
    .readdirSync(tests)
    .filter((name) => name.endsWith(".mjs"))
    .find((name) =>
      stdin.endsWith(fs.readFileSync(new URL(name, tests), "utf8").slice(-120)),
    );
}

function execName() {
  if (env.PROBE_OP) return `service ${env.PROBE_OP} ${env.PROBE_MODE}`;
  if (env.PROBE_ACTION)
    return `${last === "-" ? "tabs" : "inside"} ${env.PROBE_ACTION}`;
  if (env.PROBE_BACKEND) return "denied backend";
  if (last.includes("/sys/fs/cgroup/")) return "cgroup";
  if (last.includes("/json/version")) return "cdp ready";
  if (last.includes("createServer(credentials")) return "secure web";
  if (last.includes("/tmp/probe-server.json")) return "web credentials";
  if (stdin.includes("Page.startScreencast") && env.PROBE_URLS) return "screen";
  return `image ${imageCheck()}`;
}

function runName() {
  if (args.includes("-d")) return env.PROBE_COOKIE ? "run web" : "run backend";
  if (args.includes("find")) return "empty profile";
  if (args.includes("chown"))
    return args.includes("browser:browser") ? "own profile" : "return profile";
  if (last.endsWith("/probe-heap.mjs")) return "install heap";
  return env.PROBE_ADDRESS ? "denied peer" : "write key";
}

function name() {
  if (args[0] === "exec") return execName();
  if (args[0] === "run") return runName();
  if (args[0] === "inspect" && args[1] === "-f")
    return args[2].includes("Health") ? "health" : "running";
  return ["network", "image"].includes(args[0])
    ? args.slice(0, 2).join(" ")
    : args[0];
}

const label = name();
const file = path.join(folder, "calls");
const calls = fs.existsSync(file)
  ? fs
      .readFileSync(file, "utf8")
      .trim()
      .split("\n")
      .map((line) => JSON.parse(line))
  : [];
fs.appendFileSync(file, JSON.stringify({ label, args, stdin }) + "\n");
const answers = JSON.parse(
  fs.readFileSync(path.join(folder, "answers.json"), "utf8"),
)[label];
if (answers) {
  const count = calls.filter((call) => call.label === label).length;
  const answer = answers[Math.min(count, answers.length - 1)];
  if (answer === "FAIL") process.exit(1);
  console.log(typeof answer === "string" ? answer : JSON.stringify(answer));
}
