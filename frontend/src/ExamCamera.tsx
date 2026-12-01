import { useEffect, useRef, useState } from 'react'
import { grabFrame } from './camera'

type Call = <T>(path: string, method?: string, body?: unknown) => Promise<T>
const POLL_MS = 10_000

/** Keeps the camera open during the exam and sends a photo when the server asks. It never stops the exam. */
export default function ExamCamera({ call }: { call: Call }) {
  const video = useRef<HTMLVideoElement>(null)
  const [attempt, setAttempt] = useState(0)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    let stream: MediaStream | null = null
    let closed = false
    const problem = () => {
      if (closed) return
      setFailed(true)
      call('/camera-problem', 'POST').catch(() => {})
    }
    setFailed(false)
    Promise.resolve()
      .then(() => navigator.mediaDevices.getUserMedia({ video: { width: 640 }, audio: false }))
      .then((s) => {
        if (closed) { s.getTracks().forEach((t) => t.stop()); return }
        stream = s
        s.getVideoTracks().forEach((t) => t.addEventListener('ended', problem))
        video.current!.srcObject = s
      })
      .catch(problem)

    const poll = window.setInterval(async () => {
      try {
        const { due } = await call<{ due: boolean }>('/snapshot-due')
        if (!due) return
        const v = video.current
        const live = stream?.getVideoTracks().some((t) => t.readyState === 'live' && !t.muted)
        if (!v?.videoWidth || !live) { problem(); return }
        await call('/snapshot', 'POST', { photo: grabFrame(v) })
      } catch { /* the next poll tries again while the photo is still due */ }
    }, POLL_MS)

    return () => {
      closed = true
      window.clearInterval(poll)
      stream?.getTracks().forEach((t) => t.stop())
    }
  }, [call, attempt])

  return (
    <div className="exam-camera">
      <video ref={video} autoPlay playsInline muted hidden={failed} aria-label="Your camera preview" />
      {failed
        ? <p className="alert notice" role="alert">Your camera is not working. This is recorded for HR. Your exam continues.{' '}
            <button type="button" className="secondary" onClick={() => setAttempt(attempt + 1)}>Retry camera</button></p>
        : <span className="live">Camera on</span>}
    </div>
  )
}
