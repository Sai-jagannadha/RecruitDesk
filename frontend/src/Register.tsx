import { FormEvent, useState } from 'react'
import { api } from './api'
import CameraCapture from './CameraCapture'
import { CheckCircle2 } from 'lucide-react'
import { Alert, CandidateShell, Stepper } from './ui'

export default function Register() {
  const [consent, setConsent] = useState(false)
  const [accepted, setAccepted] = useState(false)
  const [photo, setPhoto] = useState('')
  const [token, setToken] = useState('')
  const [status, setStatus] = useState({ emailVerified: false, phoneVerified: false, complete: false })
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function run(work: () => Promise<void>) {
    setBusy(true)
    setError('')
    try { await work() } catch (e) { setError((e as Error).message) } finally { setBusy(false) }
  }

  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const form = Object.fromEntries(new FormData(e.currentTarget))
    run(async () => {
      const r = await api('/public/registrations', { method: 'POST', body: { ...form, consent, photo } })
      setToken(r.registrationToken)
    })
  }

  const headers = { 'X-Registration-Token': token }
  const verifyForm = (channel: 'EMAIL' | 'SMS', label: string, done: boolean) => done
    ? <Alert kind="ok">{label} verified.</Alert>
    : (
      <form className="row verify-box" onSubmit={(e) => {
        e.preventDefault()
        const code = new FormData(e.currentTarget).get('code')
        run(async () => setStatus(await api('/public/registrations/verify', { method: 'POST', headers, body: { channel, code } })))
      }}>
        <label className="grow">{label} code<input name="code" inputMode="numeric" maxLength={6} required /></label>
        <button disabled={busy}>Verify</button>
        <button type="button" className="secondary" disabled={busy}
          onClick={() => run(async () => { await api('/public/registrations/resend', { method: 'POST', headers, body: { channel } }) })}>
          Resend
        </button>
      </form>
    )

  return (
    <CandidateShell>
      <h1>Candidate registration</h1>
      <Stepper steps={['Notice', 'Details and photo', 'Verify']} current={!accepted ? 0 : !token ? 1 : status.complete ? 3 : 2} />
      {error && <Alert kind="error">{error}</Alert>}
      {!accepted ? (
        <>
          <h2>Before you start</h2>
          <Alert kind="notice">Draft notice. HR must approve the final wording before real candidates use this.</Alert>
          <p>We collect your name, phone, email, branch and a photo from your camera. HR uses them to review your
            application and to run the recruitment exam. If you are invited, we take another photo before the exam, and the exam
            may take photos at random times. HR compares them by eye. If you leave the exam tab, that is recorded.</p>
          <p>You can ask HR to delete your data. If you cannot or do not want to use a camera, contact HR about
            another way to apply.</p>
          <label className="check">
            <input type="checkbox" checked={consent} onChange={(e) => setConsent(e.target.checked)} />
            I agree to the collection and use of my details and photo.
          </label>
          <button className="block" disabled={!consent} onClick={() => setAccepted(true)}>Continue</button>
        </>
      ) : !token ? (
        <form onSubmit={submit}>
          <div className="form-grid">
            <label className="span">Full name<input name="name" maxLength={100} autoComplete="name" required /></label>
            <label>Phone number<input name="phone" type="tel" autoComplete="tel" required /></label>
            <label>Email<input name="email" type="email" autoComplete="email" required /></label>
            <label className="span">Branch<input name="branch" placeholder="e.g. Mech, Electrical, Civil" maxLength={60} required /></label>
            <label className="span">Other details (optional)<textarea name="details" maxLength={1000} /></label>
          </div>
          <h2>Your photo</h2>
          <p className="muted">Face the camera in good light.</p>
          <CameraCapture photo={photo} onPhoto={setPhoto} />
          <button className="block" disabled={busy || !photo}>Register</button>
        </form>
      ) : status.complete ? (
        <div className="result-state">
          <CheckCircle2 size={48} aria-hidden />
          <p role="status">Registration complete. HR will review it. If accepted, you will get an exam link by email.</p>
        </div>
      ) : (
        <>
          <p className="lead">Enter the codes sent to your email and phone.</p>
          {verifyForm('EMAIL', 'Email', status.emailVerified)}
          {verifyForm('SMS', 'Phone', status.phoneVerified)}
        </>
      )}
    </CandidateShell>
  )
}
