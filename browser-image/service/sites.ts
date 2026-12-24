import { BlockList, isIP } from "node:net";
import type { DialogView } from "./dialog-guard.ts";
import type { ErrorCode } from "./protocol.ts";

export class ScreenFailure extends Error {
  readonly code: ErrorCode;
  readonly detail: {
    connectorId?: string;
    tabId?: string;
    dialog?: DialogView;
    dialogTabId?: string;
    dialogs?: DialogView[];
  };
  constructor(code: ErrorCode, detail = {}) {
    super(code);
    this.code = code;
    this.detail = detail;
  }
}

/** 요청에 붙어 오는 플러그인이 맡는 사이트다. 그룹 차단 목록은 없어져 받지 않는다(와도 읽지 않는다). */
export interface SiteRules {
  ownedSites: { host: string; connectorId: string }[];
}

/** 도구의 BlockedSites.host와 같은 사이트 이름을 기록한다. */
export function siteHost(url: string): string {
  const rest = url.trim().split(/:\/\/(.*)/s)[1];
  if (!rest) return "";
  const authority = rest
    .split(/[/?#\\]/, 1)[0]
    .split("@")
    .at(-1)!;
  const host = authority.startsWith("[")
    ? authority.split("]")[0] + (authority.includes("]") ? "]" : "")
    : authority.split(":")[0];
  return host.toLowerCase().replace(/\.+$/, "");
}

const internal = new BlockList();
for (const [ip, prefix] of [
  ["127.0.0.0", 8],
  ["10.0.0.0", 8],
  ["172.16.0.0", 12],
  ["192.168.0.0", 16],
  ["169.254.0.0", 16],
  ["224.0.0.0", 4],
  ["0.0.0.0", 8],
] as const)
  internal.addSubnet(ip, prefix);
for (const [ip, prefix] of [
  ["::", 128],
  ["::1", 128],
  ["fc00::", 7],
  ["fe80::", 10],
  ["fec0::", 10],
  ["ff00::", 8],
] as const) {
  internal.addSubnet(ip, prefix, "ipv6");
}

export function allowSite(url: string, rules: SiteRules): string {
  const host = siteHost(url);
  const ip = host.replace(/^\[|\]$/g, "");
  let parsed: URL;
  try {
    parsed = new URL(url);
  } catch {
    throw new ScreenFailure("blocked_site");
  }
  if (
    !["https:", "http:"].includes(parsed.protocol) ||
    /[\s\x00-\x1f\x7f]/.test(url) ||
    parsed.hostname.toLowerCase().replace(/\.+$/, "") !== host ||
    (isIP(ip)
      ? internal.check(ip, isIP(ip) === 6 ? "ipv6" : "ipv4")
      : !/^[a-z0-9._-]+$/.test(host) ||
        !host.includes(".") ||
        /\.(?:local|localhost|internal)$/.test(host))
  ) {
    throw new ScreenFailure("blocked_site");
  }
  const matches = (name: string) => host === name || host.endsWith("." + name);
  const owner = rules.ownedSites.find((item) => matches(item.host));
  if (owner)
    throw new ScreenFailure("owned_site", { connectorId: owner.connectorId });
  return host;
}
