import { buildReturnTo, returnToFromState, safeReturnTo } from './returnTo';

describe('safeReturnTo', () => {
  it('accepts same-site relative paths with query', () => {
    expect(safeReturnTo('/seller/orders?page=2')).toBe('/seller/orders?page=2');
  });

  it.each([
    ['//evil.example'],
    ['https://evil.example'],
    ['/\\evil.example'],
    ['seller'],
    ['/\t/evil.example'],
    ['/\n/evil.example'],
    ['/\r/evil.example'],
    ['/seller\u0000'],
    ['/seller\u007f'],
    [undefined],
    [42],
  ])('rejects %j', (value) => {
    expect(safeReturnTo(value)).toBe('/');
  });

  it('reads returnTo from the sign-in state', () => {
    expect(returnToFromState({ returnTo: '/admin' })).toBe('/admin');
    expect(returnToFromState({ returnTo: '//x' })).toBe('/');
    expect(returnToFromState(undefined)).toBe('/');
    expect(returnToFromState('str')).toBe('/');
  });
});

describe('buildReturnTo', () => {
  it('keeps path and unrelated query', () => {
    expect(buildReturnTo('/warehouse/tasks', '?x=1')).toBe('/warehouse/tasks?x=1');
    expect(buildReturnTo('/seller', '')).toBe('/seller');
  });

  it('strips OIDC response parameters', () => {
    expect(buildReturnTo('/', '?code=x&state=y&session_state=s&iss=i')).toBe('/');
    expect(buildReturnTo('/a', '?error=e&error_description=d&keep=1&state=y')).toBe('/a?keep=1');
  });
});
