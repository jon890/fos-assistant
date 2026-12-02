"use client";

import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import type { AgentToolsView } from "@/lib/agent";
import { fetchAgentTools } from "@/lib/agent-api";
import {
  CONNECTION_RISK_MESSAGE,
  SHELL_TOOL_RISK_MESSAGE,
} from "@/lib/agent-connection";
import type { BindingStatus, StartUseCase } from "@/lib/connection";
import { specialistLimits, startReady } from "@/lib/connector-onboarding";
import type { SkippedSkill } from "@/lib/skipped-skill";
import { USE_CASE_PROMPT_KEY } from "@/lib/use-cases";

/** 그 에이전트에 `terminal` 이 켜졌는가. 읽지 못했으면 null 이다. */
function useTerminalOn(agentCode: string, enabled: boolean): boolean | null {
  const [state, setState] = useState<{ code: string; on: boolean | null }>({
    code: "",
    on: null,
  });
  useEffect(() => {
    if (!enabled) return;
    let alive = true;
    void fetchAgentTools(agentCode, false)
      .then(async (response) => {
        if (!response.ok) return null;
        const view = (await response.json()) as AgentToolsView;
        const terminal = view.toolsets.find((tool) => tool.name === "terminal");
        return terminal ? terminal.enabled : view.shellOrFileEnabled;
      })
      .catch(() => null)
      .then((on) => {
        if (alive) setState({ code: agentCode, on });
      });
    return () => {
      alive = false;
    };
  }, [agentCode, enabled]);
  return enabled && state.code === agentCode ? state.on : null;
}

/**
 * 붙은 전문 에이전트 하나의 셸 안내와 시작 단추다(docs/features/connectors/career-evidence/design.md 의 「전문 에이전트의 셸」,
 * 「시작 단추」). 셸 경고는 그 에이전트의 실제 도구 상태로, 기능 제한은 바인딩의 빠진 스킬로 정한다.
 * 단추는 안내가 보이는 동안 계속 그리고, 바로 쓸 수 있고 실행 공간 까닭으로 빠진 스킬이 없을 때만 누를 수 있다.
 */
export function SpecialistStart({
  agentCode,
  binding,
  startUseCase,
  needsShell,
}: {
  agentCode: string;
  binding: {
    status: BindingStatus | null;
    restartRequired: boolean;
    applyFailed?: boolean;
    skippedSkills?: readonly SkippedSkill[];
  };
  startUseCase: StartUseCase | null;
  needsShell: boolean;
}) {
  const router = useRouter();
  const terminalOn = useTerminalOn(agentCode, needsShell);
  const limits = specialistLimits({
    skipped: binding.skippedSkills ?? [],
    terminalOn,
  });

  function start(prompt: string) {
    try {
      sessionStorage.setItem(USE_CASE_PROMPT_KEY, prompt);
    } catch {
      // 저장소를 막은 브라우저는 글을 넘기지 못한다. 대화로만 옮긴다.
    }
    router.push("/");
  }

  if (!limits.shellWarning && limits.messages.length === 0 && !startUseCase)
    return null;
  return (
    <div className="space-y-2" data-testid="specialist-start">
      {/* 단추를 먼저 둔다. 도구 상태를 읽은 뒤 생기는 안내가 단추를 밀지 않게 하려는 것이다(rule-69). */}
      {startUseCase ? (
        <Button
          size="sm"
          disabled={!startReady(binding)}
          onClick={() => start(startUseCase.prompt)}
        >
          {startUseCase.title}
        </Button>
      ) : null}
      {limits.shellWarning ? (
        <Notice variant="warning">
          이 에이전트에 명령 실행, 파일, 코드 실행 도구가 켜져 있어요.{" "}
          {SHELL_TOOL_RISK_MESSAGE} {CONNECTION_RISK_MESSAGE}
        </Notice>
      ) : null}
      {limits.messages.map((message) => (
        <Notice key={message} variant="info">
          {message}
        </Notice>
      ))}
    </div>
  );
}
