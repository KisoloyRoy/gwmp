import { useCallback, useEffect, useState, type FormEvent } from 'react';
import {
  ApiError,
  createGrant,
  deleteGrant,
  listGrants,
  listGroups,
  listPeople,
  listRoles,
  type Grant,
  type Group,
  type Person,
  type Role,
} from './api';
import { styles } from './styles';

type Props = { itemId: string | null };

function errorText(error: unknown): string {
  return error instanceof ApiError ? error.message : 'Could not reach the server. Try again.';
}

export function AccessPage({ itemId }: Props) {
  const [grants, setGrants] = useState<Grant[]>([]);
  const [people, setPeople] = useState<Person[]>([]);
  const [groups, setGroups] = useState<Group[]>([]);
  const [roles, setRoles] = useState<Role[]>([]);
  const [who, setWho] = useState('');
  const [roleId, setRoleId] = useState('');
  const [message, setMessage] = useState<string | null>(null);

  const reloadGrants = useCallback(async () => {
    setGrants(await listGrants(itemId));
  }, [itemId]);

  useEffect(() => {
    let cancelled = false;
    setMessage(null);
    // Each list loads on its own so a refusal of one (for example people for a
    // user who may not list them) does not hide the others.
    const fail = (error: unknown) => {
      if (!cancelled) setMessage(errorText(error));
    };
    listGrants(itemId).then((g) => !cancelled && setGrants(g), fail);
    listPeople().then(
      (p) => !cancelled && setPeople(p.filter((person) => person.active)),
      fail,
    );
    listGroups().then((gr) => !cancelled && setGroups(gr), fail);
    listRoles().then((r) => !cancelled && setRoles(r), fail);
    return () => {
      cancelled = true;
    };
  }, [itemId]);

  async function add(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const [kind, id] = who.split(':');
    setMessage(null);
    try {
      await createGrant({
        roleId,
        personId: kind === 'person' ? id : null,
        groupId: kind === 'group' ? id : null,
        itemId,
      });
      setWho('');
      setRoleId('');
      await reloadGrants();
    } catch (error) {
      setMessage(errorText(error));
    }
  }

  async function remove(grantId: string) {
    setMessage(null);
    try {
      await deleteGrant(grantId);
      await reloadGrants();
    } catch (error) {
      setMessage(errorText(error));
    }
  }

  return (
    <section style={styles.section}>
      <h2 style={styles.subheading}>
        {itemId === null ? 'Organisation-wide access' : 'Who has access here'}
      </h2>

      {message && (
        <p role="alert" style={styles.alert}>
          {message}
        </p>
      )}

      <table style={styles.table}>
        <thead>
          <tr>
            <th style={styles.cell}>Who</th>
            <th style={styles.cell}>Role</th>
            <th style={styles.cell}>Given by</th>
            <th style={styles.cell}>
              <span style={styles.visuallyHidden}>Actions</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {grants.map((grant) => (
            <tr key={grant.id}>
              <td style={styles.cell}>{grant.who}</td>
              <td style={styles.cell}>{grant.role}</td>
              <td style={styles.cell}>{grant.givenBy}</td>
              <td style={styles.cell}>
                <button
                  type="button"
                  aria-label={`Remove ${grant.who}`}
                  onClick={() => remove(grant.id)}
                  style={styles.secondaryButton}
                >
                  Remove
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>

      <form onSubmit={add} aria-label="Add access" style={styles.inline}>
        <select
          aria-label="Who"
          value={who}
          onChange={(e) => setWho(e.target.value)}
          style={styles.input}
          required
        >
          <option value="">Choose a person or group</option>
          <optgroup label="People">
            {people.map((person) => (
              <option key={person.id} value={`person:${person.id}`}>
                {person.name}
              </option>
            ))}
          </optgroup>
          <optgroup label="Teams and groups">
            {groups.map((group) => (
              <option key={group.id} value={`group:${group.id}`}>
                {group.name}
              </option>
            ))}
          </optgroup>
        </select>
        <select
          aria-label="Role"
          value={roleId}
          onChange={(e) => setRoleId(e.target.value)}
          style={styles.input}
          required
        >
          <option value="">Choose a role</option>
          {roles.map((role) => (
            <option key={role.id} value={role.id}>
              {role.name}
            </option>
          ))}
        </select>
        <button type="submit" disabled={!who || !roleId} style={styles.primaryButton}>
          Add
        </button>
      </form>
    </section>
  );
}
