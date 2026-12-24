import { vi } from 'vitest';

// The bell sits in the header of every page and asks for the unread count. Tests of other features
// record their requests, so it is replaced for them (setup file in vite.config.ts).
// notifications.test.tsx brings it back with `vi.unmock`.
vi.mock('./NotificationBell', () => ({ NotificationBell: () => null }));
