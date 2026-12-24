"use client";

import { useEffect, useState, type ComponentProps } from "react";
import { CircleCheck } from "lucide-react";
import { SpecialistAgentOffer } from "@/components/agent/specialist-agent-offer";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { SpecialistStart } from "@/components/connector/specialist-start";
import { primaryCode, type AgentView } from "@/lib/agent";
import { fetchChatAgents } from "@/lib/chat-api";
import type {
  AutoSpecialist,
  BoundAgent,
  ConnectionStatus,
  StartUseCase,
} from "@/lib/connection";
import { boundReadiness, connectedNotice } from "@/lib/connector-onboarding";
import {
  createSpecialistAgent,
  specialistDraft,
  type SpecialistAgentResult,
} from "@/lib/specialist-agent";

type Primary = { kind: "loading" } | { kind: "ready"; code: string | null };

/** 기본 비서의 번호를 읽는다. 읽지 못하면 null 로 두어 모든 바인딩을 전문 에이전트로 본다. */
function usePrimaryCode(enabled: boolean): Primary {
  const [primary, setPrimary] = useState<Primary>({ kind: "loading" });
  useEffect(() => {
    if (!enabled) return;
    let alive = true;
    void fetchChatAgents()
      .then(async (response) =>
        response.ok
          ? primaryCode((await response.json()) as AgentView[]) || null
          : null,
      )
      .catch(() => null)
      .then((code) => {
        if (alive) setPrimary({ kind: "ready", code });
      });
    return () => {
      alive = false;
    };
  }, [enabled]);
  return primary;
}

/**
 * 연결 화면 맨 위의 안내다. 고르는 화면 없이 저절로 붙인 전문 에이전트를 알리고, 만들지 못했거나 전문 에이전트가 없으면 만드는 길을 둔다
 * (docs/features/connectors/connector/flow.md 의 「연결 뒤 전문 에이전트에 붙이기」).
 */
export function ConnectorConnectedNotice({
  connectorId,
  title,
  status,
  available,
  singleBinding,
  bindings,
  autoSpecialist,
  justConnected,
  startUseCase = null,
  needsShell = false,
  onBindingsChanged,
  onClose,
}: {
  connectorId: string;
  title: string;
  status: ConnectionStatus;
  available: boolean;
  singleBinding: boolean;
  bindings: readonly BoundAgent[];
  /** 마지막 등록이나 확인 응답의 결과다. 단추 연결로 돌아왔거나 화면을 새로 열었으면 null 이다. */
  autoSpecialist: AutoSpecialist | null;
  justConnected: boolean;
  /** 플러그인이 고른 시작 사례다. 있으면 붙인 안내에 그 제목의 단추를 그린다. */
  startUseCase?: StartUseCase | null;
  /** 셸이 필요한 플러그인이다. 붙인 전문 에이전트의 셸 상태를 읽어 알린다. */
  needsShell?: boolean;
  /** 만들었거나 다시 만들었다. 연결 화면이 붙인 에이전트 목록을 다시 읽는다. */
  onBindingsChanged(): void;
  onClose(): void;
}) {
  const ready = status === "READY" && available;
  const primary = usePrimaryCode(ready);
  const [retry, setRetry] = useState<
    | { kind: "idle" }
    | { kind: "busy" }
    | { kind: "failed"; message: string }
    | { kind: "made"; result: SpecialistAgentResult }
  >({ kind: "idle" });
  // 제안에서 만들었으면 바인딩을 다시 읽어 전문 에이전트가 생겨도 사용자가 닫을 때까지 제안 영역(만든 결과)을 남긴다.
  const [keepOffer, setKeepOffer] = useState(false);
  if (!ready || primary.kind === "loading") return null;
  if (retry.kind === "made") {
    const { agentCode, agentName, connection } = retry.result;
    // 만든 응답은 그때의 상태다. 서버가 반영을 마쳐 목록이 바뀌면 그 상태를 따른다.
    const binding =
      bindings.find((item) => item.agentCode === agentCode) ?? connection;
    return (
      <AttachedLine
        text={`「${agentName}」에 붙였어요.`}
        readiness={boundReadiness(binding)}
        onClose={onClose}
        start={{ agentCode, binding, startUseCase, needsShell }}
      />
    );
  }
  const notice = connectedNotice({
    status,
    available,
    autoSpecialist,
    bindings,
    primaryCode: primary.code,
    justConnected,
  });
  if (keepOffer || notice?.kind === "offer") {
    return (
      <SpecialistAgentOffer
        connectorId={connectorId}
        title={title}
        bindings={bindings}
        detachFrom={bindings.filter(
          (binding) => binding.agentCode === primary.code,
        )}
        singleBinding={singleBinding}
        justConnected={justConnected}
        startUseCase={startUseCase}
        needsShell={needsShell}
        onCreated={() => {
          setKeepOffer(true);
          onBindingsChanged();
        }}
        onClose={onClose}
      />
    );
  }
  if (notice === null) return null;

  async function createAgain() {
    setRetry({ kind: "busy" });
    const draft = specialistDraft(title);
    const result = await createSpecialistAgent(connectorId, {
      ...draft,
      color: null,
      detach: false,
    });
    if (!result.ok) {
      setRetry({ kind: "failed", message: result.message });
      onBindingsChanged();
      return;
    }
    setRetry({ kind: "made", result: result.data });
    onBindingsChanged();
  }

  if (notice.kind === "failed") {
    return (
      <section
        data-testid="connector-connected-notice"
        className="mb-4 space-y-3 rounded-md border border-border bg-card p-4"
      >
        <h2 className="font-semibold">전문 에이전트를 만들지 못했어요</h2>
        <p className="text-sm text-muted-foreground">
          연결은 끝났어요. 이 서비스만 맡는 전문 에이전트를 다시 만들어 볼 수
          있어요.
        </p>
        {retry.kind === "failed" ? (
          <Notice variant="error" role="alert">
            {retry.message}
          </Notice>
        ) : null}
        <div className="flex flex-wrap gap-x-2 gap-y-3">
          <Button
            onClick={() => void createAgain()}
            loading={retry.kind === "busy"}
            loadingText="만드는 중…"
          >
            다시 만들기
          </Button>
          <Button
            variant="outline"
            onClick={onClose}
            disabled={retry.kind === "busy"}
          >
            닫기
          </Button>
        </div>
      </section>
    );
  }

  return (
    <AttachedLine
      text={
        notice.kind === "attached"
          ? `「${notice.agentName}」에 붙였어요.`
          : `「${notice.agentName}」에서 이 서비스를 써요.`
      }
      readiness={notice.readiness}
      onClose={onClose}
      start={{
        agentCode: notice.binding.agentCode,
        binding: notice.binding,
        startUseCase,
        needsShell,
      }}
    />
  );
}

/** 붙은 전문 에이전트와 언제 쓸 수 있는지 알리는 줄이다. */
function AttachedLine({
  text,
  readiness,
  onClose,
  start,
}: {
  text: string;
  readiness: string;
  onClose(): void;
  /** 셸 안내와 시작 단추의 입력이다. */
  start: ComponentProps<typeof SpecialistStart>;
}) {
  return (
    <section
      data-testid="connector-connected-notice"
      className="mb-4 space-y-3 rounded-md border border-border bg-card p-4"
    >
      <p className="flex items-start gap-2 text-sm" role="status">
        <CircleCheck
          aria-hidden="true"
          className="mt-0.5 size-4 shrink-0 text-success"
        />
        <span>
          {text} 비서에게 부탁하면 이 에이전트에게 맡겨요. {readiness}
        </span>
      </p>
      <SpecialistStart {...start} />
      <Button variant="outline" size="sm" onClick={onClose}>
        닫기
      </Button>
    </section>
  );
}
