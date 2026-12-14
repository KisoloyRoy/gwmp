import { useEffect, useState } from 'react';
import { AccessPage } from './AccessPage';
import { ApiError, csrf, getMe, signOut, type Me } from './api';
import { SignIn } from './SignIn';
import { styles } from './styles';

export function App() {
  const [me, setMe] = useState<Me | null>(null);
  const [checked, setChecked] = useState(false);
  const [message, setMessage] = useState<string | null>(null);

  // csrf() makes the server issue the XSRF-TOKEN cookie before any write;
  // getMe() then tells us whether anyone is signed in.
  useEffect(() => {
    csrf()
      .then(() => getMe())
      .then(setMe)
      .catch((error: unknown) => {
        setMessage(error instanceof ApiError ? error.message : 'Could not reach the server.');
      })
      .finally(() => setChecked(true));
  }, []);

  if (!checked) return null;
  if (!me) return <SignIn onSignedIn={setMe} />;

  async function leave() {
    setMessage(null);
    try {
      await signOut();
      setMe(null);
    } catch (error) {
      setMessage(error instanceof ApiError ? error.message : 'Could not reach the server.');
    }
  }

  return (
    <main style={styles.page}>
      <div style={{ width: 'min(900px, 100%)', margin: 24 }}>
        <header style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 16 }}>
          <h1 style={styles.heading}>Access</h1>
          <span>
            Signed in as {me.name}{' '}
            <button type="button" onClick={leave} style={styles.secondaryButton}>
              Sign out
            </button>
          </span>
        </header>
        {message && (
          <p role="alert" style={styles.alert}>
            {message}
          </p>
        )}
        <AccessPage itemId={null} />
      </div>
    </main>
  );
}
