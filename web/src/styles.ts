import type { CSSProperties } from 'react';

// Greenwave look: green #2f7d32 accents, white surfaces, charcoal text, thin borders.
const green = '#2f7d32';
const charcoal = '#263238';
const border = '1px solid #c8cdd0';

export const styles = {
  page: {
    minHeight: '100vh',
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    background: '#f5f7f6',
    color: charcoal,
    fontFamily: 'system-ui, sans-serif',
  } satisfies CSSProperties,
  card: {
    width: 340,
    background: '#ffffff',
    border,
    borderRadius: 4,
    padding: 24,
    display: 'flex',
    flexDirection: 'column',
    gap: 12,
  } satisfies CSSProperties,
  heading: { margin: 0, fontSize: 22, color: charcoal } satisfies CSSProperties,
  subheading: { margin: '0 0 12px', fontSize: 18, color: charcoal } satisfies CSSProperties,
  section: {
    background: '#ffffff',
    color: charcoal,
    border,
    padding: 16,
    fontFamily: 'system-ui, sans-serif',
  } satisfies CSSProperties,
  field: { display: 'flex', flexDirection: 'column', gap: 4, fontSize: 14 } satisfies CSSProperties,
  input: {
    border,
    borderRadius: 3,
    padding: '6px 8px',
    fontSize: 14,
    color: charcoal,
    background: '#ffffff',
  } satisfies CSSProperties,
  inline: { display: 'flex', gap: 8, marginTop: 12, alignItems: 'center' } satisfies CSSProperties,
  table: { width: '100%', borderCollapse: 'collapse', fontSize: 14 } satisfies CSSProperties,
  cell: { border, padding: '6px 8px', textAlign: 'left' } satisfies CSSProperties,
  visuallyHidden: {
    position: 'absolute',
    width: 1,
    height: 1,
    overflow: 'hidden',
    clip: 'rect(0 0 0 0)',
  } satisfies CSSProperties,
  primaryButton: {
    background: green,
    color: '#ffffff',
    border: `1px solid ${green}`,
    borderRadius: 3,
    padding: '7px 14px',
    fontSize: 14,
    cursor: 'pointer',
  } satisfies CSSProperties,
  secondaryButton: {
    background: '#ffffff',
    color: charcoal,
    border,
    borderRadius: 3,
    padding: '4px 10px',
    fontSize: 13,
    cursor: 'pointer',
  } satisfies CSSProperties,
  alert: {
    margin: 0,
    color: '#8a1c1c',
    border: '1px solid #d9a3a3',
    background: '#fdf2f2',
    padding: '8px 10px',
    fontSize: 14,
  } satisfies CSSProperties,
};
