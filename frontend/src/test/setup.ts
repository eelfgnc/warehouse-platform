import '@testing-library/jest-dom/vitest';
import { cleanup, configure } from '@testing-library/react';
import { afterEach } from 'vitest';

// The areas are lazily loaded; the first import can take longer than the default of 1 s when all test
// files run in parallel. Waiting ends as soon as the element is there.
configure({ asyncUtilTimeout: 5000 });

afterEach(() => {
  cleanup();
});

// Mantine relies on these browser APIs, which jsdom does not implement.
window.matchMedia ??= (query: string) =>
  ({
    matches: false,
    media: query,
    onchange: null,
    addEventListener: () => {},
    removeEventListener: () => {},
    addListener: () => {},
    removeListener: () => {},
    dispatchEvent: () => false,
  }) as MediaQueryList;

class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}
globalThis.ResizeObserver ??= ResizeObserverStub;

// mantine-datatable scrolls its viewport back to the top when the page changes.
Element.prototype.scrollTo ??= () => {};
