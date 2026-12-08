import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import {
  CONNECTOR_ID_PATTERN,
  connectorIconSrc,
} from "../../packages/shared/src/lib/connection.ts";

/** 결과 메시지의 출처 아이콘을 그릴 플러그인 하나다(check-result-message 설계 "화면") */
export type ConnectorIconEntry = {
  id: string;
  title: string;
  icon: string | null;
};

/** Control Plane 응답에서 모양이 맞는 줄만 남긴다. 아이콘은 연결 화면과 같은 data URL 검사를 거친다 */
export function safeConnectorIcons(value: unknown): ConnectorIconEntry[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((row) => {
    if (typeof row !== "object" || row === null) return [];
    const { id, title, icon } = row as Record<string, unknown>;
    if (typeof id !== "string" || !CONNECTOR_ID_PATTERN.test(id)) return [];
    return [
      {
        id,
        title: typeof title === "string" ? title : id,
        icon: connectorIconSrc(typeof icon === "string" ? icon : null),
      },
    ];
  });
}

let loaded: Promise<Map<string, ConnectorIconEntry>> | null = null;

/** 한 번 읽어 화면이 열린 동안 둔다. 읽지 못하면 빈 묶음이고 다음 결과 메시지가 다시 읽는다 */
export function readConnectorIcons(): Promise<Map<string, ConnectorIconEntry>> {
  loaded ??= fetch("/api/connectors/icons", { cache: "no-store" })
    .then((response) => (response.ok ? response.json() : []))
    .then((rows: unknown) => {
      const found = new Map(
        safeConnectorIcons(rows).map((row) => [row.id, row]),
      );
      // 실패 응답이나 빈 목록(카탈로그 장애)은 두지 않는다. 다음 결과 메시지가 다시 읽는다
      if (found.size === 0) loaded = null;
      return found;
    })
    .catch(() => {
      loaded = null;
      return new Map<string, ConnectorIconEntry>();
    });
  return loaded;
}

type S = components["schemas"];

/** 출처 아이콘 화면 타입이 계약의 칸을 모두 받는지 타입 검사가 본다 */
export const CONNECTOR_ICON_CONTRACT_FIELDS: ContractFieldsCovered<
  S["ConnectorIconView"],
  ConnectorIconEntry
> = {};
