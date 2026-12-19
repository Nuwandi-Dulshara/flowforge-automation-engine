import { Link } from 'react-router-dom'
import { ArrowRight, Workflow } from 'lucide-react'
import { ThemeToggle } from '../../components/ui/ThemeToggle'

export function DocsPage() {
  return (
    <>
      <header className="shell app-nav">
        <Link to="/" className="brand">
          <Workflow /> FlowForge
        </Link>
        <Link to="/login">Sign in</Link>
        <ThemeToggle />
      </header>
      <main id="content" className="narrow account-stack">
        <h1>Getting started</h1>
        <section className="panel">
          <h2>Run FlowForge locally</h2>
          <ol className="docs-steps">
            <li>Install Java 21, Node.js LTS, SQL Server Express and Mailpit.</li>
            <li>
              Create a local database and configure the backend environment using the repository
              README.
            </li>
            <li>
              Start the Spring Boot API and the Vite development server in separate terminals.
            </li>
            <li>Create an account and verify your email using the link captured in Mailpit.</li>
          </ol>
        </section>
        <section className="panel">
          <h2>Explore your account</h2>
          <p>
            Personalize your profile, set up an authenticator and review your active sessions from
            account security.
          </p>
          <Link className="button primary" to="/register">
            Create an account <ArrowRight size={17} />
          </Link>
        </section>
        <Link to="/#workflow-preview">Explore the workflow preview</Link>
      </main>
    </>
  )
}
