import { ReactNode, useEffect, useRef } from 'react'
import { AlertCircle, AlertTriangle, Check, CheckCircle2, Inbox, ShieldCheck, X } from 'lucide-react'

type Tone = 'neutral' | 'info' | 'success' | 'warning' | 'danger'

/** Every stored status has one readable label and colour. */
const STATUS: Record<string, [string, Tone]> = {
  PENDING: ['Awaiting review', 'warning'], ACCEPTED: ['Accepted', 'success'], REJECTED: ['Rejected', 'danger'],
  DRAFT: ['Draft', 'neutral'], PUBLISHED: ['Published', 'success'],
  NOT_STARTED: ['Not started', 'neutral'], IN_PROGRESS: ['In progress', 'info'],
  SUBMITTED: ['Submitted', 'success'], AUTO_SUBMITTED: ['Auto-submitted', 'warning'],
  CLEARED: ['Cleared', 'success'], CONCERN: ['Concern', 'danger'], DISMISSED: ['Dismissed', 'neutral'],
  UNREVIEWED: ['Not reviewed', 'neutral'],
}

export function StatusBadge({ value }: { value?: string | null }) {
  const key = value ?? 'UNREVIEWED'
  const [label, tone] = STATUS[key] ?? [key, 'neutral']
  return <span className={`badge badge-${tone}`}>{label}</span>
}

export function Brand() {
  return (
    <span className="brand">
      <span className="brand-mark"><ShieldCheck size={18} aria-hidden /></span>
      RecruitDesk
    </span>
  )
}

export function PageHeader({ title, subtitle, action }: { title: string; subtitle?: ReactNode; action?: ReactNode }) {
  return (
    <header className="page-header">
      <div><h1>{title}</h1>{subtitle && <p>{subtitle}</p>}</div>
      {action}
    </header>
  )
}

export function Card({ title, subtitle, children, flush }: {
  title?: ReactNode; subtitle?: ReactNode; children: ReactNode; flush?: boolean
}) {
  return (
    <section className="panel">
      {(title || subtitle) && (
        <div className="panel-head">{title && <h2>{title}</h2>}{subtitle && <p>{subtitle}</p>}</div>
      )}
      <div className={flush ? 'table-scroll' : 'panel-body'}>{children}</div>
    </section>
  )
}

export function EmptyRow({ columns, children }: { columns: number; children: ReactNode }) {
  return <tr><td colSpan={columns}><div className="empty"><Inbox size={28} aria-hidden /><span>{children}</span></div></td></tr>
}

export function Person({ name, detail }: { name: string; detail?: ReactNode }) {
  const initials = name.split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0]).join('').toUpperCase()
  return (
    <div className="person">
      <span className="avatar" aria-hidden>{initials}</span>
      <div><strong>{name}</strong>{detail && <div className="muted">{detail}</div>}</div>
    </div>
  )
}

const ALERT_ICONS = { error: AlertCircle, ok: CheckCircle2, notice: AlertTriangle }

export function Alert({ kind, children }: { kind: keyof typeof ALERT_ICONS; children: ReactNode }) {
  const Icon = ALERT_ICONS[kind]
  return (
    <div className={`alert ${kind}`} role={kind === 'ok' ? 'status' : 'alert'}>
      <Icon size={18} aria-hidden /><span>{children}</span>
    </div>
  )
}

export function Stepper({ steps, current }: { steps: string[]; current: number }) {
  return (
    <ol className="stepper">
      {steps.map((s, i) => (
        <li key={s} className={i < current ? 'done' : i === current ? 'active' : ''} aria-current={i === current ? 'step' : undefined}>
          <span>{i < current ? <Check size={14} aria-hidden /> : i + 1}</span>{s}
        </li>
      ))}
    </ol>
  )
}

export function Modal({ title, onClose, children }: { title: string; onClose: () => void; children: ReactNode }) {
  const dialog = useRef<HTMLDialogElement>(null)
  useEffect(() => { if (!dialog.current!.open) dialog.current!.showModal() }, [])
  return (
    <dialog ref={dialog} className="modal" onClose={onClose} aria-label={title}>
      <div className="modal-head">
        <h2>{title}</h2>
        <button type="button" className="icon-button" aria-label="Close" onClick={onClose}><X size={18} /></button>
      </div>
      {children}
    </dialog>
  )
}

/** The centred layout candidates see. */
export function CandidateShell({ children, wide }: { children: ReactNode; wide?: boolean }) {
  return (
    <div className="candidate">
      <div className="candidate-top"><Brand /></div>
      <main className={wide ? 'sheet sheet-wide' : 'sheet'}>{children}</main>
    </div>
  )
}
