import { useState } from 'react'
import CameraCapture from './CameraCapture'
import { Alert, Stepper } from './ui'

export interface EntryProgress { consented: boolean; emailVerified: boolean; phoneVerified: boolean; photoTaken: boolean }
type Call = <T>(path: string, method?: string, body?: unknown) => Promise<T>

interface Props {
  progress: EntryProgress
  usesSnapshots: boolean
  call: Call
  /** Runs a request, shows its error, then reloads the progress. */
  step: (work: () => Promise<unknown>) => Promise<void>
  busy: boolean
  actionLabel: string
  onReady: () => void
}

export default function EntryCheck({ progress, usesSnapshots, call, step, busy, actionLabel, onReady }: Props) {
  const [agreed, setAgreed] = useState(false)
  const [sent, setSent] = useState<Record<string, boolean>>({})
  const [photo, setPhoto] = useState('')
  const codesDone = progress.emailVerified && progress.phoneVerified

  const codeStep = (channel: 'EMAIL' | 'SMS', label: string, done: boolean) => done
    ? <Alert kind="ok">{label} verified.</Alert>
    : (
      <form className="row verify-box" onSubmit={(e) => {
        e.preventDefault()
        const code = new FormData(e.currentTarget).get('code')
        step(() => call('/entry/verify', 'POST', { channel, code }))
      }}>
        <button type="button" className="secondary" disabled={busy}
          onClick={() => step(async () => { await call('/entry/code', 'POST', { channel }); setSent({ ...sent, [channel]: true }) })}>
          {sent[channel] ? `Resend ${label.toLowerCase()} code` : `Send ${label.toLowerCase()} code`}
        </button>
        <label className="grow">{label} code<input name="code" inputMode="numeric" maxLength={6} required /></label>
        <button disabled={busy}>Verify</button>
      </form>
    )

  if (!progress.consented) {
    return (
      <section>
        <Stepper steps={['Notice', 'Codes', 'Photo', 'Start']} current={0} />
        <h2>Monitoring notice</h2>
        <Alert kind="notice">Draft notice. HR must approve the final wording before real candidates use this.</Alert>
        <p>Before the exam we take a photo from your camera.
          {usesSnapshots && ' During the exam your camera stays on and takes photos at random times.'}
          {' '}HR compares these with your registration photo by eye. No automatic face recognition is used.
          Leaving the exam tab is recorded.</p>
        <p>If you cannot or do not want to use a camera, contact HR about another way to take the exam.</p>
        <label className="check">
          <input type="checkbox" checked={agreed} onChange={(e) => setAgreed(e.target.checked)} />
          I agree to these photos and this monitoring.
        </label>
        <button className="block" disabled={!agreed || busy} onClick={() => step(() => call('/entry/consent', 'POST'))}>Continue</button>
      </section>
    )
  }

  return (
    <section>
      <Stepper steps={['Notice', 'Codes', 'Photo', 'Start']} current={!codesDone ? 1 : !progress.photoTaken || photo ? 2 : 3} />
      <h2>1. Verify your email and phone</h2>
      {codeStep('EMAIL', 'Email', progress.emailVerified)}
      {codeStep('SMS', 'Phone', progress.phoneVerified)}
      {codesDone && (
        <>
          <h2>2. Take your photo</h2>
          <p>Face the camera in good light.</p>
          {progress.photoTaken && <Alert kind="ok">Photo saved. You can retake it before you continue.</Alert>}
          <CameraCapture photo={photo} onPhoto={setPhoto} />
          {photo && <button disabled={busy}
            onClick={() => step(async () => { await call('/entry/photo', 'POST', { photo }); setPhoto('') })}>Use this photo</button>}
        </>
      )}
      <p><button className="block" disabled={busy || !codesDone || !progress.photoTaken || !!photo} onClick={onReady}>{actionLabel}</button></p>
      <p className="muted">These checks stay valid for 30 minutes.</p>
    </section>
  )
}
