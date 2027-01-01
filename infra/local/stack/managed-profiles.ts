// Control Plane 이 만든 Hermes profile 을 지금 설치 묶음과 맞추고, 셸 기본 도구를 보정하고, 지운다.
import {
  chmodSync,
  cpSync,
  existsSync,
  lstatSync,
  readFileSync,
  readdirSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";

import { adminToken, restoreSandboxDefaults } from "../shared/api.ts";
import { requireOrdinaryDataRoot } from "../shared/disposable-namespace.ts";
import { acquireLock } from "./locks.ts";
import { MANAGED_MARKER, PATHS } from "./paths.ts";
import { log } from "./process.ts";

/** 앞서 실행 공간 없이 켰던 로컬 profile 을 슬롯에서 한 번만 보정한다. */
export async function restoreExistingSandboxDefaults(): Promise<void> {
  const marker = join(PATHS.run, "sandbox-defaults-restored");
  if (existsSync(marker)) return;
  const release = acquireLock("로컬 셸 기본 도구 복구", `${marker}.lock`);
  try {
    if (existsSync(marker)) return;
    const dir = join(PATHS.hermesHome, "profiles");
    const profiles = new Set(
      existsSync(dir)
        ? readdirSync(dir, { withFileTypes: true })
            .filter(
              (entry) =>
                entry.isDirectory() &&
                existsSync(join(dir, entry.name, MANAGED_MARKER)),
            )
            .map((entry) => entry.name)
        : [],
    );
    const { restored, blockedBySkills } = await restoreSandboxDefaults(
      adminToken(),
      profiles,
    );
    writeFileSync(marker, `${restored}\n`);
    log(
      `기존 로컬 에이전트의 셸 기본 도구를 복구했다 (복구 ${restored}개, 비밀값 요청 스킬로 보류 ${blockedBySkills}개)`,
    );
  } finally {
    release();
  }
}

/** 관리 표식(dashboard-profile-api 의 MANAGED_MARKER)이 있는 profile 만 지운다. 사람이 만든 profile 은 남긴다. */
export function removeManagedProfiles(profilesDir: string): string[] {
  if (!existsSync(profilesDir)) return [];
  const removed: string[] = [];
  for (const name of readdirSync(profilesDir)) {
    const dir = join(profilesDir, name);
    if (!existsSync(join(dir, MANAGED_MARKER))) continue;
    requireOrdinaryDataRoot(dir);
    rmSync(dir, { recursive: true, force: true });
    removed.push(name);
  }
  return removed;
}

/** `__pycache__` 를 뺀 그 폴더 아래 파일의 상대 경로다. 링크도 넣어 링크가 있으면 다르다고 보게 한다. */
function pluginEntries(dir: string): string[] {
  return readdirSync(dir, { recursive: true, withFileTypes: true })
    .filter(
      (e) =>
        (e.isFile() || e.isSymbolicLink()) &&
        !e.parentPath.includes("__pycache__"),
    )
    .map((e) => join(e.parentPath, e.name).slice(dir.length + 1))
    .sort();
}

function samePluginTree(source: string, target: string): boolean {
  if (!existsSync(target) || lstatSync(target).isSymbolicLink()) return false;
  const names = pluginEntries(source);
  const installed = pluginEntries(target);
  if (names.join("\n") !== installed.join("\n")) return false;
  return names.every((name) => {
    const file = join(target, name);
    return (
      !lstatSync(file).isSymbolicLink() &&
      readFileSync(file).equals(readFileSync(join(source, name)))
    );
  });
}

/**
 * 이미 있는 에이전트 profile 의 fos-ctx plugin 을 지금 설치 묶음의 것과 맞추고, 덮어쓴 profile 이름을 돌려준다.
 * profile 을 만들 때만 묶음의 plugin 을 복사하므로, 앞 브랜치가 만든 profile 을 다시 쓰면 옛 파일이 남는다.
 * 그러면 대시보드 plugin 의 정책 hook 확인이 파일 불일치(`plugin_files`)로 거짓이 되어 플러그인 도구가 막힌다.
 * Hermes 는 plugin 을 뜰 때 읽으므로, 덮어쓴 뒤 Hermes 를 다시 띄워야 반영된다.
 */
export function syncPolicyPluginProfiles(
  bundleDir: string,
  profilesDir: string,
): string[] {
  const source = join(bundleDir, "profile-plugins/fos-ctx");
  if (!existsSync(source) || !existsSync(profilesDir)) return [];
  const changed: string[] = [];
  for (const name of readdirSync(profilesDir).sort()) {
    const dir = join(profilesDir, name);
    const target = join(dir, "plugins/fos-ctx");
    if (!existsSync(join(dir, MANAGED_MARKER)) || !existsSync(target)) continue;
    requireOrdinaryDataRoot(target);
    if (samePluginTree(source, target)) continue;
    rmSync(target, { recursive: true, force: true });
    cpSync(source, target, {
      recursive: true,
      filter: (src) => !src.includes("__pycache__"),
    });
    // 묶음의 만들기 처리기와 같은 권한이다
    for (const entry of readdirSync(target, {
      recursive: true,
      withFileTypes: true,
    }))
      chmodSync(
        join(entry.parentPath, entry.name),
        entry.isDirectory() ? 0o755 : 0o644,
      );
    chmodSync(target, 0o755);
    changed.push(name);
  }
  return changed;
}
