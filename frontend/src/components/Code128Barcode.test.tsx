import { screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { renderWithProviders } from '../test/render';
import { encodeCode128, toModules } from './code128';
import { Code128Barcode, QUIET_ZONE } from './Code128Barcode';

/** Reads the bars back from the drawn path: `M<x> 0h<width>` per bar. */
function drawnModules(svg: Element): string {
  const width = Number(svg.getAttribute('viewBox')?.split(' ')[2]);
  const modules = Array<string>(width).fill('0');
  const path = svg.querySelector('path')?.getAttribute('d') ?? '';
  for (const [, x, w] of path.matchAll(/M(\d+) 0h(\d+)/g)) {
    modules.fill('1', Number(x), Number(x) + Number(w));
  }
  return modules.join('');
}

describe('Code128Barcode', () => {
  it('draws black bars on white with quiet zones, named by the number, and the number below', () => {
    renderWithProviders(<Code128Barcode value="IU0000012345" />);

    const svg = screen.getByRole('img', { name: 'Barcode IU0000012345' });
    const quiet = '0'.repeat(QUIET_ZONE);
    expect(QUIET_ZONE).toBeGreaterThanOrEqual(10);
    expect(drawnModules(svg)).toBe(quiet + toModules(encodeCode128('IU0000012345') ?? []) + quiet);
    expect(svg.querySelector('rect')).toHaveAttribute('fill', '#fff');
    expect(svg.querySelector('path')).toHaveAttribute('fill', '#000');
    expect(svg).toHaveAttribute('shape-rendering', 'crispEdges');
    expect(svg.getAttribute('style')).toContain('--modules: 143');
    expect(screen.getByText('IU0000012345')).toBeVisible();
  });

  it('shows a value it cannot encode as text only', () => {
    renderWithProviders(<Code128Barcode value="IU-é1" />);

    expect(screen.getByText('IU-é1')).toBeVisible();
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
  });
});
