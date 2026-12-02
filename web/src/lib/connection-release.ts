import { connectorAppearanceLinkHref } from "./connection.ts";

/** 한 버전의 바뀐 점이다. 글자는 서식 없이 그대로 그린다. */
export type ConnectorChange = {
  version: string;
  date: string;
  items: string[];
};

/** 플러그인의 버전과 최근 바뀐 점, 전체 기록 주소다. 없거나 모양이 틀린 칸은 null 이다. */
export type ConnectorRelease = {
  version: string | null;
  changes: ConnectorChange[] | null;
  changelogUrl: string | null;
};

const CHANGES_MAX = 3;
const ITEMS_MAX = 10;

function isStringList(value: unknown, max: number): value is string[] {
  return (
    Array.isArray(value) &&
    value.length > 0 &&
    value.length <= max &&
    value.every((item) => typeof item === "string")
  );
}

function safeChange(value: unknown): ConnectorChange | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const { version, date, items } = value as Record<string, unknown>;
  if (typeof version !== "string" || typeof date !== "string") return null;
  if (!isStringList(items, ITEMS_MAX)) return null;
  return { version, date, items: [...items] };
}

function safeChanges(value: unknown): ConnectorChange[] | null {
  if (!Array.isArray(value) || value.length === 0 || value.length > CHANGES_MAX)
    return null;
  const changes = value.map(safeChange);
  return changes.every((change) => change !== null)
    ? (changes as ConnectorChange[])
    : null;
}

/**
 * 연결 목록 항목의 버전 칸 셋을 타입과 개수만 확인해 옮긴다. 값의 규칙은 Control Plane 이 이미 검사했다.
 * 틀린 칸은 그 칸만 null 로 둔다. 던지면 목록 전체가 실패한다.
 */
export function safeRelease(item: Record<string, unknown>): ConnectorRelease {
  const version = typeof item.version === "string" ? item.version : null;
  return {
    version,
    changes: version === null ? null : safeChanges(item.changes),
    changelogUrl: connectorAppearanceLinkHref(
      typeof item.changelogUrl === "string" ? item.changelogUrl : null,
    ),
  };
}

/** `2026-12-02` 를 화면의 날짜 꼴(`2026. 12. 2.`)로 보인다. 날짜만 있는 값이라 시간대로 하루가 밀리지 않게 UTC 로 읽는다. */
export function formatChangeDate(date: string): string {
  const parsed = new Date(`${date}T00:00:00Z`);
  if (Number.isNaN(parsed.getTime())) return date;
  return new Intl.DateTimeFormat("ko-KR", {
    dateStyle: "medium",
    timeZone: "UTC",
  }).format(parsed);
}
