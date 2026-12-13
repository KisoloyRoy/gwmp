import { useState, type FormEvent } from 'react';
import { ApiError, signIn, type Me } from './api';
import { styles } from './styles';

type Props = { onSignedIn: (me: Me) => void };

export function SignIn({ onSignedIn }: Props) {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setMessage(null);
    try {
      onSignedIn(await signIn(email, password));
    } catch (error) {
      setMessage(
        error instanceof ApiError ? error.message : 'Could not reach the server. Try again.',
      );
    } finally {
      setBusy(false);
    }
  }

  return (
    <main style={styles.page}>
      <form onSubmit={submit} style={styles.card} aria-label="Sign in form">
        <h1 style={styles.heading}>Sign in</h1>
        <label style={styles.field}>
          Email
          <input
            type="email"
            autoComplete="username"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            required
            style={styles.input}
          />
        </label>
        <label style={styles.field}>
          Password
          <input
            type="password"
            autoComplete="current-password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
            style={styles.input}
          />
        </label>
        {message && (
          <p role="alert" style={styles.alert}>
            {message}
          </p>
        )}
        <button type="submit" disabled={busy} style={styles.primaryButton}>
          Sign in
        </button>
      </form>
    </main>
  );
}
