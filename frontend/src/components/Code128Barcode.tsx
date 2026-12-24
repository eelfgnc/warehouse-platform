import type { CSSProperties } from 'react';
import classes from './Code128Barcode.module.css';
import { encodeCode128, toModules } from './code128';

/** Blank modules on either side of the bars; Code 128 requires at least 10. */
export const QUIET_ZONE = 10;

/** One path for all bars, in module units. */
function barsPath(modules: string): string {
  return Array.from(modules.matchAll(/1+/g), (run) => {
    const width = run[0].length;
    return `M${QUIET_ZONE + run.index} 0h${width}v1h-${width}z`;
  }).join('');
}

/**
 * `value` as a Code 128 symbol with the text below it, black on white in every colour scheme.
 * A value the symbology cannot carry here is shown as text only.
 */
export function Code128Barcode({ value }: { value: string }) {
  const values = encodeCode128(value);
  const modules = values && toModules(values);
  const width = modules ? modules.length + 2 * QUIET_ZONE : 0;

  return (
    <span className={classes.label}>
      {modules && (
        <svg
          className={classes.symbol}
          role="img"
          aria-label={`Barcode ${value}`}
          viewBox={`0 0 ${width} 1`}
          // the stylesheet turns the number of modules into a width, for screen and for print
          style={{ '--modules': width } as CSSProperties}
          preserveAspectRatio="none"
          shapeRendering="crispEdges"
        >
          <rect width={width} height="1" fill="#fff" />
          <path d={barsPath(modules)} fill="#000" />
        </svg>
      )}
      <span className={classes.text}>{value}</span>
    </span>
  );
}
