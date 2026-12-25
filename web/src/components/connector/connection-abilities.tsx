"use client";

import { useRouter } from "next/navigation";
import {
  ConnectorExamples,
  useConnectorExamples,
} from "@/components/connector/connector-examples";
import {
  ConnectorTools,
  StandardPluginTools,
  UndeclaredToolsNotice,
} from "@/components/connector/connector-tools";
import type {
  AutoSpecialist,
  ConnectionStatus,
  ConnectorConnection,
  ConnectorSummary,
} from "@/lib/connection";
import { abilities, type Abilities } from "@/lib/connection-explain";
import { connectRequestText } from "@/lib/connection-filter";
import { sendInChat } from "@/lib/use-cases";

/** 예시의 단추를 정하는 상태다. 반영 중이거나 실패했으면 「시작하기」 가 없도록 준비 중으로 본다. */
const EXAMPLE_STATUS: Record<Abilities["state"], ConnectionStatus> = {
  DISCONNECTED: "DISCONNECTED",
  RECONNECT: "PENDING",
  WAITING: "PENDING",
  FAILED: "PENDING",
  READY: "READY",
};

/**
 * 연결 하나의 화면에서 이 서비스로 할 수 있는 일이다(docs/features/connectors/connection-explain/spec.md REQ4, REQ5, REQ6).
 * 머리 글은 저장하지 않고 연결 응답에서 매번 정한다. 상태가 바뀌면 새로 그려 예시 묶음도 다시 읽는다.
 */
export function ConnectionAbilities({
  connector,
  connection,
  autoSpecialist,
  reconnectRequired,
}: {
  connector: ConnectorSummary | null;
  connection: ConnectorConnection;
  autoSpecialist: AutoSpecialist | null;
  reconnectRequired: boolean;
}) {
  if (connector === null) return null;
  const view = abilities({
    available: connector.available,
    status: connection.status,
    reconnectRequired,
    bindings: connection.bindings,
    autoSpecialist,
    needsShell: connector.needsShell,
  });
  if (view === null) return null;
  return (
    <AbilitySection
      key={view.state}
      view={view}
      connector={connector}
      connection={connection}
    />
  );
}

function AbilitySection({
  view,
  connector,
  connection,
}: {
  view: Abilities;
  connector: ConnectorSummary;
  connection: ConnectorConnection;
}) {
  const router = useRouter();
  const current = { ...connector, myStatus: EXAMPLE_STATUS[view.state] };
  const examples = useConnectorExamples([current], () =>
    sendInChat(connectRequestText(connector.title), router.push),
  );
  return (
    <section className="space-y-4" data-testid="connection-abilities">
      <div className="space-y-1">
        <h2 className="text-sm font-semibold">{view.heading}</h2>
        {view.reason ? (
          <p
            className="text-sm text-muted-foreground"
            data-testid="connection-abilities-reason"
          >
            {view.reason}
          </p>
        ) : null}
      </div>
      <ConnectorExamples
        examples={examples.of(current)}
        heading={view.state === "READY" ? "바로 부탁해 보기" : "부탁 예시"}
        onOpen={(example) => examples.open(current, example)}
      />
      {connector.standardPlugin ? (
        <StandardPluginTools
          listedTools={connection.listedTools}
          readOnlyTools={connection.readOnlyTools}
        />
      ) : (
        <ConnectorTools tools={connector.tools} />
      )}
      <UndeclaredToolsNotice count={connection.undeclaredTools} />
      {examples.view}
    </section>
  );
}
