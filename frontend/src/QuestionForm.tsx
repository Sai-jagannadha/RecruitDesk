import { FormEvent, useState } from 'react'

export interface QuestionPayload {
  type: string; body: string; marks: number; topic: string
  options: { body: string; correct: boolean }[]; acceptedAnswers: string[]
}

interface Props {
  /** A bank row to edit. Leave out to add a new question. */
  initial?: any
  withTopic?: boolean
  submitLabel: string
  /** Resolves true when saved, so a new-question form can clear itself. */
  onSave: (question: QuestionPayload) => Promise<boolean>
}

export default function QuestionForm({ initial, withTopic, submitLabel, onSave }: Props) {
  const [type, setType] = useState<string>(initial?.type ?? 'MCQ')
  const [correct, setCorrect] = useState<number>(Math.max(0, initial?.options?.findIndex((o: any) => o.is_correct) ?? 0))
  // Never show fewer boxes than the question has options, or saving would drop some.
  const boxes = Array.from({ length: Math.max(4, initial?.options?.length ?? 0) }, (_, i) => i)

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const form = e.currentTarget
    const f = new FormData(form)
    const options = boxes
      .map((i) => ({ body: String(f.get('option' + i) ?? '').trim(), correct: i === correct }))
      .filter((o) => o.body)
    const saved = await onSave({
      type, options, body: String(f.get('body')), marks: Number(f.get('marks')),
      topic: String(f.get('topic') ?? ''), acceptedAnswers: String(f.get('accepted') ?? '').split('|'),
    })
    if (saved && !initial) { form.reset(); setCorrect(0) }
  }

  return (
    <form onSubmit={submit}>
      <label>Type<select value={type} onChange={(e) => setType(e.target.value)}>
        <option value="MCQ">Multiple choice</option><option value="BLANK">Fill in the blank</option>
      </select></label>
      <label>Question<textarea name="body" defaultValue={initial?.body} required /></label>
      {withTopic && <label>Topic (optional)<input name="topic" maxLength={60} defaultValue={initial?.topic ?? ''} /></label>}
      <label>Marks<input name="marks" type="number" min={1} defaultValue={initial?.marks ?? 1} required /></label>
      {type === 'MCQ' ? boxes.map((i) => (
        <div className="row" key={i}>
          <label>Option {i + 1}<input name={'option' + i} defaultValue={initial?.options?.[i]?.body} required={i < 2} /></label>
          <label className="check"><input type="radio" name="correct" checked={correct === i} onChange={() => setCorrect(i)} />Correct</label>
        </div>
      )) : <label>Accepted answers, separated by |<input name="accepted" defaultValue={initial?.accepted ?? ''} required /></label>}
      <button>{submitLabel}</button>
    </form>
  )
}
