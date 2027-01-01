// 지운 워크트리가 주인인 슬롯을 찾아 remove 로 지운다. orch 의 정리 핸들러가 부른다.
import { join } from "node:path";
import { isDisposableSlotName } from "../shared/disposable-namespace.ts";

import {
  type Slot,
  SLOT_REMOVE_LOCK,
  SLOT_START_LOCK,
  dataPaths,
  knownSlots,
  requireOrdinarySlotDataRoot,
} from "../shared/config.ts";
import { DOCKER_CACHE_STEPS, pruneBuildCache } from "./build-cache.ts";
import { tryBuildLock, withBuildLock } from "./locks.ts";
import { ENTRY } from "./paths.ts";
import { StackError, log, reason, sh } from "./process.ts";
import { linkFreePath, readSlotOwner } from "./slot-owner.ts";

/**
 * 그 슬롯의 도는 컨테이너 이름이다. 브라우저와 실행 공간은 compose 프로젝트로 찾을 수 없어 슬롯의 두 망으로도 찾는다.
 * Docker 가 답하지 않으면 던진다. 돌지 않는다고 보고 지우지 않게 한다.
 */
function runningNames(slot: Slot): string[] {
  const names = (...filters: string[]) =>
    sh("docker", [
      "ps",
      ...filters.flatMap((filter) => ["--filter", filter]),
      "--format",
      "{{.Names}}",
    ])
      .split("\n")
      .filter(Boolean);
  return [
    ...new Set([
      ...names(`label=com.docker.compose.project=${slot.project}`),
      ...names(`network=${slot.network}`, `network=${slot.project}-sandbox`),
    ]),
  ];
}

/** 슬롯을 지우지 않는 까닭이다. 지워도 되면 undefined 다. */
function keepReason(slot: Slot, worktrees: Set<string>): string | undefined {
  if (slot.index === 0) return "기본 슬롯은 지우지 않는다";
  if (isDisposableSlotName(slot.name))
    return "합성 검증 세대의 정확한 정리 증거가 필요하다";
  requireOrdinarySlotDataRoot(slot.dataRoot);
  const owner = readSlotOwner(join(dataPaths(slot.dataRoot).run, "owner.json"));
  const path = owner && linkFreePath(owner.worktree);
  if (!path) return "주인을 확인하지 못했다";
  if (!worktrees.has(path))
    return `다른 워크트리가 주인이다: ${owner.worktree}`;
  const running = runningNames(slot);
  return running.length > 0
    ? `도는 컨테이너가 있다: ${running.join(", ")}`
    : undefined;
}

/**
 * 슬롯 하나를 확인하고 지운다. 확인부터 지우기까지 시작 잠금을 쥐어, 그사이 다른 워크트리가 이 슬롯을 이어받아 띄우지 못하게 한다.
 * 첫 `up` 이 이미지를 만드는 동안에는 도는 컨테이너가 없지만 그 `up` 이 잠금을 쥐고 있어 여기서 걸린다.
 */
function removeIfOwned(slot: Slot, worktrees: Set<string>): void {
  const keep = (why: string) => log(`슬롯 ${slot.name} 은 남겼다. ${why}`);
  try {
    const before = keepReason(slot, worktrees);
    if (before) return keep(before);
    const release = tryBuildLock(SLOT_START_LOCK);
    if (!release)
      return keep(
        "슬롯을 띄우는 중인 up 이 있어 확인할 수 없다. 끝난 뒤 다시 부른다",
      );
    try {
      const now = keepReason(slot, worktrees);
      if (now) return keep(now);
      // 슬롯은 프로세스마다 하나로 정해지므로 그 슬롯의 remove 를 따로 띄운다
      sh(process.execPath, [ENTRY, "--slot", slot.name, "remove"]);
      log(`슬롯 ${slot.name} 을 MySQL 볼륨과 데이터까지 지웠다`);
    } finally {
      release();
    }
  } catch (error) {
    log(`슬롯 ${slot.name} 을 정리하지 못했다: ${reason(error)}`);
  }
}

/**
 * 받은 워크트리가 주인인 슬롯을 지우고 빌드 캐시를 상한까지 줄인다. 슬롯마다 지우지 않은 까닭을 알린다.
 * 정리끼리는 차례로 돈다. 겹치면 상대가 쥔 시작 잠금을 `up` 의 것으로 보고 지울 슬롯을 남긴다.
 * 정리의 실패는 알리기만 하고 던지지 않는다. 던지는 것은 인자가 틀렸을 때뿐이다.
 */
export function removeOwnedSlots(paths: string[]): void {
  const worktrees = new Set(
    paths.map((path) => {
      const real = linkFreePath(path);
      if (!real)
        throw new StackError(`워크트리는 .. 없는 절대 경로로 준다: ${path}`);
      return real;
    }),
  );
  if (worktrees.size === 0)
    throw new StackError("사용법: remove-owned <워크트리 절대 경로>...");
  try {
    withBuildLock(
      "슬롯 정리",
      () => {
        for (const slot of knownSlots()) removeIfOwned(slot, worktrees);
      },
      SLOT_REMOVE_LOCK,
    );
  } catch (error) {
    log(`슬롯을 정리하지 못했다: ${reason(error)}`);
  }
  pruneBuildCache(DOCKER_CACHE_STEPS, process.env.FOS_LOCAL_BUILD_CACHE_GB);
}
