import {
  CalendarDays,
  Check,
  Circle,
  ClipboardList,
  ExternalLink,
  FileText,
  Hourglass,
  Search,
  ShoppingCart,
  UserRound,
  Wallet,
  type LucideIcon,
} from "lucide-react";
import type { ReactNode } from "react";
import { Badge } from "@/components/ui/badge";
import { buttonVariants } from "@/components/ui/button";
import { cn } from "cn";
import {
  fieldPill,
  reportFieldCountText,
  reportLinks,
  type ReportField,
  type ReportFieldState,
  type WorkKind,
  type WorkReport,
} from "@/lib/work-report";
import type { TaskCard } from "@/lib/task-card";
import type { SubtaskLine } from "@/lib/work-card";
import type { TaskCardActions } from "./task-card";
import { touchTarget } from "./touch-target";
import { WorkSteps } from "./work-steps";
import { WorkStepsView } from "./work-steps-view";

/**
 * 일 카드 결과 보기의 부품이다(multi-task-card spec REQ11, DECISION37). 맡은 에이전트가 남긴 보고로만 그리고, 보고의 글은 모델이 쓴 것이라
 * 평문 텍스트로만 그린다(rule-57). 일 종류 아이콘은 보고의 종류 코드로만 고르고 사이트 이름으로 고르지 않는다(DECISION39).
 */

const KIND_ICONS: Record<WorkKind, LucideIcon> = {
  profile: UserRound,
  resume: FileText,
  shopping: ShoppingCart,
  ledger: Wallet,
  schedule: CalendarDays,
  research: Search,
};

/** 칸 상태의 작은 아이콘이다. 색만으로 상태를 구분하지 않게 모양을 다르게 둔다(DECISION48) */
const FIELD_ICONS: Record<ReportFieldState, LucideIcon> = {
  applied: Check,
  waiting: Hourglass,
  not_yet: Circle,
};

/** 일 종류 아이콘이다. 종류가 없거나 모르는 종류면 기본 아이콘이다 */
export function WorkKindIcon({
  kind,
  className,
}: {
  kind: WorkKind | null;
  className?: string;
}) {
  const Icon = kind === null ? ClipboardList : KIND_ICONS[kind];
  return (
    <Icon
      aria-hidden="true"
      data-testid="work-kind-icon"
      data-kind={kind ?? "default"}
      className={cn("shrink-0 text-muted-foreground", className)}
    />
  );
}

/** 부제다. 무엇을 기준으로 했는지와 칸 셈을 잇는다. 둘 다 없으면 그리지 않는다 */
export function WorkReportBasis({ report }: { report: WorkReport }) {
  const parts = [report.basis, reportFieldCountText(report)].filter(
    (part): part is string => part !== null,
  );
  if (parts.length === 0) return null;
  return (
    <p
      data-testid="work-report-basis"
      className="min-w-0 break-words text-xs text-muted-foreground"
    >
      {parts.join(" · ")}
    </p>
  );
}

/** 결과 보기의 맨 앞이다. 일 종류 아이콘, 일 이름, 부제, 결과 한 줄이다(하위 작업이 하나인 일 카드) */
export function WorkReportLead({
  title,
  report,
}: {
  title: string;
  report: WorkReport;
}) {
  return (
    <div data-testid="work-report-lead" className="flex min-w-0 gap-2">
      <WorkKindIcon kind={report.kind} className="mt-0.5 size-5" />
      <div className="min-w-0 flex-1">
        <p
          data-testid="work-report-title"
          className="min-w-0 break-words font-medium"
        >
          {title}
        </p>
        <WorkReportBasis report={report} />
        {report.summary ? (
          <p
            data-testid="work-report-summary"
            className="mt-1 min-w-0 break-words text-foreground"
          >
            {report.summary}
          </p>
        ) : null}
      </div>
    </div>
  );
}

/** 바뀐 칸 목록이다. 칸이 없으면 그리지 않는다(DECISION52) */
export function WorkReportFields({ report }: { report: WorkReport }) {
  if (report.fields.length === 0) return null;
  return (
    <ul
      data-testid="work-report-fields"
      className="mt-2 flex flex-col divide-y divide-border rounded-md border border-border"
    >
      {report.fields.map((field, index) => (
        <ReportFieldRow key={`${index}:${field.name}`} field={field} />
      ))}
    </ul>
  );
}

/**
 * 칸 하나다. 반영한 칸은 취소선을 그은 전 값과 후 값을 보인다. 가린 칸은 전과 후 없이 칸 이름과 알약만 보인다(DECISION44).
 */
function ReportFieldRow({ field }: { field: ReportField }) {
  const Icon = FIELD_ICONS[field.state];
  const pill = fieldPill(field);
  const values =
    field.state === "applied" &&
    !field.sensitive &&
    (field.before !== null || field.after !== null);
  return (
    <li
      data-testid="work-report-field"
      data-state={field.state}
      className="px-2.5 py-2"
    >
      <div className="flex min-w-0 items-center gap-2">
        <Icon
          aria-hidden="true"
          className={cn(
            "size-3.5 shrink-0",
            field.state === "applied"
              ? "text-success"
              : field.state === "waiting"
                ? "text-warning"
                : "text-muted-foreground",
          )}
        />
        <span
          data-testid="work-report-field-name"
          className="min-w-0 flex-1 break-words"
        >
          {field.name}
        </span>
        <Badge variant={pill.variant} data-testid="work-report-field-pill">
          {pill.text}
        </Badge>
      </div>
      {values ? (
        <p className="mt-1 flex min-w-0 flex-col gap-0.5 pl-5.5 text-xs">
          {field.before !== null ? (
            <del
              data-testid="work-report-field-before"
              className="break-words text-muted-foreground"
            >
              {field.before}
            </del>
          ) : null}
          {field.after !== null ? (
            <span
              data-testid="work-report-field-after"
              className="break-words text-foreground"
            >
              {field.after}
            </span>
          ) : null}
        </p>
      ) : null}
    </li>
  );
}

/**
 * 행동 단추다. 보고에 적힌 https 주소를 새 탭으로 연다(DECISION50). 그 줄이 끝남이고 사람 손 카드가 없을 때만 부르는 쪽이 그린다(DECISION54).
 */
export function WorkReportLinks({ report }: { report: WorkReport }) {
  const links = reportLinks(report);
  if (links.length === 0) return null;
  return (
    <div data-testid="work-report-links" className="mt-2 flex flex-wrap gap-2">
      {links.map((link) => (
        <a
          key={link.key}
          href={link.url}
          target="_blank"
          rel="noopener noreferrer"
          className={cn(
            buttonVariants({
              variant: link.key === "next" ? "default" : "outline",
              size: "sm",
            }),
            touchTarget,
            "max-w-full",
          )}
        >
          <span className="truncate">{link.text}</span>
          <ExternalLink aria-hidden="true" />
        </a>
      ))}
    </div>
  );
}

/**
 * 보고 하나의 결과 보기다. 맨 앞(하위 작업이 하나인 일 카드만), 부제, 바뀐 칸, 행동 단추, 접힌 작업 과정 순이다. 여러 줄 카드의 줄은 줄 머리에
 * 이름과 결과 한 줄이 있어 맨 앞 대신 부제부터 그린다(DECISION41). 단추는 `links` 가 참일 때만 그린다(DECISION54).
 */
export function WorkReportSection({
  card,
  line,
  report,
  lead,
  links,
  actions,
  stepWaits = null,
  stepStop = null,
}: {
  card: TaskCard;
  line: SubtaskLine;
  report: WorkReport;
  /** 맨 앞의 일 이름이다. 없으면 맨 앞 대신 부제만 그린다 */
  lead: string | null;
  links: boolean;
  actions: TaskCardActions;
  /** 단계 보기의 지금 단계 안에 그릴 사람 손 카드다. 단계 보고가 아니면 쓰지 않고 부르는 쪽이 보고 아래에 그린다 */
  stepWaits?: ReactNode;
  /** 단계 보기에서 시간이 지난 지금 단계에 둘 「그만두기」 다 */
  stepStop?: ReactNode;
}) {
  return (
    <div data-testid="work-report" className="mt-2">
      {lead !== null ? (
        <WorkReportLead title={lead} report={report} />
      ) : (
        <WorkReportBasis report={report} />
      )}
      {report.steps ? (
        <WorkStepsView
          line={line}
          report={report}
          waits={stepWaits}
          stop={stepStop}
          actions={actions}
        />
      ) : (
        <WorkReportFields report={report} />
      )}
      {links ? <WorkReportLinks report={report} /> : null}
      <WorkSteps
        card={card}
        subtaskId={line.subtaskId}
        stepCount={line.stepCount ?? 0}
        actions={actions}
      />
    </div>
  );
}
