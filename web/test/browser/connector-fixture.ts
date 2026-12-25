import type {
  ConnectorConnection,
  ConnectorSummary,
} from "../../packages/shared/src/lib/connection.ts";

/** 연결 목록의 가짜 플러그인이 덮어쓰지 않는 계약 필수 칸의 값이다. */
export const CONNECTOR_DEFAULTS = {
  icon: null,
  link: null,
  readmeUrl: null,
  linkKind: "service",
  tier: "experimental",
  standardPlugin: false,
  singleBinding: false,
  ownerBrowser: false,
  oauth: null,
  startUseCase: null,
  needsShell: false,
} satisfies Partial<ConnectorSummary>;

/** 연결 하나의 가짜 응답이 덮어쓰지 않는 계약 필수 칸의 값이다. */
export const CONNECTION_DEFAULTS = {
  listedTools: null,
  readOnlyTools: null,
  auth: { method: "manual", provider: null, reconnectRequired: false },
  oauthRevoke: null,
  autoSpecialist: null,
  scheduledTasks: [],
  secretCopied: false,
} satisfies Partial<ConnectorConnection>;
