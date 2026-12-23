import { describe, expect, it } from 'vitest';
import { DOWNLOAD_PAGE, downloadUrl } from '../src/ui/download';

describe('downloadUrl (config.js)', () => {
  it('missing means the default page', () => {
    expect(downloadUrl(undefined)).toBe(DOWNLOAD_PAGE);
    expect(downloadUrl({ relayUrl: '', donateUrl: '' })).toBe(DOWNLOAD_PAGE);
  });
  it('empty, or not http(s), hides the link', () => {
    expect(downloadUrl({ downloadUrl: '' })).toBe('');
    expect(downloadUrl({ downloadUrl: 'javascript:alert(1)' })).toBe('');
  });
  it('a custom address is used', () => expect(downloadUrl({ downloadUrl: 'https://example.org/app' })).toBe('https://example.org/app'));
});
