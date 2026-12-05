"use client";

import { useEffect, useState } from "react";
import { ConnectorAdminPanel } from "./connector/connector-admin-panel.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import {
  readConnectors,
  type ConnectorSummary,
} from "@fos/shared/lib/connection.ts";

/** 플러그인을 읽어 연결 반영 확인 패널을 그린다. 확인할 연결이 없다는 안내는 패널이 보인다. */
export function ConnectorAdminView() {
  const [connectors, setConnectors] = useState<ConnectorSummary[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    void readConnectors().then((result) => {
      if (result.ok) setConnectors(result.data);
      else setError(result.message);
    });
  }, []);

  return (
    <div className="mx-auto w-full max-w-2xl">
      <h1 className="mb-4 text-xl font-semibold">외부 서비스 연결</h1>
      {error ? (
        <Notice variant="error" role="alert">
          플러그인 목록을 읽지 못했어요. {error}
        </Notice>
      ) : connectors === null ? (
        <p className="text-sm text-muted-foreground">불러오는 중…</p>
      ) : (
        <ConnectorAdminPanel connectors={connectors} />
      )}
    </div>
  );
}
