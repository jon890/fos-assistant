"use client";

import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "../ui/alert-dialog.tsx";
import { Badge } from "../ui/badge.tsx";
import { Button } from "../ui/button.tsx";
import { ConnectorDetailsFold } from "../connector/connector-identity.tsx";
import { useBindingPoll } from "../connector/use-binding-poll.ts";
import { Notice } from "../ui/notice.tsx";
import {
  GROUP_VISIBILITY,
  type AdminAgent,
  type AgentToolsView,
} from "../../lib/agent.ts";
import {
  agentConnectionLabel,
  bindAgentConnection,
  listAgentConnections,
  unbindAgentConnection,
  type AgentConnectionBlock,
  type AgentConnectionView,
} from "../../lib/agent-connection.ts";

import { AGENT_CONNECTION_BLOCK_MESSAGES } from "../../lib/agent-connections-block.ts";
import { isAwaitingApply } from "../../lib/binding-poll.ts";
import { bindingUnconfirmed, readConnectors } from "../../lib/connection.ts";
import {
  installedSkills,
  skippedSkillMessages,
} from "../../lib/skipped-skill.ts";
import {
  boundReadiness,
  CONNECTOR_REMOVED_MESSAGE,
} from "../../lib/connector-onboarding.ts";

type Props = {
  code: string;
  initialConnections: readonly AgentConnectionView[];
  initialBlockedReason: AgentConnectionBlock | null;
  visibility: AdminAgent["visibility"] | undefined;
  /** 실제 활성 상태다. 도구를 읽지 못했으면 null 이고 도구에 따른 안내를 하지 않는다. */
  toolState: AgentToolsView | null;
};

/** 뗀 줄이다. 붙인 뒤의 상태와 빠진 스킬을 함께 비운다. */
const UNBOUND = {
  bound: false,
  status: null,
  restartRequired: false,
  applyFailed: false,
  skippedSkills: [],
  installStalled: false,
  preparing: false,
} satisfies Partial<AgentConnectionView>;

const RISK_MESSAGE =
  "이 에이전트가 이 서비스의 도구를 직접 써요. 명령 실행이나 파일 도구를 함께 쓰면 연결 정보에 접근할 수 있어요. 읽은 내용이 다른 도구를 통해 인터넷으로 나갈 수도 있어요.";

const SHELL_RISK_MESSAGE =
  "셸이 켜진 에이전트는 실행 공간 안에서 읽은 내용을 인터넷으로 보낼 수 있어요.";

/** 붙이기 확인 창이다. 요청이 도는 동안 닫히지 않고, 실패하면 창이 남아 까닭을 보인다. 외부 서비스 연결 화면의 에이전트 고르기도 쓴다. */
export function BindConfirm({
  title,
  busy,
  error,
  shellOrFile,
  onCancel,
  onConfirm,
}: {
  title: string;
  busy: boolean;
  error: string | null;
  shellOrFile: boolean;
  onCancel(): void;
  onConfirm(): void;
}) {
  return (
    <AlertDialog
      open
      onOpenChange={(open) => {
        if (!open) onCancel();
      }}
    >
      <AlertDialogContent
        onEscapeKeyDown={(event) => {
          if (busy) event.preventDefault();
        }}
      >
        <AlertDialogHeader>
          <AlertDialogTitle>{title} 연결을 붙일까요?</AlertDialogTitle>
          <AlertDialogDescription>{RISK_MESSAGE}</AlertDialogDescription>
        </AlertDialogHeader>
        {shellOrFile ? (
          <Notice variant="warning">{SHELL_RISK_MESSAGE}</Notice>
        ) : null}
        {error ? (
          <Notice variant="error" role="alert">
            {error}
          </Notice>
        ) : null}
        <AlertDialogFooter>
          {/* AlertDialogCancel 로 두어야 Radix 가 창을 열 때 「취소」 에 초점을 준다. */}
          <AlertDialogCancel asChild>
            <Button variant="outline" disabled={busy}>
              취소
            </Button>
          </AlertDialogCancel>
          {/* 붙이기가 실패해도 창이 남아 까닭을 보이게 일반 Button 으로 둔다. */}
          <Button loading={busy} loadingText="붙이는 중" onClick={onConfirm}>
            붙이기
          </Button>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}

function stateVariant(view: AgentConnectionView) {
  if (!view.bound) return "outline" as const;
  return agentConnectionLabel(view) === "붙음"
    ? ("success" as const)
    : ("warning" as const);
}

/**
 * 연결 한 줄이다. 붙일 수 없는 에이전트와 준비되지 않은 연결에는 붙이기 단추가 없다.
 * 없앤 플러그인은 쓸 수 없다는 안내만 보이고, 붙어 있으면 떼기만 할 수 있다.
 * 기본 비서에서는 없앤 플러그인과 비서에 붙은 옛 독립 기능 연결만 뗀다. 그 밖의 서비스는 서버가 다시 붙이므로 연결을 끊어야 그만 쓴다.
 */
function ConnectionRow({
  view,
  pending,
  blocked,
  kept,
  skillsOff,
  onBind,
  onUnbind,
}: {
  view: AgentConnectionView;
  pending: string | null;
  blocked: boolean;
  /** 서버가 이 에이전트에 붙여 두어 떼도 다시 붙는 연결이다. */
  kept: boolean;
  skillsOff: boolean;
  onBind(): void;
  onUnbind(): void;
}) {
  const ready = view.connectionStatus === "READY";
  const stopped =
    !view.applyFailed &&
    !view.removed &&
    (view.installStalled || bindingUnconfirmed(view));
  return (
    <li
      data-testid="agent-connection"
      className="flex flex-wrap items-center justify-between gap-3 p-3"
    >
      <div className="min-w-0 text-sm">
        <p className="font-medium break-all">{view.title}</p>
        <ConnectorDetailsFold className="mt-1 text-xs">
          <p className="text-muted-foreground">도구 {view.toolCount}개</p>
        </ConnectorDetailsFold>
        {view.bound ? (
          <p className="mt-1 text-xs text-muted-foreground">
            {/* 이 화면에는 「연결 다시 확인」 이 없어 그 단추가 있는 연결 화면으로 보낸다. */}
            {stopped ? (
              <>
                {view.installStalled
                  ? "붙이지 못했어요."
                  : "쓸 수 있는지 확인하지 못했어요."}{" "}
                <Link
                  prefetch={false}
                  href={`/connections/${view.connectorId}`}
                  className="touch-area underline underline-offset-4"
                >
                  연결 화면
                </Link>
                에서 「연결 다시 확인」 을 눌러 주세요.
              </>
            ) : (
              boundReadiness(view)
            )}
          </p>
        ) : null}
        {!view.bound && view.removed ? (
          <p className="mt-1 text-xs text-muted-foreground">
            {CONNECTOR_REMOVED_MESSAGE}
          </p>
        ) : null}
        {!view.bound && !view.removed && !ready && !blocked ? (
          <p className="mt-1 text-xs text-muted-foreground">
            외부 서비스 연결에서 연결을 확인해 주세요.
          </p>
        ) : null}
        {!view.removed &&
        installedSkills(view.skills, view.skippedSkills).length > 0 &&
        skillsOff ? (
          <p className="mt-1 text-xs text-muted-foreground">
            지침을 쓰려면 스킬 도구를 켜세요.
          </p>
        ) : null}
        {(view.removed ? [] : view.skippedSkills).map((skipped) => (
          <div
            key={skipped.name}
            data-testid="agent-connection-skipped-skill"
            className="mt-1 text-xs text-muted-foreground"
          >
            <p>
              <span className="font-medium break-all">{skipped.name}</span>{" "}
              스킬은 함께 설치되지 않았어요.
            </p>
            {skippedSkillMessages(skipped.reasons).map((message) => (
              <p key={message}>{message}</p>
            ))}
          </div>
        ))}
      </div>
      <div className="flex items-center gap-2">
        <Badge
          variant={stateVariant(view)}
          data-testid="agent-connection-state"
        >
          {agentConnectionLabel(view)}
        </Badge>
        {view.bound && !kept ? (
          <Button
            size="sm"
            variant="outline"
            disabled={pending !== null}
            loading={pending === view.connectorId}
            loadingText="떼는 중"
            onClick={onUnbind}
          >
            떼기
          </Button>
        ) : !view.bound && !blocked && ready && !view.removed ? (
          <Button
            size="sm"
            variant="outline"
            disabled={pending !== null}
            onClick={onBind}
          >
            붙이기
          </Button>
        ) : null}
      </div>
    </li>
  );
}

/**
 * 「이 에이전트가 쓰는 연결」 이다. 주인이 자기 연결을 이 에이전트에 붙이고 뗀다.
 *
 * <p>붙이기는 확인 창을 거친다. 붙인 연결의 도구를 이 에이전트가 직접 쓰므로, 셸과 파일 도구가 켜져 있으면 그 위험까지 알린다.
 * 셸은 사용자별 실행 공간에서만 돌지만 읽은 내용을 인터넷으로 보낼 수 있다(ADR-086, ADR-20261120 / no-local-shell). 계정 연결은
 * 외부 서비스 연결 화면이 한다.
 */
export function AgentConnectionsSection({
  code,
  initialConnections,
  initialBlockedReason,
  visibility,
  toolState,
}: Props) {
  const [connections, setConnections] = useState(initialConnections);
  const [pending, setPending] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState<AgentConnectionView | null>(
    null,
  );
  // 공개 범위는 이 화면에서 바뀔 수 있다. 그룹 공개를 비공개로 되돌리면 다시 붙일 수 있다.
  // 공개 범위를 모르거나 기본 비서면 서버가 준 까닭을 그대로 쓴다.
  const blockedReason: AgentConnectionBlock | null =
    initialBlockedReason === "PRIMARY_AGENT" || visibility === undefined
      ? initialBlockedReason
      : visibility === GROUP_VISIBILITY
        ? "AGENT_NOT_PRIVATE"
        : null;
  const primary = blockedReason === "PRIMARY_AGENT";
  // 비서에 붙은 옛 독립 기능 연결은 서버가 떼기를 받는다. 읽지 못하면 떼기를 보이지 않는다.
  const [standalone, setStandalone] = useState<readonly string[]>([]);
  useEffect(() => {
    if (!primary) return;
    void readConnectors().then((catalog) => {
      if (catalog.ok)
        setStandalone(
          catalog.data.filter((item) => item.needsShell).map((item) => item.id),
        );
    });
  }, [primary]);
  // 도구 조회가 실패하면 활성 상태를 모르므로 연결 고르기와 같은 위험 안내를 보인다.
  const shellOrFile = toolState === null || toolState.shellOrFileEnabled;
  const skillsOff = toolState !== null && !toolState.skillsEnabled;

  // 붙이거나 떼는 요청마다 올린다. 다시 읽는 동안 올랐다면 그 응답은 낡았으므로 버린다.
  const mutations = useRef(0);
  // 붙인 바인딩의 반영이 끝나면 서버가 READY 로 바꾼다. 새로 고치지 않아도 보이게 기다리는 동안 다시 읽는다.
  useBindingPoll(
    connections.some((item) => item.bound && isAwaitingApply(item)),
    async () => {
      if (pending !== null) return;
      const seen = mutations.current;
      const reloaded = await listAgentConnections(code);
      if (!reloaded.ok || mutations.current !== seen) return;
      setConnections(reloaded.data.connections);
    },
  );

  function replace(next: AgentConnectionView) {
    const updated = connections.map((item) =>
      item.connectorId === next.connectorId ? next : item,
    );
    setConnections(updated);
  }

  async function bind(view: AgentConnectionView) {
    mutations.current += 1;
    setPending(view.connectorId);
    setError(null);
    const result = await bindAgentConnection(code, view.connectorId);
    if (!result.ok) {
      // 실패해도 서버에는 바인딩이 남았을 수 있다(대시보드가 실패해 붙이는 중으로 남는 경우).
      // 목록을 다시 읽어 화면과 도구 절의 위험 안내를 서버 상태에 맞춘다. 다시 읽기도 실패하면 지금 화면을 둔다.
      const reloaded = await listAgentConnections(code);
      setPending(null);
      setError(result.message);
      if (reloaded.ok) {
        setConnections(reloaded.data.connections);
      }
      return;
    }
    setPending(null);
    setConfirming(null);
    replace(result.data);
  }

  async function unbind(view: AgentConnectionView) {
    if (pending !== null) return;
    mutations.current += 1;
    setPending(view.connectorId);
    setError(null);
    const result = await unbindAgentConnection(code, view.connectorId);
    setPending(null);
    if (!result.ok) {
      setError(result.message);
      return;
    }
    replace({ ...view, ...UNBOUND });
  }

  function cancel() {
    if (pending !== null) return;
    setConfirming(null);
    setError(null);
  }

  return (
    <section
      aria-label="이 에이전트가 쓰는 연결"
      className="mt-8 rounded-md border border-border p-4"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="font-semibold">이 에이전트가 쓰는 연결</h2>
      </div>
      {connections.length === 0 ? (
        <>
          <p className="mt-2 text-sm text-muted-foreground">
            {blockedReason
              ? "아직 연결한 계정이 없어요."
              : "아직 연결한 계정이 없어요. 「연결」 에서 서비스 계정을 연결하면 여기서 이 에이전트에 붙일 수 있어요."}
          </p>
          {blockedReason ? (
            <Notice variant="info" role="status" className="mt-4">
              {AGENT_CONNECTION_BLOCK_MESSAGES[blockedReason]}
            </Notice>
          ) : null}
        </>
      ) : (
        <>
          <p className="mt-1 text-sm text-muted-foreground">
            붙인 연결의 도구를 이 에이전트가 직접 써요.
          </p>
          {blockedReason ? (
            <Notice variant="info" role="status" className="mt-4">
              {AGENT_CONNECTION_BLOCK_MESSAGES[blockedReason]}
            </Notice>
          ) : null}
          {error && confirming === null ? (
            <Notice variant="error" role="alert" className="mt-4">
              {error}
            </Notice>
          ) : null}
          <ul className="mt-4 divide-y divide-border rounded-md border border-border">
            {connections.map((view) => (
              <ConnectionRow
                key={view.connectorId}
                view={view}
                pending={pending}
                blocked={blockedReason !== null}
                kept={
                  primary &&
                  !view.removed &&
                  !standalone.includes(view.connectorId)
                }
                skillsOff={skillsOff}
                onUnbind={() => void unbind(view)}
                onBind={() => {
                  setError(null);
                  setConfirming(view);
                }}
              />
            ))}
          </ul>
        </>
      )}
      {confirming ? (
        <BindConfirm
          title={confirming.title}
          busy={pending !== null}
          error={error}
          shellOrFile={shellOrFile}
          onCancel={cancel}
          onConfirm={() => void bind(confirming)}
        />
      ) : null}
    </section>
  );
}
