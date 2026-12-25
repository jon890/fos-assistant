// 새 슬롯을 띄울 메모리가 남았는지 보고, 확인부터 띄우기까지 한 번에 한 슬롯만 하게 한다.
import { type MemoryLimit, currentSlotMemory } from "../docker/docker-host.ts";
import { SLOT, SLOT_START_LOCK } from "../shared/config.ts";
import { dockerPs, slotProject, tabRows } from "./containers.ts";
import { withBuildLock } from "./locks.ts";
import { StackError, sh } from "./process.ts";
import { slotQuery } from "./slot-db.ts";

/** 슬롯 하나가 대화를 돌릴 때 쓰는 메모리의 실측 상한이다(backend, Hermes, MySQL 합계 2.5GiB 에 여유를 둔다). */
export const SLOT_MEMORY_BYTES = 3 * 1024 ** 3;

/** 떠 있는 컨테이너다. `project` 는 슬롯의 compose 가 직접 띄운 컨테이너에만 있다. */
export type RunningContainer = {
  name: string;
  project?: string;
  bytes: number;
};

const MEMORY_UNITS = ["B", "KiB", "MiB", "GiB", "TiB"];

/** `docker stats` 의 "415.6MiB / 1.25GiB" 에서 쓰는 양이다. 막 끝난 컨테이너는 "--" 로 나와 0 으로 센다. */
function usedBytes(usage: string): number {
  const used = usage.split(" / ")[0];
  if (used === "--") return 0;
  const match = /^([\d.]+)([KMGT]iB|B)$/.exec(used);
  if (!match)
    throw new StackError(`컨테이너가 쓰는 메모리를 읽지 못했다: ${usage}`);
  return Number(match[1]) * 1024 ** MEMORY_UNITS.indexOf(match[2]);
}

/** `dockerPs` 의 줄에 `docker stats` 의 ID 와 메모리 줄을 붙인다. 그사이 끝나 stats 에 없는 컨테이너는 0 으로 센다. */
export function runningContainers(
  ps: string,
  stats: string,
): RunningContainer[] {
  const used = new Map(
    tabRows(stats).map(([id, usage]) => [id, usedBytes(usage)] as const),
  );
  return tabRows(ps).map(([id, name, project, number]) => ({
    name,
    project: slotProject(project, number),
    bytes: used.get(id) ?? 0,
  }));
}

/**
 * 새 슬롯을 띄울 메모리가 모자라면 까닭과 켜져 있는 목록을 돌려준다. 이미 켜진 슬롯이면 보지 않는다.
 * 켜진 슬롯은 막 떠서 아직 적게 쓰더라도 한 벌 몫으로 센다. 그 밖의 컨테이너는 지금 쓰는 만큼 센다.
 * 7.7GiB VM 에서 세 슬롯을 띄우자 Hermes 가 메모리 부족으로 멈추고 기본 슬롯이 깨졌다(실측).
 */
export function slotMemoryProblem(
  project: string,
  memory: MemoryLimit,
  containers: RunningContainer[],
  lastRequest: (project: string) => string = () => "모름",
): string | undefined {
  const slots = new Map<string, number>();
  const others: RunningContainer[] = [];
  for (const it of containers)
    if (it.project)
      slots.set(it.project, (slots.get(it.project) ?? 0) + it.bytes);
    else others.push(it);
  if (slots.has(project)) return undefined;
  const reserved = [...slots.values()].map((it) =>
    Math.max(it, SLOT_MEMORY_BYTES),
  );
  const taken = [...reserved, ...others.map((it) => it.bytes)];
  const left = memory.bytes - taken.reduce((sum, it) => sum + it, 0);
  if (left >= SLOT_MEMORY_BYTES) return undefined;
  const gib = (bytes: number) => `${(bytes / 1024 ** 3).toFixed(1)}GiB`;
  const list = (items: [string, number][]) =>
    items
      .sort(([, a], [, b]) => b - a)
      .map(([name, bytes]) => `${name}(${gib(bytes)})`)
      .join(", ") || "없음";
  const slotName = (it: string) =>
    it === "fos-local" ? "default" : it.slice("fos-local-".length);
  return (
    `슬롯 한 벌에 ${gib(SLOT_MEMORY_BYTES)} 가 필요한데 ${memory.source} ${gib(memory.bytes)} 가운데 ${gib(Math.max(0, left))} 만 남아 띄우지 않는다. ` +
    `켜진 슬롯은 적어도 ${gib(SLOT_MEMORY_BYTES)} 씩 쓴다고 센다.\n` +
    `켜져 있는 슬롯: ${list([...slots].map(([it, bytes]) => [slotName(it), bytes]))}\n` +
    [...slots.keys()]
      .map(
        (it) =>
          `  ${slotName(it)}: 비서가 마지막으로 요청을 받은 때 ${lastRequest(it)}\n`,
      )
      .join("") +
    `그 밖의 컨테이너: ${list(others.map((it) => [it.name, it.bytes]))}\n` +
    "쓰지 않는 슬롯을 내리거나(--slot <이름> down) Docker 메모리를 늘린다. 그래도 띄우려면 FOS_LOCAL_IGNORE_MEMORY=1 을 준다"
  );
}

/**
 * 비서가 사람이나 평가의 요청을 마지막으로 받은 시각이다. 예약 작업과 살펴보기처럼 스스로 시작한 실행은 세지 않는다.
 * 화면만 열어 본 것은 기록이 없어 세지 못한다.
 */
export const LAST_REQUEST_SQL =
  "SELECT TIMESTAMPDIFF(SECOND, MAX(COALESCE(request_received_at, started_at)), UTC_TIMESTAMP()) FROM agent_execution WHERE unattended = 0 AND COALESCE(from_unattended_work, 0) = 0;";

/** {@link LAST_REQUEST_SQL} 의 답을 시각과 지난 시간으로 바꾼다. */
export function lastRequestText(answer: string, now: Date): string {
  const text = answer.trim();
  if (text === "NULL") return "없음(대화한 적이 없다)";
  if (!/^-?\d+$/.test(text)) return "모름";
  const seconds = Math.max(0, Number(text));
  const at = new Date(now.getTime() - seconds * 1000)
    .toLocaleString("sv-SE", { timeZone: "Asia/Seoul" })
    .slice(0, 16);
  const minutes = Math.floor(seconds / 60);
  const ago =
    minutes < 60
      ? `${minutes}분`
      : minutes < 48 * 60
        ? `${Math.floor(minutes / 60)}시간`
        : `${Math.floor(minutes / 60 / 24)}일`;
  return `${at} KST(${ago} 전)`;
}

/** 메모리가 모자랄 때만 켜진 슬롯마다 묻는다. DB 가 내려갔거나 늦으면 모른다고 적고 안내는 그대로 낸다. */
function slotLastRequest(project: string): string {
  try {
    return lastRequestText(
      slotQuery(`${project}-mysql`, LAST_REQUEST_SQL, 10_000),
      new Date(),
    );
  } catch {
    return "모름";
  }
}

function checkSlotMemory(): void {
  if (process.env.FOS_LOCAL_IGNORE_MEMORY === "1") return;
  const stats = sh("docker", [
    "stats",
    "--no-stream",
    "--format",
    "{{.ID}}\t{{.MemUsage}}",
  ]);
  const problem = slotMemoryProblem(
    SLOT.project,
    currentSlotMemory(),
    runningContainers(dockerPs(), stats),
    slotLastRequest,
  );
  if (problem) throw new StackError(problem);
}

/**
 * 아직 뜨지 않은 슬롯은 메모리 확인부터 띄우기까지 슬롯끼리 한 번에 하나만 한다.
 * 두 worker 가 함께 띄우면 둘 다 상대가 쓸 메모리를 보지 못하고 확인을 통과한다.
 */
export function lockedStart(run: () => void): void {
  withBuildLock(
    "slot-start",
    () => {
      checkSlotMemory();
      run();
    },
    SLOT_START_LOCK,
  );
}
