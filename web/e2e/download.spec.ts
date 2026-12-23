import { expect, test } from '@playwright/test';
import { ctxOpts, device } from './helpers';

test('the start screen links to the Android download page, in view without scrolling @iphone', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, ctxOpts(info.project.use as Record<string, unknown>));
  const link = page.getByRole('link', { name: 'Get the free Android app' });
  await expect(link).toBeInViewport();
  await expect(link).toHaveAttribute('href', 'https://futurestarsjuba.org/openpitchai/');
  await expect(link).toHaveAttribute('target', '_blank');
  await expect(link).toHaveAttribute('rel', /noopener/);
  await ctx.close();
});
