import { useCallback, useEffect, useState } from 'react'
import { api } from './api'

export type Run = (work: () => Promise<unknown>, done?: string) => Promise<void>

export function useList(path: string, run: Run) {
  const [rows, setRows] = useState<any[]>([])
  useEffect(() => {
    // A slow reply for an old filter must not replace the rows for the current one.
    let current = true
    api<any[]>(path)
      .then((r) => { if (current) setRows(r) })
      .catch((e) => { if (current) run(() => Promise.reject(e)) })
    return () => { current = false }
  }, [path, run])
  const reload = useCallback(async () => setRows(await api(path)), [path])
  return [rows, reload] as const
}
