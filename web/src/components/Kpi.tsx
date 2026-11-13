import type { ReactNode } from "react";

export type Status = "good" | "warning" | "critical" | undefined;

const ICON: Record<string, string> = { good: "●", warning: "▲", critical: "■" };
const LABEL: Record<string, string> = { good: "OK", warning: "Achtung", critical: "Kritisch" };

interface Props {
  label: string;
  value: ReactNode;
  sub?: ReactNode;
  status?: Status;
  /** 0..1 fill of a small meter under the value */
  meter?: number;
  title?: string;
}

export default function Kpi({ label, value, sub, status, meter, title }: Props) {
  return (
    <div className="kpi" title={title}>
      <div className="kpi-label">
        <span>{label}</span>
        {status && (
          <span className={`status status-${status}`}>
            <span aria-hidden>{ICON[status]}</span> {LABEL[status]}
          </span>
        )}
      </div>
      <div className="kpi-value">{value}</div>
      {meter != null && (
        <div className="meter">
          <div className={`meter-fill ${status ? "meter-" + status : ""}`} style={{ width: `${Math.max(0, Math.min(1, meter)) * 100}%` }} />
        </div>
      )}
      {sub && <div className="kpi-sub">{sub}</div>}
    </div>
  );
}
