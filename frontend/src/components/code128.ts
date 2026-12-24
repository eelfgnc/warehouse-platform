/**
 * A small Code 128 (ISO/IEC 15417) encoder for printable ASCII, using code sets B and C.
 * Code set C packs two digits into one symbol character, which keeps `IU` + 10 digits short.
 */

/**
 * Element widths of the symbol characters 0 to 106: bar and space alternate, starting with a bar.
 * Every character is 11 modules wide; the stop pattern (106) is 13.
 */
export const PATTERNS: readonly string[] = [
  '212222', '222122', '222221', '121223', '121322', '131222', '122213', '122312', '132212',
  '221213', '221312', '231212', '112232', '122132', '122231', '113222', '123122', '123221',
  '223211', '221132', '221231', '213212', '223112', '312131', '311222', '321122', '321221',
  '312212', '322112', '322211', '212123', '212321', '232121', '111323', '131123', '131321',
  '112313', '132113', '132311', '211313', '231113', '231311', '112133', '112331', '132131',
  '113123', '113321', '133121', '313121', '211331', '231131', '213113', '213311', '213131',
  '311123', '311321', '331121', '312113', '312311', '332111', '314111', '221411', '431111',
  '111224', '111422', '121124', '121421', '141122', '141221', '112214', '112412', '122114',
  '122411', '142112', '142211', '241211', '221114', '413111', '241112', '134111', '111242',
  '121142', '121241', '114212', '124112', '124211', '411212', '421112', '421211', '212141',
  '214121', '412121', '111143', '111341', '131141', '114113', '114311', '411113', '411311',
  '113141', '114131', '311141', '411131', '211412', '211214', '211232', '2331112',
]; // prettier-ignore

const CODE_C = 99;
const CODE_B = 100;
const START_B = 104;
const START_C = 105;
const STOP = 106;

/** The check symbol: the start value plus every further value times its position, modulo 103. */
export function checkSymbol(values: readonly number[]): number {
  return values.reduce((sum, value, i) => sum + value * Math.max(i, 1), 0) % 103;
}

/**
 * The symbol character values of `text`, from the start character to the stop character, or `null`
 * if the text is empty or has a character outside printable ASCII.
 */
export function encodeCode128(text: string): number[] | null {
  if (!/^[\x20-\x7e]+$/.test(text)) return null;

  const digitsAt = (from: number) => {
    let end = from;
    while (end < text.length && text.charAt(end) >= '0' && text.charAt(end) <= '9') end += 1;
    return end - from;
  };

  const leading = digitsAt(0);
  let inC = leading >= 4 || (leading === 2 && text.length === 2);
  const values = [inC ? START_C : START_B];
  let i = 0;
  while (i < text.length) {
    const digits = digitsAt(i);
    if (inC) {
      if (digits >= 2) {
        values.push(Number(text.slice(i, i + 2)));
        i += 2;
      } else {
        values.push(CODE_B);
        inC = false;
      }
    } else if (digits >= (i + digits === text.length ? 4 : 6) && digits % 2 === 0) {
      // Switching pays off from 4 digits at the end and from 6 in the middle. An odd run first
      // puts one digit into set B, which the branch below does.
      values.push(CODE_C);
      inC = true;
    } else {
      values.push(text.charCodeAt(i) - 32);
      i += 1;
    }
  }
  return [...values, checkSymbol(values), STOP];
}

/** The modules of the symbol, without quiet zones: `1` is a bar, `0` a space. */
export function toModules(values: readonly number[]): string {
  return values
    .map((value) =>
      Array.from(PATTERNS[value] ?? '', (width, i) =>
        (i % 2 ? '0' : '1').repeat(Number(width)),
      ).join(''),
    )
    .join('');
}
