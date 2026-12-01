import { useCallback, useEffect, useState } from 'react'
import { api } from './api'
import { Alert, Card, StatusBadge } from './ui'

type Run = (work: () => Promise<unknown>, done?: string) => Promise<void>
const when = (s?: string) => (s ? new Date(s).toLocaleString() : '')
const EVENT_NAMES: Record<string, string> = {
  TAB_HIDDEN: 'Left the exam tab', SNAPSHOT_MISSED: 'Snapshot missed', CAMERA_UNAVAILABLE: 'Camera not working',
}

/** One session: the photos HR compares by eye, and everything flagged, in time order. */
export default function Review({ sessionId, run, onChange }: { sessionId: number; run: Run; onChange: () => Promise<void> }) {
  const [data, setData] = useState<any>(null)
  const load = useCallback(async () => setData(await api(`/hr/results/${sessionId}/review`)), [sessionId])
  useEffect(() => { run(load) }, [run, load])
  if (!data) return null
  const { session, entries, snapshots, events } = data

  const timeline = [
    ...entries.map((e: any, i: number) => ({ key: 'e' + e.id, at: e.used_at, title: i ? 'Photo taken to resume' : 'Entry photo',
      image: e.has_photo ? `/api/hr/entry-photos/${e.id}` : null, event: null })),
    ...snapshots.map((s: any) => ({ key: 's' + s.id, at: s.captured_at, title: 'Random snapshot',
      image: s.has_photo ? `/api/hr/snapshots/${s.id}/photo` : null, event: null })),
    ...events.map((e: any) => ({ key: 'v' + e.id, at: e.occurred_at, title: EVENT_NAMES[e.type] ?? e.type, image: null, event: e })),
  ].sort((a, b) => Date.parse(a.at) - Date.parse(b.at))

  const decide = (path: string, decision: string) => run(async () => {
    await api(path, { method: 'POST', body: { decision } })
    await load()
    await onChange()
  })

  return (
    <Card title={`Review: ${session.name}`}>
      <Alert kind="notice">No automatic face match or liveness check was run. Compare the photos yourself.
        A flag is not proof of cheating, and a decision here does not change the score or candidate status.</Alert>
      <div className="review">
        <figure className="reference">
          {session.has_photo
            ? <img src={`/api/hr/candidates/${session.candidate_id}/photo`} alt={'Registration photo of ' + session.name} />
            : <p>No registration photo.</p>}
          <figcaption>Registration photo</figcaption>
        </figure>
        <ol className="timeline">
          {timeline.map((item) => (
            <li key={item.key} className={item.event ? 'flag' : ''}>
              <strong>{item.title}</strong> <span className="muted">{when(item.at)}</span>
              {item.image && <img src={item.image} alt={`${item.title}, ${when(item.at)}`} />}
              {item.event && (
                <div className="actions">
                  <StatusBadge value={item.event.review_decision} />
                  <button className="secondary" onClick={() => decide(`/hr/events/${item.event.id}/review`, 'DISMISSED')}>Dismiss</button>
                  <button className="secondary" onClick={() => decide(`/hr/events/${item.event.id}/review`, 'CONCERN')}>Mark concern</button>
                </div>
              )}
            </li>
          ))}
        </ol>
      </div>
      <div className="decision">
        <h3>Session decision: <StatusBadge value={session.review_decision} /></h3>
        {session.status === 'IN_PROGRESS'
          ? <p className="muted">You can decide after the exam is submitted.</p>
          : <div className="actions">
              <button onClick={() => decide(`/hr/results/${sessionId}/review`, 'CLEARED')}>Cleared</button>
              <button className="danger" onClick={() => decide(`/hr/results/${sessionId}/review`, 'CONCERN')}>Concern</button>
            </div>}
      </div>
    </Card>
  )
}
