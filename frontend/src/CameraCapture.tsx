import { useEffect, useRef, useState } from 'react'
import { grabFrame } from './camera'

export default function CameraCapture({ photo, onPhoto }: { photo: string; onPhoto: (p: string) => void }) {
  const video = useRef<HTMLVideoElement>(null)
  const [stream, setStream] = useState<MediaStream | null>(null)
  const [error, setError] = useState('')

  useEffect(() => {
    if (video.current) video.current.srcObject = stream
    return () => stream?.getTracks().forEach((t) => t.stop())
  }, [stream])

  async function open() {
    setError('')
    onPhoto('')
    try {
      setStream(await navigator.mediaDevices.getUserMedia({ video: { width: 640 }, audio: false }))
    } catch {
      setError('The camera could not be opened. Allow camera access, or contact HR for another way to continue.')
    }
  }

  function capture() {
    const v = video.current!
    if (!v.videoWidth) return
    onPhoto(grabFrame(v))
    setStream(null)
  }

  return (
    <div className="camera">
      {photo && <img src={photo} alt="Your captured photo" />}
      <video ref={video} autoPlay playsInline muted hidden={!stream} />
      {error && <p className="error" role="alert">{error}</p>}
      {stream
        ? <button type="button" onClick={capture}>Capture photo</button>
        : <button type="button" className={photo ? 'secondary' : ''} onClick={open}>{photo ? 'Retake photo' : 'Open camera'}</button>}
    </div>
  )
}
