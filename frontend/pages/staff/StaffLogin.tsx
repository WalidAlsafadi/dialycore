import { useState } from "react";
import { AlertCircle, ArrowRight, Eye, EyeOff, Github, Lock, User } from "lucide-react";
import { BrandLogo, BrandPanel } from "../../components/auth/BrandPanel";
import { Button } from "../../components/ui/button";
import { Input } from "../../components/ui/input";
import { Label } from "../../components/ui/label";
import { Spinner } from "../../components/ui/spinner";
import { useTask, value } from "./shared";
import "../Login.css";

/**
 * The original sign-in page over the Identity service. Identity signs in by username, and there is no
 * read-only guest account, so the original demo entry is not offered.
 */
export default function StaffLogin({ notice, onSubmit }: {
  notice: string; onSubmit: (username: string, password: string) => Promise<void>;
}) {
  const [showPassword, setShowPassword] = useState(false);
  const task = useTask();

  return (
    <div className="login-page">
      <BrandPanel />
      <main className="login-form-panel">
        <div className="login-mobile-brand"><BrandLogo compact /></div>
        <section className="login-card" aria-labelledby="login-heading">
          <header className="login-card-header">
            <h2 id="login-heading">Welcome back</h2>
            <p>Sign in to your DialyCore workspace.</p>
          </header>
          {notice && <p role="status" className="mb-4 text-sm">{notice}</p>}
          <form className="login-form" aria-busy={task.busy} onSubmit={(event) => task.submit(event, (data) =>
            onSubmit(value(data, "username"), String(data.get("password") ?? "")))}>
            <div className="login-field-group">
              <Label htmlFor="username">Username</Label>
              <div className="login-input-wrap">
                <User aria-hidden="true" />
                <Input id="username" name="username" autoComplete="username" placeholder="name.surname"
                  disabled={task.busy} required />
              </div>
            </div>
            <div className="login-field-group">
              <Label htmlFor="password">Password</Label>
              <div className="login-input-wrap login-input-wrap--password">
                <Lock aria-hidden="true" />
                <Input id="password" name="password" type={showPassword ? "text" : "password"}
                  autoComplete="current-password" placeholder="Enter your password" disabled={task.busy} required />
                <button type="button" className="login-password-toggle" disabled={task.busy}
                  onClick={() => setShowPassword((visible) => !visible)}
                  aria-label={showPassword ? "Hide password" : "Show password"} aria-pressed={showPassword}>
                  {showPassword ? <EyeOff aria-hidden="true" /> : <Eye aria-hidden="true" />}
                </button>
              </div>
            </div>
            {task.error && (
              <div role="alert" className="login-error">
                <AlertCircle aria-hidden="true" /><span>{task.error}</span>
              </div>
            )}
            <Button type="submit" className="login-primary-button" disabled={task.busy}>
              {task.busy
                ? <span className="login-button-status"><Spinner size="sm" className="login-spinner" />Signing in...</span>
                : <><span>Sign In</span><ArrowRight aria-hidden="true" /></>}
            </Button>
          </form>
        </section>
        <footer className="login-footer">
          <span>Open-source dialysis workflows</span>
          <a href="https://github.com/WalidAlsafadi/dialycore" target="_blank" rel="noreferrer">
            <Github aria-hidden="true" />GitHub
          </a>
        </footer>
      </main>
    </div>
  );
}
