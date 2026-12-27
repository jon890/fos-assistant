"use client";

import { useEffect, useState } from "react";
import { CircleCheck } from "lucide-react";
import { describeError } from "@/components/error-message";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { COMPACT_BUTTON } from "@/components/connector/compact-button";
import { SpecialistStart } from "@/components/connector/specialist-start";
import { primaryCode, type AgentView } from "@/lib/agent";
import { fetchChatAgents } from "@/lib/chat-api";
import type {
  ConnectionAttachment,
  BoundAgent,
  ConnectionStatus,
  StartUseCase,
} from "@/lib/connection";
import { connectedNotice } from "@/lib/connector-onboarding";

type Primary = { kind: "loading" } | { kind: "ready"; code: string | null };

/** 기본 비서의 번호를 읽는다. 읽지 못하면 null 로 두어 붙은 에이전트를 이름으로만 알린다. */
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
 * 연결 화면 맨 위의 안내다. 연결이 저절로 붙은 곳과 언제 쓸 수 있는지, 붙이지 못한 까닭을 알린다
 * (docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」).
 */
export function ConnectorConnectedNotice({
  status,
  available,
  bindings,
  attachment,
  justConnected,
  startUseCase = null,
  needsShell = false,
  busy,
  checking,
  onRetry,
  onClose,
}: {
  status: ConnectionStatus;
  available: boolean;
  bindings: readonly BoundAgent[];
  /** 마지막 등록이나 확인 응답의 결과이거나, 다시 붙이기를 멈춘 연결의 읽기 응답이다. 그 밖에는 null 이다. */
  attachment: ConnectionAttachment | null;
  justConnected: boolean;
  /** 플러그인이 고른 시작 사례다. 있으면 붙인 안내에 그 제목의 단추를 그린다. */
  startUseCase?: StartUseCase | null;
  /** 셸이 필요한 독립 기능 플러그인이다. 비서가 아니라 그 기능의 에이전트에 붙는다. */
  needsShell?: boolean;
  /** 연결 화면의 다른 요청이 도는 중이다. */
  busy: boolean;
  /** 「연결 다시 확인」 이 도는 중이다. */
  checking: boolean;
  /** 「연결 다시 확인」 과 같다. 서버가 실패를 처음부터 다시 센다. */
  onRetry(): void;
  onClose(): void;
}) {
  const ready = status === "READY" && available;
  const primary = usePrimaryCode(ready);
  if (!ready || primary.kind === "loading") return null;
  const notice = connectedNotice({
    status,
    available,
    attachment,
    bindings,
    primaryCode: primary.code,
    justConnected,
    needsShell,
  });
  if (notice === null) return null;

  if (notice.kind === "failed") {
    return (
      <section
        data-testid="connector-connected-notice"
        className="mb-4 space-y-3 rounded-lg border border-border bg-card p-4"
      >
        <h2 className="font-semibold">{notice.title}</h2>
        <Notice variant="error" role="alert">
          {describeError(
            notice.reason ?? "",
            "붙이는 중에 문제가 생겼어요. 잠시 뒤 다시 해 주세요.",
          )}
        </Notice>
        <p className="text-sm text-muted-foreground">
          연결은 끝났어요. 연결을 다시 확인하고 붙여 볼 수 있어요.
        </p>
        <Button
          className={COMPACT_BUTTON}
          onClick={onRetry}
          disabled={busy}
          loading={checking}
          loadingText="확인하는 중…"
        >
          다시 붙이기
        </Button>
      </section>
    );
  }

  if (notice.kind === "stopped") {
    return (
      <section
        data-testid="connector-connected-notice"
        className="mb-4 space-y-3 rounded-lg border border-border bg-card p-4"
      >
        <Notice variant="error" role="alert">
          {notice.text}
        </Notice>
        <Button variant="outline" size="sm" onClick={onClose}>
          닫기
        </Button>
      </section>
    );
  }

  return (
    <section
      data-testid="connector-connected-notice"
      className="mb-4 space-y-3 rounded-lg border border-border bg-card p-4"
    >
      <p className="flex items-start gap-2 text-sm" role="status">
        <CircleCheck
          aria-hidden="true"
          className="mt-0.5 size-4 shrink-0 text-success"
        />
        <span>{notice.text}</span>
      </p>
      {notice.binding ? (
        <SpecialistStart
          agentCode={notice.binding.agentCode}
          binding={notice.binding}
          startUseCase={startUseCase}
          needsShell={needsShell}
        />
      ) : null}
      <Button variant="outline" size="sm" onClick={onClose}>
        닫기
      </Button>
    </section>
  );
}
