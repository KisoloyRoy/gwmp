import { useEffect, useState } from 'react';
import { ApiError, csrf, getMe, signOut, type Me } from './api';
import { Landing } from './Landing';
import { SignIn } from './SignIn';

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

  return <Landing me={me} onSignOut={leave} message={message} />;
}
