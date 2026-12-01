import { useCallback, useEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'
import EntryCheck, { EntryProgress } from './EntryCheck'
import ExamCamera from './ExamCamera'
import { Camera, CheckCircle2, Clock, Eye, Save, Timer, Undo2, CalendarClock } from 'lucide-react'
import { Alert, CandidateShell } from './ui'

interface Info { state: string; candidateName: string; examTitle: string; durationMinutes: number; allowBack: boolean; startBy: string; usesSnapshots: boolean; entry: EntryProgress }
interface View {
  index: number; total: number; allowBack: boolean; secondsLeft: number
  question: { id: number; type: 'MCQ' | 'BLANK'; body: string; marks: number; options: { id: number; body: string }[] }
  answer: { option_id: number | null; text_response: string | null } | null
}

const token = window.location.hash.slice(1)
const storageKey = 'exam-key:' + token
const readKey = () => { try { return localStorage.getItem(storageKey) ?? '' } catch { return '' } }
const storeKey = (k: string) => { try { localStorage.setItem(storageKey, k) } catch { /* key stays in memory */ } }

export default function Exam() {
  const [info, setInfo] = useState<Info | null>(null)
  const [view, setView] = useState<View | null>(null)
  const [optionId, setOptionId] = useState<number | null>(null)
  const [text, setText] = useState('')
  const [saveState, setSaveState] = useState('')
  const [endsAt, setEndsAt] = useState(0)
  const [left, setLeft] = useState(0)
  const [warning, setWarning] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const key = useRef(readKey())
  // Saves run one after another so an older answer can never overwrite a newer one.
  const queue = useRef<Promise<unknown>>(Promise.resolve())
  const unsaved = useRef<{ questionId: number; optionId: number | null; text: string | null } | null>(null)
  const timer = useRef<number>()

  const call = useCallback(<T,>(path: string, method = 'GET', body?: unknown) =>
    api<T>('/public/exam' + path, { method, body, headers: { 'X-Invite-Token': token, 'X-Session-Key': key.current } }), [])

  const show = (v: View) => {
    setView(v)
    setOptionId(v.answer?.option_id ?? null)
    setText(v.answer?.text_response ?? '')
    setEndsAt(Date.now() + v.secondsLeft * 1000)
    setLeft(v.secondsLeft)
    setSaveState('')
  }

  const refresh = useCallback(async () => {
    try {
      const i = await call<Info>('')
      setInfo(i)
      if (i.state !== 'IN_PROGRESS') { setView(null); return }
      if (key.current) show(await call<View>('/question'))
    } catch (e) {
      const status = (e as ApiError).status
      if (status === 401) { key.current = ''; setView(null) }
      else if (status === 409) setInfo(await call<Info>(''))
      else setError((e as Error).message)
    }
  }, [call])

  useEffect(() => { refresh() }, [refresh])

  const flush = useCallback(() => {
    window.clearTimeout(timer.current)
    queue.current = queue.current.catch(() => {}).then(async () => {
      const pending = unsaved.current
      if (!pending) return
      setSaveState('Saving…')
      try {
        await call('/answer', 'PUT', pending)
        if (unsaved.current === pending) { unsaved.current = null; setSaveState('Saved') }
      } catch (e) {
        setSaveState('Not saved yet')
        throw e
      }
    })
    return queue.current
  }, [call])

  function change(nextOption: number | null, nextText: string, delay: number) {
    setOptionId(nextOption)
    setText(nextText)
    const mcq = view!.question.type === 'MCQ'
    unsaved.current = { questionId: view!.question.id, optionId: mcq ? nextOption : null, text: mcq ? null : nextText }
    setSaveState('Not saved yet')
    window.clearTimeout(timer.current)
    timer.current = window.setTimeout(() => { flush().catch((e) => setError(e.message)) }, delay)
  }

  // Retry unsaved answers, for example after the network comes back.
  useEffect(() => {
    const id = window.setInterval(() => {
      if (unsaved.current) flush().then(() => setError('')).catch((e) => { if (e.status === 409) refresh() })
    }, 5000)
    return () => window.clearInterval(id)
  }, [flush, refresh])

  const running = view !== null
  useEffect(() => {
    if (!running) return
    const id = window.setInterval(() => {
      const seconds = Math.max(0, Math.round((endsAt - Date.now()) / 1000))
      setLeft(seconds)
      if (seconds === 0) { window.clearInterval(id); window.setTimeout(refresh, 1500) }
    }, 500)
    return () => window.clearInterval(id)
  }, [running, endsAt, refresh])

  useEffect(() => {
    if (!running) return
    // A refresh or navigation also hides the page. It fires pagehide first, so it is not counted.
    let unloading = false
    const leaving = () => { unloading = true }
    const returned = () => { unloading = false }
    const hidden = () => {
      if (unloading || document.visibilityState !== 'hidden') return
      call<{ count: number }>('/tab-hidden', 'POST')
        .then((r) => setWarning(`You left the exam tab. This has been recorded for HR (${r.count} so far).`))
        .catch(() => {})
    }
    window.addEventListener('pagehide', leaving)
    window.addEventListener('pageshow', returned)
    document.addEventListener('visibilitychange', hidden)
    return () => {
      window.removeEventListener('pagehide', leaving)
      window.removeEventListener('pageshow', returned)
      document.removeEventListener('visibilitychange', hidden)
    }
  }, [running, call])

  async function run(work: () => Promise<unknown>) {
    setBusy(true)
    setError('')
    try { await work() } catch (e) {
      setError((e as Error).message)
      if ([401, 409].includes((e as ApiError).status)) await refresh()
    } finally { setBusy(false) }
  }

  // One entry step: run it, then reload progress whether or not it worked.
  const step = async (work: () => Promise<unknown>) => {
    setBusy(true)
    setError('')
    try { await work() } catch (e) { setError((e as Error).message) }
    try { setInfo(await call<Info>('')) } catch (e) { setError((e as Error).message) }
    setBusy(false)
  }

  const enter = async (path: string) => {
    const r = await call<{ sessionKey: string }>(path, 'POST')
    key.current = r.sessionKey
    storeKey(r.sessionKey)
    await refresh()
  }

  const move = (step: number) => run(async () => {
    await flush()
    show(await call<View>('/move', 'POST', { fromIndex: view!.index, step }))
  })

  const submit = () => {
    if (!window.confirm('Submit the exam? You cannot change answers afterwards.')) return
    run(async () => { await flush(); await call('/submit', 'POST'); await refresh() })
  }

  const clock = `${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')}`

  return (
    <CandidateShell>
      {error && <Alert kind="error">{error}</Alert>}
      {!token || !info ? <p>{token ? 'Loading…' : 'Open the exam link from your invitation email.'}</p>
        : info.state === 'SUBMITTED' ? (
          <div className="result-state">
            <CheckCircle2 size={52} aria-hidden />
            <h1>{info.examTitle}</h1>
            <p role="status">Your exam has been submitted. HR will contact you.</p>
          </div>
        ) : info.state === 'EXPIRED' ? (
          <div className="result-state">
            <CalendarClock size={52} className="warn" aria-hidden />
            <h1>{info.examTitle}</h1>
            <p>This invitation has expired. Contact HR.</p>
          </div>
        ) : info.state === 'NOT_STARTED' ? (
          <>
            <h1>{info.examTitle}</h1>
            <p className="lead">Hello {info.candidateName}.</p>
            <ul className="rules">
              <li><Timer size={17} aria-hidden />You have {info.durationMinutes} minutes. The timer starts when you select Start exam.</li>
              <li><Undo2 size={17} aria-hidden />{info.allowBack ? 'You can go back to earlier questions.' : 'You cannot go back after selecting Next.'}</li>
              <li><Save size={17} aria-hidden />Answers are saved as you go. The exam is submitted automatically when time ends.</li>
              <li><Eye size={17} aria-hidden />Leaving the exam tab is recorded for HR.</li>
              {info.usesSnapshots && <li><Camera size={17} aria-hidden />Keep your camera on. It takes photos at random times.</li>}
              <li><CalendarClock size={17} aria-hidden />Start before {new Date(info.startBy).toLocaleString()}.</li>
            </ul>
            <EntryCheck progress={info.entry} usesSnapshots={info.usesSnapshots} call={call} step={step} busy={busy}
              actionLabel="Start exam" onReady={() => run(() => enter('/start'))} />
          </>
        ) : !view ? (
          <>
            <h1>Resume your exam</h1>
            <Alert kind="notice">This browser does not hold your session. The timer is still running. Complete the checks again.
              Resuming here signs out the other browser.</Alert>
            <EntryCheck progress={info.entry} usesSnapshots={info.usesSnapshots} call={call} step={step} busy={busy}
              actionLabel="Resume exam" onReady={() => run(() => enter('/resume'))} />
          </>
        ) : (
          <>
            <div className="exam-head">
              <div className="exam-head-row">
                <div>
                  <div className="exam-title">{info.examTitle}</div>
                  <div className="muted">Question {view.index + 1} of {view.total}</div>
                </div>
                <span role="timer" aria-label="Time remaining" className={left <= 300 ? 'timer urgent' : 'timer'}>
                  <Clock size={17} aria-hidden />{clock}
                </span>
              </div>
              <div className="progress" aria-hidden><div style={{ width: `${((view.index + 1) / view.total) * 100}%` }} /></div>
            </div>
            {warning && <Alert kind="notice">{warning}</Alert>}
            {info.usesSnapshots && <ExamCamera call={call} />}
            <h2 className="question">{view.question.body}</h2>
            <p className="muted">{view.question.marks} mark{view.question.marks > 1 ? 's' : ''}</p>
            {view.question.type === 'MCQ'
              ? <div className="options">{view.question.options.map((o) => (
                <label className="check" key={o.id}>
                  <input type="radio" name={'q' + view.question.id} checked={optionId === o.id} disabled={busy}
                    onChange={() => change(o.id, '', 0)} />
                  {o.body}
                </label>))}</div>
              : <label>Your answer
                  <input value={text} maxLength={500} autoComplete="off" disabled={busy}
                    onChange={(e) => change(null, e.target.value, 600)} />
                </label>}
            <p className="save-state" aria-live="polite">{saveState}</p>
            <div className="exam-actions">
              {view.allowBack && view.index > 0 && <button className="secondary push" disabled={busy} onClick={() => move(-1)}>Previous</button>}
              <button className={view.index < view.total - 1 ? 'secondary' : ''} disabled={busy} onClick={submit}>Submit exam</button>
              {view.index < view.total - 1 && <button disabled={busy} onClick={() => move(1)}>Next question</button>}
            </div>
          </>
        )}
    </CandidateShell>
  )
}
