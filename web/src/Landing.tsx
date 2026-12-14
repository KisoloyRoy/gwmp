import { useEffect, useState, type ReactNode } from 'react';
import { AccessPage } from './AccessPage';
import { ApiError, listGroups, listPeople, type Group, type Me, type Person } from './api';
import { styles } from './styles';

type Props = { me: Me; onSignOut: () => void; message?: string | null };
type View = 'home' | 'access';

type Load<T> = { state: 'loading' } | { state: 'error'; text: string } | { state: 'ready'; items: T[] };

function useList<T>(fetchList: () => Promise<T[]>): Load<T> {
  const [load, setLoad] = useState<Load<T>>({ state: 'loading' });
  useEffect(() => {
    let cancelled = false;
    fetchList().then(
      (items) => !cancelled && setLoad({ state: 'ready', items }),
      (error: unknown) =>
        !cancelled &&
        setLoad({
          state: 'error',
          text: error instanceof ApiError ? error.message : 'Could not reach the server. Try again.',
        }),
    );
    return () => {
      cancelled = true;
    };
  }, [fetchList]);
  return load;
}

function Card<T>({
  title,
  load,
  emptyText,
  row,
}: {
  title: string;
  load: Load<T>;
  emptyText: string;
  row: (item: T) => ReactNode;
}) {
  const headingId = `card-${title.replace(/\W+/g, '-').toLowerCase()}`;
  let body: ReactNode;
  if (load.state === 'loading') body = <p>Loading…</p>;
  else if (load.state === 'error')
    body = (
      <p role="alert" style={styles.alert}>
        {load.text}
      </p>
    );
  else if (load.items.length === 0) body = <p>{emptyText}</p>;
  else body = <ul style={{ margin: 0, paddingLeft: 20 }}>{load.items.map(row)}</ul>;
  return (
    <section aria-labelledby={headingId} style={{ ...styles.section, flex: '1 1 300px' }}>
      <h2 id={headingId} style={styles.subheading}>
        {title}
      </h2>
      {body}
    </section>
  );
}

function Home({ me }: { me: Me }) {
  const people = useList<Person>(listPeople);
  const groups = useList<Group>(listGroups);
  return (
    <div>
      <p>Welcome, {me.name}.</p>
      <div style={{ display: 'flex', gap: 16, flexWrap: 'wrap' }}>
        <Card
          title="People"
          load={people}
          emptyText="No people yet."
          row={(p) => (
            <li key={p.id}>
              {p.name} ({p.email}){!p.active && <em> inactive</em>}
            </li>
          )}
        />
        <Card
          title="Teams and groups"
          load={groups}
          emptyText="No teams or groups yet."
          row={(g) => (
            <li key={g.id}>
              {g.name} ({g.kind === 'TEAM' ? 'Team' : 'Custom group'})
            </li>
          )}
        />
      </div>
    </div>
  );
}

export function Landing({ me, onSignOut, message }: Props) {
  const [view, setView] = useState<View>('home');
  const navButton = (target: View, label: string) => (
    <button
      type="button"
      onClick={() => setView(target)}
      aria-current={view === target ? 'page' : undefined}
      style={view === target ? styles.primaryButton : styles.secondaryButton}
    >
      {label}
    </button>
  );
  return (
    <main style={styles.page}>
      <div style={{ width: 'min(900px, 100%)', margin: 24 }}>
        <header style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 16 }}>
          <h1 style={styles.heading}>Work Management</h1>
          <span>
            Signed in as {me.name}{' '}
            <button type="button" onClick={onSignOut} style={styles.secondaryButton}>
              Sign out
            </button>
          </span>
        </header>
        <nav aria-label="Main" style={{ display: 'flex', gap: 8, marginBottom: 16 }}>
          {navButton('home', 'Home')}
          {navButton('access', 'Access')}
        </nav>
        {message && (
          <p role="alert" style={styles.alert}>
            {message}
          </p>
        )}
        {view === 'home' ? <Home me={me} /> : <AccessPage itemId={null} />}
      </div>
    </main>
  );
}
