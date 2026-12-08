/** 「이렇게 할게요」 번호 단계다. 단계가 없으면 그리지 않는다 */
export function StepList({ steps }: { steps: readonly string[] }) {
  if (steps.length === 0) return null;
  return (
    <section aria-labelledby="use-case-detail-steps">
      <h3
        id="use-case-detail-steps"
        className="mb-1 text-xs font-medium text-muted-foreground"
      >
        이렇게 할게요
      </h3>
      <ol className="flex flex-col gap-1.5">
        {steps.map((step, index) => (
          <li
            key={`${index}:${step}`}
            data-testid="use-case-detail-step"
            className="flex items-start gap-2"
          >
            <span
              aria-hidden="true"
              className="grid size-5 shrink-0 place-items-center rounded-full bg-primary-soft text-xs font-medium"
            >
              {index + 1}
            </span>
            <span className="min-w-0 break-words">{step}</span>
          </li>
        ))}
      </ol>
    </section>
  );
}
