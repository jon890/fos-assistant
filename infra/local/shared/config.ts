// 로컬 실제 검증 스택의 이름, 포트, 자리, 사용자 파일 검사다. 실행하는 쪽은 infra/local/local-stack.ts 다.
// 여기 적은 이름과 포트는 이 맥에서만 쓰는 로컬 값이고 운영 값과 관계없다. 컨테이너 구성은 compose.yml 이 갖는다.
import { randomUUID } from "node:crypto";
import {
  closeSync,
  existsSync,
  linkSync,
  mkdirSync,
  openSync,
  readFileSync,
  readdirSync,
  rmSync,
  statSync,
  writeFileSync,
} from "node:fs";
import { homedir } from "node:os";
import { spawnSync } from "node:child_process";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import {
  requireOrdinaryDataRoot,
  requireOrdinarySlotName,
} from "./disposable-namespace.ts";

/** compose 의 서비스 이름과 컨테이너 이름이다. `logs` 가 받는 대상이다. */
export const SERVICES = [
  "mysql",
  "docker-proxy",
  "hermes",
  "backend",
  "web",
] as const;
/** Control Plane 이 브라우저 컨테이너에 붙이는 라벨이다(DockerProxyBrowserRuntime). `down` 이 이 라벨과 망으로 찾는다. */
export const BROWSER_LABEL = "fos-browser";

/** 기본 슬롯이 아닌 슬롯을 몇 개까지 나눠 줄지다. 포트와 망 주소가 이 범위 안에서 겹치지 않는다. */
export const MAX_SLOTS = 20;
const SLOT_NAME = /^[a-z][a-z0-9-]{0,19}$/;
const SHARE_ROOT = join(homedir(), ".local/share/fos-assistant");
/** 기본 슬롯의 데이터 자리다. 다른 슬롯의 Hermes 가 여기 있는 Codex 로그인을 함께 쓴다. */
export const DEFAULT_DATA_ROOT =
  process.env.FOS_LOCAL_STACK_HOME ?? join(SHARE_ROOT, "local-stack");
/**
 * Codex 로그인 파일(auth.json, auth.lock)만 두는 공용 폴더다. 기본 슬롯 Hermes 집 아래 codex-auth 다.
 * 각 슬롯 Hermes 집의 같은 이름 파일은 상대 링크 codex-auth/<이름> 이다. 기본 슬롯은 Hermes 집을 통째로 붙이므로
 * 이 폴더 마운트가 없는 옛 compose 로 다시 만들어도 링크가 풀린다. 다른 슬롯은 이 폴더만 자기 Hermes 집의 같은 자리에 붙인다.
 */
export const CODEX_AUTH_ROOT =
  process.env.FOS_LOCAL_CODEX_AUTH ??
  join(DEFAULT_DATA_ROOT, "hermes-home", "codex-auth");
/** 슬롯끼리 이미지와 jar 빌드를 한 번에 하나만 하게 하는 잠금 폴더다. */
export const BUILD_LOCK = join(SHARE_ROOT, "local-stack-build.lock");
/** 새 슬롯의 메모리 검사부터 compose up 까지를 슬롯끼리 한 번에 하나만 하게 하는 잠금 폴더다. */
export const SLOT_START_LOCK = join(SHARE_ROOT, "local-stack-start.lock");
/** `remove-owned` 끼리 한 번에 하나만 돌게 하는 잠금 폴더다. */
export const SLOT_REMOVE_LOCK = join(SHARE_ROOT, "local-stack-remove.lock");
/** 회귀 평가의 슬롯별 잠금과 이 머신의 자리 잠금을 두는 폴더다. 워크트리가 달라도 같은 곳을 본다. */
export const EVAL_LOCK_ROOT = join(SHARE_ROOT, "local-regress-eval");
/** 이 머신에서 함께 돌 수 있는 평가 수다. 한 건의 부담은 infra/local/README.md 의 "띄우는 구간과 평가 구간" 에 쟀다. */
export const EVAL_SEATS = 3;
/** 쉬게 한 provider 를 적는 파일이다. 모든 슬롯의 감시가 같은 파일을 읽는다. 쓰는 쪽은 `local-stack.ts rest` 다. */
export const REST_FILE = join(SHARE_ROOT, "local-stack-rest.json");
/** 기본 슬롯이 아닌 슬롯의 데이터 자리와 번호 표가 있는 곳이다. */
export const SLOTS_ROOT = join(SHARE_ROOT, "local-stack-slots");

/**
 * 스택 한 벌의 이름, 망, 포트, 데이터 자리다. 슬롯마다 compose 프로젝트가 달라 여러 벌을 함께 띄울 수 있다.
 * 기본 슬롯은 슬롯이 생기기 전 이름과 포트 그대로다. 망 안의 서비스 이름(fos-local-backend 등)은 슬롯마다
 * 망 별칭으로 같게 두어 Control Plane local profile 과 Hermes plugin 묶음의 주소를 바꾸지 않는다.
 */
export type Slot = {
  name: string;
  /** 0 은 기본 슬롯이다. 포트와 망 주소를 이 번호로 정한다. */
  index: number;
  project: string;
  containerPrefix: string;
  network: string;
  subnet: string;
  /** Control Plane 의 고정 주소다. 브라우저 컨테이너가 이 주소에서 온 연결만 받는다. */
  backendAddress: string;
  mysqlVolume: string;
  webPort: number;
  backendPort: number;
  dataRoot: string;
};

/** 그 번호의 슬롯이 쓰는 Docker 망 대역이다. */
function slotSubnet(index: number): string {
  return `10.247.${73 + index}.0/24`;
}

/** IPv4 대역 `a.b.c.d/n` 의 처음과 끝 주소다. IPv4 대역이 아니면 undefined 다. */
function ipv4Range(cidr: string): [number, number] | undefined {
  const match = cidr.match(/^(\d+)\.(\d+)\.(\d+)\.(\d+)\/(\d+)$/);
  if (!match) return undefined;
  const [a, b, c, d, bits] = match.slice(1).map(Number);
  const address = ((a << 24) | (b << 16) | (c << 8) | d) >>> 0;
  const size = 2 ** (32 - bits);
  const first = address - (address % size);
  return [first, first + size - 1];
}

function overlaps(left: string, right: string): boolean {
  const a = ipv4Range(left);
  const b = ipv4Range(right);
  return a !== undefined && b !== undefined && a[0] <= b[1] && b[0] <= a[1];
}

/** Docker 에 있는 망 하나의 이름과 대역이다. */
export type NetworkSubnet = { network: string; subnet: string };

/**
 * Docker 에 지금 있는 망의 대역이다. Docker 를 부르지 못하면 빈 목록이라 번호 표만 보고 잡는다.
 * 그때의 실패는 뒤의 compose 가 알린다.
 */
export function dockerSubnets(): NetworkSubnet[] {
  const ids = spawnSync("docker", ["network", "ls", "-q"], {
    encoding: "utf-8",
  });
  if (ids.status !== 0) return [];
  const inspected = spawnSync(
    "docker",
    ["network", "inspect", ...ids.stdout.split("\n").filter(Boolean)],
    { encoding: "utf-8" },
  );
  // 목록을 읽은 사이 지워진 망이 있으면 exit 1 이지만 남은 망은 표준 출력에 나온다
  try {
    const networks = JSON.parse(inspected.stdout) as {
      Name: string;
      IPAM?: { Config?: { Subnet?: string }[] | null };
    }[];
    return networks.flatMap((network) =>
      (network.IPAM?.Config ?? []).map((config) => ({
        network: network.Name,
        subnet: config.Subnet ?? "",
      })),
    );
  } catch {
    return [];
  }
}

/** 번호로 슬롯 값을 만든다. 포트는 web 47300+번호, Control Plane 47380+번호라 MAX_SLOTS 안에서 겹치지 않는다. */
export function slotValues(name: string, index: number): Slot {
  if (index === 0) {
    return {
      name: "default",
      index,
      project: "fos-local",
      containerPrefix: "fos-local-",
      network: "fos-local",
      subnet: "10.247.73.0/24",
      backendAddress: "10.247.73.10",
      mysqlVolume: "fos-local-mysql",
      // 환경 변수로 포트를 바꾸는 것은 기본 슬롯만 받는다. 모든 슬롯에 같은 값이 가면 포트가 겹친다
      webPort: Number(process.env.FOS_LOCAL_WEB_PORT ?? "47300"),
      backendPort: Number(process.env.FOS_LOCAL_BACKEND_PORT ?? "47380"),
      dataRoot: DEFAULT_DATA_ROOT,
    };
  }
  return {
    name,
    index,
    project: `fos-local-${name}`,
    containerPrefix: `fos-local-${name}-`,
    network: `fos-local-${name}`,
    subnet: slotSubnet(index),
    backendAddress: `10.247.${73 + index}.10`,
    mysqlVolume: `fos-local-${name}-mysql`,
    webPort: 47300 + index,
    backendPort: 47380 + index,
    dataRoot: join(SLOTS_ROOT, name),
  };
}

/**
 * 슬롯 이름의 번호를 찾고, 없으면 비어 있는 가장 작은 번호를 잡는다. 번호 표는 `.claims/<번호>` 파일 하나가 한 칸이고
 * 내용이 슬롯 이름이다. 칸을 hard link 로 만들어(이미 있으면 실패한다) 두 worker 가 같은 번호를 동시에 잡지 못한다.
 * 같은 이름을 두 프로세스가 동시에 잡으면 서로 다른 번호를 하나씩 만들 수 있다. 그래서 잡은 뒤 다시 읽어 그 이름의
 * 가장 작은 번호를 쓰고 자기가 만든 큰 번호는 지운다. 둘 다 쓴 뒤에 읽으므로 둘 다 같은 번호에 닿는다.
 *
 * 새 번호는 `subnets` 가 돌려준 다른 망의 대역과 겹치면 건너뛴다. 이미 잡은 번호는 바꾸지 않는다.
 */
export function claimSlotIndex(
  name: string,
  root: string = SLOTS_ROOT,
  subnets: () => NetworkSubnet[] = () => [],
): number {
  requireOrdinarySlotName(name);
  requireOrdinarySlotDataRoot(join(root, name));
  const claims = join(root, ".claims");
  requireOrdinaryDataRoot(claims);
  mkdirSync(claims, { recursive: true });
  const existing = claimedIndexes(claims, name);
  if (existing.length > 0) return existing[0];
  // 이 슬롯 이름의 망은 compose 가 다시 쓰므로 겹침에서 뺀다
  const used = subnets().filter(
    ({ network }) => network !== `fos-local-${name}`,
  );
  for (let index = 1; index <= MAX_SLOTS; index++) {
    if (used.some(({ subnet }) => overlaps(subnet, slotSubnet(index))))
      continue;
    // 내용을 다 쓴 임시 파일을 그 번호 이름으로 hard link 한다. 다른 프로세스가 내용이 빈 칸을 읽는 틈이 없다
    const draft = join(claims, `.draft-${randomUUID()}`);
    const fd = openSync(draft, "wx", 0o666);
    try {
      try {
        writeFileSync(fd, name);
      } finally {
        closeSync(fd);
      }
      linkSync(draft, join(claims, String(index)));
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== "EEXIST") throw error;
      continue;
    } finally {
      rmSync(draft, { force: true });
    }
    const lowest = claimedIndexes(claims, name)[0];
    if (lowest !== index) rmSync(join(claims, String(index)), { force: true });
    return lowest;
  }
  throw new Error(
    `슬롯 ${MAX_SLOTS}개의 번호나 망 대역이 모두 쓰이고 있다. 안 쓰는 슬롯을 local-stack.ts --slot <이름> remove 로 지운다`,
  );
}

/** 기본 슬롯과 번호를 잡은 모든 슬롯이다. 번호를 새로 잡지 않는다. */
export function knownSlots(root: string = SLOTS_ROOT): Slot[] {
  const claims = join(root, ".claims");
  requireOrdinaryDataRoot(claims);
  const found = [slotValues("default", 0)];
  for (const entry of existsSync(claims) ? readdirSync(claims) : []) {
    if (!/^\d+$/.test(entry)) continue;
    let name: string;
    try {
      requireOrdinaryDataRoot(join(claims, entry));
      name = readFileSync(join(claims, entry), "utf-8").trim();
    } catch {
      continue;
    }
    found.push(slotValues(name, Number(entry)));
  }
  return found;
}

/** 번호 표에서 그 번호가 아직 이 슬롯의 것인지다. 기본 슬롯은 번호 표를 쓰지 않아 늘 참이다. */
export function holdsSlotIndex(slot: Slot, root: string = SLOTS_ROOT): boolean {
  return (
    slot.index === 0 ||
    knownSlots(root).some(
      ({ name, index }) => name === slot.name && index === slot.index,
    )
  );
}

/** 그 이름이 잡은 번호를 작은 것부터 돌려준다. 읽는 사이 지워진 칸은 건너뛴다. */
function claimedIndexes(claims: string, name: string): number[] {
  const found: number[] = [];
  for (const entry of readdirSync(claims)) {
    if (!/^\d+$/.test(entry)) continue;
    let owner: string;
    try {
      requireOrdinaryDataRoot(join(claims, entry));
      owner = readFileSync(join(claims, entry), "utf-8").trim();
    } catch {
      continue;
    }
    if (owner === name) found.push(Number(entry));
  }
  return found.sort((a, b) => a - b);
}

/** 슬롯 이름을 슬롯 값으로 바꾼다. default 가 기본 슬롯이다. */
export function resolveSlot(name: string): Slot {
  requireOrdinarySlotName(name);
  requireOrdinaryDataRoot(DEFAULT_DATA_ROOT);
  requireOrdinaryControlDirectory(CODEX_AUTH_ROOT);
  if (name === "default") {
    requireOrdinarySlotDataRoot(DEFAULT_DATA_ROOT);
    return slotValues("default", 0);
  }
  if (!SLOT_NAME.test(name))
    throw new Error(
      `슬롯 이름 ${JSON.stringify(name)} 은 소문자로 시작하는 소문자, 숫자, - 20자 이하여야 한다`,
    );
  return slotValues(name, claimSlotIndex(name, SLOTS_ROOT, dockerSubnets));
}

/**
 * 명령줄의 `--slot <이름>` 또는 `--slot=<이름>` 값이다. 없으면 환경 변수 FOS_LOCAL_SLOT 이다.
 * `--slot` 만 있고 이름이 없으면 빈 글자다. 아예 주지 않은 것과 구분한다.
 */
export function slotArgument(argv: string[]): string | undefined {
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === "--slot") return argv[i + 1] ?? "";
    if (argv[i].startsWith("--slot=")) return argv[i].slice("--slot=".length);
  }
  return process.env.FOS_LOCAL_SLOT;
}

/** `--slot` 과 그 값을 뺀 인자다. 나머지 인자를 그대로 compose 나 parseArgs 에 넘길 때 쓴다. */
export function withoutSlotArgument(argv: string[]): string[] {
  const rest: string[] = [];
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === "--slot") i++;
    else if (!argv[i].startsWith("--slot=")) rest.push(argv[i]);
  }
  return rest;
}

/** 이 파일이 든 체크아웃의 root 다. git 이 없을 때 메인 체크아웃 root 대신 쓴다. */
export const SOURCE_ROOT = resolve(
  dirname(fileURLToPath(import.meta.url)),
  "../../..",
);

/** git 의 연결된 워크트리면 참이다. 메인 체크아웃의 `.git` 은 폴더이고 연결된 워크트리의 `.git` 은 파일이다. */
function isLinkedWorktree(root: string): boolean {
  return (
    statSync(join(root, ".git"), { throwIfNoEntry: false })?.isFile() ?? false
  );
}

/**
 * 받은 값에서 쓸 슬롯 이름을 정한다. 이름이 없으면 메인 체크아웃만 기본 슬롯을 쓴다.
 * 연결된 워크트리에는 전용 슬롯을 쓰는 worker 가 있다. 이름을 빠뜨린 검증 스크립트가 사용자가 쓰는 기본 슬롯에
 * 요청을 보내 예약을 만든 일이 있어, 거기서는 기본 슬롯도 이름을 적어야 쓴다.
 */
function chosenSlotName(given: string | undefined, root: string): string {
  if (given?.trim() === "")
    throw new Error(
      "슬롯 이름이 비어 있다. --slot 이나 FOS_LOCAL_SLOT 에 이름을 준다. 기본 슬롯은 default 다",
    );
  if (given !== undefined) return given;
  if (isLinkedWorktree(root))
    throw new Error(
      [
        `연결된 워크트리(${root})에서는 어느 슬롯을 쓸지 적어야 한다. 사용자가 쓰는 기본 슬롯을 실수로 건드리지 않으려는 것이다.`,
        "  전용 슬롯: 명령이나 스크립트 뒤에 --slot <이름> 을 붙인다",
        "  기본 슬롯: 꼭 기본 슬롯이어야 할 때만 --slot default 를 붙인다",
        "  인자를 받지 않는 스크립트는 환경 변수 FOS_LOCAL_SLOT 으로 같은 이름을 준다",
      ].join("\n"),
    );
  return "default";
}

/**
 * 이 프로세스가 다루는 슬롯이다. local-stack.ts 와 local-regress.ts 가 같은 `--slot` 을 받아 같은 스택을 본다.
 * 명령 인자에서 바로 읽어 두 입구와 그 사이의 자식 프로세스가 같은 값을 쓰게 한다.
 * 불러올 때 정하므로 api.ts 만 import 한 스크립트도 슬롯을 정하지 못하면 요청을 보내기 전에 멈춘다.
 */
export const SLOT = resolveSlot(
  chosenSlotName(slotArgument(process.argv.slice(2)), SOURCE_ROOT),
);
export const CONTAINER_PREFIX = SLOT.containerPrefix;
export const NETWORK = SLOT.network;

/** 맥에서 여는 포트다. 127.0.0.1 에만 연다. */
export const WEB_PORT = SLOT.webPort;
export const BACKEND_PORT = SLOT.backendPort;

/**
 * 메인 체크아웃의 root 다. 워크트리에서 불러도 같은 자리다(git common dir 의 부모).
 * git 이 없거나 저장소 밖이면 이 파일 기준의 저장소 root 를 쓴다.
 */
function mainCheckoutRoot(): string {
  const here = SOURCE_ROOT;
  const common = spawnSync(
    "git",
    ["rev-parse", "--path-format=absolute", "--git-common-dir"],
    { cwd: here, encoding: "utf-8" },
  );
  return common.status === 0 ? dirname(common.stdout.trim()) : here;
}

/** Langfuse 화면 포트다. 켰을 때만 127.0.0.1 에 연다. 띄우는 쪽은 langfuse.ts 다. Langfuse 는 기본 슬롯만 쓴다. */
export const LANGFUSE_PORT = Number(
  process.env.FOS_LOCAL_LANGFUSE_PORT ?? "47330",
);

/**
 * 사용자가 채우는 파일이다. 메인 체크아웃 root 의 `.env.local`(.gitignore 에 있다)이고 모든 워크트리와 슬롯이 함께 읽는다.
 * 스택은 칸이 있는지만 보고 값을 출력하지 않는다. FOS_LOCAL_ENV 로 바꾼다.
 */
export const USER_ENV_FILE =
  process.env.FOS_LOCAL_ENV ?? join(mainCheckoutRoot(), ".env.local");
/** 로컬 데이터와 만든 비밀값, 내려받은 원본을 두는 자리다. 저장소 밖이고 슬롯마다 따로다. */
export const DATA_ROOT = SLOT.dataRoot;

/**
 * 사용자 파일의 필수 칸과 뜻이다. 빠지면 이 목록을 보여 주고 멈춘다.
 * 모델 계정은 여기 넣지 않는다. 운영과 같이 Claude 구독은 web 의 AI 구독 화면, Codex 는 Hermes root 로그인으로 넣는다.
 */
export const REQUIRED_FIELDS: Record<string, string> = {
  ASSISTANT_FIRST_ADMIN_EMAIL: "로컬 web 에 관리자로 들어갈 Google 계정 주소",
};

/**
 * 비어도 뜨는 칸이다. 회귀 실행기는 로컬 JWT 로 관리자 토큰을 만들어 Google 로그인 없이 돈다.
 * 비면 로컬 web 의 Google 로그인만 꺼진다.
 */
export const GOOGLE_FIELDS: Record<string, string> = {
  AUTH_GOOGLE_ID: `Google OAuth 웹 클라이언트 id. 승인된 리디렉션 URI 에 http://localhost:${WEB_PORT}/api/auth/callback/google 을 넣는다`,
  AUTH_GOOGLE_SECRET: "위 클라이언트의 secret",
};

/**
 * web 컨테이너에 줄 Google 칸이다. web 은 값이 비면 모든 화면이 500 이라 빈 칸에는 슬롯에 관계없이 자리표시자를 넣는다.
 * 그때 Google 로그인은 되지 않고, 화면에는 `local-stack.ts open` 의 세션 쿠키로 들어간다.
 */
export function googleWebEnv(
  user: Map<string, string>,
): Record<string, string> {
  return Object.fromEntries(
    Object.keys(GOOGLE_FIELDS).map((key) => [
      key,
      user.get(key) || "local-slot-placeholder",
    ]),
  );
}

/** 평가 전용 사용자의 주소다. 제품의 DeployCheckItems.EMAIL 과 같다. */
export const EVALUATION_EMAIL = "evaluation@quality.invalid";

/** 로컬 가짜 시세(infra/local/fake-plugins/gasang-securities)의 지어낸 계좌 순번이다. 증권사에 없는 값이다. */
export const FAKE_ACCOUNT_SEQ = "9900000000000000001";

/**
 * 주문을 준비할 수 있는 계좌다. 셸에서 계좌 순번을 줄 때만 로컬 관리자에게 연다.
 * 기본 슬롯에는 사용자의 실제 연결이 있을 수 있어 열지 않는다.
 * 가짜 시세의 지어낸 계좌는 어느 슬롯에서든 평가 사용자에게만 연다. 승인 카드가 뜨는지 보는 문항이 쓴다.
 * 평가 사용자의 금융 승인은 서버가 거절하고 가짜 서버의 주문 도구는 늘 실패하므로 주문은 나가지 않는다.
 */
export function financialAccountEnv(
  slotIndex: number,
  account: string | undefined,
  email: string,
): Record<string, string> {
  const accounts = [`${FAKE_ACCOUNT_SEQ}:${EVALUATION_EMAIL}`];
  if (!account)
    return { ASSISTANT_FINANCIAL_ALLOWED_ACCOUNTS: accounts.join(",") };
  if (slotIndex === 0)
    throw new Error(
      "FOS_LOCAL_FINANCIAL_ACCOUNT 는 기본 슬롯에서 쓰지 않는다. --slot 으로 만든 슬롯에서 대역 연결로 돌린다",
    );
  if (!/^[0-9]{1,19}$/.test(account))
    throw new Error("FOS_LOCAL_FINANCIAL_ACCOUNT 는 계좌 순번(숫자)이다");
  accounts.push(`${account}:${email}`);
  return { ASSISTANT_FINANCIAL_ALLOWED_ACCOUNTS: accounts.join(",") };
}

/** `KEY=VALUE` 줄만 읽는다. 따옴표 하나로 감싼 값은 벗긴다. 주석과 빈 줄은 건너뛴다. */
export function parseEnvFile(text: string): Map<string, string> {
  const values = new Map<string, string>();
  for (const raw of text.split("\n")) {
    const line = raw.trim();
    if (line === "" || line.startsWith("#")) continue;
    const at = line.indexOf("=");
    if (at <= 0) continue;
    const key = line
      .slice(0, at)
      .replace(/^export\s+/, "")
      .trim();
    let value = line.slice(at + 1).trim();
    if (
      value.length >= 2 &&
      (value[0] === '"' || value[0] === "'") &&
      value.at(-1) === value[0]
    )
      value = value.slice(1, -1);
    values.set(key, value);
  }
  return values;
}

/** 그룹이나 다른 사람이 읽을 수 있는 파일이면 참이다. 사용자 파일은 mode 600 이어야 한다. */
export function loosePermissions(file: string): boolean {
  return (statSync(file).mode & 0o077) !== 0;
}

/** 비었거나 없는 칸 이름이다. 값은 돌려주지 않는다. */
export function missingFields(
  values: Map<string, string> | null,
  fields: Record<string, string> = REQUIRED_FIELDS,
): string[] {
  return Object.keys(fields).filter((key) => !(values?.get(key) ?? "").trim());
}

/** 칸이 빠졌을 때 보여 줄 안내다. 값은 담지 않는다. */
export function missingMessage(file: string, missing: string[]): string {
  const lines = [
    `사용자 파일 ${file} 에 아래 칸을 채운 뒤 다시 실행한다. 파일은 mode 600 으로 둔다.`,
  ];
  for (const key of missing) lines.push(`  ${key}=  # ${REQUIRED_FIELDS[key]}`);
  return lines.join("\n");
}

/** Google 칸이 비었을 때 띄우기 전에 보여 줄 경고다. 값은 담지 않는다. */
export function googleOffWarning(file: string, missing: string[]): string {
  const lines = [
    `경고: 로컬 web 의 Google 로그인은 꺼짐. 회귀 실행은 그대로 된다. 켜려면 ${file} 에 아래 칸을 채우고 다시 up 한다.`,
  ];
  for (const key of missing) lines.push(`  ${key}=  # ${GOOGLE_FIELDS[key]}`);
  return lines.join("\n");
}

/** 데이터 자리다. compose.yml 이 `${FOS_LOCAL_STACK_HOME}` 아래 같은 이름으로 붙인다. */
export function dataPaths(root: string = DATA_ROOT) {
  return {
    root,
    src: join(root, "src"),
    secrets: join(root, "secrets"),
    run: join(root, "run"),
    logs: join(root, "logs"),
    hermesHome: join(root, "hermes-home"),
    backend: join(root, "backend"),
    attachments: join(root, "attachments"),
    artifacts: join(root, "artifacts"),
    workspaces: join(root, "workspaces"),
    sandboxHomes: join(root, "sandbox-homes"),
    connectorOutput: join(root, "connector-output"),
    skills: join(root, "skills"),
    browserProfiles: join(root, "browser-profiles"),
    profileKeys: join(root, "profile-keys"),
    pricing: join(root, "pricing"),
    connectors: join(root, "connectors"),
    bundles: join(root, "quality-bundles"),
    langfuse: join(root, "langfuse"),
  };
}

/** 제어 폴더 안의 링크도 보되 일반 첨부·작업 파일의 전체 트리를 읽지는 않는다. */
export function requireOrdinaryControlFile(file: string): void {
  requireOrdinaryDataRoot(file);
  const stat = statSync(file, { throwIfNoEntry: false });
  if (stat?.isFile() && stat.nlink > 1)
    throw new Error("일반 슬롯 제어 파일의 hard link 는 쓸 수 없다");
}

function requireOrdinaryControlDirectory(path: string): void {
  requireOrdinaryDataRoot(path);
  if (!statSync(path, { throwIfNoEntry: false })?.isDirectory()) return;
  for (const entry of readdirSync(path, { withFileTypes: true })) {
    if (!entry.isFile() && !entry.isSymbolicLink()) continue;
    const file = join(path, entry.name);
    requireOrdinaryControlFile(file);
  }
}

/** 실제 compose 마운트와 스택이 직접 쓰는 제어 위치를 확인한 뒤에만 일반 슬롯을 연다. */
export function requireOrdinarySlotDataRoot(root: string): void {
  const paths = dataPaths(root);
  for (const path of Object.values(paths)) requireOrdinaryDataRoot(path);
  for (const path of [
    paths.run,
    paths.secrets,
    paths.hermesHome,
    join(paths.hermesHome, "codex-auth"),
    join(paths.hermesHome, "profiles"),
    paths.src,
    join(paths.src, "providers"),
    paths.profileKeys,
    paths.langfuse,
    paths.pricing,
    paths.logs,
    paths.backend,
    paths.bundles,
  ])
    requireOrdinaryControlDirectory(path);
  // 모델 경로와 Langfuse 는 실제 profile 의 config.yaml 및 plugin 경로를 바꾼다.
  // 사용자 작업 파일 전체가 아닌 쓰기 대상과 그 부모만 확인한다.
  const profiles = join(paths.hermesHome, "profiles");
  if (statSync(profiles, { throwIfNoEntry: false })?.isDirectory()) {
    for (const name of readdirSync(profiles)) {
      const profile = join(profiles, name);
      if (!statSync(profile, { throwIfNoEntry: false })?.isDirectory())
        continue;
      requireOrdinaryControlFile(join(profile, "config.yaml"));
      requireOrdinaryControlFile(join(profile, "config.yaml.route"));
      for (const path of ["plugins", "plugins/fos-ctx", "plugins/langfuse"])
        requireOrdinaryDataRoot(join(profile, path));
    }
  }
  for (const name of [
    "plugins/dashboard-profile-api/default-config.yaml.template",
    "plugins/dashboard-profile-api/default-config.yaml.template.route",
  ])
    requireOrdinaryControlFile(join(paths.hermesHome, name));
}

/** 여러 슬롯을 훑는 보통 명령은 합성 위치와 읽을 수 없는 제어 경로를 건너뛴다. */
export function isOrdinarySlotData(name: string, root: string): boolean {
  try {
    requireOrdinarySlotName(name);
    requireOrdinarySlotDataRoot(root);
    return true;
  } catch {
    return false;
  }
}

/** Hermes 대시보드에 설치할 슬롯 전용 실행 공간 정책이다. */
export function localSandboxPolicy(
  paths: ReturnType<typeof dataPaths>,
  network: string,
  image: string,
) {
  return {
    image,
    workspace_root: paths.workspaces,
    attachment_root: paths.attachments,
    attachment_agent_root: "/data/attachments",
    connector_output_root: paths.connectorOutput,
    skill_root: paths.skills,
    connector_root: paths.connectors,
    network,
    profiles: {},
    isolate_unlisted: true,
  };
}
