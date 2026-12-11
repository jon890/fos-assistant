import { randomUUID } from "node:crypto";
import { constants } from "node:fs";
import {
  link,
  open,
  readdir,
  readFile,
  rename,
  stat,
  unlink,
} from "node:fs/promises";
import { join } from "node:path";

export const JOB_ID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
type LockBody = { job_id?: unknown; created_at?: unknown };

export async function readLock(
  path: string,
): Promise<{ jobId: string | null; createdAt: number } | null> {
  let raw: string;
  let modified: number;
  try {
    raw = await readFile(path, "utf8");
    modified = (await stat(path)).mtimeMs;
  } catch {
    return null;
  }
  try {
    const body = JSON.parse(raw) as LockBody;
    const createdAt = Date.parse(String(body.created_at));
    return {
      jobId: typeof body.job_id === "string" ? body.job_id : null,
      createdAt: Number.isFinite(createdAt) ? createdAt : modified,
    };
  } catch {
    return { jobId: null, createdAt: modified };
  }
}

export async function createLock(path: string, jobId: string) {
  const handle = await open(
    path,
    constants.O_WRONLY | constants.O_CREAT | constants.O_EXCL,
    0o600,
  );
  try {
    await handle.writeFile(
      JSON.stringify({ job_id: jobId, created_at: new Date().toISOString() }),
    );
  } finally {
    await handle.close();
  }
}

/**
 * 묵었다고 판정한 잠금을 지운다. 판정한 뒤 다른 호출이 그 잠금을 지우고 새로 만들었을 수 있어,
 * 임시 이름으로 옮긴 뒤 내용이 판정한 `jobId` 와 같을 때만 지운다. 다르면 제자리로 되돌린다.
 *
 * 옮기기와 되돌리기 사이에는 그 자리에 잠금이 없다. 그 틈에 또 다른 호출이 새 잠금을 만들면 되돌리는 `link` 가
 * 실패하고, 옮긴 잠금의 작업과 새 잠금의 작업이 같은 브라우저를 함께 쓸 수 있다. 이 틈은 막지 않는다.
 * 그때 옮긴 잠금은 살아 있는 작업의 것일 수 있어 지우지 않고 `lock-<hash>.stale-<job_id>` 로 남긴다.
 * `lock-` 으로 시작하므로 그 작업의 `releaseLock` 이 내용으로 찾아 지우고, 못 지운 것은 `cleanupJobDir` 가 지운다.
 */
export async function removeStaleLock(path: string, jobId: string | null) {
  const moved = `${path}.${randomUUID()}.stale`;
  try {
    await rename(path, moved);
  } catch {
    return;
  }
  const lock = await readLock(moved);
  if (!lock || lock.jobId === jobId) {
    await unlink(moved).catch(() => {});
    return;
  }
  try {
    await link(moved, path);
  } catch {
    if (lock.jobId && JOB_ID_PATTERN.test(lock.jobId))
      await rename(moved, `${path}.stale-${lock.jobId}`).catch(() => {});
    return;
  }
  await unlink(moved).catch(() => {});
}

/** 그 작업이 잡은 잠금만 지운다. 다른 작업이 새로 잡은 잠금은 두고 간다. */
export async function releaseLock(dir: string, jobId: string) {
  const names = await readdir(dir).catch(() => [] as string[]);
  for (const name of names) {
    if (!name.startsWith("lock-")) continue;
    const path = join(dir, name);
    const lock = await readLock(path);
    if (lock?.jobId === jobId) await unlink(path).catch(() => {});
  }
}
