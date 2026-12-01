import { FormEvent, useCallback, useEffect, useState } from 'react'
import { api } from './api'
import Bank, { BankPicker, describe, kind } from './Bank'
import QuestionForm, { QuestionPayload } from './QuestionForm'
import { Run, useList } from './useList'
import Review from './Review'
import { CalendarCheck, ClipboardCheck, Clock, FileText, LayoutDashboard, Library, LogOut, Mail, Send, UserCheck, UserX, Users, BarChart3 } from 'lucide-react'
import { Alert, Brand, Card, EmptyRow, Modal, PageHeader, Person, StatusBadge } from './ui'

const NAV_ICONS: Record<string, typeof Users> = {
  Dashboard: LayoutDashboard, Candidates: Users, Exams: FileText, 'Question bank': Library, Invitations: Mail, Results: BarChart3,
}

const when = (s?: string) => (s ? new Date(s).toLocaleString() : '')
const post = (path: string, body?: unknown) => api(path, { method: 'POST', body })

export default function Hr() {
  const [email, setEmail] = useState<string | null | undefined>(undefined)
  const [tab, setTab] = useState('Dashboard')
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')

  useEffect(() => {
    api('/hr/csrf').then(() => api('/hr/me')).then((m) => setEmail(m.email)).catch(() => setEmail(null))
  }, [])

  const run: Run = useCallback(async (work, done) => {
    setError('')
    setMessage('')
    try { await work(); if (done) setMessage(done) } catch (e) {
      if ((e as any).status === 401) setEmail(null)
      setError((e as Error).message)
    }
  }, [])

  if (email === undefined) return <div className="auth"><main className="auth-card">Loading…</main></div>
  if (email === null) {
    return (
      <div className="auth">
        <main className="auth-card">
          <Brand />
          <h1>HR login</h1>
          <p className="lead">Sign in to manage candidates and exams.</p>
          {error && <Alert kind="error">{error}</Alert>}
          <form onSubmit={(e) => {
            e.preventDefault()
            const body = Object.fromEntries(new FormData(e.currentTarget))
            run(async () => { await api('/hr/csrf'); setEmail((await post('/hr/login', body)).email) })
          }}>
            <label>Email<input name="email" type="email" required autoComplete="username" /></label>
            <label>Password<input name="password" type="password" required autoComplete="current-password" /></label>
            <button className="block">Log in</button>
          </form>
        </main>
      </div>
    )
  }
  const pages: Record<string, JSX.Element> = {
    Dashboard: <Dashboard run={run} />, Candidates: <Candidates run={run} />, Exams: <Exams run={run} />, 'Question bank': <Bank run={run} />,
    Invitations: <Invitations run={run} />, Results: <Results run={run} />,
  }
  return (
    <div className="shell">
      <aside className="sidebar">
        <Brand />
        <nav aria-label="HR portal">
          {Object.keys(pages).map((p) => {
            const Icon = NAV_ICONS[p]
            return (
              <button key={p} aria-current={p === tab ? 'page' : undefined}
                onClick={() => { setTab(p); setError(''); setMessage('') }}><Icon size={18} aria-hidden />{p}</button>
            )
          })}
        </nav>
        <div className="sidebar-foot">HR portal</div>
      </aside>
      <div className="workspace">
        <div className="topbar">
          <span className="muted">Signed in as {email}</span>
          <button className="secondary small" onClick={() => run(async () => { await post('/hr/logout'); setEmail(null) })}>
            <LogOut size={15} aria-hidden />Log out
          </button>
        </div>
        <main className="content">
          {error && <Alert kind="error">{error}</Alert>}
          {message && <Alert kind="ok">{message}</Alert>}
          {pages[tab]}
        </main>
      </div>
    </div>
  )
}

function Dashboard({ run }: { run: Run }) {
  const [data, setData] = useState<Record<string, number>>({})
  useEffect(() => { run(async () => setData(await api('/hr/dashboard'))) }, [run])
  const stats = [
    ['pending', 'Awaiting review', Clock], ['accepted', 'Accepted', UserCheck], ['rejected', 'Rejected', UserX],
    ['in_progress', 'Exams in progress', CalendarCheck], ['submitted', 'Exams submitted', ClipboardCheck],
  ] as const
  return (
    <>
      <PageHeader title="Dashboard" subtitle="Registrations and exams at a glance." />
      <div className="stats">
        {stats.map(([k, label, Icon]) => (
          <div className="stat" key={k}>
            <span className="stat-icon"><Icon size={18} aria-hidden /></span>
            <strong>{data[k] ?? '–'}</strong>{label}
          </div>
        ))}
      </div>
      <Card title="Candidate registration link" subtitle="Share this link with students.">
        <div className="share">
          <code>{window.location.origin}/register</code>
          <a href="/register">Open registration page</a>
        </div>
      </Card>
    </>
  )
}

function Candidates({ run }: { run: Run }) {
  const [status, setStatus] = useState('')
  const [branch, setBranch] = useState('')
  const [rows, reload] = useList(`/hr/candidates?status=${status}&branch=${encodeURIComponent(branch)}`, run)
  const [branches] = useList('/hr/branches', run)
  const [exams] = useList('/hr/exams', run)
  const [selected, setSelected] = useState<number[]>([])
  const [photo, setPhoto] = useState<any>(null)
  useEffect(() => setSelected([]), [status, branch])
  const act = (work: () => Promise<unknown>, done: string) => run(async () => { await work(); await reload() }, done)

  function invite(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const f = new FormData(e.currentTarget)
    run(async () => {
      await post('/hr/invitations', { examId: Number(f.get('examId')), candidateIds: selected, expiresAt: new Date(String(f.get('expiresAt'))).toISOString() })
      setSelected([])
    }, 'Invitations sent.')
  }

  return (
    <>
      <PageHeader title="Candidates" subtitle="Review registrations, then invite accepted candidates." />
      <div className="toolbar"><div className="row">
        <label>Status<select value={status} onChange={(e) => setStatus(e.target.value)}>
          <option value="">All</option><option value="PENDING">Awaiting review</option>
          <option value="ACCEPTED">Accepted</option><option value="REJECTED">Rejected</option>
        </select></label>
        <label>Branch<select value={branch} onChange={(e) => setBranch(e.target.value)}>
          <option value="">All</option>{branches.map((b: any) => <option key={b}>{b}</option>)}
        </select></label>
      </div></div>
      <Card flush>
        <table>
          <thead><tr><th>Invite</th><th>Name</th><th>Branch</th><th>Contact</th><th>Status</th><th>Actions</th></tr></thead>
          <tbody>
            {rows.map((c) => (
              <tr key={c.id}>
                <td><input type="checkbox" aria-label={'Select ' + c.name} disabled={c.status !== 'ACCEPTED'}
                  checked={selected.includes(c.id)}
                  onChange={(e) => setSelected(e.target.checked ? [...selected, c.id] : selected.filter((i) => i !== c.id))} /></td>
                <td><Person name={c.name} detail={c.details} /></td>
                <td>{c.branch}</td>
                <td>{c.email}<div className="muted">{c.phone}</div></td>
                <td><StatusBadge value={c.status} /></td>
                <td><div className="actions">
                  {c.has_photo && <button className="secondary" onClick={() => setPhoto(c)}>Photo</button>}
                  {c.status !== 'ACCEPTED' && <button onClick={() => act(() => post(`/hr/candidates/${c.id}/decision`, { status: 'ACCEPTED' }), 'Accepted.')}>Accept</button>}
                  {c.status !== 'REJECTED' && <button className="secondary" onClick={() => act(() => post(`/hr/candidates/${c.id}/decision`, { status: 'REJECTED' }), 'Rejected.')}>Reject</button>}
                  <button className="danger" onClick={() => {
                    if (window.confirm(`Permanently delete ${c.name}, including the photo and exam records?`)) {
                      act(() => api(`/hr/candidates/${c.id}`, { method: 'DELETE' }), 'Deleted.')
                    }
                  }}>Delete</button>
                </div></td>
              </tr>
            ))}
            {!rows.length && <EmptyRow columns={6}>No candidates found.</EmptyRow>}
          </tbody>
        </table>
      </Card>
      {photo && (
        <Modal title={photo.name} onClose={() => setPhoto(null)}>
          <img src={`/api/hr/candidates/${photo.id}/photo`} alt={'Reference photo of ' + photo.name} />
        </Modal>
      )}
      <Card title={`Invite selected accepted candidates (${selected.length})`}
        subtitle="Tick accepted candidates above, then choose an exam and a start deadline.">
        <form className="row" onSubmit={invite}>
          <label className="grow">Exam<select name="examId" required>
            {exams.filter((x) => x.status === 'PUBLISHED').map((x) => <option key={x.id} value={x.id}>{x.title}</option>)}
          </select></label>
          <label className="grow">Must start before<input name="expiresAt" type="datetime-local" required /></label>
          <button disabled={!selected.length}><Send size={15} aria-hidden />Send invitations</button>
        </form>
      </Card>
    </>
  )
}

function Exams({ run }: { run: Run }) {
  const [exams, reload] = useList('/hr/exams', run)
  const [openId, setOpenId] = useState<number | null>(null)
  const open = exams.find((e) => e.id === openId)
  return (
    <>
      <PageHeader title="Exams and questions" subtitle="Create an exam, add questions, then publish it." />
      <Card title="New exam">
        <form className="row" onSubmit={(e) => {
          e.preventDefault()
          const form = e.currentTarget
          const f = new FormData(form)
          run(async () => {
            const r = await post('/hr/exams', { title: f.get('title'), durationMinutes: Number(f.get('duration')), allowBack: f.get('allowBack') === 'on', snapshotCount: Number(f.get('snapshots')) })
            form.reset(); await reload(); setOpenId(r.id)
          }, 'Exam created. Add its questions below.')
        }}>
          <label className="grow">Title<input name="title" required /></label>
          <label>Minutes<input name="duration" type="number" min={1} max={600} defaultValue={60} required /></label>
          <label>Random snapshots<input name="snapshots" type="number" min={0} max={30} defaultValue={5} required /></label>
          <label className="check"><input name="allowBack" type="checkbox" />Allow going back</label>
          <button>Create exam</button>
        </form>
      </Card>
      <Card flush>
        <table>
          <thead><tr><th>Title</th><th>Minutes</th><th>Going back</th><th>Snapshots</th><th>Questions</th><th>Status</th><th></th></tr></thead>
          <tbody>
            {exams.map((x) => (
              <tr key={x.id}>
                <td><strong>{x.title}</strong></td><td className="num">{x.duration_minutes}</td><td>{x.allow_back ? 'Allowed' : 'Blocked'}</td>
                <td className="num">{x.snapshot_count}</td><td className="num">{x.question_count}</td><td><StatusBadge value={x.status} /></td>
                <td><button className="secondary small" onClick={() => setOpenId(x.id)}>Open</button></td>
              </tr>
            ))}
            {!exams.length && <EmptyRow columns={7}>No exams yet.</EmptyRow>}
          </tbody>
        </table>
      </Card>
      {open && <Questions key={open.id} exam={open} run={run} onChange={reload} />}
    </>
  )
}

function Questions({ exam, run, onChange }: { exam: any; run: Run; onChange: () => Promise<void> }) {
  const path = `/hr/exams/${exam.id}/questions`
  const [questions, reload] = useList(path, run)
  const draft = exam.status === 'DRAFT'
  const refresh = async () => { await reload(); await onChange() }

  async function add(question: QuestionPayload) {
    let saved = false
    await run(async () => { await post(path, question); saved = true; await refresh() }, 'Question added.')
    return saved
  }

  return (
    <Card title={exam.title}>
      <ol className="question-list">
        {questions.map((q) => (
          <li key={q.id}>
            <strong>{q.body}</strong> <span className="muted">({kind(q)})</span>
            <div className="muted">{describe(q)}</div>
            <div className="actions">
              {draft && <button className="secondary" onClick={() => run(async () => { await api(`${path}/${q.id}`, { method: 'DELETE' }); await refresh() })}>Remove</button>}
              {q.source_bank_id === null
                ? <button className="secondary" onClick={() => run(async () => { await post(`${path}/${q.id}/to-bank`); await reload() }, 'Saved to the question bank.')}>Save to bank</button>
                : <span className="muted">Copied from or saved to the bank</span>}
            </div>
          </li>
        ))}
      </ol>
      {draft ? (
        <>
          <BankPicker examId={exam.id} run={run} onAdded={refresh}
            inExam={questions.map((q) => q.source_bank_id).filter(Boolean)} />
          <h3>Or write a new question for this exam</h3>
          <QuestionForm submitLabel="Add question" onSave={add} />
          <div className="decision">
            <span className="muted">Publish when all questions are ready.</span>
            <button onClick={() => {
              if (window.confirm('Publish this exam? Questions cannot be changed afterwards.')) run(async () => { await post(`/hr/exams/${exam.id}/publish`); await refresh() }, 'Exam published.')
            }}>Publish exam</button>
          </div>
        </>
      ) : <p className="muted">Published exams cannot be changed.</p>}
    </Card>
  )
}

function Invitations({ run }: { run: Run }) {
  const [rows, reload] = useList('/hr/invitations', run)
  return (
    <>
      <PageHeader title="Invitations"
        subtitle="To invite candidates, select them on the Candidates page. Reissuing cancels the old link. It does not restart an exam." />
      <Card flush>
        <table>
          <thead><tr><th>Candidate</th><th>Exam</th><th>Must start before</th><th>Session</th><th></th></tr></thead>
          <tbody>
            {rows.map((i) => (
              <tr key={i.id}>
                <td><Person name={i.name} detail={i.email} /></td><td>{i.title}</td><td className="num">{when(i.expires_at)}</td>
                <td><StatusBadge value={i.session_status ?? 'NOT_STARTED'} /></td>
                <td><button className="secondary small" onClick={() => run(async () => {
                  const expiresAt = new Date(Math.max(Date.parse(i.expires_at), Date.now() + 86_400_000)).toISOString()
                  await post('/hr/invitations', { examId: i.exam_id, candidateIds: [i.candidate_id], expiresAt })
                  await reload()
                }, 'New link sent. It allows at least 24 hours to start.')}>Reissue link</button></td>
              </tr>
            ))}
            {!rows.length && <EmptyRow columns={5}>No invitations yet.</EmptyRow>}
          </tbody>
        </table>
      </Card>
    </>
  )
}

function Results({ run }: { run: Run }) {
  const [rows, reload] = useList('/hr/results', run)
  const [sessionId, setSessionId] = useState<number | null>(null)
  return (
    <>
      <PageHeader title="Results" subtitle="No pass mark or negative marking is set. A flag is not proof of cheating." />
      <Card flush>
        <table>
          <thead><tr><th>Candidate</th><th>Exam</th><th>Status</th><th>Score</th><th>Submitted</th><th>Tab switches</th><th>Camera flags</th><th>Review</th></tr></thead>
          <tbody>
            {rows.map((r) => (
              <tr key={r.id}>
                <td><Person name={r.name} detail={r.branch} /></td><td>{r.title}</td><td><StatusBadge value={r.status} /></td>
                <td className="num"><strong>{r.score === null ? '–' : `${r.score} / ${r.max_score}`}</strong></td>
                <td className="num">{when(r.submitted_at)}</td><td className="num">{r.tab_switches}</td><td className="num">{r.other_flags}</td>
                <td><div className="actions"><StatusBadge value={r.review_decision} />
                  <button className="secondary" onClick={() => setSessionId(r.id)}>Open</button></div></td>
              </tr>
            ))}
            {!rows.length && <EmptyRow columns={8}>No exams started yet.</EmptyRow>}
          </tbody>
        </table>
      </Card>
      {sessionId !== null && <Review key={sessionId} sessionId={sessionId} run={run} onChange={reload} />}
    </>
  )
}
