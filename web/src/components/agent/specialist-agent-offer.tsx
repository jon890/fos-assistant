"use client";

import { useEffect, useRef, useState } from "react";
import { CircleCheck } from "lucide-react";
import { Button } from "@/components/ui/button";
import { SpecialistStart } from "@/components/connector/specialist-start";
import type { BoundAgent, StartUseCase } from "@/lib/connection";
import { boundReadiness } from "@/lib/connector-onboarding";
import {
  createdMessage,
  type SpecialistAgentResult,
} from "@/lib/specialist-agent";
import { SpecialistAgentForm } from "./specialist-agent-form";

/**
 * 준비된 연결에 그 서비스를 쓰는 전문 에이전트가 없을 때의 제안이다(docs/features/connectors/connector/flow.md 의 「연결 뒤 전문 에이전트에 붙이기」).
 * 붙은 곳이 없거나 기본 비서에만 붙은 배포 전 연결이 여기 온다. 받으면 같은 자리에서 만들기 화면을 열고, 「나중에」 는 닫는다.
 */
export function SpecialistAgentOffer({
  connectorId,
  title,
  bindings,
  detachFrom,
  singleBinding,
  justConnected,
  startUseCase = null,
  needsShell = false,
  onCreated,
  onClose,
}: {
  connectorId: string;
  title: string;
  /** 그 연결이 붙은 에이전트들이다. 외부 서비스 연결 화면이 반영을 기다리며 다시 읽은 상태다. */
  bindings: readonly BoundAgent[];
  /** 만들 때 뗄 수 있는 곳이다. 기본 비서에만 붙은 배포 전 연결이면 그 기본 비서다. */
  detachFrom: readonly BoundAgent[];
  singleBinding: boolean;
  /** 방금 연결을 마쳤다. 제목이 달라진다. */
  justConnected: boolean;
  /** 플러그인이 고른 시작 사례다. 만든 뒤 그 제목의 단추를 그린다. */
  startUseCase?: StartUseCase | null;
  /** 셸이 필요한 플러그인이다. 만든 에이전트의 셸 상태를 읽어 알린다. */
  needsShell?: boolean;
  /** 만들었다. 외부 서비스 연결 화면이 붙인 에이전트 목록을 다시 읽는다. */
  onCreated(): void;
  onClose(): void;
}) {
  const [step, setStep] = useState<"offer" | "form">("offer");
  const [created, setCreated] = useState<SpecialistAgentResult | null>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);

  useEffect(() => {
    headingRef.current?.focus();
  }, [step, created]);

  return (
    <section
      aria-labelledby="specialist-agent-offer-heading"
      data-testid="specialist-agent-offer"
      className="mb-4 rounded-md border border-border bg-card p-4"
    >
      <h2
        id="specialist-agent-offer-heading"
        ref={headingRef}
        tabIndex={-1}
        className="font-semibold outline-none"
      >
        {created
          ? "전문 에이전트를 만들었어요"
          : step === "form"
            ? "전문 에이전트 만들기"
            : justConnected
              ? `${title} 연결이 끝났어요`
              : "이 서비스를 맡은 전문 에이전트가 없어요"}
      </h2>
      {created ? (
        <div className="mt-3 space-y-3">
          <p className="flex items-start gap-2 text-sm">
            <CircleCheck
              aria-hidden="true"
              className="mt-0.5 size-4 shrink-0 text-success"
            />
            <span>
              {createdMessage(created.agentName, title)}{" "}
              {boundReadiness(
                // 만든 응답은 그때의 상태다. 서버가 반영을 마쳐 목록이 READY 로 바뀌면 그 상태를 따른다.
                bindings.find(
                  (binding) => binding.agentCode === created.agentCode,
                ) ?? created.connection,
              )}
            </span>
          </p>
          <SpecialistStart
            agentCode={created.agentCode}
            binding={
              bindings.find(
                (binding) => binding.agentCode === created.agentCode,
              ) ?? created.connection
            }
            startUseCase={startUseCase}
            needsShell={needsShell}
          />
          <div className="flex flex-wrap gap-x-2 gap-y-3">
            <Button variant="outline" onClick={onClose}>
              닫기
            </Button>
          </div>
        </div>
      ) : step === "form" ? (
        <div className="mt-3">
          <SpecialistAgentForm
            connectorId={connectorId}
            title={title}
            bindings={[...detachFrom]}
            singleBinding={singleBinding}
            cancelLabel="나중에"
            onCancel={onClose}
            onCreated={(result) => {
              setCreated(result);
              onCreated();
            }}
          />
        </div>
      ) : (
        <>
          <p className="mt-1 text-sm text-muted-foreground">
            이 서비스만 맡는 전문 에이전트를 만들까요? 도구가 적은 에이전트가 이
            서비스 일을 더 잘 찾아 써요. 비서는 그 에이전트에게 맡겨요.
          </p>
          <div className="mt-3 flex flex-wrap gap-x-2 gap-y-3">
            <Button onClick={() => setStep("form")}>만들기</Button>
            <Button variant="outline" onClick={onClose}>
              나중에
            </Button>
          </div>
        </>
      )}
    </section>
  );
}
