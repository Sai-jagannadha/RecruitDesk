import { useEffect, useState } from 'react'
import { api } from './api'
import { Brand, Card, EmptyRow, PageHeader } from './ui'

export default function Outbox() {
  const [rows, setRows] = useState<any[]>([])
  const load = () => api<any[]>('/dev/outbox').then(setRows)
  useEffect(() => { load() }, [])
  return (
    <main className="content">
      <p><Brand /></p>
      <PageHeader title="Development outbox" subtitle="No email or SMS is sent in development. Messages appear here. Unless turned off, the test code 123456 also works after a code is sent."
        action={<button onClick={load}>Refresh</button>} />
      <Card flush>
      <table>
        <thead><tr><th>Channel</th><th>To</th><th>Message</th></tr></thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.id}>
              <td>{r.channel}</td>
              <td>{r.recipient}</td>
              <td className="break">
                {r.body.split(/(http:\/\/localhost:5173\/exam#[\w-]+)/).map((part: string, i: number) =>
                  i % 2 ? <a key={i} href={part} target="_blank" rel="noreferrer">{part}</a> : part)}
              </td>
            </tr>
          ))}
          {!rows.length && <EmptyRow columns={3}>No messages yet.</EmptyRow>}
        </tbody>
      </table>
      </Card>
    </main>
  )
}
