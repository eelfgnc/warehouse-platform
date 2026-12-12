import { fakeJwt } from '../test/auth';
import { decodeJwtPayload } from './jwt';

describe('decodeJwtPayload', () => {
  it('decodes claims, including non-ASCII', () => {
    expect(decodeJwtPayload(fakeJwt({ roles: ['ADMIN'] }))).toEqual({ roles: ['ADMIN'] });
    const utf8 = 'a.' + btoa(String.fromCharCode(...new TextEncoder().encode('{"n":"é"}'))) + '.c';
    expect(decodeJwtPayload(utf8)).toEqual({ n: 'é' });
  });

  it('returns an empty object for malformed input', () => {
    expect(decodeJwtPayload(undefined)).toEqual({});
    expect(decodeJwtPayload('nodots')).toEqual({});
    expect(decodeJwtPayload('a.%%%.c')).toEqual({});
    expect(decodeJwtPayload('a.' + btoa('"str"') + '.c')).toEqual({});
  });
});
