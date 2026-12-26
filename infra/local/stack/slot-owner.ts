// 슬롯을 어느 워크트리가 쓰는지 적고, 다른 워크트리가 쓰는 슬롯을 덮어쓰지 않게 막는다.
import {
  existsSync,
  mkdirSync,
  readFileSync,
  realpathSync,
  writeFileSync,
} from "node:fs";
import { basename, dirname, isAbsolute, join } from "node:path";

import { SLOT, holdsSlotIndex } from "../shared/config.ts";
import { projectRunning } from "./containers.ts";
import { PATHS, ROOT } from "./paths.ts";
import { StackError, sh } from "./process.ts";

/** 슬롯을 띄운 쪽의 표시다. 슬롯 데이터 자리의 run/owner.json 에 둔다. */
export type SlotOwner = {
  worktree: string;
  branch: string;
  since: string;
  /** `down` 으로 내린 시각이다. 다시 띄우면 없어진다. */
  down?: string;
};

export const OWNER_FILE = join(PATHS.run, "owner.json");

/** 표시를 읽는다. 없거나 모양이 다르면 undefined 다. */
export function readSlotOwner(file: string): SlotOwner | undefined {
  try {
    const value = JSON.parse(readFileSync(file, "utf-8")) as Partial<SlotOwner>;
    return typeof value.worktree === "string" &&
      typeof value.branch === "string" &&
      typeof value.since === "string"
      ? (value as SlotOwner)
      : undefined;
  } catch (error) {
    if (
      (error as NodeJS.ErrnoException).code === "ENOENT" ||
      error instanceof SyntaxError
    )
      return undefined;
    throw error;
  }
}

/**
 * 다른 워크트리가 쓰는 슬롯이면 멈추는 까닭을 돌려준다. 컨테이너가 돌고, 적힌 워크트리가 지금과 다르고, 그 폴더가 남아 있을 때만이다.
 * 지운 워크트리의 표시와 내려간 슬롯은 누구나 다시 쓴다.
 */
export function slotOwnerProblem(
  owner: SlotOwner | undefined,
  current: {
    worktree: string;
    running: boolean;
    slot: string;
    /** 이어받는 명령이다. `--take-over` 를 받지 않는 명령이 준다. */
    takeOver?: string;
  },
): string | undefined {
  if (!owner || !current.running || !existsSync(owner.worktree))
    return undefined;
  if (realpathSync(owner.worktree) === realpathSync(current.worktree))
    return undefined;
  const since = new Date(owner.since).toLocaleString("sv-SE", {
    timeZone: "Asia/Seoul",
  });
  return (
    `슬롯 ${current.slot} 은 다른 워크트리가 쓰고 있다. 워크트리: ${owner.worktree}, 브랜치: ${owner.branch}, 띄운 시각: ${since} KST. ` +
    "덮어쓰지 않으려면 전용 슬롯을 쓴다(node infra/local/local-stack.ts --slot <이름> up). " +
    `그 작업이 끝난 것을 확인했으면 ${current.takeOver ?? "--take-over 를 주어"} 이어받는다`
  );
}

/**
 * 심볼릭 링크를 푼 절대 경로다. 워크트리를 지운 뒤에도 견줄 수 있게, 없는 경로는 남아 있는 상위 폴더까지만 푼다.
 * 절대 경로가 아니거나 `..` 이 있으면 어디를 가리키는지 확정할 수 없어 undefined 다.
 */
export function linkFreePath(path: string): string | undefined {
  if (!isAbsolute(path) || path.split("/").includes("..")) return undefined;
  try {
    return realpathSync(path);
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error;
    const parent = linkFreePath(dirname(path));
    return parent && join(parent, basename(path));
  }
}

/** 주인은 그대로 두고 내린 시각만 적는다. 내려간 슬롯도 어느 워크트리의 것인지 알아야 지울 수 있다. */
export function markSlotDown(): void {
  const owner = readSlotOwner(OWNER_FILE);
  if (!owner) return;
  const down = new Date().toISOString();
  writeFileSync(OWNER_FILE, `${JSON.stringify({ ...owner, down })}\n`);
}

/**
 * 이 슬롯을 지금 워크트리의 것으로 적는다. 다른 워크트리가 쓰는 중이면 `takeOver` 가 아닌 한 멈춘다.
 * 번호는 프로세스가 뜰 때 정해진다. 시작 잠금을 기다리는 사이 슬롯이 지워졌으면 번호 표에 없는 번호로 뜨지 않게 멈춘다.
 */
export function claimSlot(takeOver: boolean): void {
  if (!holdsSlotIndex(SLOT))
    throw new StackError(
      `기다리는 사이 슬롯 ${SLOT.name} 이 지워져 번호 ${SLOT.index} 를 쓸 수 없다. 같은 명령을 다시 실행하면 번호를 새로 잡는다`,
    );
  const previous = readSlotOwner(OWNER_FILE);
  const problem = slotOwnerProblem(previous, {
    worktree: ROOT,
    running: projectRunning(SLOT.project),
    slot: SLOT.name,
  });
  if (problem && !takeOver) throw new StackError(problem);
  const owner: SlotOwner = {
    worktree: ROOT,
    branch: sh("git", ["rev-parse", "--abbrev-ref", "HEAD"]),
    // 떠 있는 슬롯을 같은 워크트리가 다시 up 하면 처음 띄운 시각을 남긴다
    since:
      previous?.worktree === ROOT && !previous.down
        ? previous.since
        : new Date().toISOString(),
  };
  mkdirSync(PATHS.run, { recursive: true });
  writeFileSync(OWNER_FILE, `${JSON.stringify(owner)}\n`);
}

/**
 * 소유 검사를 통과한 뒤에만 `work` 를 돌린다. 슬롯 상태를 바꾸는 일은 모두 `work` 에 둔다.
 * 아직 뜨지 않은 슬롯은 검사와 `work` 를 시작 잠금 안에서 돈다. 다른 워크트리가 첫 빌드를 하는 동안에는 컨테이너가 없어,
 * 잠금 밖에서 검사하면 통과해 버리고 그쪽의 표시를 덮어쓴다.
 */
export function startClaimed(steps: {
  running: boolean;
  locked: (run: () => void) => void;
  claim: () => void;
  work: () => void;
}): void {
  const run = () => {
    steps.claim();
    steps.work();
  };
  if (steps.running) run();
  else steps.locked(run);
}
