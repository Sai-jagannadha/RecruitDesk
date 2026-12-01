import { useState } from 'react'
import { api } from './api'
import { Card, EmptyRow, PageHeader } from './ui'
import QuestionForm, { QuestionPayload } from './QuestionForm'
import { Run, useList } from './useList'

export const describe = (q: any) =>
  q.type === 'MCQ' ? q.options.map((o: any) => o.body + (o.is_correct ? ' ✓' : '')).join(' · ') : 'Accepted: ' + q.accepted
export const kind = (q: any) =>
  `${q.type === 'MCQ' ? 'multiple choice' : 'fill in the blank'}, ${q.marks} ${q.marks === 1 ? 'mark' : 'marks'}`

/** Search, type and topic filters, shared by the bank page and the exam picker. */
function useBankFilter(run: Run) {
  const [search, setSearch] = useState('')
  const [type, setType] = useState('')
  const [topic, setTopic] = useState('')
  const [rows, reload] = useList(`/hr/bank?${new URLSearchParams({ search, type, topic })}`, run)
  const [topics, reloadTopics] = useList('/hr/bank/topics', run)
  const controls = (
    <div className="row">
      <label>Search<input value={search} onChange={(e) => setSearch(e.target.value)} /></label>
      <label>Type<select value={type} onChange={(e) => setType(e.target.value)}>
        <option value="">All</option><option value="MCQ">Multiple choice</option><option value="BLANK">Fill in the blank</option>
      </select></label>
      <label>Topic<select value={topic} onChange={(e) => setTopic(e.target.value)}>
        <option value="">All</option>
        {topics.map((t: any) => <option key={t}>{t}</option>)}
        {topic && !topics.includes(topic as never) && <option>{topic}</option>}
      </select></label>
    </div>
  )
  return { rows, controls, reload: async () => { await reload(); await reloadTopics() } }
}

export default function Bank({ run }: { run: Run }) {
  const { rows, controls, reload } = useBankFilter(run)
  const [editing, setEditing] = useState<any>(null)

  async function save(question: QuestionPayload) {
    let saved = false
    await run(async () => {
      await api(editing ? `/hr/bank/${editing.id}` : '/hr/bank', { method: editing ? 'PUT' : 'POST', body: question })
      saved = true
      setEditing(null)
      await reload()
    }, editing ? 'Question updated. Copies already in exams are unchanged.' : 'Question added to the bank.')
    return saved
  }

  return (
    <>
      <PageHeader title="Question bank"
        subtitle="Adding a question to an exam makes a copy. Editing or deleting it here does not change any exam." />
      <div className="toolbar">{controls}</div>
      <Card flush>
      <table>
        <thead><tr><th>Question</th><th>Topic</th><th>Answers</th><th>Actions</th></tr></thead>
        <tbody>
          {rows.map((q) => (
            <tr key={q.id}>
              <td><strong>{q.body}</strong><div className="muted">{kind(q)}</div></td>
              <td>{q.topic ?? '–'}</td>
              <td>{describe(q)}</td>
              <td><div className="actions">
                <button className="secondary" onClick={() => setEditing(q)}>Edit</button>
                <button className="danger" onClick={() => {
                  if (window.confirm('Delete this question from the bank? Exams keep their copies.')) {
                    run(async () => {
                      await api(`/hr/bank/${q.id}`, { method: 'DELETE' })
                      if (editing?.id === q.id) setEditing(null)
                      await reload()
                    }, 'Deleted from the bank.')
                  }
                }}>Delete</button>
              </div></td>
            </tr>
          ))}
          {!rows.length && <EmptyRow columns={4}>No questions found.</EmptyRow>}
        </tbody>
      </table>
      </Card>
      <Card title={editing ? 'Edit question' : 'New question'}>
      <QuestionForm key={editing?.id ?? 'new'} initial={editing ?? undefined} withTopic
        submitLabel={editing ? 'Save changes' : 'Add to bank'} onSave={save} />
      {editing && <button className="secondary" onClick={() => setEditing(null)}>Cancel edit</button>}
      </Card>
    </>
  )
}

/** Lets HR tick bank questions and copy them into a draft exam, in the order ticked. */
export function BankPicker({ examId, inExam, run, onAdded }: {
  examId: number; inExam: number[]; run: Run; onAdded: () => Promise<void>
}) {
  const { rows, controls } = useBankFilter(run)
  const [selected, setSelected] = useState<number[]>([])

  return (
    <section>
      <h3>Add from question bank</h3>
      {controls}
      <ul className="picker">
        {rows.map((q) => {
          const already = inExam.includes(q.id)
          return (
            <li key={q.id}>
              <label className="check">
                <input type="checkbox" disabled={already} checked={already || selected.includes(q.id)}
                  onChange={(e) => setSelected(e.target.checked ? [...selected, q.id] : selected.filter((i) => i !== q.id))} />
                <span>{q.body} <span className="muted">({kind(q)}{q.topic ? ', ' + q.topic : ''}{already ? ', already added' : ''})</span></span>
              </label>
            </li>
          )
        })}
        {!rows.length && <li>No questions found. Add them on the Question bank page.</li>}
      </ul>
      <button disabled={!selected.length} onClick={() => run(async () => {
        await api(`/hr/exams/${examId}/questions/from-bank`, { method: 'POST', body: { bankIds: selected } })
        setSelected([])
        await onAdded()
      }, 'Questions added to the exam.')}>Add selected ({selected.length})</button>
    </section>
  )
}
