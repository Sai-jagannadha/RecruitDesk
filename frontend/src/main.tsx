import { createRoot } from 'react-dom/client'
import Exam from './Exam'
import Hr from './Hr'
import Outbox from './Outbox'
import Register from './Register'
import '@fontsource-variable/inter'
import './styles.css'
import { ArrowRight } from 'lucide-react'
import { Brand } from './ui'

function App() {
  const path = window.location.pathname
  if (path === '/register') return <Register />
  if (path === '/exam') return <Exam />
  if (path === '/hr') return <Hr />
  if (path === '/dev/outbox' && import.meta.env.DEV) return <Outbox />
  return (
    <div className="auth">
      <main className="auth-card">
        <Brand />
        <h1>Welcome</h1>
        <p className="lead">Choose where you want to go.</p>
        <div className="links">
          <a href="/register">Candidate registration<ArrowRight size={18} aria-hidden /></a>
          <a href="/hr">HR portal<ArrowRight size={18} aria-hidden /></a>
          {import.meta.env.DEV && <a href="/dev/outbox">Development outbox (emails and OTPs)<ArrowRight size={18} aria-hidden /></a>}
        </div>
      </main>
    </div>
  )
}

createRoot(document.getElementById('root')!).render(<App />)
