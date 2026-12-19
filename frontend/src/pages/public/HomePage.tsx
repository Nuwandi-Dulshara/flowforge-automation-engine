import { useState, type FormEvent, type ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { MotionConfig, motion } from 'motion/react'
import {
  ArrowDown,
  ArrowRight,
  Bell,
  CalendarClock,
  ChartNoAxesCombined,
  Check,
  CircleHelp,
  Code2,
  GitBranch,
  Layers3,
  Mail,
  Menu,
  Plug,
  ShieldCheck,
  Workflow,
  X,
  Zap,
} from 'lucide-react'
import { ThemeToggle } from '../../components/ui/ThemeToggle'
import { api, ApiError } from '../../lib/api'

const navigation = [
  ['Features', 'features'],
  ['Integrations', 'integrations'],
  ['Templates', 'templates'],
] as const
const features = [
  [Workflow, 'Visual builder', 'Lay out steps and decisions in a single canvas.', 'purple'],
  [Code2, 'Lua scripting', 'Add custom logic when a workflow needs more control.', 'blue'],
  [CalendarClock, 'Scheduling', 'Run routine work at the intervals your team needs.', 'orange'],
  [Plug, 'Integrations', 'Connect workflow steps to the services your team uses.', 'pink'],
  [ChartNoAxesCombined, 'Analytics', 'Track runs and investigate recurring failures.', 'cyan'],
  [
    ShieldCheck,
    'Account security',
    'Use email verification and multi-factor authentication to protect access.',
    'green',
  ],
] as const
const integrations = [
  [Mail, 'Email'],
  [Bell, 'Slack'],
  [GitBranch, 'GitHub'],
  [Layers3, 'SQL Server'],
  [Plug, 'Microsoft Teams'],
  [Code2, 'Webhooks'],
] as const
const templates = [
  [
    'HR',
    'Employee onboarding',
    'Route a new hire through approvals, provisioning and a welcome email.',
  ],
  [
    'Finance',
    'Invoice processing',
    'Send incoming invoices for review and follow up on approvals.',
  ],
  ['Sales', 'Sales report', 'Collect sales figures and send a recurring team digest.'],
  ['Operations', 'Inventory alert', 'Compare stock levels to thresholds and notify the team.'],
]
const questions = [
  [
    'Can I run FlowForge locally?',
    'Yes. Development uses Java 21, Node.js, SQL Server Express and a local SMTP capture service.',
  ],
  [
    'Can I build or run workflows now?',
    'The workflow canvas and automation examples are previews. Workflow execution and editing are planned.',
  ],
  [
    'Are these integrations available?',
    'The integration grid shows proposed connections. FlowForge does not send data to them in Phase 1.',
  ],
]

function Reveal({ children, className }: { children: ReactNode; className?: string }) {
  return (
    <motion.div
      className={className}
      initial={{ opacity: 0, y: 14 }}
      whileInView={{ opacity: 1, y: 0 }}
      viewport={{ once: true, margin: '-30px' }}
      transition={{ duration: 0.4 }}
    >
      {children}
    </motion.div>
  )
}

function ContactForm() {
  const [pending, setPending] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState(false)
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    setPending(true)
    setMessage('')
    setError(false)
    try {
      await api('/public/contact', {
        method: 'POST',
        body: JSON.stringify(Object.fromEntries(new FormData(form))),
      })
      form.reset()
      setMessage('Your message was sent.')
    } catch (failure) {
      setError(true)
      setMessage(
        failure instanceof ApiError
          ? failure.message
          : 'Could not send your message. Please try again.',
      )
    } finally {
      setPending(false)
    }
  }
  return (
    <form className="contact-form" onSubmit={submit}>
      <label>
        Name
        <input name="name" autoComplete="name" maxLength={100} required />
      </label>
      <label>
        Email
        <input name="email" type="email" autoComplete="email" maxLength={254} required />
      </label>
      <label>
        Subject
        <input name="subject" maxLength={150} required />
      </label>
      <label>
        Message
        <textarea name="message" rows={5} maxLength={4000} required />
      </label>
      <button className="button primary" disabled={pending}>
        {pending ? 'Sending…' : 'Send message'} <ArrowRight size={17} />
      </button>
      {message && <p role={error ? 'alert' : 'status'}>{message}</p>}
    </form>
  )
}

export function HomePage() {
  const [expanded, setExpanded] = useState(false)
  return (
    <MotionConfig reducedMotion="user">
      <header className="site-header">
        <div className="shell masthead">
          <Link to="/" className="brand">
            <span className="brand-icon">
              <Workflow size={21} />
            </span>{' '}
            FlowForge
          </Link>
          <button
            type="button"
            className="menu-button"
            aria-expanded={expanded}
            aria-controls="public-nav"
            aria-label={expanded ? 'Close menu' : 'Open menu'}
            onClick={() => setExpanded(!expanded)}
          >
            {expanded ? <X /> : <Menu />}
          </button>
          <nav
            id="public-nav"
            className={expanded ? 'public-nav open' : 'public-nav'}
            aria-label="Main navigation"
          >
            {navigation.map(([label, id]) => (
              <a key={id} href={'#' + id} onClick={() => setExpanded(false)}>
                {label}
              </a>
            ))}
            <Link to="/docs">Docs</Link>
            <ThemeToggle />
            <Link to="/login">Sign in</Link>
            <Link to="/register" className="button primary">
              Get started
            </Link>
          </nav>
        </div>
      </header>
      <main id="content">
        <section className="hero-backdrop">
          <div className="shell hero">
            <div className="hero-copy">
              <span className="intro">
                <Zap size={14} /> Low-code workflow automation
              </span>
              <h1>
                Design. Connect.
                <br />
                <em>Automate.</em>
              </h1>
              <p>
                Turn recurring business processes into clear, repeatable workflows. Bring your
                team's tools, decisions and handoffs together.
              </p>
              <div className="hero-actions">
                <Link to="/register" className="button primary">
                  Get started <ArrowRight size={18} />
                </Link>
                <a className="button outline" href="#workflow-preview">
                  See workflow preview <ArrowDown size={17} />
                </a>
              </div>
            </div>
            <div className="workflow-window" id="workflow-preview">
              <header>
                <span>
                  <Workflow size={18} /> Workflow preview
                </span>
                <span className="label">Illustration</span>
              </header>
              <ol className="workflow-steps">
                {[
                  [Zap, 'Trigger', 'Invoice received', 'purple'],
                  [GitBranch, 'Condition', 'Amount needs approval', 'blue'],
                  [Check, 'Action', 'Assign to finance', 'green'],
                  [Bell, 'Notification', 'Send review reminder', 'pink'],
                ].map(([Icon, kind, title, color]) => {
                  const StepIcon = Icon as typeof Zap
                  return (
                    <li key={String(kind)}>
                      <span className={'tile-icon ' + color}>
                        <StepIcon size={20} />
                      </span>
                      <div>
                        <small>{String(kind)}</small>
                        <strong>{String(title)}</strong>
                      </div>
                    </li>
                  )
                })}
              </ol>
            </div>
          </div>
        </section>
        <section className="shell section intro-section">
          <Reveal>
            <h2>Make repeatable work easier to follow</h2>
            <p>
              FlowForge is built around a simple idea. Describe what starts a process, decide what
              happens next, and make each handoff visible to your team.
            </p>
          </Reveal>
        </section>
        <section className="shell section" id="features">
          <Reveal>
            <h2>Build around the way you work</h2>
            <p>Explore planned workflow capabilities and Phase 1 account security.</p>
          </Reveal>
          <div className="card-grid">
            {features.map(([Icon, title, body, color], index) => (
              <Reveal key={title} className="panel feature-card">
                <div className="card-bar">
                  <span className={'tile-icon ' + color}>
                    <Icon size={23} />
                  </span>
                  <span className="label">{index === 5 ? 'Phase 1' : 'Planned'}</span>
                </div>
                <h3>{title}</h3>
                <p>{body}</p>
              </Reveal>
            ))}
          </div>
        </section>
        <section className="band" id="integrations">
          <div className="shell section">
            <Reveal>
              <h2>Tools your team already uses</h2>
              <p>Proposed integrations</p>
            </Reveal>
            <div className="integration-grid">
              {integrations.map(([Icon, name]) => (
                <Reveal className="integration" key={name}>
                  <Icon size={23} />
                  <strong>{name}</strong>
                </Reveal>
              ))}
            </div>
          </div>
        </section>
        <section className="shell section" id="templates">
          <Reveal>
            <h2>Start with a familiar process</h2>
            <p>Template previews</p>
          </Reveal>
          <div className="card-grid template-grid">
            {templates.map(([team, title, summary]) => (
              <Reveal className="panel feature-card" key={title}>
                <span className="label">{team}</span>
                <h3>{title}</h3>
                <p>{summary}</p>
              </Reveal>
            ))}
          </div>
        </section>
        <section className="band">
          <div className="shell section">
            <h2>How it works</h2>
            <div className="card-grid">
              {[
                [Workflow, 'Design', 'Map tasks, triggers and decisions.'],
                [Plug, 'Connect', 'Choose data sources and destination tools.'],
                [Zap, 'Automate', 'Define when to run each step.'],
              ].map(([Icon, title, summary]) => {
                const StepIcon = Icon as typeof Zap
                return (
                  <Reveal key={String(title)} className="panel feature-card">
                    <StepIcon aria-hidden size={24} />
                    <h3>{String(title)}</h3>
                    <p>{String(summary)}</p>
                  </Reveal>
                )
              })}
            </div>
            <p>Planned workflow experience</p>
          </div>
        </section>
        <section className="shell section">
          <h2>Business use cases</h2>
          <div className="use-cases">
            {[
              ['HR', 'Onboarding and approvals'],
              ['Finance', 'Invoice routing and review'],
              ['IT', 'Access requests and follow-up'],
              ['Operations', 'Stock alerts and handoffs'],
            ].map(([team, text]) => (
              <Reveal className="use-case" key={team}>
                <strong>{team}</strong>
                <p>{text}</p>
              </Reveal>
            ))}
          </div>
        </section>
        <section className="band">
          <div className="shell section faq">
            <h2>Frequently asked questions</h2>
            {questions.map(([question, answer]) => (
              <details key={question}>
                <summary>
                  <CircleHelp size={19} />
                  {question}
                </summary>
                <p>{answer}</p>
              </details>
            ))}
          </div>
        </section>
        <section className="shell section contact" id="contact">
          <div>
            <span className="tile-icon purple">
              <Mail size={25} />
            </span>
            <h2>Contact FlowForge</h2>
            <p>Ask about local setup or tell us which processes you want to automate.</p>
          </div>
          <ContactForm />
        </section>
      </main>
      <footer className="band">
        <div className="shell site-footer">
          <Link to="/" className="brand">
            <Workflow /> FlowForge
          </Link>
          <nav aria-label="Footer">
            {navigation.map(([label, id]) => (
              <a key={id} href={'#' + id}>
                {label}
              </a>
            ))}
            <Link to="/docs">Docs</Link>
            <a href="#contact">Contact</a>
          </nav>
          <ThemeToggle />
        </div>
      </footer>
    </MotionConfig>
  )
}
