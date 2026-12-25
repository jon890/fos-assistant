// 로컬 슬롯의 사용자 한 명을 대화, 기억, 할 일, 연결이 없는 처음 상태로 되돌린다. local-stack.ts 의 reset-user 가 쓴다.
//
// 연결은 제품 API 로 해제해 Hermes 에 설치한 것까지 뗀다. 대화방은 API 로 지울 수 없어 DB 를 직접 고친다. 고치는 내용은 제품이 사용자를
// 정리할 때(UserPurgeWriter 의 DELETE_PERSONAL_DATA 와 MARK_DELETED)와 같다. 대화는 지운 시각만 적고, 본문과 Hermes session, 파일은
// Control Plane 의 대화 정리(ConversationPurger)가 지우기를 기다린다. 메시지를 직접 지우면 Hermes session 이 남아 옛 대화가 이어진다.
import { setTimeout as sleep } from "node:timers/promises";

import {
  EVALUATION_USER_TIMEOUT_MS,
  LocalApiError,
  adminToken,
  call,
  requestEvaluationUser,
} from "../shared/api.ts";
import type { Slot } from "../shared/config.ts";
import type { Connector } from "./connections.ts";
import { type SlotPerson, slotPeople } from "./people.ts";

/** compose 의 망 안에서만 풀리는 로컬 DB 의 주소다. application-local.yml 의 datasource 와 같다. */
const LOCAL_DATASOURCE =
  /^jdbc:mysql:\/\/fos-local-mysql:3306\/assistant(\?|$)/;
/** 이 칸이 있으면 local profile 의 DB 주소를 덮는다. */
const DATASOURCE_KEYS = ["SPRING_DATASOURCE_URL", "DB_URL"];
/** 값 안에 어떤 설정이든 넣을 수 있어 DB 주소를 확인할 수 없게 하는 칸이다. */
const OPAQUE_KEYS = [
  "SPRING_APPLICATION_JSON",
  "SPRING_CONFIG_IMPORT",
  "SPRING_CONFIG_LOCATION",
  "SPRING_CONFIG_ADDITIONAL_LOCATION",
];

/** `docker inspect` 가 주는 값 가운데 대상 확인에 쓰는 칸이다. */
export type Inspected = {
  State: { Running: boolean };
  Config: { Labels: Record<string, string> | null; Env: string[] | null };
  Mounts: { Type: string; Name?: string; Destination: string }[];
  NetworkSettings: {
    Ports: Record<string, { HostIp: string; HostPort: string }[] | null>;
  };
};

/**
 * 지울 대상이 이 컴퓨터에 뜬 그 슬롯의 DB 가 아니면 까닭을 돌려준다. 하나라도 확인되지 않으면 지우지 않는다.
 * 환경 변수의 값에는 비밀값이 있어 까닭에 칸 이름만 적는다.
 */
export function targetProblem(
  slot: Pick<Slot, "name" | "project" | "mysqlVolume" | "backendPort">,
  endpoint: string,
  mysql: Inspected | undefined,
  backend: Inspected | undefined,
): string | undefined {
  if (!/^(unix|npipe):\/\//.test(endpoint))
    return "docker 명령이 이 컴퓨터의 Docker 를 가리키지 않는다. 로컬 슬롯에서만 쓴다";
  for (const [name, it] of [
    ["MySQL", mysql],
    ["Control Plane", backend],
  ] as const) {
    if (!it?.State.Running)
      return `슬롯 ${slot.name} 의 ${name} 이 떠 있지 않다. up 을 먼저 돌린다`;
    if (it.Config.Labels?.["com.docker.compose.project"] !== slot.project)
      return `${name} 컨테이너가 슬롯 ${slot.name} 의 것이 아니다`;
  }
  const volume = mysql!.Mounts.find(
    (it) => it.Destination === "/var/lib/mysql",
  );
  if (volume?.Name !== slot.mysqlVolume)
    return `MySQL 이 슬롯 ${slot.name} 의 볼륨을 쓰지 않는다`;
  const published = backend!.NetworkSettings.Ports["8080/tcp"] ?? [];
  if (
    !published.some(
      (it) =>
        it.HostIp === "127.0.0.1" && it.HostPort === String(slot.backendPort),
    )
  )
    return `Control Plane 이 슬롯 ${slot.name} 의 포트로 열려 있지 않다`;
  const env = new Map(
    (backend!.Config.Env ?? []).map((line) => {
      const at = line.indexOf("=");
      return [line.slice(0, at), line.slice(at + 1)] as const;
    }),
  );
  if (env.get("SPRING_PROFILES_ACTIVE") !== "local")
    return "Control Plane 이 로컬 스택의 설정(local profile)으로 뜨지 않았다";
  const opaque = OPAQUE_KEYS.find((key) => env.has(key));
  if (opaque)
    return `Control Plane 에 ${opaque} 가 있어 어느 DB 를 쓰는지 확인할 수 없다`;
  const other = DATASOURCE_KEYS.find(
    (key) => env.has(key) && !LOCAL_DATASOURCE.test(env.get(key)!),
  );
  if (other)
    return `Control Plane 의 ${other} 가 이 슬롯의 DB 가 아닌 곳을 가리킨다`;
  if (env.get("ASSISTANT_CHAT_PURGECRON") === "-")
    return "대화 정리를 끈 슬롯이라 지운 대화의 Hermes session 이 남는다. FOS_LOCAL_CHAT_PURGE_CRON 없이 up backend 를 다시 돌린다";
  return undefined;
}

/** SQL 에는 숫자로 확인한 사용자 번호만 넣는다. */
function checkedId(userId: number): number {
  if (!Number.isSafeInteger(userId) || userId <= 0)
    throw new LocalApiError("사용자 번호가 올바르지 않다");
  return userId;
}

/** Control Plane 이 답한 사용자가 이 DB 에도 같은 번호와 주소로 있는지 센다. 다른 DB 면 0 이다. */
export function sameUserSql(userId: number, email: string): string {
  const hex = Buffer.from(email, "utf-8").toString("hex");
  return `SELECT COUNT(*) FROM app_user WHERE id = ${checkedId(userId)} AND LOWER(email) = LOWER(CONVERT(X'${hex}' USING utf8mb4));`;
}

export const runningSql = (userId: number): string =>
  `SELECT COUNT(*) FROM agent_execution WHERE user_id = ${checkedId(userId)} AND status = 'RUNNING';`;

export const unpurgedSql = (userId: number): string =>
  `SELECT COUNT(*) FROM conversation WHERE user_id = ${checkedId(userId)} AND deleted_at IS NOT NULL AND purged_at IS NULL;`;

/**
 * 처음 상태로 되돌리는 한 트랜잭션이다. 문장마다 이름과 바뀐 줄 수를 한 줄로 낸다.
 *
 * @param keepConnections 연결을 남기면 그 연결이 만든 정기 작업도 남긴다. 다시 연결하기 전에는 평가 사용자의 것을 다시 만들지 않는다
 */
export function resetSql(userId: number, keepConnections = false): string {
  const id = checkedId(userId);
  const steps: [string, string][] = [
    [
      "대화",
      `UPDATE conversation SET deleted_at = UTC_TIMESTAMP(6) WHERE user_id = ${id} AND deleted_at IS NULL`,
    ],
    ["기억 기록", `DELETE FROM memory_capture WHERE user_id = ${id}`],
    ["기억 버전", `DELETE FROM memory_revision WHERE owner_user_id = ${id}`],
    [
      "기억",
      `DELETE FROM memory WHERE owner_user_id = ${id} AND scope = 'USER'`,
    ],
    [
      "사용자 프로필",
      `UPDATE app_user SET user_profile_text = NULL, user_profile_key_id = NULL, user_profile_progress = NULL WHERE id = ${id}`,
    ],
    ["제안 반응", `DELETE FROM decision_feedback_event WHERE user_id = ${id}`],
    ["할 일", `DELETE FROM follow_up WHERE user_id = ${id}`],
    ["알림", `DELETE FROM notification WHERE user_id = ${id}`],
    ["살펴보기", `DELETE FROM proactive_check WHERE user_id = ${id}`],
    ["예약 작업 실행", `DELETE FROM task_run WHERE owner_user_id = ${id}`],
    [
      "예약 작업",
      `DELETE FROM task WHERE owner_user_id = ${id}${keepConnections ? " AND connector_task_key IS NULL" : ""}`,
    ],
    ["상품 후보", `DELETE FROM product_offer WHERE user_id = ${id}`],
    ["연결 도구 기록", `DELETE FROM connector_action WHERE user_id = ${id}`],
    ["작업 기록", `DELETE FROM work_log WHERE user_id = ${id}`],
    [
      "해제한 연결",
      `DELETE FROM connector_connection WHERE user_id = ${id} AND status = 'DISCONNECTED' AND NOT EXISTS (SELECT 1 FROM agent_connector_binding b WHERE b.connection_id = connector_connection.id)`,
    ],
  ];
  return [
    "START TRANSACTION;",
    ...steps.map(([name, sql]) => `${sql};\nSELECT '${name}', ROW_COUNT();`),
    "COMMIT;",
  ].join("\n");
}

export type ResetArgs = { who: string; keepConnections: boolean };

export function parseResetArgs(args: string[]): ResetArgs {
  const keepConnections = args.includes("--keep-connections");
  const rest = args.filter((arg) => arg !== "--keep-connections");
  if (rest.length !== 1 || rest[0].startsWith("--"))
    throw new LocalApiError(
      "사용법: reset-user <admin|evaluation|메일 주소> [--keep-connections]",
    );
  return { who: rest[0], keepConnections };
}

export function pickPerson(people: SlotPerson[], who: string): SlotPerson {
  const found = people.find((it) =>
    who === "admin"
      ? it.name === "관리자"
      : who === "evaluation"
        ? it.evaluation
        : it.email.toLowerCase() === who.toLowerCase(),
  );
  if (!found)
    throw new LocalApiError(
      "그 사용자가 이 슬롯에 없다. 한 번도 들어오지 않았거나 꺼진 사용자다",
    );
  return found;
}

/** 평가 사용자 준비가 200 으로 답해도 `missing` 에 이 값이 있으면 기다려도 채워지지 않는다. */
export const NOT_REFILLED = [
  "USER",
  "PRIMARY_AGENT",
  "DELEGATE_AGENT",
  "MEMORY",
  "WRITE_TOOL_UNBOUND",
  "WRITE_TOOL_APPLY_FAILED",
];

const DISCONNECT_TRIES = 3;
const POLL_MS = 5_000;
/** 대화 정리는 매분 돈다. 위임한 실행이 있던 대화는 그 사용량을 다 읽은 다음 차례에 정리된다. */
const PURGE_WAIT_MS = 10 * 60_000;

async function disconnectAll(
  person: SlotPerson,
  request: typeof call,
  wait: (ms: number) => Promise<unknown>,
): Promise<number> {
  const listing = await request(person.token, "GET", "/connectors");
  if (!listing.ok)
    throw new LocalApiError(`연결을 읽지 못했다 (HTTP ${listing.status})`);
  const connected = ((await listing.json()) as Connector[]).filter(
    (it) => it.myStatus !== "DISCONNECTED",
  );
  for (const { id } of connected) {
    for (let tried = 1; ; tried++) {
      const response = await request(
        person.token,
        "DELETE",
        `/connections/${encodeURIComponent(id)}`,
        undefined,
        { timeoutMs: EVALUATION_USER_TIMEOUT_MS },
      ).catch(() => undefined);
      if (response?.ok) break;
      if (tried === DISCONNECT_TRIES)
        throw new LocalApiError(
          `연결 ${id} 를 해제하지 못해 멈췄다 (${response ? `HTTP ${response.status}` : "응답 없음"}). 대화와 기억은 아직 지우지 않았다`,
        );
      await wait(POLL_MS);
    }
  }
  return connected.length;
}

/**
 * 사용자 한 명을 처음 상태로 되돌린다. 대상이 이 슬롯인지는 부르는 쪽이 {@link targetProblem} 으로 먼저 확인한다.
 * 중간에 멈췄으면 다시 부른다. 이미 지운 것은 건너뛰고 남은 것부터 이어 간다.
 *
 * @param query 이 슬롯의 DB 에 SQL 을 보내고 표준 출력을 받는다
 */
export async function resetUser(
  { who, keepConnections }: ResetArgs,
  query: (sql: string) => string,
  write: (line: string) => void,
  {
    request = call,
    people = () => slotPeople(request),
    wait = sleep as (ms: number) => Promise<unknown>,
    now = Date.now,
    admin = adminToken,
  } = {},
): Promise<void> {
  const person = pickPerson(await people(), who);
  const me = await request(person.token, "GET", "/me");
  if (!me.ok)
    throw new LocalApiError(`사용자를 읽지 못했다 (HTTP ${me.status})`);
  const { id } = (await me.json()) as { id: number };
  const count = (sql: string) => {
    const value = Number(query(sql).trim() || Number.NaN);
    if (!Number.isInteger(value))
      throw new LocalApiError("DB 의 답을 읽지 못해 멈췄다");
    return value;
  };
  if (count(sameUserSql(id, person.email)) !== 1)
    throw new LocalApiError(
      "Control Plane 이 답한 사용자가 이 슬롯의 DB 에 없다. 다른 DB 를 쓰고 있어 지우지 않는다",
    );
  if (count(runningSql(id)) > 0)
    throw new LocalApiError(
      `${person.name} 의 실행이 아직 돌고 있다. 끝나거나 멈춘 뒤 다시 부른다`,
    );
  if (!keepConnections)
    write(`연결 ${await disconnectAll(person, request, wait)}개를 해제했다`);
  const changed = query(resetSql(id, keepConnections))
    .split("\n")
    .filter(Boolean)
    .map((line) => line.split("\t"))
    .filter(([, rows]) => rows !== "0")
    .map(([name, rows]) => `${name} ${rows}`);
  write(`DB 에서 지웠다: ${changed.join(", ") || "지울 것이 없었다"}`);
  const deadline = now() + PURGE_WAIT_MS;
  for (let left = count(unpurgedSql(id)); left > 0;) {
    if (now() >= deadline)
      throw new LocalApiError(
        `지운 대화 ${left}개의 본문과 Hermes session 이 아직 정리되지 않았다. logs backend 의 "지운 대화" 줄을 보고, 같은 명령을 다시 부르면 이어서 기다린다`,
      );
    await wait(POLL_MS);
    left = count(unpurgedSql(id));
  }
  if (person.evaluation) {
    const response = await requestEvaluationUser(admin(), request);
    if (!response.ok)
      throw new LocalApiError(
        `평가 사용자의 기본 기억과 연결을 다시 채우지 못했다 (HTTP ${response.status})`,
      );
    const { missing } = (await response.json()) as { missing: string[] };
    const failed = missing.filter((it) => NOT_REFILLED.includes(it));
    if (failed.length > 0)
      throw new LocalApiError(
        `대화와 기억은 되돌렸지만 평가 사용자의 기본 기억이나 연결을 다시 채우지 못했다(${failed.join(", ")}). logs backend 를 보고 같은 명령을 다시 부른다`,
      );
    write(
      missing.length === 0
        ? "평가 사용자의 기본 기억과 연결을 다시 채웠다"
        : `평가 사용자의 기본 기억과 연결을 다시 채웠다. 아직 준비되지 않은 것: ${missing.join(", ")}. 연결은 wait-connections 로 기다린다`,
    );
  }
  write(
    `처음 상태로 되돌렸다: ${person.name}. 다음 메시지는 새 대화방에서 시작한다`,
  );
}
